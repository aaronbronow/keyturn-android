package com.packablock.keyturn.data.transport

import com.packablock.keyturn.data.PairedLedger

enum class ApprovalKind {
    TWO_FACTOR,
    BLOCK_ALERT,
}

enum class ApprovalDecision(val wireValue: String) {
    ALLOW("allow"),
    DENY("deny"),
    BAN_CONTAINER("ban_container"),
}

data class PendingApproval(
    val requestId: String,
    val ledgerId: String,
    val ledgerLabel: String,
    val kind: ApprovalKind,
    val title: String,
    val detail: String,
    val policyScope: String,
    val createdAtEpochSec: Long,
    val expiresAtEpochSec: Long,
) {
    fun remainingSeconds(nowEpochSec: Long): Long = (expiresAtEpochSec - nowEpochSec).coerceAtLeast(0L)
    fun isExpired(nowEpochSec: Long): Boolean = nowEpochSec >= expiresAtEpochSec
}

data class DecisionSubmissionResult(
    val accepted: Boolean,
    val updatedChainYaml: String? = null,
    val errorMessage: String? = null,
)

data class MultiKeyTurnSubmissionResult(
    val accepted: Boolean,
    val committed: Boolean = false,
    val updatedChainYaml: String? = null,
    val errorMessage: String? = null,
)

/**
 * Pluggable transport seam for syncing yaml-chain ledgers and submitting signed Allow/Deny verdicts
 * or Multi-Key Event turns across aicomputer Bunker Relay, keyturn-web, nodesim, or local Demo mode.
 */
interface LedgerSyncTransport {
    suspend fun syncChain(ledger: PairedLedger): Result<String>

    suspend fun fetchPendingApprovals(ledger: PairedLedger): Result<List<PendingApproval>>

    suspend fun submitDecision(
        ledger: PairedLedger,
        approval: PendingApproval,
        decision: ApprovalDecision,
        signerPubkey: String,
        signatureBase64: String,
        decidedAtEpochSec: Long = java.time.Instant.now().epochSecond,
    ): DecisionSubmissionResult

    suspend fun submitMultiKeyTurn(
        ledger: PairedLedger,
        topic: String,
        eventId: String,
        clientId: String,
        choice: String,
        proofSha256: String,
    ): MultiKeyTurnSubmissionResult = MultiKeyTurnSubmissionResult(
        accepted = false,
        errorMessage = "Multi-key turns are not supported by ${ledger.label}.",
    )
}
