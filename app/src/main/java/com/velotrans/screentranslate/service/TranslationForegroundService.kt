package com.velotrans.screentranslate.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.velotrans.screentranslate.VeloTransApp
import com.velotrans.screentranslate.data.TranslationRuntimeBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Persistent foreground controller that keeps the interactive notification-shade
 * control bar synchronized in real time with every setting and active app change.
 */
class TranslationForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val app = VeloTransApp.instance
        val notification = TranslationNotificationManager.buildControlNotification(
            this,
            app.prefsRepository.current,
            TranslationRuntimeBus.state.value
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                TranslationNotificationManager.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(TranslationNotificationManager.NOTIFICATION_ID, notification)
        }

        // Continuously keep notification UI synchronized with all setting & live status changes
        serviceScope.launch {
            combine(
                app.prefsRepository.settings,
                TranslationRuntimeBus.state
            ) { settings, runtime ->
                settings to runtime
            }.collect { (settings, runtime) ->
                TranslationNotificationManager.updateNotification(
                    this@TranslationForegroundService,
                    settings,
                    runtime
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "com.velotrans.screentranslate.STOP_FGS"

        fun start(context: Context) {
            val intent = Intent(context, TranslationForegroundService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, TranslationForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
