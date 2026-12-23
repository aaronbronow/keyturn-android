package com.packablock.keyturn.core.otp

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLDecoder

sealed class ParsedQrPayload {
    data class StandardTotp(
        val issuer: String,
        val accountName: String,
        val secretBase32: String,
        val digits: Int = 6,
        val periodSeconds: Long = 30L,
        val algorithm: OtpAlgorithm = OtpAlgorithm.SHA1,
    ) : ParsedQrPayload()

    data class KeyturnRotating(
        val label: String,
        val issuer: String,
        val secretBase32: String,
        val epochKey: String,
        val slot: Int,
        val periodSeconds: Long = 30L,
    ) : ParsedQrPayload()

    data class NodePairing(
        val label: String,
        val nodePubkey: String,
        val relayWssUrl: String,
        val pairingNonce: String,
        val genesisBlockHash: String,
        val directUrl: String? = null,
        val certSha256: String? = null,
    ) : ParsedQrPayload()
}

@Serializable
private data class RawNodePairingJson(
    val label: String? = null,
    @SerialName("node_pubkey") val nodePubkey: String,
    @SerialName("relay_wss_url") val relayWssUrl: String,
    @SerialName("pairing_nonce") val pairingNonce: String,
    @SerialName("genesis_block_hash") val genesisBlockHash: String,
    @SerialName("direct_url") val directUrl: String? = null,
    @SerialName("cert_sha256") val certSha256: String? = null,
)

object OtpUriParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String): ParsedQrPayload {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            val dto = json.decodeFromString<RawNodePairingJson>(trimmed)
            val fallbackLabel = "Node ${dto.genesisBlockHash.take(8)}"
            return ParsedQrPayload.NodePairing(
                label = dto.label?.takeIf { it.isNotBlank() } ?: fallbackLabel,
                nodePubkey = dto.nodePubkey,
                relayWssUrl = dto.relayWssUrl,
                pairingNonce = dto.pairingNonce,
                genesisBlockHash = dto.genesisBlockHash,
                directUrl = dto.directUrl,
                certSha256 = dto.certSha256,
            )
        }

        val uri = URI(trimmed)
        val params = parseQuery(uri.rawQuery)

        return when (uri.scheme?.lowercase()) {
            "otpauth" -> {
                require(uri.host?.lowercase() == "totp") { "Only otpauth://totp is supported" }
                val secret = requireNotNull(params["secret"]?.takeIf { it.isNotBlank() }) {
                    "Missing secret in otpauth URI"
                }
                val rawPath = uri.rawPath?.trimStart('/') ?: ""
                val decodedPath = decode(rawPath)
                val (pathIssuer, accountName) = if (decodedPath.contains(":")) {
                    val idx = decodedPath.indexOf(":")
                    decodedPath.substring(0, idx).trim() to decodedPath.substring(idx + 1).trim()
                } else {
                    "" to decodedPath.trim()
                }
                val issuer = params["issuer"]?.takeIf { it.isNotBlank() } ?: pathIssuer.ifBlank { "Account" }
                val digits = params["digits"]?.toIntOrNull()?.coerceIn(6, 8) ?: 6
                val period = params["period"]?.toLongOrNull()?.coerceAtLeast(10L) ?: 30L
                val algo = when (params["algorithm"]?.uppercase()) {
                    "SHA256" -> OtpAlgorithm.SHA256
                    "SHA512" -> OtpAlgorithm.SHA512
                    else -> OtpAlgorithm.SHA1
                }
                ParsedQrPayload.StandardTotp(
                    issuer = issuer,
                    accountName = accountName.ifBlank { issuer },
                    secretBase32 = secret.uppercase(),
                    digits = digits,
                    periodSeconds = period,
                    algorithm = algo,
                )
            }

            "keyturn" -> {
                val secret = requireNotNull(params["secret"]?.takeIf { it.isNotBlank() }) {
                    "Missing secret in keyturn URI"
                }
                val epochKey = requireNotNull(params["epoch_key"]?.takeIf { it.isNotBlank() }) {
                    "Missing epoch_key in keyturn URI"
                }
                val slot = requireNotNull(params["slot"]?.toIntOrNull()) {
                    "Missing numeric slot in keyturn URI"
                }
                ParsedQrPayload.KeyturnRotating(
                    label = params["label"]?.takeIf { it.isNotBlank() } ?: "Slot $slot",
                    issuer = params["issuer"]?.takeIf { it.isNotBlank() } ?: "Keyturn",
                    secretBase32 = secret.uppercase(),
                    epochKey = epochKey,
                    slot = slot,
                    periodSeconds = params["period"]?.toLongOrNull()?.coerceAtLeast(10L) ?: 30L,
                )
            }

            else -> throw IllegalArgumentException("Unsupported QR format: ${uri.scheme ?: "unknown"}")
        }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split("&")) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf("=")
            if (idx < 0) {
                result[decode(pair)] = ""
            } else {
                result[decode(pair.substring(0, idx))] = decode(pair.substring(idx + 1))
            }
        }
        return result
    }

    private fun decode(s: String): String = URLDecoder.decode(s, "UTF-8")
}
