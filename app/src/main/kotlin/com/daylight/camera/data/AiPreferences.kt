package com.daylight.camera.data

import android.content.Context
import com.daylight.colorengine.AiDirectorProtocol
import com.daylight.colorengine.ProcessingMode
import com.daylight.colorengine.RulesCatalog57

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
}

class SharedPreferencesAiPreferencesStore(context: Context) : AiPreferencesStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadMode(): ProcessingMode =
        AiPreferencesCodec.decodeMode(prefs.getString(KEY_MODE, null))

    override fun saveMode(mode: ProcessingMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    override fun loadApiKey(): String =
        (prefs.getString(KEY_API_KEY, "") ?: "").trim()

    override fun saveApiKey(key: String) {
        prefs.edit().putString(KEY_API_KEY, key.trim()).apply()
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
        private const val PREFS_NAME = "clickpro_ai_prefs"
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
