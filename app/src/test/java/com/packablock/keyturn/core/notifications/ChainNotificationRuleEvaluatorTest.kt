package com.packablock.keyturn.core.notifications

import com.packablock.keyturn.core.yamlchain.YamlChainBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChainNotificationRuleEvaluatorTest {

    private fun block(index: Int, fields: Map<String, Any?>, metaHash: String): YamlChainBlock =
        YamlChainBlock(
            index = index,
            rawDataDoc = "",
            rawMetaDoc = "",
            dataFields = fields,
            metaFields = mapOf("meta_hash" to metaHash),
            timestamp = "2026-12-25T23:35:00.000Z",
            dataHash = "dh_$index",
            prevMetaHash = "pm_$index",
            metaHash = metaHash,
        )

    @Test
    fun backfillSuppressionLiveMatchingAndDeduplication() {
        val historical = (0 until 500).map { i ->
            block(
                i,
                mapOf(
                    "type" to "agent_birth",
                    "display_name" to "Bot $i",
                    "handle" to "bot$i@sim",
                    "parent" to mapOf("id" to "aaron"),
                ),
                "hash_$i",
            )
        }

        val backfill = ChainNotificationRuleEvaluator.evaluate(
            ledgerId = "node-1",
            ledgerLabel = "Surf Rack",
            blocks = historical,
            isInitialBackfill = true,
        )
        assertEquals(0, backfill.notifications.size)
        assertEquals(499, backfill.nextState.lastEvaluatedBlockIndex)

        val delta = listOf(
            block(
                500,
                mapOf(
                    "type" to "agent_birth",
                    "display_name" to "Infra Helper",
                    "handle" to "infra@agents.sim",
                    "parent" to mapOf("kind" to "human", "id" to "aaron"),
                ),
                "hash_500",
            ),
            block(
                501,
                mapOf(
                    "type" to "acl_updated",
                    "target_id" to "agt_42",
                    "permissions" to listOf("egress.allow", "secrets.fetch"),
                ),
                "hash_501",
            ),
            block(
                502,
                mapOf(
                    "type" to "commit",
                    "intent" to "unlock",
                    "topic" to "unlock/rack-01",
                    "actors" to listOf("android-a", "ios-b"),
                ),
                "hash_502",
            ),
        )

        val live = ChainNotificationRuleEvaluator.evaluate(
            ledgerId = "node-1",
            ledgerLabel = "Surf Rack",
            blocks = delta,
            state = backfill.nextState,
        )
        assertEquals(3, live.notifications.size)
        assertEquals("New agent created: Infra Helper", live.notifications[0].title)
        assertEquals("otp_prompts", live.notifications[0].channel)
        assertTrue(live.notifications[0].body.contains("parent: aaron"))
        assertEquals("unlock_quorum", live.notifications[1].channel)
        assertTrue(live.notifications[1].body.contains("egress.allow, secrets.fetch"))
        assertEquals("aicomputer_status", live.notifications[2].channel)
        assertEquals(502, live.nextState.lastEvaluatedBlockIndex)

        // Replay with rolled-back cursor must dedupe by (rule_id, meta_hash)
        val replayed = ChainNotificationRuleEvaluator.evaluate(
            ledgerId = "node-1",
            ledgerLabel = "Surf Rack",
            blocks = delta,
            state = RuleCursorState(lastEvaluatedBlockIndex = 499, seenKeys = live.nextState.seenKeys),
        )
        assertEquals(0, replayed.notifications.size)
    }

    @Test
    fun prefixGlobAndPlainTextSanitization() {
        val rules = listOf(
            ChainNotificationRule(
                id = "approve-glob",
                ledgers = listOf("node-1"),
                match = mapOf("type" to "open", "topic" to "approve/*"),
                channel = "unlock_quorum",
                titleTemplate = "Approve {{topic}}",
                bodyTemplate = "{{message}}",
            ),
        )
        val longMsg = "A".repeat(180) + "\n\tInjected"
        val res = ChainNotificationRuleEvaluator.evaluate(
            ledgerId = "node-1",
            ledgerLabel = "Prod",
            blocks = listOf(
                block(1, mapOf("type" to "open", "topic" to "approve/prod-deploy", "message" to longMsg), "h1"),
                block(2, mapOf("type" to "open", "topic" to "vote/rfc-7", "message" to "ignore"), "h2"),
            ),
            rules = rules,
            state = RuleCursorState(lastEvaluatedBlockIndex = 0),
        )
        assertEquals(1, res.notifications.size)
        assertTrue(res.notifications[0].body.length <= ChainNotificationRuleEvaluator.MAX_RENDERED_FIELD_LEN)
        assertFalse(res.notifications[0].body.contains("\n"))
        assertFalse(res.notifications[0].body.contains("\t"))
    }
}
