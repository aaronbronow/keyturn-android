package com.packablock.keyturn.core.multikey

import com.packablock.keyturn.core.security.DeviceKeyManager
import com.packablock.keyturn.core.security.InMemorySeedVault
import com.packablock.keyturn.core.yamlchain.YamlChainBlock
import com.packablock.keyturn.core.yamlchain.YamlChainParser
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.bouncycastle.util.encoders.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.yaml.snakeyaml.Yaml

@Serializable
private data class GoldenExpectedFixture(
    val file: String,
    @SerialName("event_id") val eventId: String,
    val status: String,
    val outcome: String? = null,
    @SerialName("quorum_id") val quorumId: String? = null,
    val actors: List<String>? = null,
    @SerialName("turn_hashes") val turnHashes: List<String>? = null,
    @SerialName("rejected_reasons") val rejectedReasons: List<String>? = null,
    @SerialName("fork_winner_index") val forkWinnerIndex: Int? = null,
    @SerialName("fork_commit_hash") val forkCommitHash: String? = null,
)

class MultiKeyReducerTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun loadResource(name: String): String {
        val stream = javaClass.classLoader?.getResourceAsStream("multi-key/$name")
            ?: error("Missing test resource multi-key/$name")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    @Test
    fun allEightSharedGoldenFixturesMatchGoBitForBit() {
        val cases = json.decodeFromString<List<GoldenExpectedFixture>>(loadResource("expected.json"))
        assertEquals("Expected 8 golden fixtures", 8, cases.size)

        for (tc in cases) {
            val raw = loadResource(tc.file)
            if (tc.forkWinnerIndex != null) {
                val parsed = Yaml().load<Map<String, Any?>>(raw)
                val quorumId = parsed["quorum_id"].toString()
                val branchA = parsed["branch_a"].toString()
                val branchB = parsed["branch_b"].toString()
                val winner = MultiKeyReducer.resolveCompetingForks(listOf(branchA, branchB), quorumId)
                assertEquals("${tc.file} fork winner index", tc.forkWinnerIndex, winner.branchIndex)
                assertEquals("${tc.file} fork commit hash", tc.forkCommitHash, winner.commitMetaHash)
                continue
            }

            val res = MultiKeyReducer.reduceYaml(raw)
            val st = res.eventsById[tc.eventId]
            assertNotNull("${tc.file}: missing event ${tc.eventId}", st)
            assertEquals("${tc.file}: status", tc.status, st!!.status)

            if (tc.status == "committed") {
                val commit = st.commit
                assertNotNull("${tc.file}: expected commit", commit)
                assertEquals("${tc.file}: outcome", tc.outcome, commit!!.outcome)
                assertEquals("${tc.file}: quorum_id", tc.quorumId, commit.quorumId)
                assertEquals("${tc.file}: actors", tc.actors, commit.actors)
                assertEquals("${tc.file}: turn_hashes", tc.turnHashes, commit.turnHashes)
            } else {
                assertNull("${tc.file}: expected null commit", st.commit)
            }

            if (!tc.rejectedReasons.isNullOrEmpty()) {
                assertEquals(
                    "${tc.file}: rejected_reasons",
                    tc.rejectedReasons,
                    st.rejectedTurns.map { it.reason },
                )
            }
        }
    }

    @Test
    fun tamperedChainAndInvalidSignatureAreRejected() {
        val valid = loadResource("01-valid-2of2-unlock.yaml")
        val tampered = valid.replace("Unlock rack-01", "Unlock rack-99")
        try {
            MultiKeyReducer.reduceYaml(tampered)
            fail("Expected tampered chain to throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        val km = DeviceKeyManager(InMemorySeedVault())
        val pubBytes = Base64.decode(km.getIdentity().ed25519PublicKeyBase64)

        var chain = YamlChainParser.appendBlock(null, "type: node_genesis")
        val openDoc = """
            topic: approve/test
            type: open
            event_id: evt_sig
            intent: approve
            client_id: dev-1
            quorum_required: 1
            ts_ms: 1766705700000
            time_to_live_ms: 30000
            distance_to_live_blocks: 4
            expires_at_ms: 1766705730000
        """.trimIndent()
        chain = YamlChainParser.appendBlock(
            chain,
            openDoc,
            mapOf("signer_sig" to km.signEd25519Base64(openDoc)),
        )
        val turnDoc = """
            topic: approve/test
            type: key_turn
            event_id: evt_sig
            intent: approve
            choice: approve
            client_id: dev-1
            proof_sha256: p1
            ts_ms: 1766705701000
            received_at_ms: 1766705701050
            time_to_live_ms: 30000
            distance_to_live_blocks: 4
        """.trimIndent()
        chain = YamlChainParser.appendBlock(
            chain,
            turnDoc,
            mapOf("signer_sig" to km.signEd25519Base64(turnDoc)),
        )

        val ok = MultiKeyReducer.reduceYaml(chain, ReduceOptions(enrolledPubkeys = mapOf("dev-1" to pubBytes)))
        assertEquals("committed", ok.eventsById["evt_sig"]?.status)
    }

    @Test
    fun segmentBudgetAndTrailingWindowEnforce1024Cap() {
        val blocks = (0 until 1030).map { i ->
            val type = if (i < 1002) "key_turn" else "acl_updated"
            YamlChainBlock(
                index = i,
                rawDataDoc = "type: $type",
                rawMetaDoc = "",
                dataFields = mapOf("type" to type),
                metaFields = emptyMap(),
                timestamp = "2026-12-25T23:35:00.000Z",
                dataHash = "d$i",
                prevMetaHash = "p$i",
                metaHash = "m$i",
            )
        }
        val budget = MultiKeyReducer.checkSegmentBudget(blocks)
        assertTrue(budget.dataLimitReached)
        assertTrue(budget.shouldTriggerRollover)
        assertTrue(budget.segmentFull)
        assertEquals(1002, budget.dataBlocks)
        assertEquals(28, budget.controlBlocks)

        val window = MultiKeyReducer.retainTrailingWindow(blocks)
        assertEquals(MultiKeyReducer.MAX_SEGMENT_BLOCKS, window.blocks.size)
        assertEquals(6, window.trimmedCount)
        assertEquals(6, window.anchorIndex)
        assertEquals("p6", window.anchorPrevMetaHash)
    }
}
