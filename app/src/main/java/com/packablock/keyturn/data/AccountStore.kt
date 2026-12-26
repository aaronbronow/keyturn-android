package com.packablock.keyturn.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.packablock.keyturn.core.otp.OtpAlgorithm
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
enum class OtpAccountKind {
    STANDARD_TOTP,
    KEYTURN_ROTATING,
}

@Serializable
data class OtpAccount(
    val id: String,
    val issuer: String,
    val label: String,
    val secretBase32: String,
    val kind: OtpAccountKind = OtpAccountKind.STANDARD_TOTP,
    val digits: Int = 6,
    val periodSeconds: Long = 30L,
    val algorithm: OtpAlgorithm = OtpAlgorithm.SHA1,
    val epochKey: String? = null,
    val slot: Int? = null,
    val startStep: Long? = null,
    val prefixSchedule: List<Int>? = null,
)

@Serializable
enum class LedgerTransportKind {
    DEMO,
    AICOMPUTER_BUNKER,
    KEYTURN_WEB,
}

@Serializable
data class PairedLedger(
    val id: String,
    val label: String,
    val transportKind: LedgerTransportKind,
    val nodePubkeyHex: String = "",
    val relayWssUrl: String = "",
    val directUrl: String? = null,
    val certSha256: String? = null,
    val genesisBlockHash: String = "",
)

@Serializable
data class PersistedAppState(
    val accounts: List<OtpAccount> = emptyList(),
    val ledgers: List<PairedLedger> = emptyList(),
    val enabledRuleIds: Set<String> = setOf(
        "notify-agent-birth",
        "notify-acl-widened",
        "notify-multikey-commit",
    ),
    val ruleCursors: Map<String, Int> = emptyMap(),
    val seenRuleKeys: Set<String> = emptySet(),
    val ignoredFingerprints: Map<String, Long> = emptyMap(),
)

interface StateCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

class PassthroughStateCipher : StateCipher {
    override fun encrypt(plain: ByteArray): ByteArray = plain
    override fun decrypt(blob: ByteArray): ByteArray = blob
}

class AndroidKeystoreStateCipher(
    private val keyAlias: String = "com.packablock.keyturn.state_wrap",
) : StateCipher {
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

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain)
        return iv + ciphertext
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size >= 13) { "Corrupted encrypted state" }
        val iv = blob.copyOfRange(0, 12)
        val ciphertext = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }
}

class AccountStore(
    private val stateFile: File,
    private val cipher: StateCipher,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }

    fun load(): PersistedAppState {
        if (!stateFile.exists()) return PersistedAppState()
        return runCatching {
            val plain = cipher.decrypt(stateFile.readBytes()).toString(Charsets.UTF_8)
            json.decodeFromString<PersistedAppState>(plain)
        }.getOrDefault(PersistedAppState())
    }

    fun save(state: PersistedAppState) {
        val encoded = json.encodeToString(state).toByteArray(Charsets.UTF_8)
        stateFile.parentFile?.mkdirs()
        stateFile.writeBytes(cipher.encrypt(encoded))
    }

    companion object {
        fun forContext(context: Context): AccountStore = AccountStore(
            stateFile = File(context.filesDir, "keyturn_state.enc"),
            cipher = AndroidKeystoreStateCipher(),
        )
    }
}
