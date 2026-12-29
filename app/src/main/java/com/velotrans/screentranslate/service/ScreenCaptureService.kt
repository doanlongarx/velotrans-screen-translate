package com.velotrans.screentranslate.service

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.velotrans.screentranslate.R
import com.velotrans.screentranslate.data.EngineStatus
import com.velotrans.screentranslate.data.TranslationRuntimeBus
import com.velotrans.screentranslate.engine.ScreenColorSampler

/**
 * Optional MediaProjection Foreground Service used purely for:
 * 1. Exact pixel-level background & text color sampling so overlays match any background color seamlessly.
 * 2. On-device ML Kit OCR fallback for games, canvas views, comics, and images.
 * Automatically pauses capture whenever a banking/high-security app is active.
 */
class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    @Volatile
    private var lastFrameCopyMs: Long = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCaptureInternal()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_CAPTURE) {
            stopCaptureInternal()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        TranslationNotificationManager.ensureNotificationChannel(this)
        val notification = NotificationCompat.Builder(this, TranslationNotificationManager.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_translate)
            .setContentTitle("VeloTrans · Đồng bộ màu nền trực tiếp")
            .setContentText("Đang khớp màu nền & hỗ trợ OCR ngoại tuyến")
            .setSilent(true)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                TranslationNotificationManager.CAPTURE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(TranslationNotificationManager.CAPTURE_NOTIFICATION_ID, notification)
        }

        startCaptureInternal(resultCode, resultData)
        return START_NOT_STICKY
    }

    private fun startCaptureInternal(resultCode: Int, data: Intent) {
        stopCaptureInternal()

        val projectionManager = getSystemService(MediaProjectionManager::class.java) ?: return
        val projection = projectionManager.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection

        val thread = HandlerThread("VeloTransColorSampler").apply { start() }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler

        projection.registerCallback(projectionCallback, handler)

        val wm = getSystemService(WindowManager::class.java)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm?.defaultDisplay?.getRealMetrics(metrics)
        val screenWidth = metrics.widthPixels.coerceAtLeast(720)
        val screenHeight = metrics.heightPixels.coerceAtLeast(1280)
        val densityDpi = metrics.densityDpi.coerceAtLeast(160)

        val reader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        reader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                val runtimeStatus = TranslationRuntimeBus.state.value.status

                // Strictly skip capturing pixels on banking/security apps or when idle
                if (runtimeStatus == EngineStatus.BLOCKED_SECURITY_APP) {
                    ScreenColorSampler.clearFrame()
                    return@setOnImageAvailableListener
                }
                if (now - lastFrameCopyMs < FRAME_INTERVAL_MS) {
                    return@setOnImageAvailableListener
                }
                lastFrameCopyMs = now

                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * screenWidth

                val paddedWidth = screenWidth + rowPadding / pixelStride
                val rawBitmap = Bitmap.createBitmap(paddedWidth, screenHeight, Bitmap.Config.ARGB_8888)
                rawBitmap.copyPixelsFromBuffer(buffer)

                val cropped = if (paddedWidth != screenWidth) {
                    Bitmap.createBitmap(rawBitmap, 0, 0, screenWidth, screenHeight).also {
                        rawBitmap.recycle()
                    }
                } else {
                    rawBitmap
                }
                ScreenColorSampler.updateFrame(cropped)
            } catch (_: Exception) {
                // Ignore transient frame copy errors on rotation
            } finally {
                image.close()
            }
        }, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "VeloTransColorSamplerDisplay",
            screenWidth,
            screenHeight,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        TranslationRuntimeBus.update { it.copy(isColorSamplerActive = true) }
    }

    private fun stopCaptureInternal() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        runCatching { captureThread?.quitSafely() }
        captureThread = null
        captureHandler = null
        ScreenColorSampler.clearFrame()
        TranslationRuntimeBus.update { it.copy(isColorSamplerActive = false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopCaptureInternal()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val ACTION_STOP_CAPTURE = "com.velotrans.screentranslate.STOP_CAPTURE"
        private const val FRAME_INTERVAL_MS = 180L // ~5.5 FPS color sampling -> ultra-low battery impact

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_STOP_CAPTURE
            }
            runCatching { context.startService(intent) }
        }
    }
}
