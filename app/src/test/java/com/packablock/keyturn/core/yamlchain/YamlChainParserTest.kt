package com.packablock.keyturn.core.yamlchain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class YamlChainParserTest {

    @Test
    fun verifiesGoGoldenPackablockFixture() {
        val raw = javaClass.classLoader!!.getResourceAsStream("packablock-example.yaml")!!
            .bufferedReader(Charsets.UTF_8).readText()
        val result = YamlChainParser.verify(raw)
        assertTrue("Expected golden fixture to verify cleanly, got: ${result.errorMessage}", result.valid)
        assertTrue(result.blockCount >= 1)
    }

    @Test
    fun appendAndVerifyMultiBlockChainDetectsTampering() {
        val b0 = YamlChainParser.appendBlock(
            existingChainYaml = null,
            dataYaml = "event: node_genesis\ntopic: <A&B>",
            extraMeta = mapOf("terminal_id" to "term-1"),
            timestamp = Instant.parse("2026-12-23T18:00:00.123Z"),
        )
        val b1 = YamlChainParser.appendBlock(
            existingChainYaml = b0,
            dataYaml = "event: approval_decision\ndecision: allow\nrequest_id: req_01",
            extraMeta = mapOf("signer_pubkey" to "ed25519:abc123"),
            timestamp = Instant.parse("2026-12-23T18:01:00.456Z"),
        )

        val valid = YamlChainParser.verify(b1)
        assertTrue("Expected appended chain to verify: ${valid.errorMessage}", valid.valid)
        assertEquals(2, valid.blockCount)

        // Tamper with decision payload and ensure data_hash fails
        val tampered = b1.replace("decision: allow", "decision: deny")
        val failed = YamlChainParser.verify(tampered)
        assertFalse(failed.valid)
        assertEquals(1, failed.tamperedBlockIndex)
        assertEquals("data_hash", failed.tamperedComponent)
    }

    @Test
    fun canonicalJsonDoesNotEscapeHtmlCharacters() {
        val encoded = YamlChainParser.encodeCanonicalJson(mapOf("z" to "<a&b>", "a" to 1))
        assertEquals("""{"a":1,"z":"<a&b>"}""", encoded)
    }
}
