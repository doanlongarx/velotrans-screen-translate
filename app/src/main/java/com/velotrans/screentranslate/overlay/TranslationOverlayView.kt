package com.velotrans.screentranslate.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class OverlayTextItem(
    val id: String,
    val bounds: Rect,
    val viewportClip: Rect? = null,
    val isPinned: Boolean = false,
    val originalText: String,
    val translatedText: String,
    val backgroundColor: Int,
    val textColor: Int,
    val estimatedTextSizePx: Float,
    val isSingleLineHint: Boolean,
    val isBoldHint: Boolean = false,
    val alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL
)

data class ReversePreviewBanner(
    val anchorBounds: Rect,
    val directionLabel: String,
    val reverseTranslatedText: String
)

internal enum class MarqueeMode {
    NONE,
    HORIZONTAL,
    VERTICAL
}

/**
 * Pure, testable marquee scroll offset calculator:
 * - Pauses briefly at the start so the user reads the beginning naturally.
 * - Glides continuously at a comfortable reading speed and loops seamlessly using a twin copy.
 */
internal object MarqueeAnimator {
    const val HORIZONTAL_PAUSE_MS = 1100L
    const val VERTICAL_PAUSE_MS = 1350L

    fun computeOffset(
        elapsedMs: Long,
        cycleDistancePx: Float,
        speedPxPerSec: Float,
        pauseMs: Long
    ): Float {
        if (cycleDistancePx <= 0f || speedPxPerSec <= 0f || elapsedMs <= 0L) return 0f
        val scrollDurationMs = ((cycleDistancePx / speedPxPerSec) * 1000f).toLong().coerceAtLeast(1L)
        val totalPeriodMs = pauseMs + scrollDurationMs
        val posInPeriod = elapsedMs % totalPeriodMs
        if (posInPeriod <= pauseMs) return 0f
        val movingMs = posInPeriod - pauseMs
        return ((movingMs / 1000f) * speedPxPerSec).coerceIn(0f, cycleDistancePx)
    }
}

private data class PreparedDrawItem(
    val marqueeKey: String,
    val isPinned: Boolean,
    val bgRect: RectF,
    val clipRect: RectF,
    val viewportClipRect: RectF?,
    val cornerRadius: Float,
    val bgColor: Int,
    val marqueeMode: MarqueeMode,
    val layout: StaticLayout?,
    val drawX: Float,
    val drawY: Float,
    // Horizontal marquee fields
    val singleLineText: String = "",
    val singleLinePaint: TextPaint? = null,
    val baselineY: Float = 0f,
    val marqueeCyclePx: Float = 0f,
    val marqueeSpeedPxPerSec: Float = 0f
)

/**
 * 100% pass-through hardware-accelerated Canvas Overlay.
 * - Matches the exact background color behind every translated text block.
 * - Synchronizes translated font size tightly to the original bounding box & line count.
 * - Never truncates overflowing text with "...": smoothly scrolls (horizontal or vertical marquee)
 *   inside the clipped bounds at 60 FPS, while consuming 0% CPU when all text fits statically.
 */
class TranslationOverlayView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private val minFontPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, 9.5f, context.resources.displayMetrics
    )
    private val maxFontPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, 26f, context.resources.displayMetrics
    )

    private val horizontalMarqueeSpeedPxPerSec = 36f * density
    private val verticalMarqueeSpeedPxPerSec = 20f * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val previewBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(238, 43, 43, 43)
    }

    private val previewAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(237, 115, 38)
    }

    private val previewLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * density
        typeface = Typeface.DEFAULT_BOLD
    }

    private val previewTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13.5f * density
        typeface = Typeface.DEFAULT
    }

    private var preparedItems: List<PreparedDrawItem> = emptyList()
    private var hasActiveMarquee: Boolean = false
    private var reversePreview: ReversePreviewBanner? = null
    private var fontScaleMultiplier: Float = 1.0f

    // Real-time GPU scroll offset applied instantaneously (< 0.1ms) from live TYPE_VIEW_SCROLLED deltas
    // before Chromium/Android finishes flushing updated Accessibility node bounds!
    @Volatile
    var liveScrollShiftX: Float = 0f
        private set
    @Volatile
    var liveScrollShiftY: Float = 0f
        private set

    private val shiftedBgRect = RectF()
    private val shiftedClipRect = RectF()

    // Preserves smooth continuous marquee phase across rapid FAST_REPAINT coordinate refreshes
    private val marqueeStartTimes = HashMap<String, Long>(32)

    // Cached screen coordinates of this overlay view (handles status bar / cutout offset cleanly)
    private val viewLocationOnScreen = IntArray(2)

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun updateContent(
        items: List<OverlayTextItem>,
        fontScalePercent: Int,
        reverseBanner: ReversePreviewBanner?
    ) {
        fontScaleMultiplier = (fontScalePercent.coerceIn(80, 120)) / 100f
        reversePreview = reverseBanner

        if (isAttachedToWindow) {
            getLocationOnScreen(viewLocationOnScreen)
        } else {
            viewLocationOnScreen[0] = 0
            viewLocationOnScreen[1] = 0
        }

        val offsetX = viewLocationOnScreen[0]
        val offsetY = viewLocationOnScreen[1]

        val nextPrepared = items.mapNotNull { item ->
            prepareItem(item, offsetX, offsetY)
        }

        val nowMs = SystemClock.uptimeMillis()
        val activeMarqueeKeys = HashSet<String>(nextPrepared.size)
        var anyMarquee = false
        for (p in nextPrepared) {
            if (p.marqueeMode != MarqueeMode.NONE) {
                anyMarquee = true
                activeMarqueeKeys.add(p.marqueeKey)
                marqueeStartTimes.putIfAbsent(p.marqueeKey, nowMs)
            }
        }
        // Prune timers for texts that scrolled off screen
        marqueeStartTimes.keys.retainAll(activeMarqueeKeys)

        preparedItems = nextPrepared
        hasActiveMarquee = anyMarquee
        liveScrollShiftX = 0f
        liveScrollShiftY = 0f
        invalidate()
    }

    /**
     * Instantly shifts all scrolling (non-pinned) translated items on the GPU canvas (< 0.1ms)
     * in exact 1:1 sync with incoming live scroll deltas (e.g. Opera/Chrome/RecyclerView) so
     * translated text glides seamlessly over original text with ZERO lag!
     */
    fun applyLiveScrollDelta(deltaX: Float, deltaY: Float) {
        if (preparedItems.isEmpty()) return
        if (deltaX == 0f && deltaY == 0f) return
        liveScrollShiftX -= deltaX
        liveScrollShiftY -= deltaY
        invalidate()
    }

    fun clearAll() {
        if (preparedItems.isEmpty() && reversePreview == null) return
        preparedItems = emptyList()
        hasActiveMarquee = false
        reversePreview = null
        liveScrollShiftX = 0f
        liveScrollShiftY = 0f
        marqueeStartTimes.clear()
        invalidate()
    }

    private fun prepareItem(
        item: OverlayTextItem,
        offsetX: Int,
        offsetY: Int
    ): PreparedDrawItem? {
        val localLeft = (item.bounds.left - offsetX).toFloat()
        val localTop = (item.bounds.top - offsetY).toFloat()
        val boxWidth = item.bounds.width()
        val boxHeight = item.bounds.height()

        if (boxWidth < (6 * density) || boxHeight < (6 * density)) return null

        // Slightly generous opaque padding ensures zero original glyph edges leak during fast scrolling,
        // while strictly intersecting with viewportClip so nothing ever spills over browser URL/nav bars!
        val padX = 2.0f * density
        val padY = 1.5f * density
        val bgRect = RectF(
            localLeft - padX,
            localTop - padY,
            localLeft + boxWidth + padX,
            localTop + boxHeight + padY
        )
        val clipRect = RectF(
            localLeft,
            localTop - padY,
            localLeft + boxWidth,
            localTop + boxHeight + padY
        )

        val vp = item.viewportClip
        val viewportClipRect: RectF? = if (vp != null) {
            RectF(
                (vp.left - offsetX).toFloat(),
                (vp.top - offsetY).toFloat(),
                (vp.right - offsetX).toFloat(),
                (vp.bottom - offsetY).toFloat()
            )
        } else {
            null
        }
        if (viewportClipRect != null) {
            // Check intersection at anchor position without shrinking stored bgRect/clipRect,
            // because onDraw clips dynamically against viewportClipRect after applying liveScrollShiftY!
            if (!RectF.intersects(bgRect, viewportClipRect)) return null
        }

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = item.textColor
            typeface = if (item.isBoldHint) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        val availWidth = max(12, boxWidth)
        val availHeight = max(12, (boxHeight * 1.04f).toInt())

        val targetSizePx = (item.estimatedTextSizePx * fontScaleMultiplier)
            .coerceIn(minFontPx, maxFontPx)

        // Maintain comfortable readable size before engaging marquee instead of squashing text tiny
        val comfortableMinPx = max(minFontPx, targetSizePx * 0.80f)
        val cornerRadius = min(3f * density, boxHeight * 0.14f)

        // 1. Try fitting cleanly at exact targetSizePx (zero shrinking, zero marquee)
        paint.textSize = targetSizePx
        if (item.isSingleLineHint) {
            val measured = paint.measureText(item.translatedText)
            val singleLayout = createStaticLayout(item.translatedText, paint, availWidth, item.alignment, maxLines = 1)
            if (measured <= availWidth * 1.02f && singleLayout.height <= availHeight) {
                val verticalOffset = ((boxHeight - singleLayout.height) / 2f).coerceAtLeast(0f)
                return PreparedDrawItem(
                    marqueeKey = item.translatedText,
                    isPinned = item.isPinned,
                    bgRect = bgRect,
                    clipRect = clipRect,
                    viewportClipRect = viewportClipRect,
                    cornerRadius = cornerRadius,
                    bgColor = item.backgroundColor,
                    marqueeMode = MarqueeMode.NONE,
                    layout = singleLayout,
                    drawX = localLeft,
                    drawY = localTop + verticalOffset
                )
            }

            // Try gentle shrink down to comfortableMinPx (1 line, or 2 lines if box is tall enough)
            val allowTwoLines = availHeight >= comfortableMinPx * 2.25f
            val candidateMaxLines = if (allowTwoLines) 2 else 1
            val fitted = tryFitWithinRange(
                text = item.translatedText,
                paint = paint,
                maxWidthPx = availWidth,
                maxHeightPx = availHeight,
                minSizePx = comfortableMinPx,
                maxSizePx = targetSizePx,
                alignment = item.alignment,
                maxLines = candidateMaxLines
            )
            if (fitted != null) {
                val verticalOffset = ((boxHeight - fitted.height) / 2f).coerceAtLeast(0f)
                return PreparedDrawItem(
                    marqueeKey = item.translatedText,
                    isPinned = item.isPinned,
                    bgRect = bgRect,
                    clipRect = clipRect,
                    viewportClipRect = viewportClipRect,
                    cornerRadius = cornerRadius,
                    bgColor = item.backgroundColor,
                    marqueeMode = MarqueeMode.NONE,
                    layout = fitted,
                    drawX = localLeft,
                    drawY = localTop + verticalOffset
                )
            }

            // Still too long -> smooth HORIZONTAL MARQUEE (no "..." ellipsis!)
            return buildHorizontalMarqueeItem(
                text = item.translatedText,
                isPinned = item.isPinned,
                paint = paint,
                preferredSizePx = targetSizePx,
                bgRect = bgRect,
                clipRect = clipRect,
                viewportClipRect = viewportClipRect,
                cornerRadius = cornerRadius,
                bgColor = item.backgroundColor,
                localLeft = localLeft,
                localTop = localTop,
                boxWidth = boxWidth,
                boxHeight = boxHeight
            )
        } else {
            // Multi-line block: try exact size first with unlimited lines (never ellipsize!)
            val initial = createStaticLayout(item.translatedText, paint, availWidth, item.alignment, maxLines = Int.MAX_VALUE)
            if (initial.height <= availHeight) {
                val verticalOffset = ((boxHeight - initial.height) / 2f).coerceIn(0f, 3f * density)
                return PreparedDrawItem(
                    marqueeKey = item.translatedText,
                    isPinned = item.isPinned,
                    bgRect = bgRect,
                    clipRect = clipRect,
                    viewportClipRect = viewportClipRect,
                    cornerRadius = cornerRadius,
                    bgColor = item.backgroundColor,
                    marqueeMode = MarqueeMode.NONE,
                    layout = initial,
                    drawX = localLeft,
                    drawY = localTop + verticalOffset
                )
            }

            // Try gentle shrink down to comfortableMinPx
            val fitted = tryFitWithinRange(
                text = item.translatedText,
                paint = paint,
                maxWidthPx = availWidth,
                maxHeightPx = availHeight,
                minSizePx = comfortableMinPx,
                maxSizePx = targetSizePx,
                alignment = item.alignment,
                maxLines = Int.MAX_VALUE
            )
            if (fitted != null) {
                val verticalOffset = ((boxHeight - fitted.height) / 2f).coerceIn(0f, 3f * density)
                return PreparedDrawItem(
                    marqueeKey = item.translatedText,
                    isPinned = item.isPinned,
                    bgRect = bgRect,
                    clipRect = clipRect,
                    viewportClipRect = viewportClipRect,
                    cornerRadius = cornerRadius,
                    bgColor = item.backgroundColor,
                    marqueeMode = MarqueeMode.NONE,
                    layout = fitted,
                    drawX = localLeft,
                    drawY = localTop + verticalOffset
                )
            }

            // Multi-line text still exceeds box height -> choose Horizontal marquee if box is 1-line shallow,
            // or smooth VERTICAL marquee if box has multi-line height (NEVER use "..."!)
            val comfortableSize = max(minFontPx, targetSizePx * 0.88f)
            if (availHeight < comfortableSize * 2.0f) {
                return buildHorizontalMarqueeItem(
                    text = item.translatedText,
                    isPinned = item.isPinned,
                    paint = paint,
                    preferredSizePx = targetSizePx,
                    bgRect = bgRect,
                    clipRect = clipRect,
                    viewportClipRect = viewportClipRect,
                    cornerRadius = cornerRadius,
                    bgColor = item.backgroundColor,
                    localLeft = localLeft,
                    localTop = localTop,
                    boxWidth = boxWidth,
                    boxHeight = boxHeight
                )
            }

            paint.textSize = comfortableSize
            val fullLayout = createStaticLayout(
                text = item.translatedText,
                paint = paint,
                widthPx = availWidth,
                alignment = item.alignment,
                maxLines = Int.MAX_VALUE
            )
            val gapY = max(20f * density, boxHeight * 0.30f)
            val cyclePy = fullLayout.height + gapY

            return PreparedDrawItem(
                marqueeKey = item.translatedText,
                isPinned = item.isPinned,
                bgRect = bgRect,
                clipRect = clipRect,
                viewportClipRect = viewportClipRect,
                cornerRadius = cornerRadius,
                bgColor = item.backgroundColor,
                marqueeMode = MarqueeMode.VERTICAL,
                layout = fullLayout,
                drawX = localLeft,
                drawY = localTop,
                marqueeCyclePx = cyclePy,
                marqueeSpeedPxPerSec = verticalMarqueeSpeedPxPerSec
            )
        }
    }

    private fun buildHorizontalMarqueeItem(
        text: String,
        isPinned: Boolean,
        paint: TextPaint,
        preferredSizePx: Float,
        bgRect: RectF,
        clipRect: RectF,
        viewportClipRect: RectF?,
        cornerRadius: Float,
        bgColor: Int,
        localLeft: Float,
        localTop: Float,
        boxWidth: Int,
        boxHeight: Int
    ): PreparedDrawItem {
        val singleLine = text.replace(Regex("\\s+"), " ").trim()
        // Keep crisp readable size that comfortably fits box height vertically
        val maxVerticalSize = max(minFontPx, boxHeight * 0.72f)
        val marqueeSize = preferredSizePx.coerceIn(minFontPx, maxVerticalSize)
        val marqueePaint = TextPaint(paint).apply {
            textSize = marqueeSize
        }
        val textWidth = marqueePaint.measureText(singleLine)
        val gapPx = max(34f * density, boxWidth * 0.30f)
        val cyclePx = textWidth + gapPx

        val fm = marqueePaint.fontMetrics
        val baselineY = localTop + (boxHeight - (fm.descent - fm.ascent)) / 2f - fm.ascent

        return PreparedDrawItem(
            marqueeKey = singleLine,
            isPinned = isPinned,
            bgRect = bgRect,
            clipRect = clipRect,
            viewportClipRect = viewportClipRect,
            cornerRadius = cornerRadius,
            bgColor = bgColor,
            marqueeMode = MarqueeMode.HORIZONTAL,
            layout = null,
            drawX = localLeft,
            drawY = localTop,
            singleLineText = singleLine,
            singleLinePaint = marqueePaint,
            baselineY = baselineY,
            marqueeCyclePx = cyclePx,
            marqueeSpeedPxPerSec = horizontalMarqueeSpeedPxPerSec
        )
    }

    private fun tryFitWithinRange(
        text: String,
        paint: TextPaint,
        maxWidthPx: Int,
        maxHeightPx: Int,
        minSizePx: Float,
        maxSizePx: Float,
        alignment: Layout.Alignment,
        maxLines: Int
    ): StaticLayout? {
        // Quick lower-bound feasibility check at minSizePx
        paint.textSize = minSizePx
        val atMin = createStaticLayout(text, paint, maxWidthPx, alignment, maxLines = maxLines)
        val fitsAtMin = atMin.height <= maxHeightPx &&
            (maxLines > 1 || paint.measureText(text) <= maxWidthPx * 1.02f)
        if (!fitsAtMin) return null

        var low = minSizePx
        var high = maxSizePx
        var best = atMin

        repeat(5) {
            val mid = (low + high) / 2f
            paint.textSize = mid
            val candidate = createStaticLayout(text, paint, maxWidthPx, alignment, maxLines = maxLines)
            val fits = candidate.height <= maxHeightPx &&
                (maxLines > 1 || paint.measureText(text) <= maxWidthPx * 1.02f)
            if (fits) {
                best = candidate
                low = mid
            } else {
                high = mid
            }
        }
        return best
    }

    private fun createStaticLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int
    ): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, widthPx))
            .setAlignment(alignment)
            .setLineSpacing(0f, 1.05f)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .build()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val nowMs = if (hasActiveMarquee) SystemClock.uptimeMillis() else 0L

        val isActivelyShifting = !preparedItems.isEmpty() && (kotlin.math.abs(liveScrollShiftY) > 4f || kotlin.math.abs(liveScrollShiftX) > 4f)
        val scrollExtraPadY = if (isActivelyShifting) 4.5f * density else 0f

        for (item in preparedItems) {
            val sx = if (item.isPinned) 0f else liveScrollShiftX
            val sy = if (item.isPinned) 0f else liveScrollShiftY

            shiftedBgRect.set(item.bgRect)
            shiftedBgRect.offset(sx, sy)
            if (!item.isPinned && scrollExtraPadY > 0f) {
                shiftedBgRect.top -= scrollExtraPadY
                shiftedBgRect.bottom += scrollExtraPadY
            }
            shiftedClipRect.set(item.clipRect)
            shiftedClipRect.offset(sx, sy)

            val vp = item.viewportClipRect
            if (vp != null) {
                if (!shiftedBgRect.intersect(vp)) continue
                if (!shiftedClipRect.intersect(vp)) continue
                if (shiftedClipRect.height() < 2f * density || shiftedClipRect.width() < 4f * density) continue
            }

            bgPaint.color = item.bgColor
            canvas.drawRoundRect(shiftedBgRect, item.cornerRadius, item.cornerRadius, bgPaint)

            canvas.save()
            canvas.clipRect(shiftedClipRect)

            val effDrawX = item.drawX + sx
            val effDrawY = item.drawY + sy

            when (item.marqueeMode) {
                MarqueeMode.NONE -> {
                    item.layout?.let { layout ->
                        canvas.translate(effDrawX, effDrawY)
                        layout.draw(canvas)
                    }
                }

                MarqueeMode.HORIZONTAL -> {
                    val p = item.singleLinePaint
                    if (p != null) {
                        val startMs = marqueeStartTimes[item.marqueeKey] ?: nowMs
                        val offset = MarqueeAnimator.computeOffset(
                            elapsedMs = (nowMs - startMs).coerceAtLeast(0L),
                            cycleDistancePx = item.marqueeCyclePx,
                            speedPxPerSec = item.marqueeSpeedPxPerSec,
                            pauseMs = MarqueeAnimator.HORIZONTAL_PAUSE_MS
                        )
                        val x1 = effDrawX - offset
                        val effBaseY = item.baselineY + sy
                        canvas.drawText(item.singleLineText, x1, effBaseY, p)
                        val x2 = x1 + item.marqueeCyclePx
                        if (x2 < shiftedClipRect.right + 4f) {
                            canvas.drawText(item.singleLineText, x2, effBaseY, p)
                        }
                    }
                }

                MarqueeMode.VERTICAL -> {
                    val layout = item.layout
                    if (layout != null) {
                        val startMs = marqueeStartTimes[item.marqueeKey] ?: nowMs
                        val offset = MarqueeAnimator.computeOffset(
                            elapsedMs = (nowMs - startMs).coerceAtLeast(0L),
                            cycleDistancePx = item.marqueeCyclePx,
                            speedPxPerSec = item.marqueeSpeedPxPerSec,
                            pauseMs = MarqueeAnimator.VERTICAL_PAUSE_MS
                        )
                        val y1 = effDrawY - offset
                        canvas.save()
                        canvas.translate(effDrawX, y1)
                        layout.draw(canvas)
                        canvas.restore()

                        val y2 = y1 + item.marqueeCyclePx
                        if (y2 < shiftedClipRect.bottom + 4f) {
                            canvas.save()
                            canvas.translate(effDrawX, y2)
                            layout.draw(canvas)
                            canvas.restore()
                        }
                    }
                }
            }

            canvas.restore()
        }

        // Draw non-obstructive floating reverse-translation preview above active chat EditText
        reversePreview?.let { banner ->
            drawReversePreviewBanner(canvas, banner, nowMs)
        }

        // Drive smooth 60 FPS animation ONLY while at least one marquee item is active on screen
        if (hasActiveMarquee && isAttachedToWindow && visibility == VISIBLE) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawReversePreviewBanner(canvas: Canvas, banner: ReversePreviewBanner, nowMs: Long) {
        val offsetY = viewLocationOnScreen[1]

        val marginH = 12f * density
        val maxBannerWidth = (width - marginH * 2).coerceAtLeast(120f * density)
        val innerPadH = 12f * density
        val innerPadV = 8f * density
        val badgeText = banner.directionLabel
        val badgeWidth = previewLabelPaint.measureText(badgeText) + 14f * density

        val textAreaWidth = (maxBannerWidth - innerPadH * 2 - badgeWidth - 8f * density).toInt().coerceAtLeast(60)
        val textLayout = StaticLayout.Builder.obtain(
            banner.reverseTranslatedText,
            0,
            banner.reverseTranslatedText.length,
            previewTextPaint,
            textAreaWidth
        )
            .setMaxLines(Int.MAX_VALUE)
            .setIncludePad(false)
            .build()

        val maxBannerTextHeight = ceil(previewTextPaint.textSize * 3.8f).toInt()
        val visibleTextHeight = min(textLayout.height, maxBannerTextHeight)
        val bannerHeight = max(34f * density, visibleTextHeight + innerPadV * 2)
        val anchorTop = (banner.anchorBounds.top - offsetY).toFloat()
        val bannerBottom = (anchorTop - 8f * density).coerceIn(bannerHeight + 24f * density, height - 16f * density)
        val bannerTop = bannerBottom - bannerHeight
        val bannerLeft = marginH
        val bannerRight = width - marginH

        val cardRect = RectF(bannerLeft, bannerTop, bannerRight, bannerBottom)
        canvas.drawRoundRect(cardRect, 18f * density, 18f * density, previewBgPaint)

        // Orange direction pill on the left
        val badgeHeight = 20f * density
        val badgeTop = bannerTop + (bannerHeight - badgeHeight) / 2f
        val badgeRect = RectF(
            bannerLeft + innerPadH,
            badgeTop,
            bannerLeft + innerPadH + badgeWidth,
            badgeTop + badgeHeight
        )
        canvas.drawRoundRect(badgeRect, 10f * density, 10f * density, previewAccentPaint)
        val badgeTextY = badgeTop + badgeHeight / 2f - (previewLabelPaint.descent() + previewLabelPaint.ascent()) / 2f
        canvas.drawText(badgeText, badgeRect.left + 7f * density, badgeTextY, previewLabelPaint)

        // Reverse translated text (auto-scrolls vertically if longer than 3 lines, no "...")
        val textX = badgeRect.right + 8f * density
        val textTop = bannerTop + (bannerHeight - visibleTextHeight) / 2f
        val textClip = RectF(textX, textTop, bannerRight - innerPadH, textTop + visibleTextHeight)

        canvas.save()
        canvas.clipRect(textClip)
        if (textLayout.height > visibleTextHeight) {
            val key = "rev_${banner.reverseTranslatedText}"
            val currentNow = if (nowMs > 0L) nowMs else SystemClock.uptimeMillis()
            val startMs = marqueeStartTimes.getOrPut(key) { currentNow }
            val cyclePy = textLayout.height + 18f * density
            val scrollY = MarqueeAnimator.computeOffset(
                elapsedMs = (currentNow - startMs).coerceAtLeast(0L),
                cycleDistancePx = cyclePy,
                speedPxPerSec = verticalMarqueeSpeedPxPerSec,
                pauseMs = MarqueeAnimator.VERTICAL_PAUSE_MS
            )
            canvas.save()
            canvas.translate(textX, textTop - scrollY)
            textLayout.draw(canvas)
            canvas.restore()

            val y2 = textTop - scrollY + cyclePy
            if (y2 < textClip.bottom + 4f) {
                canvas.save()
                canvas.translate(textX, y2)
                textLayout.draw(canvas)
                canvas.restore()
            }
            if (isAttachedToWindow && visibility == VISIBLE) {
                postInvalidateOnAnimation()
            }
        } else {
            canvas.translate(textX, textTop)
            textLayout.draw(canvas)
        }
        canvas.restore()
    }
}
