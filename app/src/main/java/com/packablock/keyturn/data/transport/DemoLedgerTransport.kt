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
        decidedAtEpochSec: Long,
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

    fun enqueueSimulatedMultiKeyUnlock(
        ledger: PairedLedger,
        nowMs: Long = Instant.now().toEpochMilli(),
    ): String {
        seedDemoChainIfEmpty(ledger)
        val eventId = "evt_${UUID.randomUUID().toString().take(8)}"
        val expiresAtMs = nowMs + 45_000L
        val existing = chainStore.readRaw(ledger.id)
        val openDoc = """
            topic: unlock/rack-01
            type: open
            event_id: $eventId
            intent: unlock
            message: Unlock rack-01 timed gate
            client_id: sim-ios-b
            quorum_required: 2
            eligible_clients:
              - mobile-android
              - sim-ios-b
            ts_ms: $nowMs
            time_to_live_ms: 45000
            distance_to_live_blocks: 6
            expires_at_ms: $expiresAtMs
        """.trimIndent()
        val withOpen = YamlChainParser.appendBlock(existing, openDoc)
        val turn1Doc = """
            topic: unlock/rack-01
            type: key_turn
            event_id: $eventId
            intent: unlock
            choice: unlock
            client_id: sim-ios-b
            proof_sha256: sim_key1_$eventId
            ts_ms: ${nowMs + 250L}
            received_at_ms: ${nowMs + 300L}
            time_to_live_ms: 45000
            distance_to_live_blocks: 6
        """.trimIndent()
        val withTurn1 = YamlChainParser.appendBlock(withOpen, turn1Doc)
        chainStore.writeRaw(ledger.id, withTurn1)
        return withTurn1
    }

    override suspend fun submitMultiKeyTurn(
        ledger: PairedLedger,
        topic: String,
        eventId: String,
        clientId: String,
        choice: String,
        proofSha256: String,
    ): MultiKeyTurnSubmissionResult {
        seedDemoChainIfEmpty(ledger)
        val nowMs = Instant.now().toEpochMilli()
        val existing = chainStore.readRaw(ledger.id)
        val intent = topic.substringBefore("/")
        val turnDoc = """
            topic: $topic
            type: key_turn
            event_id: $eventId
            intent: $intent
            choice: $choice
            client_id: $clientId
            proof_sha256: $proofSha256
            ts_ms: $nowMs
            received_at_ms: $nowMs
            time_to_live_ms: 45000
            distance_to_live_blocks: 6
        """.trimIndent()
        val updated = YamlChainParser.appendBlock(existing, turnDoc)
        chainStore.writeRaw(ledger.id, updated)
        return MultiKeyTurnSubmissionResult(
            accepted = true,
            committed = true,
            updatedChainYaml = updated,
        )
    }
}
