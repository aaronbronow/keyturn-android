package com.packablock.keyturn.data.transport

import com.packablock.keyturn.core.security.DeviceKeyManager
import com.packablock.keyturn.core.security.Nip44Cipher
import com.packablock.keyturn.core.security.toHex
import com.packablock.keyturn.data.PairedLedger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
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
internal data class VerdictEnvelope(
    val type: String = "2fa_verdict",
    val request_id: String,
    val ledger_id: String = "",
    val decision: String,
    val signer_pubkey: String,
    val signer_sig: String,
    val decided_at: Long,
)

@Serializable
internal data class RemotePendingListResponse(
    val pending: List<RemotePendingApprovalDto> = emptyList(),
)

@Serializable
internal data class RemotePendingApprovalDto(
    @SerialName("request_id") val requestId: String = "",
    val id: String = "",
    val kind: String = "2fa",
    val action: String = "",
    val title: String = "Approval requested",
    val detail: String = "",
    val resource_id: String = "",
    val grantee: String = "",
    val permissions: String = "",
    val requester: String = "",
    @SerialName("policy_scope") val policyScope: String = "always_2fa",
    @SerialName("created_at_epoch_sec") val createdAtEpochSec: Long = 0L,
    @SerialName("expires_at_epoch_sec") val expiresAtEpochSec: Long = 0L,
    val created_at: Long = 0L,
    val expires_at: Long = 0L,
)

@Serializable
internal data class RemoteVerdictResponse(
    val ok: Boolean = false,
    val accepted: Boolean = false,
    @SerialName("updated_chain_yaml") val updatedChainYaml: String? = null,
    val error: String? = null,
)

@Serializable
internal data class RemoteMultiKeyTurnRequest(
    @SerialName("event_id") val eventId: String,
    @SerialName("client_id") val clientId: String,
    val choice: String,
    @SerialName("proof_sha256") val proofSha256: String,
)

@Serializable
internal data class RemoteMultiKeyEventResponse(
    @SerialName("quorum_state") val quorumState: String = "",
    val error: String? = null,
)

@Serializable
private data class PairAckEnvelope(
    val type: String = "pair_ack",
    val pairing_nonce: String,
    val device_pubkey: String,
    val device_npub: String,
    val device_label: String,
    val signature_b64: String,
)

/**
 * Transport for aicomputer / nodesim servers using direct HTTPS + Bunker Relay WSS (NIP-44 E2E).
 * Fails closed if neither the direct node nor the relay can be reached within the timeout window.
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

    private fun signedHeaders(method: String, path: String): Map<String, String> {
        val identity = keyManager.getIdentity()
        val ts = Instant.now().epochSecond.toString()
        val sig = keyManager.signEd25519Base64("${method.uppercase()}:$path:$ts")
        return mapOf(
            "X-Keyturn-Device" to identity.ed25519PublicKeyLabel,
            "X-Keyturn-Ts" to ts,
            "X-Keyturn-Sig" to sig,
        )
    }

    suspend fun pairNode(
        ledger: PairedLedger,
        pairingNonce: String,
        deviceLabel: String = "Keyturn Android",
    ): Result<String> = withContext(Dispatchers.IO) {
        val identity = keyManager.getIdentity()
        val sig = keyManager.signEd25519Base64("pair:$pairingNonce:${identity.ed25519PublicKeyLabel}")
        val payload = PairAckEnvelope(
            pairing_nonce = pairingNonce,
            device_pubkey = identity.ed25519PublicKeyLabel,
            device_npub = identity.nostrNpub,
            device_label = deviceLabel,
            signature_b64 = sig,
        )
        val payloadJson = json.encodeToString(payload)

        val directUrl = ledger.directUrl?.trimEnd('/')
        if (!directUrl.isNullOrBlank()) {
            val directRes = runCatching {
                val body = payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$directUrl/api/2fa/pair").post(body).build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: ""
                    require(resp.isSuccessful) { "Pairing failed (HTTP ${resp.code}): $raw" }
                    "Paired ${ledger.label}"
                }
            }
            if (directRes.isSuccess) return@withContext directRes
        }

        if (ledger.relayWssUrl.isNotBlank() && ledger.nodePubkeyHex.length == 64) {
            val sent = sendNip44EventOverRelay(ledger.relayWssUrl, ledger.nodePubkeyHex, payloadJson)
            if (sent) return@withContext Result.success("Paired ${ledger.label} via Bunker Relay")
        }

        Result.failure(IllegalStateException("Could not reach ${ledger.label} to complete pairing"))
    }

    suspend fun syncAclZones(ledger: PairedLedger): Result<Pair<String, String?>> = withContext(Dispatchers.IO) {
        val directUrl = ledger.directUrl?.trimEnd('/')
            ?: return@withContext Result.failure(IllegalStateException("No direct URL for ${ledger.label}"))
        runCatching {
            val pubReq = Request.Builder().url("$directUrl/api/acls/public.zone").apply {
                signedHeaders("GET", "/api/acls/public.zone").forEach { (k, v) -> header(k, v) }
            }.get().build()
            val pubZone = httpClient.newCall(pubReq).execute().use { resp ->
                require(resp.isSuccessful) { "Public ACL sync failed (HTTP ${resp.code})" }
                resp.body?.string() ?: ""
            }
            val privReq = Request.Builder().url("$directUrl/api/acls/private.zone").apply {
                signedHeaders("GET", "/api/acls/private.zone").forEach { (k, v) -> header(k, v) }
            }.get().build()
            val privZone = runCatching {
                httpClient.newCall(privReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull()
            pubZone to privZone
        }
    }

    override suspend fun syncChain(ledger: PairedLedger): Result<String> = withContext(Dispatchers.IO) {
        val directUrl = ledger.directUrl?.trimEnd('/')
        if (!directUrl.isNullOrBlank()) {
            return@withContext runCatching {
                val req = Request.Builder().url("$directUrl/api/chain.yaml").apply {
                    signedHeaders("GET", "/api/chain.yaml").forEach { (k, v) -> header(k, v) }
                }.get().build()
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
            val directUrl = ledger.directUrl?.trimEnd('/')
            if (directUrl.isNullOrBlank()) {
                return@withContext Result.success(emptyList())
            }
            runCatching {
                val req = Request.Builder().url("$directUrl/api/2fa/pending").apply {
                    signedHeaders("GET", "/api/2fa/pending").forEach { (k, v) -> header(k, v) }
                }.get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code == 404) return@use emptyList()
                    require(resp.isSuccessful) { "Pending poll failed (HTTP ${resp.code})" }
                    val raw = resp.body?.string().orEmpty()
                    if (raw.isBlank()) return@use emptyList()
                    val decoded = json.decodeFromString<RemotePendingListResponse>(raw)
                    decoded.pending.map { dto ->
                        val reqId = dto.requestId.ifBlank { dto.id }
                        val resolvedKind = if (
                            dto.kind == "block_alert" ||
                            dto.action.contains("ban") ||
                            dto.action.contains("alert")
                        ) ApprovalKind.BLOCK_ALERT else ApprovalKind.TWO_FACTOR
                        val resolvedTitle = if (dto.action.isNotBlank()) {
                            "${dto.action}: ${dto.resource_id.ifBlank { ledger.label }}"
                        } else dto.title
                        val resolvedDetail = if (dto.detail.isNotBlank()) dto.detail
                            else "Requester: ${dto.requester.ifBlank { "system" }} · Grantee: ${dto.grantee}"
                        val resolvedScope = dto.permissions.ifBlank { dto.policyScope }
                        val createdSec = if (dto.createdAtEpochSec > 0L) dto.createdAtEpochSec else dto.created_at / 1000L
                        val expiresSec = if (dto.expiresAtEpochSec > 0L) dto.expiresAtEpochSec else dto.expires_at / 1000L
                        PendingApproval(
                            requestId = reqId,
                            ledgerId = ledger.id,
                            ledgerLabel = ledger.label,
                            kind = resolvedKind,
                            title = resolvedTitle,
                            detail = resolvedDetail,
                            policyScope = resolvedScope,
                            createdAtEpochSec = createdSec,
                            expiresAtEpochSec = expiresSec,
                        )
                    }
                }
            }
        }

    override suspend fun submitDecision(
        ledger: PairedLedger,
        approval: PendingApproval,
        decision: ApprovalDecision,
        signerPubkey: String,
        signatureBase64: String,
        decidedAtEpochSec: Long,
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
            ledger_id = ledger.id,
            decision = decision.wireValue,
            signer_pubkey = signerPubkey,
            signer_sig = signatureBase64,
            decided_at = decidedAtEpochSec,
        )
        val payloadJson = json.encodeToString(envelope)

        // Direct node HTTPS path (returns updated verified chain YAML immediately when available)
        val directUrl = ledger.directUrl?.trimEnd('/')
        if (!directUrl.isNullOrBlank()) {
            val directResult = runCatching {
                val body = payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$directUrl/api/2fa/verdict").apply {
                    signedHeaders("POST", "/api/2fa/verdict").forEach { (k, v) -> header(k, v) }
                }.post(body).build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    val parsed = runCatching { json.decodeFromString<RemoteVerdictResponse>(raw) }.getOrNull()
                    if (resp.isSuccessful) {
                        DecisionSubmissionResult(
                            accepted = parsed?.accepted ?: true,
                            updatedChainYaml = parsed?.updatedChainYaml,
                        )
                    } else {
                        DecisionSubmissionResult(
                            accepted = false,
                            errorMessage = parsed?.error ?: "Node rejected decision (HTTP ${resp.code})",
                        )
                    }
                }
            }.getOrNull()

            if (directResult != null && directResult.accepted) {
                // Best-effort mirror to Bunker Relay WSS if configured so relay logs also observe the verdict.
                if (ledger.relayWssUrl.isNotBlank() && ledger.nodePubkeyHex.length == 64) {
                    runCatching {
                        sendNip44EventOverRelay(ledger.relayWssUrl, ledger.nodePubkeyHex, payloadJson)
                    }
                }
                return@withContext directResult
            }
            if (directResult != null && !directResult.accepted && ledger.relayWssUrl.isBlank()) {
                return@withContext directResult
            }
        }

        // Bunker Relay WSS + NIP-44 E2E fallback (or primary when no direct URL is configured)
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

        DecisionSubmissionResult(
            accepted = false,
            errorMessage = "Offline — could not reach relay or node (failed closed).",
        )
    }

    override suspend fun submitMultiKeyTurn(
        ledger: PairedLedger,
        topic: String,
        eventId: String,
        clientId: String,
        choice: String,
        proofSha256: String,
    ): MultiKeyTurnSubmissionResult = withContext(Dispatchers.IO) {
        val directUrl = ledger.directUrl?.trimEnd('/')
            ?: return@withContext MultiKeyTurnSubmissionResult(
                accepted = false,
                errorMessage = "Missing direct server URL for ${ledger.label}",
            )

        runCatching {
            val payload = json.encodeToString(
                RemoteMultiKeyTurnRequest(
                    eventId = eventId,
                    clientId = clientId,
                    choice = choice,
                    proofSha256 = proofSha256,
                ),
            )
            val body = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("$directUrl/chains/$topic/blocks").post(body).build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val parsed = runCatching { json.decodeFromString<RemoteMultiKeyEventResponse>(raw) }.getOrNull()
                if (!resp.isSuccessful) {
                    return@use MultiKeyTurnSubmissionResult(
                        accepted = false,
                        errorMessage = parsed?.error ?: "Multi-key turn rejected (HTTP ${resp.code})",
                    )
                }
                val refreshed = syncChain(ledger).getOrNull()
                MultiKeyTurnSubmissionResult(
                    accepted = true,
                    committed = parsed?.quorumState == "committed",
                    updatedChainYaml = refreshed,
                )
            }
        }.getOrElse { err ->
            MultiKeyTurnSubmissionResult(
                accepted = false,
                errorMessage = "Offline — failed closed: ${err.message ?: "network unreachable"}",
            )
        }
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
