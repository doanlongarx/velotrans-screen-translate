package com.velotrans.screentranslate.engine

import java.util.Locale

/**
 * Detects whether the user is currently viewing an app's "Settings" / "Preferences" screen
 * so that when "Giữ nguyên ngôn ngữ trong mục Cài đặt của các app" is enabled,
 * labels inside Settings stay untranslated.
 */
object SettingsScreenDetector {

    private val SYSTEM_SETTINGS_PACKAGES: Set<String> = setOf(
        "com.android.settings",
        "com.samsung.android.app.settings",
        "com.miui.securitycenter",
        "com.coloros.settings",
        "com.oplus.settings",
        "com.vivo.settings"
    )

    private val SETTINGS_CLASS_MARKERS: List<String> = listOf(
        "settingsactivity",
        "settingsfragment",
        "preferenceactivity",
        "preferencefragment",
        "appsettings",
        "accountsettings",
        "privacysettings",
        "notificationsettings",
        "generalsettings",
        "chatsettings",
        "profilesettings",
        "configactivity",
        "optionsactivity",
        ".settings."
    )

    private val SETTINGS_HEADER_EXACT: Set<String> = setOf(
        "settings",
        "cài đặt",
        "thiết lập",
        "preferences",
        "tùy chọn",
        "tuỳ chọn",
        "app settings",
        "cài đặt ứng dụng",
        "account settings",
        "cài đặt tài khoản",
        "privacy settings",
        "cài đặt quyền riêng tư",
        "general settings",
        "cài đặt chung",
        "settings & privacy",
        "cài đặt và quyền riêng tư",
        "settings and privacy",
        "notification settings",
        "cài đặt thông báo",
        "system settings",
        "設定",
        "设置",
        "설정",
        "paramètres",
        "einstellungen",
        "configuración",
        "configurações",
        "impostazioni",
        "настройки",
        "การตั้งค่า",
        "pengaturan",
        "setelan",
        "instellingen"
    )

    private val SETTINGS_VIEW_ID_MARKERS: List<String> = listOf(
        "preference_list",
        "settings_recycler",
        "settings_list",
        "settings_container",
        "settings_toolbar",
        "settings_header"
    )

    fun isSettingsScreen(
        packageName: String?,
        activityClassName: String?,
        topBarTexts: List<String>,
        viewIds: List<String> = emptyList()
    ): Boolean {
        if (packageName != null && packageName in SYSTEM_SETTINGS_PACKAGES) {
            return true
        }

        if (!activityClassName.isNullOrBlank()) {
            val lowerClass = activityClassName.lowercase(Locale.ROOT)
            if (SETTINGS_CLASS_MARKERS.any { lowerClass.contains(it) }) {
                return true
            }
        }

        for (rawHeader in topBarTexts) {
            val normalized = rawHeader.trim().lowercase(Locale.ROOT)
            if (normalized.isEmpty() || normalized.length > 40) continue
            if (normalized in SETTINGS_HEADER_EXACT) {
                return true
            }
        }

        for (rawId in viewIds) {
            val lowerId = rawId.lowercase(Locale.ROOT)
            if (SETTINGS_VIEW_ID_MARKERS.any { lowerId.contains(it) }) {
                return true
            }
        }

        return false
    }
}
