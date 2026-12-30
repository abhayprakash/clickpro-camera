package com.daylight.camera.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.daylight.colorengine.AiDirectorProtocol
import com.daylight.colorengine.ProcessingMode
import com.daylight.colorengine.RulesCatalog57
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface AiPreferencesStore {
    fun loadMode(): ProcessingMode
    fun saveMode(mode: ProcessingMode)
    fun loadApiKey(): String
    fun saveApiKey(key: String)
    fun loadModel(): String
    fun saveModel(model: String)
    fun loadDisabledRules(): Set<String>
    fun saveDisabledRules(disabledIds: Set<String>)
}

/**
 * Pure JVM-testable symmetric encryption contract for optional on-device Gemini API key storage.
 */
interface KeyCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(stored: String): String
}

/**
 * Standard AES-256-GCM cipher with random 12-byte IV per encryption.
 * Used directly by [AndroidKeystoreKeyCipher] (backed by hardware/Keystore SecretKey on Android)
 * and unit-tested cleanly on pure JVM.
 */
class AesGcmKeyCipher(
    private val keyProvider: () -> SecretKey,
    private val secureRandom: SecureRandom = SecureRandom(),
) : KeyCipher {

    override fun encrypt(plaintext: String): String {
        val clean = plaintext.trim()
        if (clean.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return ENCRYPTED_PREFIX + Base64.getEncoder().encodeToString(combined)
    }

    override fun decrypt(stored: String): String {
        if (stored.isBlank()) return ""
        if (!stored.startsWith(ENCRYPTED_PREFIX)) {
            // Legacy plaintext value from v1.2–v1.4; caller migrates on read.
            return stored.trim()
        }
        return runCatching {
            val combined = Base64.getDecoder().decode(stored.removePrefix(ENCRYPTED_PREFIX))
            if (combined.size <= GCM_IV_BYTES) return ""
            val iv = combined.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = combined.copyOfRange(GCM_IV_BYTES, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8).trim()
        }.getOrDefault("")
    }

    companion object {
        const val ENCRYPTED_PREFIX = "enc:v1:"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Android Keystore-backed AES-256-GCM cipher so the optional Gemini API key is NEVER stored
 * in plaintext inside `clickpro_ai_prefs.xml`.
 */
object AndroidKeystoreKeyCipher {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "clickpro_gemini_key_aes256_v1"

    fun create(): KeyCipher = AesGcmKeyCipher(keyProvider = { getOrCreateSecretKey() })

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}

object AiPreferencesCodec {
    private val VALID_MODELS = AiDirectorProtocol.SUPPORTED_MODELS.map { it.id }.toSet()

    fun decodeMode(raw: String?): ProcessingMode =
        ProcessingMode.entries.firstOrNull { it.name == raw } ?: ProcessingMode.RULES_57

    fun decodeModel(raw: String?): String =
        raw?.trim()?.takeIf { it in VALID_MODELS } ?: AiDirectorProtocol.DEFAULT_MODEL

    fun decodeDisabledRules(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        val validIds = RulesCatalog57.DEFAULT_RULE_57_MAP.keys
        return raw.split(',')
            .map { it.trim() }
            .filter { it in validIds }
            .toSet()
    }

    fun encodeDisabledRules(ids: Set<String>): String = ids.sorted().joinToString(",")

    fun toRule57EnabledMap(disabledIds: Set<String>): Map<String, Boolean> {
        if (disabledIds.isEmpty()) return RulesCatalog57.DEFAULT_RULE_57_MAP
        val map = LinkedHashMap<String, Boolean>(57)
        for (rule in RulesCatalog57.RULES_57) {
            map[rule.id] = rule.id !in disabledIds
        }
        return map
    }

    /**
     * Detects a plausible Google AI Studio API key (`AIza...`) from clipboard text safely.
     */
    fun extractPlausibleApiKey(rawClipboardText: String?): String? {
        if (rawClipboardText.isNullOrBlank()) return null
        val candidate = rawClipboardText.trim()
        return candidate.takeIf { it.startsWith("AIza") && it.length in 30..64 && !it.contains(' ') }
    }
}

class SharedPreferencesAiPreferencesStore(
    context: Context,
    private val keyCipher: KeyCipher = AndroidKeystoreKeyCipher.create(),
) : AiPreferencesStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadMode(): ProcessingMode =
        AiPreferencesCodec.decodeMode(prefs.getString(KEY_MODE, null))

    override fun saveMode(mode: ProcessingMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    override fun loadApiKey(): String {
        val raw = prefs.getString(KEY_API_KEY, "") ?: ""
        if (raw.isBlank()) return ""
        val decrypted = runCatching { keyCipher.decrypt(raw) }.getOrDefault("")
        // Seamlessly migrate legacy plaintext keys from <= v1.4.0 into encrypted storage on first read.
        if (decrypted.isNotEmpty() && !raw.startsWith(AesGcmKeyCipher.ENCRYPTED_PREFIX)) {
            saveApiKey(decrypted)
        }
        return decrypted
    }

    override fun saveApiKey(key: String) {
        val clean = key.trim()
        if (clean.isEmpty()) {
            prefs.edit().remove(KEY_API_KEY).apply()
            return
        }
        val encrypted = runCatching { keyCipher.encrypt(clean) }.getOrNull()
        if (!encrypted.isNullOrBlank()) {
            prefs.edit().putString(KEY_API_KEY, encrypted).apply()
        }
    }

    override fun loadModel(): String =
        AiPreferencesCodec.decodeModel(prefs.getString(KEY_MODEL, null))

    override fun saveModel(model: String) {
        prefs.edit().putString(KEY_MODEL, AiPreferencesCodec.decodeModel(model)).apply()
    }

    override fun loadDisabledRules(): Set<String> =
        AiPreferencesCodec.decodeDisabledRules(prefs.getString(KEY_DISABLED_RULES, null))

    override fun saveDisabledRules(disabledIds: Set<String>) {
        prefs.edit().putString(KEY_DISABLED_RULES, AiPreferencesCodec.encodeDisabledRules(disabledIds)).apply()
    }

    companion object {
        const val PREFS_NAME = "clickpro_ai_prefs"
        private const val KEY_MODE = "processing_mode"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_MODEL = "gemini_model"
        private const val KEY_DISABLED_RULES = "disabled_rules_57"
    }
}

class InMemoryAiPreferencesStore(
    private var mode: ProcessingMode = ProcessingMode.RULES_57,
    private var apiKey: String = "",
    private var model: String = AiDirectorProtocol.DEFAULT_MODEL,
    private var disabledRules: Set<String> = emptySet(),
) : AiPreferencesStore {
    override fun loadMode(): ProcessingMode = mode
    override fun saveMode(mode: ProcessingMode) { this.mode = mode }
    override fun loadApiKey(): String = apiKey
    override fun saveApiKey(key: String) { this.apiKey = key.trim() }
    override fun loadModel(): String = model
    override fun saveModel(model: String) { this.model = AiPreferencesCodec.decodeModel(model) }
    override fun loadDisabledRules(): Set<String> = disabledRules
    override fun saveDisabledRules(disabledIds: Set<String>) { this.disabledRules = disabledIds.toSet() }
}
