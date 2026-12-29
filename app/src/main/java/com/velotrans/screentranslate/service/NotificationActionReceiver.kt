package com.velotrans.screentranslate.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.velotrans.screentranslate.VeloTransApp
import com.velotrans.screentranslate.data.EngineStatus
import com.velotrans.screentranslate.data.TranslationRuntimeBus

class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = VeloTransApp.instance
        val repo = app.prefsRepository
        val runtime = TranslationRuntimeBus.state.value

        when (action) {
            ACTION_TOGGLE_TRANSLATION -> {
                // Strictly refuse enabling translation while a banking/high-security app is active
                if (runtime.status == EngineStatus.BLOCKED_SECURITY_APP) {
                    ScreenTranslateAccessibilityService.instance?.forceClearOverlay()
                    TranslationNotificationManager.updateNotification(context, repo.current, runtime)
                    return
                }
                repo.toggleMasterEnabled()
                ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
            }

            ACTION_TOGGLE_BIDIRECTIONAL -> {
                if (runtime.status == EngineStatus.BLOCKED_SECURITY_APP) return
                val nextBidi = !runtime.effectiveBidirectional
                val activePkg = runtime.activePackage
                if (!activePkg.isNullOrBlank()) {
                    TranslationRuntimeBus.setSessionBidirectionalOverride(activePkg, nextBidi)
                }
                // Also sync global preference when not inside a specific overridden app
                repo.setBidirectionalEnabled(nextBidi)
                TranslationRuntimeBus.update {
                    it.copy(
                        effectiveBidirectional = nextBidi,
                        isAutoMessagingBidirectional = false
                    )
                }
                ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
            }

            ACTION_APPLY_REVERSE_DRAFT -> {
                ScreenTranslateAccessibilityService.instance?.applyPendingReverseDraftToInput()
            }

            ACTION_ENABLE_CURRENT_APP -> {
                val activePkg = runtime.activePackage
                if (!activePkg.isNullOrBlank() &&
                    activePkg != context.packageName &&
                    runtime.status != EngineStatus.BLOCKED_SECURITY_APP
                ) {
                    val sec = com.velotrans.screentranslate.engine.SecurityGuard.checkPackage(
                        activePkg,
                        runtime.activeAppName,
                        repo.current.userBlockedPackages
                    )
                    if (!sec.isBlocked) {
                        repo.setAppEnabled(activePkg, true)
                        if (!repo.current.masterEnabled) {
                            repo.setMasterEnabled(true)
                        }
                        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
                    }
                }
            }
        }

        TranslationNotificationManager.updateNotification(
            context,
            repo.current,
            TranslationRuntimeBus.state.value
        )
    }

    companion object {
        const val ACTION_TOGGLE_TRANSLATION = "com.velotrans.screentranslate.ACTION_TOGGLE_TRANSLATION"
        const val ACTION_TOGGLE_BIDIRECTIONAL = "com.velotrans.screentranslate.ACTION_TOGGLE_BIDIRECTIONAL"
        const val ACTION_APPLY_REVERSE_DRAFT = "com.velotrans.screentranslate.ACTION_APPLY_REVERSE_DRAFT"
        const val ACTION_ENABLE_CURRENT_APP = "com.velotrans.screentranslate.ACTION_ENABLE_CURRENT_APP"
        const val ACTION_SWAP_LANGUAGES = "com.velotrans.screentranslate.ACTION_SWAP_LANGUAGES"
    }
}
