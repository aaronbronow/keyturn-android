package com.packablock.keyturn.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushEnvelopeParserTest {

    @Test
    fun parsesV1MultiKeyEnvelopeAndRoutesToQuorumChannel() {
        val now = 1_766_705_700_000L
        val parsed = PushEnvelopeParser.parseOrNull(
            data = mapOf(
                "schema_version" to "1",
                "event_type" to "multi_key_open",
                "event_id" to "evt_9f2a4c1e",
                "topic" to "unlock/rack-01",
                "intent" to "unlock",
                "quorum_required" to "2",
                "quorum_current" to "1",
                "expires_at_ms" to "${now + 30_000L}",
            ),
            nowMs = now,
        )
        assertNotNull(parsed)
        assertEquals(PushEnvelopeParser.CHANNEL_UNLOCK_QUORUM, parsed!!.channelId)
        assertEquals("Timed unlock requested", parsed.title)
        assertTrue(parsed.body.contains("1 of 2"))
    }

    @Test
    fun dropsStaleWakeWhenExpiresAtElapsed() {
        val now = 1_766_705_750_000L
        val parsed = PushEnvelopeParser.parseOrNull(
            data = mapOf(
                "schema_version" to "1",
                "event_type" to "multi_key_open",
                "event_id" to "evt_stale",
                "topic" to "unlock/rack-01",
                "expires_at_ms" to "${now - 1_000L}",
            ),
            nowMs = now,
        )
        assertNull("Expired push wake must be dropped silently", parsed)
    }

    @Test
    fun routesLegacyApprovalAndAlertPushes() {
        val alert = PushEnvelopeParser.parseOrNull(
            mapOf("request_id" to "req_1", "node_id" to "rack-01", "kind" to "block_alert"),
        )
        assertEquals(PushEnvelopeParser.CHANNEL_UNLOCK_QUORUM, alert?.channelId)

        val prompt = PushEnvelopeParser.parseOrNull(
            mapOf("request_id" to "req_2", "node_id" to "rack-01", "kind" to "2fa"),
        )
        assertEquals(PushEnvelopeParser.CHANNEL_OTP_PROMPTS, prompt?.channelId)
    }
}
