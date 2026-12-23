package com.packablock.keyturn.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.File
import java.math.BigInteger
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SeedVault {
    fun loadSeed(): ByteArray?
    fun saveSeed(seed: ByteArray)
}

class InMemorySeedVault(private var seed: ByteArray? = null) : SeedVault {
    override fun loadSeed(): ByteArray? = seed?.copyOf()
    override fun saveSeed(seed: ByteArray) {
        this.seed = seed.copyOf()
    }
}

/**
 * Stores the 32-byte master seed encrypted on disk using a hardware-backed Android Keystore
 * AES-256-GCM wrapping key. Private keys are never exported.
 */
class AndroidKeystoreSeedVault(
    private val context: Context,
    private val keyAlias: String = "com.packablock.keyturn.master_wrap",
    private val fileName: String = "device_seed.bin",
) : SeedVault {
    private val seedFile: File get() = File(context.filesDir, fileName)

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    override fun loadSeed(): ByteArray? {
        if (!seedFile.exists()) return null
        val blob = seedFile.readBytes()
        if (blob.size < 13) return null
        val iv = blob.copyOfRange(0, 12)
        val ciphertext = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    override fun saveSeed(seed: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(seed)
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        seedFile.writeBytes(combined)
    }
}

data class DeviceIdentity(
    val ed25519PublicKeyBase64: String,
    val ed25519PublicKeyLabel: String,
    val nostrPubkeyHex: String,
    val nostrNpub: String,
)

/**
 * Dual-key device identity manager deriving both Ed25519 (yamlchain block signatures)
 * and secp256k1 (Nostr npub / NIP-44 Bunker Relay transport) from one protected master seed.
 */
class DeviceKeyManager(private val vault: SeedVault) {
    private val secp256k1 = ECNamedCurveTable.getByName("secp256k1")

    private fun getOrCreateMasterSeed(): ByteArray {
        vault.loadSeed()?.let { if (it.size == 32) return it }
        val fresh = ByteArray(32)
        SecureRandom().nextBytes(fresh)
        vault.saveSeed(fresh)
        return fresh
    }

    private fun hkdfDerive32(seed: ByteArray, info: String): ByteArray {
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(seed, "keyturn-v1".toByteArray(Charsets.UTF_8), info.toByteArray(Charsets.UTF_8)))
        val out = ByteArray(32)
        hkdf.generateBytes(out, 0, 32)
        return out
    }

    private fun ed25519PrivateKey(): Ed25519PrivateKeyParameters =
        Ed25519PrivateKeyParameters(hkdfDerive32(getOrCreateMasterSeed(), "keyturn:ed25519:v1"), 0)

    fun nostrPrivateKeyBytes(): ByteArray {
        val raw = hkdfDerive32(getOrCreateMasterSeed(), "keyturn:nostr:secp256k1:v1")
        val d = BigInteger(1, raw).mod(secp256k1.n.subtract(BigInteger.ONE)).add(BigInteger.ONE)
        return toFixed32(d)
    }

    fun getIdentity(): DeviceIdentity {
        val edPubBytes = ed25519PrivateKey().generatePublicKey().encoded
        val edB64 = java.util.Base64.getEncoder().encodeToString(edPubBytes)

        val d = BigInteger(1, nostrPrivateKeyBytes())
        val point = secp256k1.g.multiply(d).normalize()
        val xOnly = toFixed32(point.affineXCoord.toBigInteger())
        val hex = xOnly.toHex()
        return DeviceIdentity(
            ed25519PublicKeyBase64 = edB64,
            ed25519PublicKeyLabel = "ed25519:$edB64",
            nostrPubkeyHex = hex,
            nostrNpub = Bech32Encoder.encode("npub", xOnly),
        )
    }

    fun signEd25519(message: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, ed25519PrivateKey())
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun signEd25519Base64(message: String): String =
        java.util.Base64.getEncoder().encodeToString(signEd25519(message.toByteArray(Charsets.UTF_8)))

    fun verifyEd25519(publicKeyBytes: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        val verifier = Ed25519Signer()
        verifier.init(false, Ed25519PublicKeyParameters(publicKeyBytes, 0))
        verifier.update(message, 0, message.size)
        return verifier.verifySignature(signature)
    }

    /**
     * Signs a 32-byte message hash using BIP-340 Schnorr over secp256k1 (Nostr NIP-01 events).
     */
    fun signNostrEventHash(msgHash32: ByteArray, auxRand32: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }): ByteArray {
        require(msgHash32.size == 32) { "BIP-340 message hash must be 32 bytes" }
        val n = secp256k1.n
        val g = secp256k1.g

        val d0 = BigInteger(1, nostrPrivateKeyBytes())
        val p = g.multiply(d0).normalize()
        val d = if (p.affineYCoord.toBigInteger().testBit(0)) n.subtract(d0) else d0
        val px = toFixed32(p.affineXCoord.toBigInteger())

        val t = xor32(toFixed32(d), taggedHash("BIP0340/aux", auxRand32))
        val rand = taggedHash("BIP0340/nonce", t + px + msgHash32)
        val k0 = BigInteger(1, rand).mod(n)
        require(k0 != BigInteger.ZERO) { "Nonce derivation produced zero" }

        val rPoint = g.multiply(k0).normalize()
        val k = if (rPoint.affineYCoord.toBigInteger().testBit(0)) n.subtract(k0) else k0
        val rx = toFixed32(rPoint.affineXCoord.toBigInteger())

        val e = BigInteger(1, taggedHash("BIP0340/challenge", rx + px + msgHash32)).mod(n)
        val s = k.add(e.multiply(d)).mod(n)
        return rx + toFixed32(s)
    }

    companion object {
        internal fun toFixed32(v: BigInteger): ByteArray {
            val raw = v.toByteArray()
            return when {
                raw.size == 32 -> raw
                raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
                else -> ByteArray(32 - raw.size) + raw
            }
        }

        internal fun taggedHash(tag: String, data: ByteArray): ByteArray {
            val sha = MessageDigest.getInstance("SHA-256")
            val tagHash = sha.digest(tag.toByteArray(Charsets.UTF_8))
            sha.reset()
            sha.update(tagHash)
            sha.update(tagHash)
            sha.update(data)
            return sha.digest()
        }

        private fun xor32(a: ByteArray, b: ByteArray): ByteArray =
            ByteArray(32) { i -> (a[i].toInt() xor b[i].toInt()).toByte() }
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

internal fun String.hexToBytes(): ByteArray {
    val clean = trim().removePrefix("0x")
    require(clean.length % 2 == 0) { "Odd hex string length" }
    return ByteArray(clean.length / 2) { i ->
        clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}

internal object Bech32Encoder {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

    fun encode(hrp: String, data8Bit: ByteArray): String {
        val data5Bit = convertBits(data8Bit, 8, 5, pad = true)
        val checksum = createChecksum(hrp, data5Bit)
        val sb = StringBuilder(hrp.length + 1 + data5Bit.size + checksum.size)
        sb.append(hrp).append('1')
        for (b in data5Bit) sb.append(CHARSET[b.toInt()])
        for (b in checksum) sb.append(CHARSET[b.toInt()])
        return sb.toString()
    }

    private fun convertBits(data: ByteArray, fromBits: Int, toBits: Int, pad: Boolean): ByteArray {
        var acc = 0
        var bits = 0
        val out = ArrayList<Byte>((data.size * fromBits) / toBits + 1)
        val maxv = (1 shl toBits) - 1
        for (value in data) {
            acc = (acc shl fromBits) or (value.toInt() and 0xff)
            bits += fromBits
            while (bits >= toBits) {
                bits -= toBits
                out.add(((acc shr bits) and maxv).toByte())
            }
        }
        if (pad && bits > 0) {
            out.add(((acc shl (toBits - bits)) and maxv).toByte())
        }
        return out.toByteArray()
    }

    private fun polymod(values: IntArray): Int {
        val gen = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (v in values) {
            val b = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0..4) {
                if (((b ushr i) and 1) != 0) chk = chk xor gen[i]
            }
        }
        return chk
    }

    private fun hrpExpand(hrp: String): IntArray {
        val ret = IntArray(hrp.length * 2 + 1)
        for (i in hrp.indices) {
            ret[i] = hrp[i].code ushr 5
            ret[i + hrp.length + 1] = hrp[i].code and 31
        }
        ret[hrp.length] = 0
        return ret
    }

    private fun createChecksum(hrp: String, data: ByteArray): ByteArray {
        val exp = hrpExpand(hrp)
        val values = IntArray(exp.size + data.size + 6)
        exp.copyInto(values, 0)
        for (i in data.indices) values[exp.size + i] = data[i].toInt()
        val mod = polymod(values) xor 1
        return ByteArray(6) { i -> ((mod ushr (5 * (5 - i))) and 31).toByte() }
    }
}
