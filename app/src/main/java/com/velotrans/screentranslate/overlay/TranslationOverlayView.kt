package com.velotrans.screentranslate.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import kotlin.math.max
import kotlin.math.min

data class OverlayTextItem(
    val id: String,
    val bounds: Rect,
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

private data class PreparedDrawItem(
    val bgRect: RectF,
    val cornerRadius: Float,
    val bgColor: Int,
    val layout: StaticLayout,
    val drawX: Float,
    val drawY: Float
)

/**
 * 100% pass-through hardware-accelerated Canvas Overlay.
 * - Matches the exact background color behind every translated text block.
 * - Synchronizes translated font size tightly to the original bounding box & line count.
 * - Accepts zero touch events so the user interacts with underlying apps with zero obstruction.
 */
class TranslationOverlayView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private val minFontPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, 9.0f, context.resources.displayMetrics
    )
    private val maxFontPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, 26f, context.resources.displayMetrics
    )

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
    private var reversePreview: ReversePreviewBanner? = null
    private var fontScaleMultiplier: Float = 1.0f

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

        preparedItems = items.mapNotNull { item ->
            prepareItem(item, offsetX, offsetY)
        }
        invalidate()
    }

    fun clearAll() {
        if (preparedItems.isEmpty() && reversePreview == null) return
        preparedItems = emptyList()
        reversePreview = null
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

        val padX = 1.0f * density
        val padY = 0.5f * density
        val bgRect = RectF(
            localLeft - padX,
            localTop - padY,
            localLeft + boxWidth + padX,
            localTop + boxHeight + padY
        )

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = item.textColor
            typeface = if (item.isBoldHint) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        val availWidth = max(12, boxWidth)
        val availHeight = max(12, (boxHeight * 1.04f).toInt())

        val targetSizePx = (item.estimatedTextSizePx * fontScaleMultiplier)
            .coerceIn(minFontPx, maxFontPx)

        val fittedLayout = buildFittedLayout(
            text = item.translatedText,
            paint = paint,
            maxWidthPx = availWidth,
            maxHeightPx = availHeight,
            preferredSizePx = targetSizePx,
            alignment = item.alignment,
            preferSingleLine = item.isSingleLineHint
        )

        val verticalOffset = if (item.isSingleLineHint) {
            ((boxHeight - fittedLayout.height) / 2f).coerceAtLeast(0f)
        } else {
            ((boxHeight - fittedLayout.height) / 2f).coerceIn(0f, 3f * density)
        }

        return PreparedDrawItem(
            bgRect = bgRect,
            cornerRadius = min(3f * density, boxHeight * 0.14f),
            bgColor = item.backgroundColor,
            layout = fittedLayout,
            drawX = localLeft,
            drawY = localTop + verticalOffset
        )
    }

    private fun buildFittedLayout(
        text: String,
        paint: TextPaint,
        maxWidthPx: Int,
        maxHeightPx: Int,
        preferredSizePx: Float,
        alignment: Layout.Alignment,
        preferSingleLine: Boolean
    ): StaticLayout {
        // Fast check at exact synchronized size
        paint.textSize = preferredSizePx
        val initial = createStaticLayout(text, paint, maxWidthPx, alignment, maxLines = if (preferSingleLine) 1 else 20)
        if (initial.height <= maxHeightPx && (!preferSingleLine || paint.measureText(text) <= maxWidthPx * 1.03f)) {
            return initial
        }

        // Smooth binary search down to keep text synchronized and completely unclipped inside bounds
        var low = minFontPx
        var high = preferredSizePx
        var bestLayout = initial

        // Allow multi-line wrap if translated single-line phrase is significantly longer & box has room
        val allowTwoLines = preferSingleLine && maxHeightPx >= minFontPx * 2.2f
        val maxLines = when {
            !preferSingleLine -> 24
            allowTwoLines -> 2
            else -> 1
        }

        repeat(6) {
            val mid = (low + high) / 2f
            paint.textSize = mid
            val candidate = createStaticLayout(text, paint, maxWidthPx, alignment, maxLines = maxLines)
            val fitsHeight = candidate.height <= maxHeightPx
            val fitsWidth = if (maxLines == 1) {
                paint.measureText(text) <= maxWidthPx * 1.02f
            } else {
                candidate.lineCount <= maxLines && fitsHeight
            }

            if (fitsHeight && fitsWidth) {
                bestLayout = candidate
                low = mid
            } else {
                high = mid
            }
        }

        // Final safeguard with ellipsis if still slightly too tall at minFontPx
        if (bestLayout.height > maxHeightPx) {
            paint.textSize = low
            val safeLines = max(1, (maxHeightPx / (low * 1.2f)).toInt())
            bestLayout = createStaticLayout(
                text = text,
                paint = paint,
                widthPx = maxWidthPx,
                alignment = alignment,
                maxLines = safeLines,
                ellipsize = true
            )
        }
        return bestLayout
    }

    private fun createStaticLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int,
        ellipsize: Boolean = false
    ): StaticLayout {
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, widthPx))
            .setAlignment(alignment)
            .setLineSpacing(0f, 1.05f)
            .setIncludePad(false)
            .setMaxLines(maxLines)
        if (ellipsize) {
            builder.setEllipsize(TextUtils.TruncateAt.END)
        }
        return builder.build()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        for (item in preparedItems) {
            bgPaint.color = item.bgColor
            canvas.drawRoundRect(item.bgRect, item.cornerRadius, item.cornerRadius, bgPaint)

            canvas.save()
            canvas.translate(item.drawX, item.drawY)
            item.layout.draw(canvas)
            canvas.restore()
        }

        // Draw non-obstructive floating reverse-translation preview above active chat EditText
        reversePreview?.let { banner ->
            drawReversePreviewBanner(canvas, banner)
        }
    }

    private fun drawReversePreviewBanner(canvas: Canvas, banner: ReversePreviewBanner) {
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
            .setMaxLines(3)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()

        val bannerHeight = max(34f * density, textLayout.height + innerPadV * 2)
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

        // Reverse translated text
        val textX = badgeRect.right + 8f * density
        val textY = bannerTop + (bannerHeight - textLayout.height) / 2f
        canvas.save()
        canvas.translate(textX, textY)
        textLayout.draw(canvas)
        canvas.restore()
    }
}
