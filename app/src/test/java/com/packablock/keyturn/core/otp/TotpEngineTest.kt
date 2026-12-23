package com.packablock.keyturn.core.otp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TotpEngineTest {

    @Test
    fun rfc6238Sha1GoldenVector() {
        // RFC 6238 test secret: ASCII "12345678901234567890"
        val secret = "12345678901234567890".toByteArray(Charsets.US_ASCII)
        assertEquals("287082", TotpEngine.totpCode(secret, step = 59L / 30L, digits = 6))
        assertEquals("081804", TotpEngine.totpCode(secret, step = 1111111109L / 30L, digits = 6))
        assertEquals("050471", TotpEngine.totpCode(secret, step = 1111111111L / 30L, digits = 6))
    }

    @Test
    fun base32RoundTrip() {
        val raw = "12345678901234567890".toByteArray(Charsets.US_ASCII)
        val encoded = TotpEngine.encodeBase32(raw)
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", encoded)
        assertEquals(raw.toList(), TotpEngine.decodeBase32(encoded).toList())
    }

    @Test
    fun affinePrefixMaskAndUnmaskIsBijective() {
        val epochKey = "vault7-epoch-secret"
        val step = 58_876_000L
        val seen = HashSet<Int>()
        for (slot in 0 until 250) {
            val masked = TotpEngine.maskSlot(epochKey, slot, step)
            assertTrue("Masked prefix out of range: $masked", masked in 0 until 10_000)
            assertTrue("Collision detected for slot $slot", seen.add(masked))
            assertEquals(slot, TotpEngine.unmaskSlot(epochKey, masked, step))
        }
    }

    @Test
    fun parsesStandardTotpKeyturnAndNodePairingQrs() {
        val totp = OtpUriParser.parse(
            "otpauth://totp/Packablock:aaron%40packablock.com?secret=JBSWY3DPEHPK3PXP&issuer=Packablock&period=30",
        ) as ParsedQrPayload.StandardTotp
        assertEquals("Packablock", totp.issuer)
        assertEquals("aaron@packablock.com", totp.accountName)
        assertEquals("JBSWY3DPEHPK3PXP", totp.secretBase32)

        val kt = OtpUriParser.parse(
            "keyturn://lock?issuer=Keyturn&label=Vault7&secret=JBSWY3DPEHPK3PXP&epoch_key=ep1&slot=42",
        ) as ParsedQrPayload.KeyturnRotating
        assertEquals(42, kt.slot)
        assertEquals("ep1", kt.epochKey)

        val node = OtpUriParser.parse(
            """{"label":"surf-elitedesk","node_pubkey":"a".repeat,"relay_wss_url":"wss://bunker-ai.bronow.net","pairing_nonce":"n1","genesis_block_hash":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"}"""
                .replace("\"a\".repeat", "\"${"a".repeat(64)}\""),
        ) as ParsedQrPayload.NodePairing
        assertEquals("surf-elitedesk", node.label)
        assertEquals("wss://bunker-ai.bronow.net", node.relayWssUrl)
    }
}
