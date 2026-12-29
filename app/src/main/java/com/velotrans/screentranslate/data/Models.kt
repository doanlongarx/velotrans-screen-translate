package com.velotrans.screentranslate.data

enum class BidirectionalMode {
    AUTO_BY_APP_TYPE,
    FORCE_ON,
    FORCE_OFF
}

data class AppTranslationConfig(
    val packageName: String,
    val enabled: Boolean = false,
    /** null = use global source language; "auto" = auto-detect; or ISO code */
    val sourceLanguage: String? = null,
    /** null = use global target language; or specific ISO code */
    val targetLanguage: String? = null,
    val bidirectionalMode: BidirectionalMode = BidirectionalMode.AUTO_BY_APP_TYPE
)

data class GlobalSettings(
    val masterEnabled: Boolean = true,
    val sourceLanguage: String = SupportedLanguages.AUTO_CODE,
    val targetLanguage: String = SupportedLanguages.detectDeviceLanguageCode(),
    val excludedLanguages: Set<String> = emptySet(),
    val autoSuggestForeignApps: Boolean = true,
    val dismissedSuggestPackages: Set<String> = emptySet(),
    val bidirectionalEnabled: Boolean = false,
    val autoBidirectionalForMessaging: Boolean = true,
    val preserveTechnicalTerms: Boolean = true,
    val customTechnicalTerms: Set<String> = emptySet(),
    val skipAppSettingsScreens: Boolean = true,
    val fontScalePercent: Int = 100,
    val enableColorSamplingOcr: Boolean = true,
    val userBlockedPackages: Set<String> = emptySet(),
    val appConfigs: Map<String, AppTranslationConfig> = emptyMap()
) {
    /**
     * Effective set of languages that never need translation:
     * user's explicit excluded languages + effective target language.
     */
    fun getEffectiveExcludedLanguages(packageName: String?): Set<String> {
        val target = SupportedLanguages.normalizeCode(getEffectiveTargetLang(packageName))
        val out = HashSet<String>(excludedLanguages.size + 1)
        out.add(target)
        for (code in excludedLanguages) {
            out.add(SupportedLanguages.normalizeCode(code))
        }
        return out
    }

    fun getEffectiveSourceLang(packageName: String?): String {
        if (packageName.isNullOrBlank()) return sourceLanguage
        return appConfigs[packageName]?.sourceLanguage ?: sourceLanguage
    }

    fun getEffectiveTargetLang(packageName: String?): String {
        if (packageName.isNullOrBlank()) return targetLanguage
        return appConfigs[packageName]?.targetLanguage ?: targetLanguage
    }

    fun isAppAutoTranslateEnabled(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return appConfigs[packageName]?.enabled == true
    }
}

enum class EngineStatus {
    WAITING_ACCESSIBILITY,
    PAUSED_BY_USER,
    IDLE_UNSELECTED_APP,
    BLOCKED_SECURITY_APP,
    PAUSED_APP_SETTINGS,
    ACTIVE_TRANSLATING
}

data class RuntimeTranslationState(
    val activePackage: String? = null,
    val activeAppName: String? = null,
    val status: EngineStatus = EngineStatus.WAITING_ACCESSIBILITY,
    val effectiveSourceLang: String = SupportedLanguages.AUTO_CODE,
    val effectiveTargetLang: String = SupportedLanguages.detectDeviceLanguageCode(),
    val detectedConversationLang: String? = null,
    val effectiveBidirectional: Boolean = false,
    val isAutoMessagingBidirectional: Boolean = false,
    val lastLatencyMs: Long = 0L,
    val translatedNodeCount: Int = 0,
    val extractedCandidateCount: Int = 0,
    val isAccessibilityConnected: Boolean = false,
    val isOverlayAttached: Boolean = false,
    val isColorSamplerActive: Boolean = false,
    val pendingReverseOriginal: String? = null,
    val pendingReverseTranslated: String? = null,
    val modelDownloadMessage: String? = null,
    val securityBlockReason: String? = null
)

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isMessagingApp: Boolean,
    val isSecurityBlocked: Boolean,
    val securityReason: String? = null
)
