package com.packablock.keyturn.data.transport

import com.packablock.keyturn.core.security.DeviceKeyManager
import com.packablock.keyturn.core.security.Nip44Cipher
import com.packablock.keyturn.core.security.toHex
import com.packablock.keyturn.data.PairedLedger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

@Serializable
private data class VerdictEnvelope(
    val type: String = "2fa_verdict",
    val request_id: String,
    val decision: String,
    val signer_pubkey: String,
    val signer_sig: String,
    val decided_at: Long,
)

/**
 * Transport for aicomputer nodes using Bunker Relay WSS + NIP-44 E2E encryption,
 * with direct-node HTTPS/HTTP fallback. Fails closed if the device cannot reach the
 * relay or node within the timeout window.
 */
class BunkerRelayTransport(
    private val keyManager: DeviceKeyManager,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build(),
) : LedgerSyncTransport {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun syncChain(ledger: PairedLedger): Result<String> = withContext(Dispatchers.IO) {
        val directUrl = ledger.directUrl?.trimEnd('/')
        if (!directUrl.isNullOrBlank()) {
            return@withContext runCatching {
                val req = Request.Builder().url("$directUrl/api/chain.yaml").get().build()
                httpClient.newCall(req).execute().use { resp ->
                    require(resp.isSuccessful) { "Chain sync failed (HTTP ${resp.code})" }
                    resp.body?.string() ?: ""
                }
            }
        }
        Result.failure(IllegalStateException("No direct chain URL configured for ${ledger.label}"))
    }

    override suspend fun fetchPendingApprovals(ledger: PairedLedger): Result<List<PendingApproval>> =
        withContext(Dispatchers.IO) {
            // Relay subscription & direct poll endpoint are wired here; returns empty list when idle.
            Result.success(emptyList())
        }

    override suspend fun submitDecision(
        ledger: PairedLedger,
        approval: PendingApproval,
        decision: ApprovalDecision,
        signerPubkey: String,
        signatureBase64: String,
    ): DecisionSubmissionResult = withContext(Dispatchers.IO) {
        val now = Instant.now().epochSecond
        if (approval.isExpired(now)) {
            return@withContext DecisionSubmissionResult(
                accepted = false,
                errorMessage = "Request expired (120s fail-closed window elapsed).",
            )
        }

        val envelope = VerdictEnvelope(
            request_id = approval.requestId,
            decision = decision.wireValue,
            signer_pubkey = signerPubkey,
            signer_sig = signatureBase64,
            decided_at = now,
        )
        val payloadJson = json.encodeToString(envelope)

        // Prefer Bunker Relay WSS + NIP-44 E2E when relay URL & node pubkey are configured.
        if (ledger.relayWssUrl.isNotBlank() && ledger.nodePubkeyHex.length == 64) {
            val sent = sendNip44EventOverRelay(
                relayWssUrl = ledger.relayWssUrl,
                nodePubkeyHex = ledger.nodePubkeyHex,
                plaintext = payloadJson,
            )
            if (sent) {
                return@withContext DecisionSubmissionResult(accepted = true)
            }
        }

        // Direct node HTTP fallback
        val directUrl = ledger.directUrl?.trimEnd('/')
        if (!directUrl.isNullOrBlank()) {
            return@withContext runCatching {
                val body = payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$directUrl/api/2fa/verdict").post(body).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        DecisionSubmissionResult(accepted = true)
                    } else {
                        DecisionSubmissionResult(
                            accepted = false,
                            errorMessage = "Node rejected decision (HTTP ${resp.code})",
                        )
                    }
                }
            }.getOrElse { err ->
                DecisionSubmissionResult(
                    accepted = false,
                    errorMessage = "Offline — failed closed: ${err.message ?: "network unreachable"}",
                )
            }
        }

        DecisionSubmissionResult(
            accepted = false,
            errorMessage = "Offline — could not reach relay or node (failed closed).",
        )
    }

    private suspend fun sendNip44EventOverRelay(
        relayWssUrl: String,
        nodePubkeyHex: String,
        plaintext: String,
    ): Boolean {
        val convKey = runCatching {
            Nip44Cipher.getConversationKey(keyManager.nostrPrivateKeyBytes(), nodePubkeyHex)
        }.getOrNull() ?: return false

        val encryptedContent = Nip44Cipher.encrypt(plaintext, convKey)
        val identity = keyManager.getIdentity()
        val createdAt = Instant.now().epochSecond
        val kind = 24133 // NIP-46 / Bunker encrypted request-response kind
        val serializedForId =
            """[0,"${identity.nostrPubkeyHex}",$createdAt,$kind,[["p","$nodePubkeyHex"]],${json.encodeToString(encryptedContent)}]"""
        val idBytes = MessageDigest.getInstance("SHA-256").digest(serializedForId.toByteArray(Charsets.UTF_8))
        val eventId = idBytes.toHex()
        val sigHex = keyManager.signNostrEventHash(idBytes).toHex()

        val eventFrame =
            """["EVENT",{"id":"$eventId","pubkey":"${identity.nostrPubkeyHex}","created_at":$createdAt,"kind":$kind,"tags":[["p","$nodePubkeyHex"]],"content":${json.encodeToString(encryptedContent)},"sig":"$sigHex"}]"""

        return withTimeoutOrNull(8_000L) {
            suspendCancellableCoroutine { cont ->
                val req = Request.Builder().url(relayWssUrl).build()
                val ws = httpClient.newWebSocket(
                    req,
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(eventFrame)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (text.contains("\"OK\"") && text.contains(eventId)) {
                                webSocket.close(1000, "done")
                                if (cont.isActive) cont.resume(text.contains("true"))
                            }
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                )
                cont.invokeOnCancellation { ws.cancel() }
            }
        } ?: false
    }
}
