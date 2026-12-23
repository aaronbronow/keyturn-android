package com.packablock.keyturn.core.otp

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

enum class OtpAlgorithm(val jcaName: String) {
    SHA1("HmacSHA1"),
    SHA256("HmacSHA256"),
    SHA512("HmacSHA512"),
}

data class KeyturnPhoneCode(
    val raw10: String,
    val pretty: String,
    val led: String,
)

object TotpEngine {
    const val DEFAULT_STEP_SECONDS = 30L
    const val PREFIX_MODULUS = 10_000

    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    private val coprimes10000: IntArray = (1 until PREFIX_MODULUS)
        .filter { it % 2 != 0 && it % 5 != 0 }
        .toIntArray()

    fun timeStep(epochSeconds: Long, periodSeconds: Long = DEFAULT_STEP_SECONDS): Long =
        Math.floorDiv(epochSeconds, periodSeconds)

    fun remainingSeconds(epochSeconds: Long, periodSeconds: Long = DEFAULT_STEP_SECONDS): Int {
        val mod = Math.floorMod(epochSeconds, periodSeconds)
        return (periodSeconds - mod).toInt()
    }

    fun generateBase32Secret(byteLength: Int = 20): String {
        val bytes = ByteArray(byteLength)
        SecureRandom().nextBytes(bytes)
        return encodeBase32(bytes)
    }

    fun totpCode(
        secret: ByteArray,
        step: Long,
        digits: Int = 6,
        algorithm: OtpAlgorithm = OtpAlgorithm.SHA1,
    ): String {
        val msg = ByteBuffer.allocate(8).putLong(step).array()
        val mac = Mac.getInstance(algorithm.jcaName)
        mac.init(SecretKeySpec(secret, algorithm.jcaName))
        val sum = mac.doFinal(msg)

        val offset = sum[sum.size - 1].toInt() and 0x0f
        val binary =
            ((sum[offset].toInt() and 0x7f) shl 24) or
                ((sum[offset + 1].toInt() and 0xff) shl 16) or
                ((sum[offset + 2].toInt() and 0xff) shl 8) or
                (sum[offset + 3].toInt() and 0xff)
        val mod = 10.0.pow(digits).toInt()
        return (binary % mod).toString().padStart(digits, '0')
    }

    fun totpCodeFromBase32(
        base32Secret: String,
        epochSeconds: Long,
        periodSeconds: Long = DEFAULT_STEP_SECONDS,
        digits: Int = 6,
        algorithm: OtpAlgorithm = OtpAlgorithm.SHA1,
    ): String = totpCode(
        secret = decodeBase32(base32Secret),
        step = timeStep(epochSeconds, periodSeconds),
        digits = digits,
        algorithm = algorithm,
    )

    /**
     * Derives deterministic per-step affine bijection parameters (a, b) mod 10000,
     * matching keyturn-web/internal/twoperson/totp.go PrefixParams.
     */
    fun prefixParams(epochKey: String, step: Long): Pair<Int, Int> {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(epochKey.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val sum = mac.doFinal("prefix:$step".toByteArray(Charsets.UTF_8))

        val u0 = readUint32BigEndian(sum, 0)
        val u1 = readUint32BigEndian(sum, 4)
        val a = coprimes10000[(u0 % coprimes10000.size.toLong()).toInt()]
        val b = (u1 % PREFIX_MODULUS.toLong()).toInt()
        return a to b
    }

    fun maskSlot(epochKey: String, slot: Int, step: Long): Int {
        val (a, b) = prefixParams(epochKey, step)
        return Math.floorMod(a * slot + b, PREFIX_MODULUS)
    }

    fun unmaskSlot(epochKey: String, shown: Int, step: Long): Int {
        val (a, b) = prefixParams(epochKey, step)
        val inv = modInv(a, PREFIX_MODULUS)
        val diff = Math.floorMod(shown - b, PREFIX_MODULUS)
        return Math.floorMod(diff * inv, PREFIX_MODULUS)
    }

    fun formatPhone10(prefix4: Int, totp6: String): KeyturnPhoneCode {
        val raw = "${prefix4.toString().padStart(4, '0')}$totp6"
        if (raw.length != 10) return KeyturnPhoneCode(raw, raw, raw)
        val pretty = "(${raw.substring(0, 3)}) ${raw.substring(3, 6)}-${raw.substring(6, 10)}"
        val led = "${raw.substring(0, 3)}-${raw.substring(3, 6)}-${raw.substring(6, 10)}"
        return KeyturnPhoneCode(raw10 = raw, pretty = pretty, led = led)
    }

    fun keyturnCode(
        base32Secret: String,
        epochKey: String,
        slot: Int,
        epochSeconds: Long,
        periodSeconds: Long = DEFAULT_STEP_SECONDS,
    ): KeyturnPhoneCode {
        val step = timeStep(epochSeconds, periodSeconds)
        val totp6 = totpCode(decodeBase32(base32Secret), step, digits = 6, algorithm = OtpAlgorithm.SHA1)
        val prefix4 = maskSlot(epochKey, slot, step)
        return formatPhone10(prefix4, totp6)
    }

    fun decodeBase32(input: String): ByteArray {
        val clean = input.uppercase().filter { it != '=' && !it.isWhitespace() && it != '-' }
        if (clean.isEmpty()) return ByteArray(0)
        val out = ByteArray((clean.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        var index = 0
        for (ch in clean) {
            val value = BASE32_ALPHABET.indexOf(ch)
            require(value >= 0) { "Invalid Base32 character: $ch" }
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out[index++] = ((buffer shr bitsLeft) and 0xff).toByte()
            }
        }
        return if (index == out.size) out else out.copyOf(index)
    }

    fun encodeBase32(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                sb.append(BASE32_ALPHABET[(buffer shr bitsLeft) and 0x1f])
            }
        }
        if (bitsLeft > 0) {
            sb.append(BASE32_ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1f])
        }
        return sb.toString()
    }

    private fun readUint32BigEndian(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xff) shl 24) or
            ((bytes[offset + 1].toLong() and 0xff) shl 16) or
            ((bytes[offset + 2].toLong() and 0xff) shl 8) or
            (bytes[offset + 3].toLong() and 0xff)

    private fun modInv(a: Int, m: Int): Int {
        var t = 0
        var newT = 1
        var r = m
        var newR = a
        while (newR != 0) {
            val q = r / newR
            val tmpT = t - q * newT
            t = newT
            newT = tmpT
            val tmpR = r - q * newR
            r = newR
            newR = tmpR
        }
        if (t < 0) t += m
        return t
    }
}
