package com.velotrans.screentranslate.service

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guarantees VeloTrans AccessibilityService stays enabled across app updates & reboots
 * on OEM ROMs (especially Huawei HarmonyOS / EMUI such as P60 Pro MNA-AL00) that strip
 * sideloaded AccessibilityServices during `ACTION_PACKAGE_REPLACED`.
 *
 * Requires a one-time ADB permission grant:
 *   `adb shell pm grant com.velotrans.screentranslate android.permission.WRITE_SECURE_SETTINGS`
 * That permission persists automatically across all future in-place APK updates and reboots.
 */
object AccessibilityAutoRestore {

    private const val TAG = "VeloTransA11yRestore"
    private const val PREFS_NAME = "velotrans_a11y_prefs"
    private const val KEY_GRANTED_ONCE = "a11y_granted_once"
    private const val KEY_RESTORE_AFTER_UPDATE = "a11y_restore_after_update"
    private const val KEY_LAST_UPDATE_TIME = "a11y_last_update_time"
    private const val KEY_LAST_VERSION_CODE = "a11y_last_version_code"

    private val restoreInProgress = AtomicBoolean(false)

    fun canonicalComponent(context: Context): String =
        "${context.packageName}/${ScreenTranslateAccessibilityService::class.java.name}"

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.applicationContext.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun isSelfEntry(entry: String, packageName: String): Boolean {
        val trimmed = entry.trim().lowercase(Locale.ROOT)
        val prefix = "${packageName.lowercase(Locale.ROOT)}/"
        return trimmed.startsWith(prefix) && trimmed.contains("screentranslateaccessibilityservice")
    }

    fun isEnabledInSettings(context: Context): Boolean {
        val raw = runCatching {
            Settings.Secure.getString(
                context.applicationContext.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
        }.getOrDefault("")
        if (raw.isBlank()) return false
        return raw.split(':').any { isSelfEntry(it, context.packageName) }
    }

    private fun readPackageStamp(context: Context): Pair<Long, Long> {
        return runCatching {
            val pm = context.applicationContext.packageManager
            val info: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            val vc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            info.lastUpdateTime to vc
        }.getOrDefault(0L to 0L)
    }

    fun ensureComponentEnabled(context: Context) {
        val appCtx = context.applicationContext
        val cmp = ComponentName(appCtx, ScreenTranslateAccessibilityService::class.java)
        runCatching {
            val pm = appCtx.packageManager
            val state = pm.getComponentEnabledSetting(cmp)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
            ) {
                pm.setComponentEnabledSetting(
                    cmp,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }

    fun markGranted(context: Context) {
        val appCtx = context.applicationContext
        val (updateTime, versionCode) = readPackageStamp(appCtx)
        runCatching {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_GRANTED_ONCE, true)
                .putBoolean(KEY_RESTORE_AFTER_UPDATE, false)
                .putLong(KEY_LAST_UPDATE_TIME, updateTime)
                .putLong(KEY_LAST_VERSION_CODE, versionCode)
                .apply()
        }
    }

    /**
     * Call immediately before launching the Android package installer for an in-app update.
     */
    fun prepareForUpgrade(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val activeOrEver = ScreenTranslateAccessibilityService.instance != null ||
            isEnabledInSettings(appCtx) ||
            prefs.getBoolean(KEY_GRANTED_ONCE, false)
        if (!activeOrEver) return
        runCatching {
            prefs.edit()
                .putBoolean(KEY_GRANTED_ONCE, true)
                .putBoolean(KEY_RESTORE_AFTER_UPDATE, true)
                .commit()
        }
    }

    /**
     * Writes VeloTrans back into `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` while strictly
     * preserving every other app's enabled AccessibilityService (e.g., DUO, SteadyKey VN).
     */
    fun enableDirectlyNow(context: Context, forceCycleIfStuck: Boolean = false): Boolean {
        val appCtx = context.applicationContext
        if (!hasWriteSecureSettings(appCtx)) return false
        ensureComponentEnabled(appCtx)
        return runCatching {
            val cr = appCtx.contentResolver
            val selfCmp = canonicalComponent(appCtx)
            val raw = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val entries = raw.split(':').map { it.trim() }.filter { it.isNotEmpty() }
            val alreadyListed = entries.any { isSelfEntry(it, appCtx.packageName) }
            val others = entries.filterNot { isSelfEntry(it, appCtx.packageName) }

            if (alreadyListed && forceCycleIfStuck && ScreenTranslateAccessibilityService.instance == null) {
                Settings.Secure.putString(
                    cr,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    others.joinToString(":")
                )
                Thread.sleep(260L)
            }

            if (!alreadyListed || (forceCycleIfStuck && ScreenTranslateAccessibilityService.instance == null)) {
                val merged = (others + selfCmp).distinct().joinToString(":")
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, merged)
            }
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "Auto-enabled VeloTrans AccessibilityService via WRITE_SECURE_SETTINGS")
            true
        }.onFailure { err ->
            Log.w(TAG, "enableDirectlyNow failed: ${err.message}")
        }.getOrDefault(false)
    }

    /**
     * Automatically restores AccessibilityService after an APK upgrade, reinstall, or device boot.
     * Uses staggered checks (+400ms, +1800ms, +4200ms) because Huawei HarmonyOS 4.x sometimes strips
     * `enabled_accessibility_services` asynchronously 1-2 seconds after package replacement completes.
     */
    fun restoreIfNeeded(
        context: Context,
        fromPackageReplacedOrBoot: Boolean,
        onComplete: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // If already running & listed, record fresh package stamp unless we are in the post-upgrade watch window.
        val (curUpdateTime, curVersionCode) = readPackageStamp(appCtx)
        val savedUpdateTime = prefs.getLong(KEY_LAST_UPDATE_TIME, 0L)
        val savedVersionCode = prefs.getLong(KEY_LAST_VERSION_CODE, 0L)
        val packageUpdated = (savedUpdateTime > 0L && curUpdateTime != savedUpdateTime) ||
            (savedVersionCode > 0L && curVersionCode != savedVersionCode)
        val pendingRestore = prefs.getBoolean(KEY_RESTORE_AFTER_UPDATE, false)
        val grantedOnce = if (prefs.contains(KEY_GRANTED_ONCE)) {
            prefs.getBoolean(KEY_GRANTED_ONCE, false)
        } else {
            // First run on a build that added this helper: if WRITE_SECURE_SETTINGS is already granted,
            // treat update/boot restore as opted-in so even the very first upgrade heals seamlessly.
            hasWriteSecureSettings(appCtx)
        }

        if (isEnabledInSettings(appCtx) && ScreenTranslateAccessibilityService.instance != null && !fromPackageReplacedOrBoot) {
            markGranted(appCtx)
            onComplete?.invoke()
            return
        }

        val shouldRestore = (fromPackageReplacedOrBoot || pendingRestore || packageUpdated) &&
            (grantedOnce || pendingRestore)

        if (!shouldRestore || !hasWriteSecureSettings(appCtx)) {
            if (isEnabledInSettings(appCtx)) {
                markGranted(appCtx)
            } else if (savedUpdateTime == 0L && curUpdateTime > 0L) {
                prefs.edit()
                    .putLong(KEY_LAST_UPDATE_TIME, curUpdateTime)
                    .putLong(KEY_LAST_VERSION_CODE, curVersionCode)
                    .apply()
            }
            onComplete?.invoke()
            return
        }

        if (!restoreInProgress.compareAndSet(false, true)) {
            onComplete?.invoke()
            return
        }

        Thread({
            try {
                // Staggered passes defeat HarmonyOS async post-install stripping without racing PackageManager
                val delaysMs = if (fromPackageReplacedOrBoot) {
                    longArrayOf(400L, 1600L, 2600L)
                } else {
                    longArrayOf(150L, 1400L, 2200L)
                }
                for ((idx, delayMs) in delaysMs.withIndex()) {
                    Thread.sleep(delayMs)
                    val listed = isEnabledInSettings(appCtx)
                    val connected = ScreenTranslateAccessibilityService.instance != null
                    if (!listed || !connected) {
                        enableDirectlyNow(appCtx, forceCycleIfStuck = (idx > 0))
                    } else if (idx >= 1) {
                        // Confirmed bound AND still listed after HarmonyOS post-install window
                        break
                    }
                }
                if (isEnabledInSettings(appCtx) || ScreenTranslateAccessibilityService.instance != null) {
                    prefs.edit()
                        .putBoolean(KEY_GRANTED_ONCE, true)
                        .putBoolean(KEY_RESTORE_AFTER_UPDATE, false)
                        .putLong(KEY_LAST_UPDATE_TIME, curUpdateTime)
                        .putLong(KEY_LAST_VERSION_CODE, curVersionCode)
                        .apply()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "restoreIfNeeded worker error: ${t.message}")
            } finally {
                restoreInProgress.set(false)
                onComplete?.invoke()
            }
        }, "velotrans-a11y-restore").apply {
            isDaemon = true
            start()
        }
    }
}
