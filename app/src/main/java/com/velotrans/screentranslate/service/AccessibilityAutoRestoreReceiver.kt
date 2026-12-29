package com.velotrans.screentranslate.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Automatically restores VeloTrans AccessibilityService right after every APK upgrade
 * (`ACTION_MY_PACKAGE_REPLACED`) or device reboot (`ACTION_BOOT_COMPLETED`).
 * Uses `goAsync()` so Huawei HarmonyOS keeps the process alive through the staggered
 * post-install verification window.
 */
class AccessibilityAutoRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }
        val appCtx = context.applicationContext
        val pendingResult = goAsync()
        AccessibilityAutoRestore.restoreIfNeeded(
            context = appCtx,
            fromPackageReplacedOrBoot = true,
            onComplete = {
                runCatching { pendingResult.finish() }
            }
        )
    }
}
