package com.packablock.keyturn.core.multikey

import com.packablock.keyturn.core.yamlchain.YamlChainBlock
import com.packablock.keyturn.core.yamlchain.YamlChainParser
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.util.encoders.Base64
import kotlin.math.abs

enum class BlockKind {
    DATA,
    CONTROL,
}

data class SegmentBudget(
    val totalBlocks: Int,
    val dataBlocks: Int,
    val controlBlocks: Int,
    val dataLimitReached: Boolean,
    val segmentFull: Boolean,
    val shouldTriggerRollover: Boolean,
    val remainingDataSlots: Int,
    val remainingControlSlots: Int,
)

data class TrailingWindow(
    val blocks: List<YamlChainBlock>,
    val anchorIndex: Int,
    val anchorPrevMetaHash: String,
    val trimmedCount: Int,
)

data class MultiKeyTurnRecord(
    val topic: String,
    val eventId: String,
    val intent: String,
    val choice: String,
    val clientId: String,
    val proofSha256: String,
    val timestampMs: Long,
    val receivedAtMs: Long,
    val effectiveTsMs: Long,
    val timeToLiveMs: Long,
    val distanceToLiveBlocks: Int,
    val blockIndex: Int,
    val metaHash: String,
)

data class MultiKeyCommitRecord(
    val topic: String,
    val eventId: String,
    val intent: String,
    val outcome: String,
    val quorumId: String,
    val turnHashes: List<String>,
    val actors: List<String>,
    val committedAtMs: Long,
    val blockIndex: Int,
    val metaHash: String,
    val onChain: Boolean,
)

data class RejectedTurn(
    val blockIndex: Int,
    val clientId: String,
    val reason: String,
)

data class MultiKeyEventState(
    val topic: String,
    val eventId: String,
    val intent: String,
    val message: String,
    val quorumRequired: Int,
    val eligibleClients: List<String>,
    val choices: List<String>,
    val timeToLiveMs: Long,
    val distanceToLiveBlocks: Int,
    val expiresAtMs: Long,
    val status: String, // open | awaiting_keys | committed | cancelled | timed_out
    val validTurns: List<MultiKeyTurnRecord> = emptyList(),
    val rejectedTurns: List<RejectedTurn> = emptyList(),
    val commit: MultiKeyCommitRecord? = null,
    val cancelReason: String? = null,
    val cancelledBy: String? = null,
)

data class ReduceOptions(
    val enrolledPubkeys: Map<String, ByteArray> = emptyMap(),
    val clockSkewToleranceMs: Long = MultiKeyReducer.DEFAULT_CLOCK_SKEW_TOLERANCE_MS,
    val nowMs: Long = 0L,
)

data class ReduceResult(
    val events: Map<String, MultiKeyEventState>,
    val eventsById: Map<String, MultiKeyEventState>,
    val blockCount: Int,
    val budget: SegmentBudget,
)

data class ForkWinner(
    val branchIndex: Int,
    val chainLength: Int,
    val commitMetaHash: String,
    val tipMetaHash: String,
)

/**
 * Pure deterministic M-of-N Windowed Quorum Reducer matching MULTI-KEY-EVENT-SPEC.md
 * and keyturn-web/pkg/multikey/reducer.go bit-for-bit.
 */
object MultiKeyReducer {
    const val MAX_SEGMENT_BLOCKS = 1024
    const val MAX_DATA_BLOCKS = 1000
    const val RESERVED_CONTROL_BLOCKS = 24
    const val DEFAULT_CLOCK_SKEW_TOLERANCE_MS = 5000L

    fun computeProofSha256(
        topic: String,
        eventId: String,
        clientId: String,
        choice: String,
        otpStep: Long,
        otpCode: String,
    ): String = YamlChainParser.sha256Hex("$topic:$eventId:$clientId:$choice:$otpStep:$otpCode")

    fun computeQuorumId(
        topic: String,
        eventId: String,
        intent: String,
        outcome: String,
        turnMetaHashes: List<String>,
    ): String {
        val sorted = turnMetaHashes.sorted()
        return YamlChainParser.sha256Hex("$topic:$eventId:$intent:$outcome:${sorted.joinToString(":")}")
    }

    fun classifyBlockKind(blockType: String, hasGenesisRollover: Boolean): BlockKind {
        if (hasGenesisRollover) return BlockKind.CONTROL
        return when (blockType) {
            "genesis_rollover",
            "admin_pair",
            "acl_updated",
            "identity_revoked",
            "container_banned",
            "cert_rotation",
            -> BlockKind.CONTROL
            else -> BlockKind.DATA
        }
    }

    fun checkSegmentBudget(blocks: List<YamlChainBlock>): SegmentBudget {
        var dataCount = 0
        var controlCount = 0
        for (blk in blocks) {
            val type = strField(blk.dataFields, "type")
            val hasRollover = blk.dataFields.containsKey("genesis_rollover")
            if (classifyBlockKind(type, hasRollover) == BlockKind.CONTROL) {
                controlCount++
            } else {
                dataCount++
            }
        }
        val total = blocks.size
        return SegmentBudget(
            totalBlocks = total,
            dataBlocks = dataCount,
            controlBlocks = controlCount,
            dataLimitReached = dataCount >= MAX_DATA_BLOCKS,
            segmentFull = total >= MAX_SEGMENT_BLOCKS,
            shouldTriggerRollover = dataCount >= MAX_DATA_BLOCKS,
            remainingDataSlots = (MAX_DATA_BLOCKS - dataCount).coerceAtLeast(0),
            remainingControlSlots = (RESERVED_CONTROL_BLOCKS - controlCount).coerceAtLeast(0),
        )
    }

    fun retainTrailingWindow(
        blocks: List<YamlChainBlock>,
        maxBlocks: Int = MAX_SEGMENT_BLOCKS,
    ): TrailingWindow {
        val cap = if (maxBlocks <= 0) MAX_SEGMENT_BLOCKS else maxBlocks
        if (blocks.size <= cap) {
            val first = blocks.firstOrNull()
            return TrailingWindow(
                blocks = blocks,
                anchorIndex = first?.index ?: 0,
                anchorPrevMetaHash = first?.prevMetaHash ?: YamlChainParser.GENESIS_PREV_HASH,
                trimmedCount = 0,
            )
        }
        val start = blocks.size - cap
        val retained = blocks.subList(start, blocks.size)
        return TrailingWindow(
            blocks = retained,
            anchorIndex = retained.first().index,
            anchorPrevMetaHash = retained.first().prevMetaHash,
            trimmedCount = start,
        )
    }

    fun reduceYaml(chainYaml: String, options: ReduceOptions = ReduceOptions()): ReduceResult {
        val verification = YamlChainParser.verify(chainYaml)
        require(verification.valid) {
            "Chain verification failed at block ${verification.tamperedBlockIndex} (${verification.tamperedComponent}): ${verification.errorMessage}"
        }
        val blocks = YamlChainParser.parseBlocks(chainYaml)
        return reduceBlocks(blocks, options)
    }

    fun reduceBlocks(blocks: List<YamlChainBlock>, options: ReduceOptions = ReduceOptions()): ReduceResult {
        val skewTol = if (options.clockSkewToleranceMs > 0L) options.clockSkewToleranceMs else DEFAULT_CLOCK_SKEW_TOLERANCE_MS
        val events = LinkedHashMap<String, MutableEventState>()
        val eventsById = LinkedHashMap<String, MutableEventState>()
        val seenMetaHashes = HashSet<String>()
        val seenReplay = HashSet<String>()

        for (blk in blocks) {
            if (blk.metaHash.isNotEmpty() && !seenMetaHashes.add(blk.metaHash)) {
                continue
            }
            val data = blk.dataFields
            val type = strField(data, "type")
            val topic = strField(data, "topic")
            val eventId = strField(data, "event_id")
            if (type.isEmpty() || topic.isEmpty() || eventId.isEmpty()) continue

            if (options.enrolledPubkeys.isNotEmpty()) {
                val clientId = strField(data, "client_id")
                val pub = options.enrolledPubkeys[clientId]
                if (pub != null) {
                    val sigB64 = blk.metaFields["signer_sig"]?.toString() ?: ""
                    val validSig = verifyEd25519(pub, blk.rawDataDoc.trim().toByteArray(Charsets.UTF_8), sigB64)
                    require(validSig) { "Invalid Ed25519 signature at block ${blk.index} for client $clientId" }
                }
            }

            val key = "$topic::$eventId"
            when (type) {
                "open" -> {
                    if (events.containsKey(key)) continue
                    val intent = strField(data, "intent").ifEmpty { topic.substringBefore("/") }
                    val qReq = intField(data, "quorum_required").coerceAtLeast(1)
                    val tsMs = longField(data, "ts_ms")
                    val ttlMs = longField(data, "time_to_live_ms")
                    val dtl = intField(data, "distance_to_live_blocks")
                    val rawExp = longField(data, "expires_at_ms")
                    val expMs = if (rawExp == 0L && tsMs > 0L && ttlMs > 0L) tsMs + ttlMs else rawExp
                    val st = MutableEventState(
                        topic = topic,
                        eventId = eventId,
                        intent = intent,
                        message = strField(data, "message"),
                        quorumRequired = qReq,
                        eligibleClients = strListField(data, "eligible_clients"),
                        choices = strListField(data, "choices"),
                        timeToLiveMs = ttlMs,
                        distanceToLiveBlocks = dtl,
                        expiresAtMs = expMs,
                        status = "open",
                    )
                    events[key] = st
                    eventsById[eventId] = st
                }

                "cancel" -> {
                    val st = events[key] ?: continue
                    if (st.status == "committed" || st.status == "cancelled") continue
                    st.status = "cancelled"
                    st.cancelReason = strField(data, "reason")
                    st.cancelledBy = strField(data, "client_id")
                }

                "commit" -> {
                    val st = events[key] ?: continue
                    if (st.status == "committed" || st.status == "cancelled") continue
                    st.status = "committed"
                    st.commit = MultiKeyCommitRecord(
                        topic = topic,
                        eventId = eventId,
                        intent = strField(data, "intent"),
                        outcome = strField(data, "outcome"),
                        quorumId = strField(data, "quorum_id"),
                        turnHashes = strListField(data, "turn_hashes"),
                        actors = strListField(data, "actors"),
                        committedAtMs = longField(data, "committed_at_ms"),
                        blockIndex = blk.index,
                        metaHash = blk.metaHash,
                        onChain = true,
                    )
                }

                "key_turn" -> {
                    val st = events[key] ?: continue
                    val clientId = strField(data, "client_id")
                    if (st.status == "committed" || st.status == "cancelled") {
                        st.rejectedTurns.add(RejectedTurn(blk.index, clientId, "event_closed"))
                        continue
                    }
                    if (st.eligibleClients.isNotEmpty() && clientId !in st.eligibleClients) {
                        st.rejectedTurns.add(RejectedTurn(blk.index, clientId, "ineligible_client"))
                        continue
                    }
                    val proof = strField(data, "proof_sha256")
                    val replayKey = "$clientId|$proof|$topic"
                    if (proof.isNotEmpty() && replayKey in seenReplay) {
                        st.rejectedTurns.add(RejectedTurn(blk.index, clientId, "replay_detected"))
                        continue
                    }
                    if (st.validTurns.any { it.clientId == clientId }) {
                        st.rejectedTurns.add(RejectedTurn(blk.index, clientId, "duplicate_client"))
                        continue
                    }
                    val tsMs = longField(data, "ts_ms")
                    val rxMs = longField(data, "received_at_ms")
                    val effTs = effectiveTimestamp(tsMs, rxMs, skewTol)
                    if (st.expiresAtMs > 0L && effTs > st.expiresAtMs) {
                        st.rejectedTurns.add(RejectedTurn(blk.index, clientId, "expired"))
                        continue
                    }

                    if (proof.isNotEmpty()) {
                        seenReplay.add(replayKey)
                    }
                    val choice = strField(data, "choice").ifEmpty { st.intent }
                    st.validTurns.add(
                        MultiKeyTurnRecord(
                            topic = topic,
                            eventId = eventId,
                            intent = st.intent,
                            choice = choice,
                            clientId = clientId,
                            proofSha256 = proof,
                            timestampMs = tsMs,
                            receivedAtMs = rxMs,
                            effectiveTsMs = effTs,
                            timeToLiveMs = longField(data, "time_to_live_ms"),
                            distanceToLiveBlocks = intField(data, "distance_to_live_blocks"),
                            blockIndex = blk.index,
                            metaHash = blk.metaHash,
                        ),
                    )
                    st.status = "awaiting_keys"

                    val derived = evaluateQuorum(st, choice)
                    if (derived != null) {
                        st.status = "committed"
                        st.commit = derived
                    }
                }
            }
        }

        for (st in events.values) {
            if (st.status == "open" || st.status == "awaiting_keys") {
                if (options.nowMs > 0L && st.expiresAtMs > 0L && options.nowMs > st.expiresAtMs) {
                    st.status = "timed_out"
                } else if (st.rejectedTurns.any { it.reason == "expired" }) {
                    st.status = "timed_out"
                }
            }
        }

        val frozen = events.mapValues { it.value.freeze() }
        val frozenById = eventsById.mapValues { it.value.freeze() }
        return ReduceResult(
            events = frozen,
            eventsById = frozenById,
            blockCount = blocks.size,
            budget = checkSegmentBudget(blocks),
        )
    }

    fun resolveCompetingForks(branches: List<String>, quorumId: String): ForkWinner {
        require(branches.isNotEmpty()) { "No branches supplied" }
        var best: ForkWinner? = null
        for ((index, raw) in branches.withIndex()) {
            if (!YamlChainParser.verify(raw).valid) continue
            val blocks = runCatching { YamlChainParser.parseBlocks(raw) }.getOrNull() ?: continue
            if (blocks.isEmpty()) continue
            val commitBlock = blocks.firstOrNull {
                strField(it.dataFields, "type") == "commit" && strField(it.dataFields, "quorum_id") == quorumId
            } ?: continue
            val cand = ForkWinner(
                branchIndex = index,
                chainLength = blocks.size,
                commitMetaHash = commitBlock.metaHash,
                tipMetaHash = blocks.last().metaHash,
            )
            if (best == null || isBetterBranch(cand, best)) {
                best = cand
            }
        }
        return requireNotNull(best) { "No valid branch contains commit for quorum_id $quorumId" }
    }

    private fun isBetterBranch(cand: ForkWinner, cur: ForkWinner): Boolean {
        if (cand.chainLength != cur.chainLength) return cand.chainLength > cur.chainLength
        if (cand.commitMetaHash != cur.commitMetaHash) return cand.commitMetaHash < cur.commitMetaHash
        return cand.tipMetaHash < cur.tipMetaHash
    }

    private fun evaluateQuorum(st: MutableEventState, choice: String): MultiKeyCommitRecord? {
        val matching = st.validTurns.filter { it.choice == choice }
        val m = st.quorumRequired
        if (matching.size < m) return null

        var bestSubset: List<MultiKeyTurnRecord>? = null
        fun search(start: Int, cur: MutableList<MultiKeyTurnRecord>) {
            if (bestSubset != null) return
            if (cur.size == m) {
                if (subsetSatisfiesBounds(st, cur)) {
                    bestSubset = cur.toList()
                }
                return
            }
            val limit = matching.size - (m - cur.size)
            for (i in start..limit) {
                cur.add(matching[i])
                search(i + 1, cur)
                cur.removeAt(cur.lastIndex)
            }
        }
        search(0, ArrayList(m))
        val subset = bestSubset ?: return null

        val turnHashes = subset.map { it.metaHash }.sorted()
        val actors = subset.map { it.clientId }.sorted()
        val quorumId = computeQuorumId(st.topic, st.eventId, st.intent, choice, turnHashes)
        return MultiKeyCommitRecord(
            topic = st.topic,
            eventId = st.eventId,
            intent = st.intent,
            outcome = choice,
            quorumId = quorumId,
            turnHashes = turnHashes,
            actors = actors,
            committedAtMs = subset.maxOf { it.effectiveTsMs },
            blockIndex = subset.maxOf { it.blockIndex },
            metaHash = "",
            onChain = false,
        )
    }

    private fun subsetSatisfiesBounds(st: MutableEventState, subset: List<MultiKeyTurnRecord>): Boolean {
        if (subset.isEmpty()) return false
        var minBlk = subset[0].blockIndex
        var maxBlk = subset[0].blockIndex
        var minTs = subset[0].effectiveTsMs
        var maxTs = subset[0].effectiveTsMs
        var effDtl = st.distanceToLiveBlocks
        var effTtl = st.timeToLiveMs
        val seenClients = HashSet<String>(subset.size)

        for (t in subset) {
            if (!seenClients.add(t.clientId)) return false
            if (t.blockIndex < minBlk) minBlk = t.blockIndex
            if (t.blockIndex > maxBlk) maxBlk = t.blockIndex
            if (t.effectiveTsMs < minTs) minTs = t.effectiveTsMs
            if (t.effectiveTsMs > maxTs) maxTs = t.effectiveTsMs
            if (t.distanceToLiveBlocks > 0 && (effDtl <= 0 || t.distanceToLiveBlocks < effDtl)) {
                effDtl = t.distanceToLiveBlocks
            }
            if (t.timeToLiveMs > 0L && (effTtl <= 0L || t.timeToLiveMs < effTtl)) {
                effTtl = t.timeToLiveMs
            }
            if (st.expiresAtMs > 0L && t.effectiveTsMs > st.expiresAtMs) return false
        }

        if (effDtl > 0 && (maxBlk - minBlk) > effDtl) return false
        if (effTtl > 0L && (maxTs - minTs) > effTtl) return false
        return true
    }

    private fun effectiveTimestamp(tsMs: Long, rxMs: Long, skewTolMs: Long): Long {
        if (tsMs == 0L) return rxMs
        if (rxMs > 0L && abs(rxMs - tsMs) > skewTolMs) return rxMs
        return tsMs
    }

    private fun verifyEd25519(pubKey: ByteArray, message: ByteArray, sigBase64: String): Boolean {
        if (sigBase64.isBlank()) return false
        val sigBytes = runCatching { Base64.decode(sigBase64) }.getOrNull() ?: return false
        return runCatching {
            val verifier = Ed25519Signer()
            verifier.init(false, Ed25519PublicKeyParameters(pubKey, 0))
            verifier.update(message, 0, message.size)
            verifier.verifySignature(sigBytes)
        }.getOrDefault(false)
    }

    private fun strField(map: Map<String, Any?>, key: String): String = map[key]?.toString() ?: ""

    private fun intField(map: Map<String, Any?>, key: String): Int = longField(map, key).toInt()

    private fun longField(map: Map<String, Any?>, key: String): Long = when (val v = map[key]) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull() ?: 0L
        else -> 0L
    }

    private fun strListField(map: Map<String, Any?>, key: String): List<String> = when (val v = map[key]) {
        is Iterable<*> -> v.mapNotNull { it?.toString() }
        else -> emptyList()
    }

    private class MutableEventState(
        val topic: String,
        val eventId: String,
        val intent: String,
        val message: String,
        val quorumRequired: Int,
        val eligibleClients: List<String>,
        val choices: List<String>,
        val timeToLiveMs: Long,
        val distanceToLiveBlocks: Int,
        val expiresAtMs: Long,
        var status: String,
        val validTurns: MutableList<MultiKeyTurnRecord> = mutableListOf(),
        val rejectedTurns: MutableList<RejectedTurn> = mutableListOf(),
        var commit: MultiKeyCommitRecord? = null,
        var cancelReason: String? = null,
        var cancelledBy: String? = null,
    ) {
        fun freeze(): MultiKeyEventState = MultiKeyEventState(
            topic = topic,
            eventId = eventId,
            intent = intent,
            message = message,
            quorumRequired = quorumRequired,
            eligibleClients = eligibleClients,
            choices = choices,
            timeToLiveMs = timeToLiveMs,
            distanceToLiveBlocks = distanceToLiveBlocks,
            expiresAtMs = expiresAtMs,
            status = status,
            validTurns = validTurns.toList(),
            rejectedTurns = rejectedTurns.toList(),
            commit = commit,
            cancelReason = cancelReason,
            cancelledBy = cancelledBy,
        )
    }
}
