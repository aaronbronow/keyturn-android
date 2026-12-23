package com.packablock.keyturn.core.yamlchain

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.Tag
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Exact Kotlin implementation of yaml-chain 1.0.0 matching keyturn-web/SPEC.md and
 * keyturn-web/pkg/yamlchain/{chain.go,hash.go}.
 */
object YamlChainParser {
    const val SPEC_VERSION = "1.0.0"
    const val GENESIS_PREV_HASH = "0000000000000000000000000000000000000000000000000000000000000000"

    private val docSeparatorRegex = Regex("""(?m)^---\s*$""")
    private val hex64Regex = Regex("^[0-9a-f]{64}$")
    private val isoMillisFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

    /**
     * SnakeYAML SafeConstructor that preserves ISO-8601 timestamps as raw String scalars
     * instead of converting them into java.util.Date (required by SPEC.md Section 2).
     */
    private class RawTimestampSafeConstructor : SafeConstructor(LoaderOptions()) {
        init {
            yamlConstructors[Tag.TIMESTAMP] = object : ConstructYamlStr() {
                override fun construct(node: Node): Any = constructScalar(node as ScalarNode)
            }
        }
    }

    private fun newYaml(): Yaml = Yaml(RawTimestampSafeConstructor())

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun deterministicMetaHash(meta: Map<String, Any?>): String {
        val filtered = LinkedHashMap<String, Any?>()
        for ((k, v) in meta) {
            if (k != "meta_hash") filtered[k] = v
        }
        val canonicalJson = encodeCanonicalJson(filtered)
        return sha256Hex(canonicalJson)
    }

    fun splitDocuments(rawYaml: String): List<String> {
        val normalized = rawYaml.replace("\r\n", "\n")
        if (normalized.isBlank()) return emptyList()
        val lines = normalized.split("\n")
        val docs = mutableListOf<String>()
        val current = StringBuilder()
        var started = false

        for (line in lines) {
            if (docSeparatorRegex.matches(line)) {
                if (started || current.isNotEmpty()) {
                    docs.add(current.toString())
                    current.clear()
                }
                started = true
            } else {
                if (current.isNotEmpty()) current.append('\n')
                current.append(line)
                if (line.isNotBlank()) started = true
            }
        }
        if (current.isNotEmpty()) {
            docs.add(current.toString())
        }
        return docs.filter { it.isNotBlank() }
    }

    @Suppress("UNCHECKED_CAST")
    fun parseBlocks(rawYaml: String): List<YamlChainBlock> {
        val docs = splitDocuments(rawYaml)
        require(docs.isNotEmpty() && docs.size % 2 == 0) {
            "Invalid yaml-chain structure: expected non-empty even document count, got ${docs.size}"
        }
        val yaml = newYaml()
        val blocks = ArrayList<YamlChainBlock>(docs.size / 2)
        for (i in 0 until docs.size / 2) {
            val dataDoc = docs[2 * i]
            val metaDoc = docs[2 * i + 1]

            val parsedData = runCatching {
                (yaml.load<Any?>(dataDoc) as? Map<*, *>)
                    ?.entries
                    ?.associate { (k, v) -> k.toString() to v }
            }.getOrNull() ?: parseTopLevelScalarsFallback(dataDoc)

            val metaWrapper = yaml.load<Any?>(metaDoc) as? Map<*, *>
                ?: throw IllegalArgumentException("Block $i metadata document is not a YAML mapping")
            val metaRaw = metaWrapper["\$yaml-chain-meta"] as? Map<*, *>
                ?: throw IllegalArgumentException("Block $i missing \$yaml-chain-meta mapping")
            val metaMap = LinkedHashMap<String, Any?>()
            for ((k, v) in metaRaw) {
                metaMap[k.toString()] = v
            }

            val blockIndex = (metaMap["block_index"] as? Number)?.toInt()
                ?: throw IllegalArgumentException("Block $i missing integer block_index")
            val timestamp = metaMap["timestamp"]?.toString()
                ?: throw IllegalArgumentException("Block $i missing timestamp")
            val dataHash = metaMap["data_hash"]?.toString() ?: ""
            val prevMetaHash = metaMap["prev_meta_hash"]?.toString() ?: ""
            val metaHash = metaMap["meta_hash"]?.toString() ?: ""

            blocks.add(
                YamlChainBlock(
                    index = blockIndex,
                    rawDataDoc = dataDoc,
                    rawMetaDoc = metaDoc,
                    dataFields = parsedData,
                    metaFields = metaMap,
                    timestamp = timestamp,
                    dataHash = dataHash,
                    prevMetaHash = prevMetaHash,
                    metaHash = metaHash,
                ),
            )
        }
        return blocks
    }

    fun verify(rawYaml: String): YamlChainVerification {
        val docs = splitDocuments(rawYaml)
        if (docs.isEmpty() || docs.size % 2 != 0) {
            return YamlChainVerification(
                valid = false,
                blockCount = 0,
                headMetaHash = null,
                tamperedBlockIndex = null,
                tamperedComponent = "structure",
                errorMessage = "Chain must contain a non-empty even number of YAML documents",
            )
        }

        val blocks = try {
            parseBlocks(rawYaml)
        } catch (e: Exception) {
            return YamlChainVerification(
                valid = false,
                blockCount = 0,
                headMetaHash = null,
                tamperedComponent = "structure",
                errorMessage = e.message ?: "Failed to parse yaml-chain",
            )
        }

        for ((i, block) in blocks.withIndex()) {
            if (block.index != i) {
                return YamlChainVerification(
                    valid = false,
                    blockCount = blocks.size,
                    headMetaHash = blocks.lastOrNull()?.metaHash,
                    tamperedBlockIndex = i,
                    tamperedComponent = "block_index",
                    errorMessage = "Expected block_index $i, found ${block.index}",
                )
            }

            val expectedDataHash = sha256Hex(block.rawDataDoc.trim())
            if (block.dataHash != expectedDataHash) {
                return YamlChainVerification(
                    valid = false,
                    blockCount = blocks.size,
                    headMetaHash = blocks.lastOrNull()?.metaHash,
                    tamperedBlockIndex = i,
                    tamperedComponent = "data_hash",
                    errorMessage = "Block $i data_hash mismatch",
                )
            }

            if (i == 0) {
                val rollover = hasTruthyGenesisRollover(block.dataFields)
                if (rollover) {
                    if (!hex64Regex.matches(block.prevMetaHash)) {
                        return YamlChainVerification(
                            valid = false,
                            blockCount = blocks.size,
                            headMetaHash = blocks.lastOrNull()?.metaHash,
                            tamperedBlockIndex = 0,
                            tamperedComponent = "prev_meta_hash",
                            errorMessage = "Genesis rollover prev_meta_hash must be 64-char hex",
                        )
                    }
                } else if (block.prevMetaHash != GENESIS_PREV_HASH) {
                    return YamlChainVerification(
                        valid = false,
                        blockCount = blocks.size,
                        headMetaHash = blocks.lastOrNull()?.metaHash,
                        tamperedBlockIndex = 0,
                        tamperedComponent = "prev_meta_hash",
                        errorMessage = "Genesis prev_meta_hash must be 64 zeros",
                    )
                }
            } else {
                val prevHash = blocks[i - 1].metaHash
                if (block.prevMetaHash != prevHash) {
                    return YamlChainVerification(
                        valid = false,
                        blockCount = blocks.size,
                        headMetaHash = blocks.lastOrNull()?.metaHash,
                        tamperedBlockIndex = i,
                        tamperedComponent = "prev_meta_hash",
                        errorMessage = "Block $i prev_meta_hash does not match block ${i - 1}",
                    )
                }
            }

            val expectedMetaHash = deterministicMetaHash(block.metaFields)
            if (block.metaHash != expectedMetaHash) {
                return YamlChainVerification(
                    valid = false,
                    blockCount = blocks.size,
                    headMetaHash = blocks.lastOrNull()?.metaHash,
                    tamperedBlockIndex = i,
                    tamperedComponent = "meta_hash",
                    errorMessage = "Block $i meta_hash mismatch",
                )
            }
        }

        return YamlChainVerification(
            valid = true,
            blockCount = blocks.size,
            headMetaHash = blocks.last().metaHash,
        )
    }

    /**
     * Appends a new verified block to an existing raw yaml-chain string (or creates Block #0 if empty).
     */
    fun appendBlock(
        existingChainYaml: String?,
        dataYaml: String,
        extraMeta: Map<String, String> = emptyMap(),
        timestamp: Instant = Instant.now(),
    ): String {
        val existingBlocks = if (existingChainYaml.isNullOrBlank()) emptyList() else parseBlocks(existingChainYaml)
        val nextIndex = existingBlocks.size
        val prevHash = existingBlocks.lastOrNull()?.metaHash ?: GENESIS_PREV_HASH
        val trimmedData = dataYaml.replace("\r\n", "\n").trim()
        val dataHash = sha256Hex(trimmedData)
        val tsString = isoMillisFormatter.format(timestamp)

        val metaMap = LinkedHashMap<String, Any?>()
        metaMap["version"] = SPEC_VERSION
        metaMap["block_index"] = nextIndex
        metaMap["timestamp"] = tsString
        metaMap["hashing_strategy"] = "raw"
        metaMap["data_hash"] = dataHash
        metaMap["prev_meta_hash"] = prevHash
        for ((k, v) in extraMeta) {
            metaMap[k] = v
        }
        val metaHash = deterministicMetaHash(metaMap)
        metaMap["meta_hash"] = metaHash

        val sb = StringBuilder()
        if (!existingChainYaml.isNullOrBlank()) {
            sb.append(existingChainYaml.replace("\r\n", "\n").trimEnd())
            sb.append("\n---\n")
        }
        sb.append(trimmedData)
        sb.append("\n---\n")
        sb.append("\$yaml-chain-meta:\n")
        sb.append("  version: ").append(SPEC_VERSION).append('\n')
        sb.append("  block_index: ").append(nextIndex).append('\n')
        sb.append("  timestamp: ").append(tsString).append('\n')
        sb.append("  hashing_strategy: raw\n")
        sb.append("  data_hash: ").append(dataHash).append('\n')
        sb.append("  prev_meta_hash: \"").append(prevHash).append("\"\n")
        for ((k, v) in extraMeta) {
            sb.append("  ").append(k).append(": ").append(yamlScalar(v)).append('\n')
        }
        sb.append("  meta_hash: ").append(metaHash).append('\n')
        return sb.toString()
    }

    private fun hasTruthyGenesisRollover(dataFields: Map<String, Any?>): Boolean {
        if (isTruthy(dataFields["genesis_rollover"])) return true
        for (value in dataFields.values) {
            if (value is Map<*, *> && isTruthy(value["genesis_rollover"])) return true
        }
        return false
    }

    /**
     * Fallback scalar extractor for data documents containing YAML 1.2 tokens (such as unquoted
     * `@scope/pkg` keys) that strict YAML 1.1 SnakeYAML rejects; data_hash always hashes raw text.
     */
    private fun parseTopLevelScalarsFallback(dataDoc: String): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for (line in dataDoc.lineSequence()) {
            if (line.isBlank() || line.startsWith(" ") || line.startsWith("\t") || line.trimStart().startsWith("#")) {
                continue
            }
            val idx = line.indexOf(':')
            if (idx > 0) {
                val key = line.substring(0, idx).trim()
                val rawVal = line.substring(idx + 1).trim().trim('"').trim('\'')
                if (rawVal.isNotEmpty()) out[key] = rawVal
            }
        }
        return out
    }

    private fun isTruthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotBlank() && v.lowercase() != "false" && v != "0"
        else -> true
    }

    private fun yamlScalar(value: String): String {
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }

    /**
     * Encodes an arbitrary YAML-parsed structure into compact JSON with recursively sorted keys
     * and literal `<`, `>`, `&` (matching Go json.Encoder with SetEscapeHTML(false)).
     */
    internal fun encodeCanonicalJson(value: Any?): String = when (value) {
        null -> "null"
        is Boolean -> if (value) "true" else "false"
        is Int, is Long, is Short, is Byte -> value.toString()
        is Number -> {
            val d = value.toDouble()
            if (d == d.toLong().toDouble()) d.toLong().toString() else value.toString()
        }
        is String -> quoteJsonString(value)
        is Map<*, *> -> {
            val sortedEntries = value.entries
                .map { (k, v) -> k.toString() to v }
                .sortedBy { it.first }
            sortedEntries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
                "${quoteJsonString(k)}:${encodeCanonicalJson(v)}"
            }
        }
        is Iterable<*> -> value.joinToString(prefix = "[", postfix = "]", separator = ",") {
            encodeCanonicalJson(it)
        }
        is Array<*> -> value.joinToString(prefix = "[", postfix = "]", separator = ",") {
            encodeCanonicalJson(it)
        }
        else -> quoteJsonString(value.toString())
    }

    private fun quoteJsonString(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u%04x".format(ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
