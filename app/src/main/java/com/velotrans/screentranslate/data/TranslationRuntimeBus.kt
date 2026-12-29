package com.velotrans.screentranslate.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Shared reactive state bus between AccessibilityService, ForegroundService,
 * ScreenCaptureService, NotificationActionReceiver, and Compose UI.
 */
object TranslationRuntimeBus {
    private val _state = MutableStateFlow(RuntimeTranslationState())
    val state: StateFlow<RuntimeTranslationState> = _state.asStateFlow()

    /**
     * Tracks per-package manual bidirectional override during the current session
     * so if messaging auto-enables bidirectional, the user can still manually toggle it off/on
     * from the notification bar without it immediately flipping back.
     */
    private val sessionBidirectionalOverrides = HashMap<String, Boolean>()

    fun update(transform: (RuntimeTranslationState) -> RuntimeTranslationState) {
        _state.update(transform)
    }

    fun setSessionBidirectionalOverride(packageName: String?, enabled: Boolean) {
        if (!packageName.isNullOrBlank()) {
            sessionBidirectionalOverrides[packageName] = enabled
        }
    }

    fun getSessionBidirectionalOverride(packageName: String?): Boolean? {
        if (packageName.isNullOrBlank()) return null
        return sessionBidirectionalOverrides[packageName]
    }

    fun clearSessionBidirectionalOverride(packageName: String?) {
        if (!packageName.isNullOrBlank()) {
            sessionBidirectionalOverrides.remove(packageName)
        }
    }
}
