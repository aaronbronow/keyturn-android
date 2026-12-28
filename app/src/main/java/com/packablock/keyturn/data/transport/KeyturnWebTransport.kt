package com.packablock.keyturn.data.transport

import com.packablock.keyturn.data.PairedLedger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.util.concurrent.TimeUnit

@Serializable
data class KeyturnWebLockTicket(
    @SerialName("lock_id") val lockId: String,
    val role: String = "host",
    val actor: String = "Android",
    @SerialName("totp_seed_b32") val totpSeedB32: String,
    @SerialName("start_step") val startStep: Long,
    @SerialName("step_seconds") val stepSeconds: Long = 30L,
    @SerialName("prefix_schedule") val prefixSchedule: List<Int>,
    @SerialName("join_token") val joinToken: String = "",
    @SerialName("block_index") val blockIndex: Int = 0,
)

/**
 * Transport for keyturn-web switchboard and nodesim servers (chain, locks, 2FA, and multi-key endpoints).
 */
class KeyturnWebTransport(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build(),
) : LedgerSyncTransport {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun syncChain(ledger: PairedLedger): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = ledger.directUrl?.trimEnd('/')
            ?: return@withContext Result.failure(IllegalStateException("Missing server URL for ${ledger.label}"))
        runCatching {
            val req = Request.Builder().url("$baseUrl/api/chain").get().build()
            httpClient.newCall(req).execute().use { resp ->
                require(resp.isSuccessful) { "Chain sync failed (HTTP ${resp.code})" }
                resp.body?.string() ?: ""
            }
        }
    }

    suspend fun createLock(baseUrl: String, actor: String = "Android"): Result<KeyturnWebLockTicket> =
        withContext(Dispatchers.IO) {
            val cleanUrl = baseUrl.trimEnd('/')
            runCatching {
                val safeActor = actor.replace("\"", "")
                val body = """{"actor":"$safeActor"}"""
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$cleanUrl/api/locks").post(body).build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: ""
                    require(resp.isSuccessful) { "Lock creation failed (HTTP ${resp.code}): $raw" }
                    json.decodeFromString<KeyturnWebLockTicket>(raw)
                }
            }
        }

    override suspend fun fetchPendingApprovals(ledger: PairedLedger): Result<List<PendingApproval>> =
        withContext(Dispatchers.IO) {
            val baseUrl = ledger.directUrl?.trimEnd('/') ?: return@withContext Result.success(emptyList())
            runCatching {
                val req = Request.Builder().url("$baseUrl/api/2fa/pending").get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code == 404) return@use emptyList()
                    if (!resp.isSuccessful) return@use emptyList()
                    val raw = resp.body?.string().orEmpty()
                    if (raw.isBlank()) return@use emptyList()
                    val decoded = json.decodeFromString<RemotePendingListResponse>(raw)
                    decoded.pending.map { dto ->
                        PendingApproval(
                            requestId = dto.requestId,
                            ledgerId = ledger.id,
                            ledgerLabel = ledger.label,
                            kind = if (dto.kind == "block_alert") ApprovalKind.BLOCK_ALERT else ApprovalKind.TWO_FACTOR,
                            title = dto.title,
                            detail = dto.detail,
                            policyScope = dto.policyScope,
                            createdAtEpochSec = dto.createdAtEpochSec,
                            expiresAtEpochSec = dto.expiresAtEpochSec,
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
        val baseUrl = ledger.directUrl?.trimEnd('/')
            ?: return@withContext DecisionSubmissionResult(
                accepted = false,
                errorMessage = "Missing server URL for ${ledger.label}",
            )
        val now = Instant.now().epochSecond
        if (approval.isExpired(now)) {
            return@withContext DecisionSubmissionResult(
                accepted = false,
                errorMessage = "Request expired (120s fail-closed window elapsed).",
            )
        }
        runCatching {
            val payload = json.encodeToString(
                VerdictEnvelope(
                    request_id = approval.requestId,
                    decision = decision.wireValue,
                    signer_pubkey = signerPubkey,
                    signer_sig = signatureBase64,
                    decided_at = now,
                ),
            )
            val body = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("$baseUrl/api/2fa/verdict").post(body).build()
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
                        errorMessage = parsed?.error ?: "Server rejected decision (HTTP ${resp.code})",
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

    override suspend fun submitMultiKeyTurn(
        ledger: PairedLedger,
        topic: String,
        eventId: String,
        clientId: String,
        choice: String,
        proofSha256: String,
    ): MultiKeyTurnSubmissionResult = withContext(Dispatchers.IO) {
        val baseUrl = ledger.directUrl?.trimEnd('/')
            ?: return@withContext MultiKeyTurnSubmissionResult(
                accepted = false,
                errorMessage = "Missing server URL for ${ledger.label}",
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
            val req = Request.Builder().url("$baseUrl/chains/$topic/blocks").post(body).build()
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
}
