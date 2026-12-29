package com.velotrans.screentranslate.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Lightweight, non-intrusive floating suggestion pill shown at the top of the screen when
 * the user opens an unselected app using a non-excluded foreign language.
 * - Matches VeloTrans's signature charcoal (#2B2B2B) + orange (#ED7326) smart-home palette.
 * - Uses FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL + WRAP_CONTENT so the rest of the screen
 *   remains 100% interactive with zero obstruction.
 * - Auto-dismisses cleanly after 9 seconds or whenever the user taps an action / switches apps.
 */
class ForeignAppSuggestController(
    private val context: Context,
    private val windowManager: WindowManager
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentView: View? = null
    @Volatile
    var showingForPackage: String? = null
        private set

    private val autoDismissRunnable = Runnable { dismiss() }

    fun show(
        packageName: String,
        appName: String,
        detectedLanguageName: String,
        targetLanguageName: String,
        topMarginPx: Int,
        onAccept: () -> Unit,
        onLater: () -> Unit,
        onNeverAskForApp: () -> Unit
    ) {
        mainHandler.post {
            if (showingForPackage == packageName && currentView?.isAttachedToWindow == true) {
                return@post
            }
            dismissSync()

            val density = context.resources.displayMetrics.density
            fun dp(v: Int): Int = (v * density).toInt()

            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                elevation = dp(10).toFloat()
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F4262628"))
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(1), Color.parseColor("#3DFFFFFF"))
                }
            }

            // Header row: Orange badge + Title/Subtitle + Close/Never button
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val badge = TextView(context).apply {
                text = "文A"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#ED7326"))
                    cornerRadius = dp(12).toFloat()
                }
            }
            headerRow.addView(badge, LinearLayout.LayoutParams(dp(34), dp(34)))

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, dp(8), 0)
            }
            val titleTv = TextView(context).apply {
                text = "Phát hiện $detectedLanguageName trên $appName"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val subTv = TextView(context).apply {
                text = "Bạn có muốn tự động dịch sang $targetLanguageName không?"
                setTextColor(Color.parseColor("#C8C8CE"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            textCol.addView(titleTv)
            textCol.addView(subTv)
            headerRow.addView(
                textCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            val closeBtn = TextView(context).apply {
                text = "✕"
                setTextColor(Color.parseColor("#B0B0B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                contentDescription = "Không hỏi lại"
                setOnClickListener {
                    dismissSync()
                    onNeverAskForApp()
                }
            }
            headerRow.addView(closeBtn, LinearLayout.LayoutParams(dp(30), dp(30)))

            root.addView(headerRow)

            // Action button row: [Để sau]  [Không hỏi lại]  [Dịch ngay]
            val actionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(10), 0, 0)
            }

            fun makePillButton(
                label: String,
                bgColor: Int,
                textColor: Int,
                bold: Boolean,
                onClick: () -> Unit
            ): TextView {
                return TextView(context).apply {
                    text = label
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(7), dp(14), dp(7))
                    background = GradientDrawable().apply {
                        setColor(bgColor)
                        cornerRadius = dp(18).toFloat()
                    }
                    setOnClickListener {
                        dismissSync()
                        onClick()
                    }
                }
            }

            val neverBtn = makePillButton(
                label = "Không hỏi lại",
                bgColor = Color.parseColor("#3A3A3E"),
                textColor = Color.parseColor("#CCCCCC"),
                bold = false,
                onClick = onNeverAskForApp
            )
            val laterBtn = makePillButton(
                label = "Để sau",
                bgColor = Color.parseColor("#3A3A3E"),
                textColor = Color.WHITE,
                bold = false,
                onClick = onLater
            )
            val acceptBtn = makePillButton(
                label = "Dịch ngay",
                bgColor = Color.parseColor("#ED7326"),
                textColor = Color.WHITE,
                bold = true,
                onClick = onAccept
            )

            actionRow.addView(
                neverBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            )
            actionRow.addView(
                laterBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            )
            actionRow.addView(
                acceptBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            root.addView(actionRow)

            // Outer wrapper provides clean horizontal margins
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
                addView(
                    root,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }

            fun buildParams(windowType: Int): WindowManager.LayoutParams {
                return WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = topMarginPx + dp(8)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }

            val added = runCatching {
                windowManager.addView(container, buildParams(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY))
                true
            }.getOrElse {
                if (Settings.canDrawOverlays(context)) {
                    runCatching {
                        windowManager.addView(container, buildParams(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY))
                        true
                    }.getOrDefault(false)
                } else {
                    false
                }
            }

            if (added) {
                currentView = container
                showingForPackage = packageName
                mainHandler.removeCallbacks(autoDismissRunnable)
                mainHandler.postDelayed(autoDismissRunnable, AUTO_DISMISS_MS)
            }
        }
    }

    fun dismiss() {
        mainHandler.post { dismissSync() }
    }

    private fun dismissSync() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        val view = currentView ?: return
        runCatching { windowManager.removeViewImmediate(view) }
        currentView = null
        showingForPackage = null
    }

    companion object {
        private const val AUTO_DISMISS_MS = 9500L
    }
}
