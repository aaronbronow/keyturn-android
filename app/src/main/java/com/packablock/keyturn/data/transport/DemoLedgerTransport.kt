package com.packablock.keyturn.data.transport

import com.packablock.keyturn.core.yamlchain.YamlChainParser
import com.packablock.keyturn.core.yamlchain.YamlChainStore
import com.packablock.keyturn.data.PairedLedger
import java.time.Instant
import java.util.UUID

/**
 * Built-in local simulator transport so OTP, Allow/Deny approvals, and verified yamlchain
 * audit log sync can be exercised completely offline without an active server.
 */
class DemoLedgerTransport(
    private val chainStore: YamlChainStore,
) : LedgerSyncTransport {

    private val pending = mutableListOf<PendingApproval>()

    fun seedDemoChainIfEmpty(ledger: PairedLedger) {
        if (chainStore.readRaw(ledger.id) != null) return
        val block0 = YamlChainParser.appendBlock(
            existingChainYaml = null,
            dataYaml = """
                event: node_genesis
                node: ${ledger.label}
                summary: Initialized local demo audit log
            """.trimIndent(),
            extraMeta = mapOf("ledger_id" to ledger.id),
        )
        chainStore.writeRaw(ledger.id, block0)
    }

    fun enqueueSimulatedApproval(
        ledger: PairedLedger,
        kind: ApprovalKind = ApprovalKind.TWO_FACTOR,
        nowEpochSec: Long = Instant.now().epochSecond,
    ): PendingApproval {
        val id = "req_${UUID.randomUUID().toString().take(8)}"
        val item = if (kind == ApprovalKind.TWO_FACTOR) {
            PendingApproval(
                requestId = id,
                ledgerId = ledger.id,
                ledgerLabel = ledger.label,
                kind = ApprovalKind.TWO_FACTOR,
                title = "Approve secret access",
                detail = "secrets-broker-mcp requested deploy token for release pipeline",
                policyScope = "always_2fa · 120s fail-closed",
                createdAtEpochSec = nowEpochSec,
                expiresAtEpochSec = nowEpochSec + 120L,
            )
        } else {
            PendingApproval(
                requestId = id,
                ledgerId = ledger.id,
                ledgerLabel = ledger.label,
                kind = ApprovalKind.BLOCK_ALERT,
                title = "New container enrolled",
                detail = "worker-staging-02 requested elevated build permissions",
                policyScope = "block_alert · review or ban",
                createdAtEpochSec = nowEpochSec,
                expiresAtEpochSec = nowEpochSec + 120L,
            )
        }
        pending.add(0, item)
        return item
    }

    override suspend fun syncChain(ledger: PairedLedger): Result<String> {
        seedDemoChainIfEmpty(ledger)
        return Result.success(chainStore.readRaw(ledger.id) ?: "")
    }

    override suspend fun fetchPendingApprovals(ledger: PairedLedger): Result<List<PendingApproval>> {
        val now = Instant.now().epochSecond
        pending.removeAll { it.isExpired(now) }
        return Result.success(pending.filter { it.ledgerId == ledger.id })
    }

    override suspend fun submitDecision(
        ledger: PairedLedger,
        approval: PendingApproval,
        decision: ApprovalDecision,
        signerPubkey: String,
        signatureBase64: String,
    ): DecisionSubmissionResult {
        val now = Instant.now().epochSecond
        if (approval.isExpired(now)) {
            pending.removeAll { it.requestId == approval.requestId }
            return DecisionSubmissionResult(
                accepted = false,
                errorMessage = "Request expired (120s fail-closed window elapsed).",
            )
        }
        seedDemoChainIfEmpty(ledger)
        val updatedYaml = chainStore.appendDecision(
            ledgerId = ledger.id,
            requestId = approval.requestId,
            decision = decision.wireValue,
            actorEd25519Pubkey = signerPubkey,
            signatureBase64 = signatureBase64,
            summary = approval.title,
        )
        pending.removeAll { it.requestId == approval.requestId }
        return DecisionSubmissionResult(
            accepted = true,
            updatedChainYaml = updatedYaml,
        )
    }
}
