package com.packablock.keyturn.core.security

import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.crypto.engines.ChaCha7539Engine
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * NIP-44 v2 end-to-end encryption over secp256k1 ECDH + HKDF-SHA256 + ChaCha20 + HMAC-SHA256.
 * Used for encrypted payloads over the aicomputer Bunker Relay (wss://bunker-ai.bronow.net).
 */
object Nip44Cipher {
    private const val VERSION_2: Byte = 2
    private val secp256k1 = ECNamedCurveTable.getByName("secp256k1")
    private val saltV2 = "nip44-v2".toByteArray(Charsets.UTF_8)

    fun getConversationKey(privKey32: ByteArray, peerPubKeyHex64: String): ByteArray {
        val peerX = peerPubKeyHex64.hexToBytes()
        require(peerX.size == 32) { "Peer x-only pubkey must be 32 bytes" }
        val compressed = ByteArray(33)
        compressed[0] = 0x02
        System.arraycopy(peerX, 0, compressed, 1, 32)
        val peerPoint = secp256k1.curve.decodePoint(compressed)
        val shared = peerPoint.multiply(BigInteger(1, privKey32)).normalize()
        val sharedX = DeviceKeyManager.toFixed32(shared.affineXCoord.toBigInteger())
        return hmacSha256(saltV2, sharedX)
    }

    fun encrypt(
        plaintext: String,
        conversationKey32: ByteArray,
        nonce32: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) },
    ): String {
        val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
        require(plainBytes.isNotEmpty() && plainBytes.size <= 65_535) { "Plaintext length out of NIP-44 bounds" }
        val (chachaKey, chachaNonce, hmacKey) = deriveMessageKeys(conversationKey32, nonce32)
        val padded = pad(plainBytes)
        val ciphertext = chacha20(chachaKey, chachaNonce, padded)
        val mac = hmacSha256(hmacKey, nonce32 + ciphertext)
        val payload = ByteArray(1 + 32 + ciphertext.size + 32)
        payload[0] = VERSION_2
        System.arraycopy(nonce32, 0, payload, 1, 32)
        System.arraycopy(ciphertext, 0, payload, 33, ciphertext.size)
        System.arraycopy(mac, 0, payload, 33 + ciphertext.size, 32)
        return Base64.getEncoder().encodeToString(payload)
    }

    fun decrypt(payloadBase64: String, conversationKey32: ByteArray): String {
        require(!payloadBase64.startsWith("#")) { "Unsupported NIP-44 version prefix" }
        val raw = Base64.getDecoder().decode(payloadBase64)
        require(raw.size >= 99) { "NIP-44 payload too short" }
        require(raw[0] == VERSION_2) { "Unsupported NIP-44 version: ${raw[0]}" }

        val nonce = raw.copyOfRange(1, 33)
        val ciphertext = raw.copyOfRange(33, raw.size - 32)
        val providedMac = raw.copyOfRange(raw.size - 32, raw.size)

        val (chachaKey, chachaNonce, hmacKey) = deriveMessageKeys(conversationKey32, nonce)
        val expectedMac = hmacSha256(hmacKey, nonce + ciphertext)
        require(MessageDigest.isEqual(providedMac, expectedMac)) { "Invalid NIP-44 MAC" }

        val padded = chacha20(chachaKey, chachaNonce, ciphertext)
        val plainBytes = unpad(padded)
        return plainBytes.toString(Charsets.UTF_8)
    }

    private fun deriveMessageKeys(conversationKey: ByteArray, nonce32: ByteArray): Triple<ByteArray, ByteArray, ByteArray> {
        val okm = hkdfExpand(conversationKey, nonce32, 76)
        return Triple(
            okm.copyOfRange(0, 32),
            okm.copyOfRange(32, 44),
            okm.copyOfRange(44, 76),
        )
    }

    private fun chacha20(key32: ByteArray, nonce12: ByteArray, input: ByteArray): ByteArray {
        val engine = ChaCha7539Engine()
        engine.init(true, ParametersWithIV(KeyParameter(key32), nonce12))
        val out = ByteArray(input.size)
        engine.processBytes(input, 0, input.size, out, 0)
        return out
    }

    private fun pad(plaintext: ByteArray): ByteArray {
        val paddedLen = calcPaddedLen(plaintext.size)
        val out = ByteArray(2 + paddedLen)
        out[0] = ((plaintext.size ushr 8) and 0xff).toByte()
        out[1] = (plaintext.size and 0xff).toByte()
        System.arraycopy(plaintext, 0, out, 2, plaintext.size)
        return out
    }

    private fun unpad(padded: ByteArray): ByteArray {
        require(padded.size >= 2) { "Invalid padded payload" }
        val unpaddedLen = ((padded[0].toInt() and 0xff) shl 8) or (padded[1].toInt() and 0xff)
        require(unpaddedLen in 1..65_535 && padded.size == 2 + calcPaddedLen(unpaddedLen)) {
            "Invalid NIP-44 padding length"
        }
        return padded.copyOfRange(2, 2 + unpaddedLen)
    }

    private fun calcPaddedLen(unpaddedLen: Int): Int {
        if (unpaddedLen <= 32) return 32
        val nextPower = Integer.highestOneBit(unpaddedLen - 1) shl 1
        val chunk = if (nextPower <= 256) 32 else nextPower / 8
        return chunk * (((unpaddedLen - 1) / chunk) + 1)
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            t = hmacSha256(prk, t + info + byteArrayOf(counter.toByte()))
            val copyLen = minOf(t.size, length - offset)
            System.arraycopy(t, 0, out, offset, copyLen)
            offset += copyLen
            counter++
        }
        return out
    }
}
