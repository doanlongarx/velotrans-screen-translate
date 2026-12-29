package com.velotrans.screentranslate.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import com.velotrans.screentranslate.MainActivity
import com.velotrans.screentranslate.R
import com.velotrans.screentranslate.data.EngineStatus
import com.velotrans.screentranslate.data.GlobalSettings
import com.velotrans.screentranslate.data.RuntimeTranslationState
import com.velotrans.screentranslate.data.SupportedLanguages
import com.velotrans.screentranslate.ui.QuickControlActivity

/**
 * Builds and updates the interactive notification-shade control panel:
 * - Power ON/OFF toggle
 * - Input language -> Output language selector (or <-> when bidirectional is active)
 * - Bidirectional reverse-translation checkbox (auto-enabled on messaging apps, manually toggleable)
 * - Settings gear button
 * - Optional quick-apply reverse draft button when chatting
 */
object TranslationNotificationManager {

    const val CHANNEL_ID = "velotrans_control_panel_channel"
    const val NOTIFICATION_ID = 1001
    const val CAPTURE_NOTIFICATION_ID = 1002

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notif_channel_desc)
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun buildControlNotification(
        context: Context,
        settings: GlobalSettings,
        runtime: RuntimeTranslationState
    ): Notification {
        ensureNotificationChannel(context)

        val isEnabled = settings.masterEnabled
        val isSecurityBlocked = runtime.status == EngineStatus.BLOCKED_SECURITY_APP
        val isBidirectional = runtime.effectiveBidirectional

        val srcOption = SupportedLanguages.findByCode(runtime.effectiveSourceLang)
        val tgtOption = SupportedLanguages.findTargetByCode(runtime.effectiveTargetLang)
        val arrowSymbol = if (isBidirectional) "↔" else "→"

        val titleText = when {
            isSecurityBlocked -> "VeloTrans · Đã khóa bảo mật"
            !isEnabled -> "VeloTrans · Đang tắt"
            runtime.status == EngineStatus.PAUSED_APP_SETTINGS -> "VeloTrans · Giữ nguyên Cài đặt"
            runtime.status == EngineStatus.ACTIVE_TRANSLATING -> {
                val latencySuffix = if (runtime.lastLatencyMs > 0) " · ${runtime.lastLatencyMs}ms" else ""
                "VeloTrans · Đang dịch$latencySuffix"
            }
            runtime.status == EngineStatus.WAITING_ACCESSIBILITY -> "VeloTrans · Cần bật Trợ năng"
            else -> "VeloTrans · Sẵn sàng"
        }

        val appLineText = when {
            isSecurityBlocked -> runtime.securityBlockReason ?: "Tự động từ chối trên ứng dụng ngân hàng/bảo mật"
            !runtime.modelDownloadMessage.isNullOrBlank() -> runtime.modelDownloadMessage
            !isEnabled -> "Chạm BẬT để kích hoạt dịch thời gian thực"
            runtime.status == EngineStatus.PAUSED_APP_SETTINGS -> "Tự động bỏ qua mục Cài đặt của ${runtime.activeAppName ?: "ứng dụng"}"
            runtime.status == EngineStatus.ACTIVE_TRANSLATING -> {
                val appLabel = runtime.activeAppName ?: runtime.activePackage ?: "Đang mở"
                if (runtime.translatedNodeCount > 0) {
                    "$appLabel · Đã dịch ${runtime.translatedNodeCount} mục"
                } else {
                    "$appLabel · Đang theo dõi văn bản ngoại ngữ"
                }
            }
            runtime.status == EngineStatus.IDLE_UNSELECTED_APP &&
                !runtime.activePackage.isNullOrBlank() &&
                runtime.activePackage != context.packageName ->
                "${runtime.activeAppName ?: runtime.activePackage} chưa bật tự dịch"
            else -> "Tự động dịch khi mở ${settings.appConfigs.values.count { it.enabled }} ứng dụng đã chọn"
        }

        val compactSubtitle = if (isSecurityBlocked) {
            "Tự động ngừng dịch (Ngân hàng / Bảo mật)"
        } else {
            "${srcOption.displayName} $arrowSymbol ${tgtOption.displayName}"
        }

        // PendingIntents for every notification action
        val togglePi = createBroadcastPendingIntent(
            context,
            NotificationActionReceiver.ACTION_TOGGLE_TRANSLATION,
            101
        )
        val toggleBidiPi = createBroadcastPendingIntent(
            context,
            NotificationActionReceiver.ACTION_TOGGLE_BIDIRECTIONAL,
            102
        )
        val applyReversePi = createBroadcastPendingIntent(
            context,
            NotificationActionReceiver.ACTION_APPLY_REVERSE_DRAFT,
            103
        )
        val enableCurrentAppPi = createBroadcastPendingIntent(
            context,
            NotificationActionReceiver.ACTION_ENABLE_CURRENT_APP,
            107
        )
        val openSettingsPi = createSettingsPendingIntent(context, 104)
        val pickSourcePi = createQuickPickerPendingIntent(
            context,
            QuickControlActivity.MODE_PICK_SOURCE,
            runtime.activePackage,
            105
        )
        val pickTargetPi = createQuickPickerPendingIntent(
            context,
            QuickControlActivity.MODE_PICK_TARGET,
            runtime.activePackage,
            106
        )

        // Compact view
        val compactView = RemoteViews(context.packageName, R.layout.notification_compact).apply {
            setTextViewText(R.id.tv_compact_title, titleText)
            setTextViewText(R.id.tv_compact_subtitle, compactSubtitle)
            if (isSecurityBlocked) {
                setTextViewText(R.id.btn_compact_toggle, "KHÓA")
                setInt(R.id.btn_compact_toggle, "setBackgroundResource", R.drawable.bg_notif_toggle_off)
                setTextColor(R.id.btn_compact_toggle, Color.parseColor("#C62828"))
            } else if (isEnabled) {
                setTextViewText(R.id.btn_compact_toggle, "BẬT")
                setInt(R.id.btn_compact_toggle, "setBackgroundResource", R.drawable.bg_notif_toggle_on)
                setTextColor(R.id.btn_compact_toggle, Color.WHITE)
            } else {
                setTextViewText(R.id.btn_compact_toggle, "TẮT")
                setInt(R.id.btn_compact_toggle, "setBackgroundResource", R.drawable.bg_notif_toggle_off)
                setTextColor(R.id.btn_compact_toggle, Color.parseColor("#555555"))
            }
            setOnClickPendingIntent(R.id.btn_compact_toggle, togglePi)
            setOnClickPendingIntent(R.id.btn_compact_settings, openSettingsPi)
        }

        // Expanded interactive control panel
        val expandedView = RemoteViews(context.packageName, R.layout.notification_expanded).apply {
            setTextViewText(R.id.tv_status_title, titleText)
            setTextViewText(R.id.tv_status_app, appLineText)

            if (isSecurityBlocked) {
                setTextViewText(R.id.btn_toggle_translate, "BẢO MẬT")
                setInt(R.id.btn_toggle_translate, "setBackgroundResource", R.drawable.bg_notif_toggle_off)
                setTextColor(R.id.btn_toggle_translate, Color.parseColor("#C62828"))
            } else if (isEnabled) {
                setTextViewText(R.id.btn_toggle_translate, "BẬT")
                setInt(R.id.btn_toggle_translate, "setBackgroundResource", R.drawable.bg_notif_toggle_on)
                setTextColor(R.id.btn_toggle_translate, Color.WHITE)
            } else {
                setTextViewText(R.id.btn_toggle_translate, "TẮT")
                setInt(R.id.btn_toggle_translate, "setBackgroundResource", R.drawable.bg_notif_toggle_off)
                setTextColor(R.id.btn_toggle_translate, Color.parseColor("#555555"))
            }

            setTextViewText(R.id.btn_source_lang, "${srcOption.displayName} ▾")
            setTextViewText(R.id.btn_direction_arrow, arrowSymbol)
            setTextColor(
                R.id.btn_direction_arrow,
                if (isBidirectional) Color.parseColor("#ED7326") else Color.parseColor("#6E6E6E")
            )
            setTextViewText(R.id.btn_target_lang, "${tgtOption.displayName} ▾")

            // Bidirectional checkbox row
            setImageViewResource(
                R.id.iv_bidirectional_check,
                if (isBidirectional) R.drawable.ic_checkbox_checked else R.drawable.ic_checkbox_unchecked
            )
            setTextViewText(
                R.id.tv_bidirectional_label,
                if (isBidirectional) {
                    "Dịch ngược song song (${srcOption.shortCode} ↔ ${tgtOption.shortCode})"
                } else {
                    "Dịch ngược song song (${srcOption.shortCode} → ${tgtOption.shortCode})"
                }
            )
            val badgeText = when {
                isBidirectional && runtime.isAutoMessagingBidirectional -> "Tự bật · Chat"
                isBidirectional -> "Đang bật"
                else -> "Tắt"
            }
            setTextViewText(R.id.tv_bidirectional_badge, badgeText)
            setTextColor(
                R.id.tv_bidirectional_badge,
                if (isBidirectional) Color.parseColor("#ED7326") else Color.parseColor("#8A8A8A")
            )

            // Optional Row 4: Quick Apply Reverse Draft when chatting OR 1-tap Enable Current App when unselected
            val reverseDraft = runtime.pendingReverseTranslated
            val canQuickEnableCurrentApp = runtime.status == EngineStatus.IDLE_UNSELECTED_APP &&
                !runtime.activePackage.isNullOrBlank() &&
                runtime.activePackage != context.packageName &&
                !isSecurityBlocked

            if (isBidirectional && !reverseDraft.isNullOrBlank() && !isSecurityBlocked) {
                setViewVisibility(R.id.btn_apply_reverse_draft, View.VISIBLE)
                setTextViewText(R.id.btn_apply_reverse_draft, "Áp dụng bản dịch: $reverseDraft")
                setOnClickPendingIntent(R.id.btn_apply_reverse_draft, applyReversePi)
            } else if (canQuickEnableCurrentApp) {
                setViewVisibility(R.id.btn_apply_reverse_draft, View.VISIBLE)
                setTextViewText(
                    R.id.btn_apply_reverse_draft,
                    "+ Bật tự dịch cho ${runtime.activeAppName ?: "ứng dụng này"}"
                )
                setOnClickPendingIntent(R.id.btn_apply_reverse_draft, enableCurrentAppPi)
            } else {
                setViewVisibility(R.id.btn_apply_reverse_draft, View.GONE)
            }

            // Wire clicks
            setOnClickPendingIntent(R.id.btn_toggle_translate, togglePi)
            setOnClickPendingIntent(R.id.btn_open_settings, openSettingsPi)
            setOnClickPendingIntent(R.id.btn_source_lang, pickSourcePi)
            setOnClickPendingIntent(R.id.btn_target_lang, pickTargetPi)
            setOnClickPendingIntent(R.id.btn_direction_arrow, toggleBidiPi)
            setOnClickPendingIntent(R.id.row_bidirectional, toggleBidiPi)
        }

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_translate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(compactView)
            .setCustomBigContentView(expandedView)
            .setContentIntent(openSettingsPi)
            .build()
    }

    fun updateNotification(context: Context, settings: GlobalSettings, runtime: RuntimeTranslationState) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val notification = buildControlNotification(context, settings, runtime)
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not yet granted on Android 13+
        }
    }

    private fun createBroadcastPendingIntent(
        context: Context,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createSettingsPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_SETTINGS)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createQuickPickerPendingIntent(
        context: Context,
        mode: String,
        activePackage: String?,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, QuickControlActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(QuickControlActivity.EXTRA_MODE, mode)
            if (!activePackage.isNullOrBlank()) {
                putExtra(QuickControlActivity.EXTRA_ACTIVE_PACKAGE, activePackage)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
