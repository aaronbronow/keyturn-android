package com.packablock.keyturn.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class DeviceKeyAndNip44Test {

    @Test
    fun derivesDeterministicDualKeysAndVerifiesEd25519() {
        val seed = ByteArray(32) { (it + 7).toByte() }
        val mgr1 = DeviceKeyManager(InMemorySeedVault(seed))
        val mgr2 = DeviceKeyManager(InMemorySeedVault(seed))

        val id1 = mgr1.getIdentity()
        val id2 = mgr2.getIdentity()
        assertEquals(id1, id2)
        assertTrue(id1.ed25519PublicKeyLabel.startsWith("ed25519:"))
        assertEquals(64, id1.nostrPubkeyHex.length)
        assertTrue(id1.nostrNpub.startsWith("npub1"))

        val msg = "req_123:allow:node_abc".toByteArray(Charsets.UTF_8)
        val sig = mgr1.signEd25519(msg)
        val pubBytes = Base64.getDecoder().decode(id1.ed25519PublicKeyBase64)
        assertTrue(mgr1.verifyEd25519(pubBytes, msg, sig))

        val eventHash = MessageDigest.getInstance("SHA-256").digest("nostr-test".toByteArray())
        val schnorrSig = mgr1.signNostrEventHash(eventHash)
        assertEquals(64, schnorrSig.size)
    }

    @Test
    fun nip44RoundTripBetweenDeviceAndNode() {
        val alice = DeviceKeyManager(InMemorySeedVault(ByteArray(32) { (it + 1).toByte() }))
        val bob = DeviceKeyManager(InMemorySeedVault(ByteArray(32) { (it + 42).toByte() }))

        val aliceConv = Nip44Cipher.getConversationKey(alice.nostrPrivateKeyBytes(), bob.getIdentity().nostrPubkeyHex)
        val bobConv = Nip44Cipher.getConversationKey(bob.nostrPrivateKeyBytes(), alice.getIdentity().nostrPubkeyHex)
        assertEquals(aliceConv.toHex(), bobConv.toHex())

        val plaintext = """{"request_id":"req_99","decision":"allow"}"""
        val encrypted = Nip44Cipher.encrypt(plaintext, aliceConv)
        val decrypted = Nip44Cipher.decrypt(encrypted, bobConv)
        assertEquals(plaintext, decrypted)
    }
}
