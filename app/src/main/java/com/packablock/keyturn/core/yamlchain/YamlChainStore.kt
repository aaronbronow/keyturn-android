package com.packablock.keyturn.core.yamlchain

import java.io.File

/**
 * File-backed per-ledger chain.yaml storage preserving exact bytes for hash verification.
 */
class YamlChainStore(private val rootDir: File) {
    private val chainsDir: File = File(rootDir, "chains").apply { mkdirs() }

    private fun fileFor(ledgerId: String): File {
        val safeId = ledgerId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(chainsDir, "$safeId.chain.yaml")
    }

    fun readRaw(ledgerId: String): String? {
        val file = fileFor(ledgerId)
        return if (file.exists()) file.readText(Charsets.UTF_8) else null
    }

    fun writeRaw(ledgerId: String, rawYaml: String) {
        fileFor(ledgerId).writeText(rawYaml, Charsets.UTF_8)
    }

    fun deleteLedger(ledgerId: String) {
        fileFor(ledgerId).delete()
    }

    fun clearAll() {
        chainsDir.listFiles()?.forEach { it.delete() }
    }

    fun readBlocks(ledgerId: String): List<YamlChainBlock> {
        val raw = readRaw(ledgerId) ?: return emptyList()
        return runCatching { YamlChainParser.parseBlocks(raw) }.getOrDefault(emptyList())
    }

    fun verify(ledgerId: String): YamlChainVerification {
        val raw = readRaw(ledgerId)
            ?: return YamlChainVerification(valid = true, blockCount = 0, headMetaHash = null)
        return YamlChainParser.verify(raw)
    }

    fun appendDecision(
        ledgerId: String,
        requestId: String,
        decision: String,
        actorEd25519Pubkey: String,
        signatureBase64: String,
        summary: String,
    ): String {
        val existing = readRaw(ledgerId)
        val dataYaml = buildString {
            appendLine("event: approval_decision")
            appendLine("request_id: $requestId")
            appendLine("decision: $decision")
            appendLine("summary: \"${summary.replace("\"", "\\\"")}\"")
        }
        val updated = YamlChainParser.appendBlock(
            existingChainYaml = existing,
            dataYaml = dataYaml,
            extraMeta = mapOf(
                "signer_pubkey" to actorEd25519Pubkey,
                "signer_sig" to signatureBase64,
            ),
        )
        writeRaw(ledgerId, updated)
        return updated
    }
}
