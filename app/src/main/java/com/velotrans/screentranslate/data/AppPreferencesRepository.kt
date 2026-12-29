package com.velotrans.screentranslate.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

class AppPreferencesRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<GlobalSettings> = _settings.asStateFlow()

    val current: GlobalSettings
        get() = _settings.value

    private fun loadSettings(): GlobalSettings {
        // Initialize target language ONCE from the device's current language on first install.
        // Never overwritten automatically afterwards unless explicitly changed by the user.
        if (!prefs.getBoolean(KEY_TARGET_INITIALIZED, false)) {
            val deviceLang = SupportedLanguages.detectDeviceLanguageCode()
            prefs.edit()
                .putString(KEY_TARGET_LANG, deviceLang)
                .putBoolean(KEY_TARGET_INITIALIZED, true)
                .apply()
        }

        val targetLang = prefs.getString(KEY_TARGET_LANG, null)
            ?.takeIf { SupportedLanguages.isSupportedLanguageCode(it) }
            ?: SupportedLanguages.detectDeviceLanguageCode()

        val sourceLang = prefs.getString(KEY_SOURCE_LANG, SupportedLanguages.AUTO_CODE)
            ?: SupportedLanguages.AUTO_CODE

        val customTerms = prefs.getStringSet(KEY_CUSTOM_TECH_TERMS, emptySet())
            ?.toSet() ?: emptySet()

        val excludedLangs = prefs.getStringSet(KEY_EXCLUDED_LANGS, emptySet())
            ?.map { SupportedLanguages.normalizeCode(it) }
            ?.filter { SupportedLanguages.isSupportedLanguageCode(it) }
            ?.toSet() ?: emptySet()

        val dismissedSuggestPkgs = prefs.getStringSet(KEY_DISMISSED_SUGGEST_PKGS, emptySet())
            ?.toSet() ?: emptySet()

        val blockedPkgs = prefs.getStringSet(KEY_USER_BLOCKED_PKGS, emptySet())
            ?.toSet() ?: emptySet()

        val appConfigs = decodeAppConfigs(prefs.getString(KEY_APP_CONFIGS_JSON, null))

        return GlobalSettings(
            masterEnabled = prefs.getBoolean(KEY_MASTER_ENABLED, true),
            sourceLanguage = sourceLang,
            targetLanguage = targetLang,
            excludedLanguages = excludedLangs,
            autoSuggestForeignApps = prefs.getBoolean(KEY_AUTO_SUGGEST_FOREIGN, true),
            dismissedSuggestPackages = dismissedSuggestPkgs,
            bidirectionalEnabled = prefs.getBoolean(KEY_BIDIRECTIONAL, false),
            autoBidirectionalForMessaging = prefs.getBoolean(KEY_AUTO_BIDI_MESSAGING, true),
            preserveTechnicalTerms = prefs.getBoolean(KEY_PRESERVE_TECH_TERMS, true),
            customTechnicalTerms = customTerms,
            skipAppSettingsScreens = prefs.getBoolean(KEY_SKIP_APP_SETTINGS, true),
            fontScalePercent = prefs.getInt(KEY_FONT_SCALE, 100).coerceIn(80, 120),
            enableColorSamplingOcr = prefs.getBoolean(KEY_COLOR_SAMPLING_OCR, true),
            userBlockedPackages = blockedPkgs,
            appConfigs = appConfigs
        )
    }

    private fun updateAndPersist(transform: (GlobalSettings) -> GlobalSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        persist(updated)
    }

    private fun persist(s: GlobalSettings) {
        prefs.edit()
            .putBoolean(KEY_MASTER_ENABLED, s.masterEnabled)
            .putString(KEY_SOURCE_LANG, s.sourceLanguage)
            .putString(KEY_TARGET_LANG, s.targetLanguage)
            .putBoolean(KEY_TARGET_INITIALIZED, true)
            .putStringSet(KEY_EXCLUDED_LANGS, s.excludedLanguages)
            .putBoolean(KEY_AUTO_SUGGEST_FOREIGN, s.autoSuggestForeignApps)
            .putStringSet(KEY_DISMISSED_SUGGEST_PKGS, s.dismissedSuggestPackages)
            .putBoolean(KEY_BIDIRECTIONAL, s.bidirectionalEnabled)
            .putBoolean(KEY_AUTO_BIDI_MESSAGING, s.autoBidirectionalForMessaging)
            .putBoolean(KEY_PRESERVE_TECH_TERMS, s.preserveTechnicalTerms)
            .putStringSet(KEY_CUSTOM_TECH_TERMS, s.customTechnicalTerms)
            .putBoolean(KEY_SKIP_APP_SETTINGS, s.skipAppSettingsScreens)
            .putInt(KEY_FONT_SCALE, s.fontScalePercent)
            .putBoolean(KEY_COLOR_SAMPLING_OCR, s.enableColorSamplingOcr)
            .putStringSet(KEY_USER_BLOCKED_PKGS, s.userBlockedPackages)
            .putString(KEY_APP_CONFIGS_JSON, encodeAppConfigs(s.appConfigs))
            .apply()
    }

    fun setMasterEnabled(enabled: Boolean) = updateAndPersist { it.copy(masterEnabled = enabled) }

    fun toggleMasterEnabled(): Boolean {
        var next = false
        updateAndPersist {
            next = !it.masterEnabled
            it.copy(masterEnabled = next)
        }
        return next
    }

    fun setSourceLanguage(code: String) = updateAndPersist {
        it.copy(sourceLanguage = code)
    }

    fun setTargetLanguage(code: String) = updateAndPersist {
        if (code == SupportedLanguages.AUTO_CODE) it else it.copy(targetLanguage = code)
    }

    fun addExcludedLanguage(code: String) {
        val normalized = SupportedLanguages.normalizeCode(code)
        if (!SupportedLanguages.isSupportedLanguageCode(normalized)) return
        updateAndPersist { it.copy(excludedLanguages = it.excludedLanguages + normalized) }
    }

    fun removeExcludedLanguage(code: String) {
        val normalized = SupportedLanguages.normalizeCode(code)
        updateAndPersist { it.copy(excludedLanguages = it.excludedLanguages - normalized - code) }
    }

    fun setAutoSuggestForeignApps(enabled: Boolean) = updateAndPersist {
        it.copy(autoSuggestForeignApps = enabled)
    }

    fun dismissSuggestPackageForever(packageName: String) {
        if (packageName.isBlank()) return
        updateAndPersist {
            it.copy(dismissedSuggestPackages = it.dismissedSuggestPackages + packageName)
        }
    }

    fun clearDismissedSuggestPackages() = updateAndPersist {
        it.copy(dismissedSuggestPackages = emptySet())
    }

    fun setBidirectionalEnabled(enabled: Boolean) = updateAndPersist {
        it.copy(bidirectionalEnabled = enabled)
    }

    fun setAutoBidirectionalForMessaging(enabled: Boolean) = updateAndPersist {
        it.copy(autoBidirectionalForMessaging = enabled)
    }

    fun setPreserveTechnicalTerms(enabled: Boolean) = updateAndPersist {
        it.copy(preserveTechnicalTerms = enabled)
    }

    fun addCustomTechnicalTerm(term: String) {
        val cleaned = term.trim()
        if (cleaned.isEmpty()) return
        updateAndPersist { it.copy(customTechnicalTerms = it.customTechnicalTerms + cleaned) }
    }

    fun removeCustomTechnicalTerm(term: String) = updateAndPersist {
        it.copy(customTechnicalTerms = it.customTechnicalTerms - term)
    }

    fun setSkipAppSettingsScreens(enabled: Boolean) = updateAndPersist {
        it.copy(skipAppSettingsScreens = enabled)
    }

    fun setFontScalePercent(percent: Int) = updateAndPersist {
        it.copy(fontScalePercent = percent.coerceIn(80, 120))
    }

    fun setEnableColorSamplingOcr(enabled: Boolean) = updateAndPersist {
        it.copy(enableColorSamplingOcr = enabled)
    }

    fun setAppEnabled(packageName: String, enabled: Boolean) = updateAndPersist { current ->
        val existing = current.appConfigs[packageName] ?: AppTranslationConfig(packageName = packageName)
        val updatedMap = current.appConfigs.toMutableMap()
        updatedMap[packageName] = existing.copy(enabled = enabled)
        current.copy(appConfigs = updatedMap)
    }

    fun updateAppConfig(config: AppTranslationConfig) = updateAndPersist { current ->
        val updatedMap = current.appConfigs.toMutableMap()
        updatedMap[config.packageName] = config
        current.copy(appConfigs = updatedMap)
    }

    fun setAppSourceLanguage(packageName: String, sourceCode: String?) = updateAndPersist { current ->
        val existing = current.appConfigs[packageName] ?: AppTranslationConfig(packageName = packageName, enabled = true)
        val updatedMap = current.appConfigs.toMutableMap()
        updatedMap[packageName] = existing.copy(sourceLanguage = sourceCode)
        current.copy(appConfigs = updatedMap)
    }

    fun setAppTargetLanguage(packageName: String, targetCode: String?) = updateAndPersist { current ->
        val existing = current.appConfigs[packageName] ?: AppTranslationConfig(packageName = packageName, enabled = true)
        val updatedMap = current.appConfigs.toMutableMap()
        updatedMap[packageName] = existing.copy(targetLanguage = targetCode)
        current.copy(appConfigs = updatedMap)
    }

    fun toggleUserBlockedPackage(packageName: String, blocked: Boolean) = updateAndPersist { current ->
        val nextBlocked = if (blocked) {
            current.userBlockedPackages + packageName
        } else {
            current.userBlockedPackages - packageName
        }
        val nextConfigs = if (blocked && current.appConfigs.containsKey(packageName)) {
            current.appConfigs.toMutableMap().apply {
                this[packageName] = this[packageName]!!.copy(enabled = false)
            }
        } else {
            current.appConfigs
        }
        current.copy(userBlockedPackages = nextBlocked, appConfigs = nextConfigs)
    }

    companion object {
        private const val PREFS_NAME = "velotrans_prefs_v1"
        private const val KEY_MASTER_ENABLED = "master_enabled"
        private const val KEY_SOURCE_LANG = "source_lang"
        private const val KEY_TARGET_LANG = "target_lang"
        private const val KEY_TARGET_INITIALIZED = "target_lang_initialized"
        private const val KEY_EXCLUDED_LANGS = "excluded_languages"
        private const val KEY_AUTO_SUGGEST_FOREIGN = "auto_suggest_foreign_apps"
        private const val KEY_DISMISSED_SUGGEST_PKGS = "dismissed_suggest_pkgs"
        private const val KEY_BIDIRECTIONAL = "bidirectional_enabled"
        private const val KEY_AUTO_BIDI_MESSAGING = "auto_bidi_messaging"
        private const val KEY_PRESERVE_TECH_TERMS = "preserve_tech_terms"
        private const val KEY_CUSTOM_TECH_TERMS = "custom_tech_terms"
        private const val KEY_SKIP_APP_SETTINGS = "skip_app_settings"
        private const val KEY_FONT_SCALE = "font_scale_percent"
        private const val KEY_COLOR_SAMPLING_OCR = "color_sampling_ocr"
        private const val KEY_USER_BLOCKED_PKGS = "user_blocked_pkgs"
        private const val KEY_APP_CONFIGS_JSON = "app_configs_json"

        fun encodeAppConfigs(map: Map<String, AppTranslationConfig>): String {
            val arr = JSONArray()
            for ((_, cfg) in map) {
                val obj = JSONObject()
                obj.put("pkg", cfg.packageName)
                obj.put("en", cfg.enabled)
                if (cfg.sourceLanguage != null) obj.put("src", cfg.sourceLanguage)
                if (cfg.targetLanguage != null) obj.put("tgt", cfg.targetLanguage)
                obj.put("bidi", cfg.bidirectionalMode.name)
                arr.put(obj)
            }
            return arr.toString()
        }

        fun decodeAppConfigs(json: String?): Map<String, AppTranslationConfig> {
            if (json.isNullOrBlank()) return emptyMap()
            return try {
                val arr = JSONArray(json)
                val out = LinkedHashMap<String, AppTranslationConfig>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val pkg = obj.optString("pkg", "")
                    if (pkg.isBlank()) continue
                    val bidi = try {
                        BidirectionalMode.valueOf(obj.optString("bidi", BidirectionalMode.AUTO_BY_APP_TYPE.name))
                    } catch (_: IllegalArgumentException) {
                        BidirectionalMode.AUTO_BY_APP_TYPE
                    }
                    out[pkg] = AppTranslationConfig(
                        packageName = pkg,
                        enabled = obj.optBoolean("en", false),
                        sourceLanguage = if (obj.has("src")) obj.optString("src") else null,
                        targetLanguage = if (obj.has("tgt")) obj.optString("tgt") else null,
                        bidirectionalMode = bidi
                    )
                }
                out
            } catch (_: Exception) {
                emptyMap()
            }
        }
    }
}
