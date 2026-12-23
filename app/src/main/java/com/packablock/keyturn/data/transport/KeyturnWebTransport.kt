package com.packablock.keyturn.data.transport

import com.packablock.keyturn.data.PairedLedger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
 * Transport for keyturn-web switchboard servers (/api/chain, /api/locks).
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
        Result.success(emptyList())

    override suspend fun submitDecision(
        ledger: PairedLedger,
        approval: PendingApproval,
        decision: ApprovalDecision,
        signerPubkey: String,
        signatureBase64: String,
    ): DecisionSubmissionResult = DecisionSubmissionResult(
        accepted = false,
        errorMessage = "Switchboard ledgers use rotating codes rather than Allow/Deny prompts.",
    )
}
