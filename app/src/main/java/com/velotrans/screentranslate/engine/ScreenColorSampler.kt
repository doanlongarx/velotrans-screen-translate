package com.velotrans.screentranslate.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class SampledVisualStyle(
    val backgroundColor: Int,
    val textColor: Int,
    val fromLivePixels: Boolean
)

data class OcrTextBlock(
    val text: String,
    val bounds: Rect
)

/**
 * Holds the latest live screen frame from MediaProjection (when granted) to:
 * 1. Sample exact pixel-accurate background color & foreground text color around every translated text box.
 * 2. Run on-device ML Kit OCR fallback on games, images, comics, or canvas-drawn apps.
 */
object ScreenColorSampler {

    private val latestFrameRef = AtomicReference<Bitmap?>(null)
    @Volatile
    private var lastFrameTimestampMs: Long = 0L

    private val latinRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val chineseRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    private val japaneseRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }
    private val koreanRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    fun updateFrame(bitmap: Bitmap) {
        val old = latestFrameRef.getAndSet(bitmap)
        lastFrameTimestampMs = System.currentTimeMillis()
        if (old != null && old !== bitmap && !old.isRecycled) {
            // Let GC recycle safely without racing concurrent readers
        }
    }

    fun clearFrame() {
        latestFrameRef.set(null)
        lastFrameTimestampMs = 0L
    }

    fun hasFreshFrame(maxAgeMs: Long = 3500L): Boolean {
        val bmp = latestFrameRef.get() ?: return false
        return !bmp.isRecycled && (System.currentTimeMillis() - lastFrameTimestampMs) <= maxAgeMs
    }

    /**
     * Samples border pixels immediately surrounding [bounds] to find the exact dominant background color,
     * and inspects contrasting interior pixels to match the original text color.
     */
    fun sampleStyle(bounds: Rect, isSystemDarkMode: Boolean): SampledVisualStyle {
        val bmp = latestFrameRef.get()
        if (bmp == null || bmp.isRecycled || bounds.width() <= 0 || bounds.height() <= 0) {
            return fallbackStyle(isSystemDarkMode)
        }

        return try {
            val w = bmp.width
            val h = bmp.height
            val left = bounds.left.coerceIn(0, w - 1)
            val right = bounds.right.coerceIn(0, w - 1)
            val top = bounds.top.coerceIn(0, h - 1)
            val bottom = bounds.bottom.coerceIn(0, h - 1)

            // Collect border samples 4px outside the text box perimeter so we sample the app's
            // TRUE underlying surface color (not our own overlay fill or edge anti-aliased glyph pixels)
            val outerTop = max(0, top - 4)
            val outerBottom = min(h - 1, bottom + 4)
            val outerLeft = max(0, left - 4)
            val outerRight = min(w - 1, right + 4)

            val bucketCounts = HashMap<Int, Int>(32)
            val bucketExact = HashMap<Int, Int>(32)

            val stepX = max(1, (outerRight - outerLeft) / 14)
            var x = outerLeft
            while (x <= outerRight) {
                recordSample(bmp.getPixel(x, outerTop), bucketCounts, bucketExact)
                recordSample(bmp.getPixel(x, outerBottom), bucketCounts, bucketExact)
                x += stepX
            }

            val stepY = max(1, (outerBottom - outerTop) / 8)
            var y = outerTop
            while (y <= outerBottom) {
                recordSample(bmp.getPixel(outerLeft, y), bucketCounts, bucketExact)
                recordSample(bmp.getPixel(outerRight, y), bucketCounts, bucketExact)
                y += stepY
            }

            val dominantBucket = bucketCounts.maxByOrNull { it.value }?.key
                ?: return fallbackStyle(isSystemDarkMode)

            // Ensure fully opaque overlay background so original glyphs underneath are completely hidden
            val bgColor = (bucketExact[dominantBucket] ?: Color.WHITE) or (0xFF shl 24)

            // Sample interior pixels to pick the strongest contrasting foreground ink color
            val bgLum = relativeLuminance(bgColor)
            var bestTextColor = defaultContrastTextColor(bgColor)
            var maxLumDiff = 0.0

            val innerStepX = max(1, (right - left) / 10)
            val innerStepY = max(1, (bottom - top) / 5)
            var iy = top + innerStepY / 2
            while (iy < bottom) {
                var ix = left + innerStepX / 2
                while (ix < right) {
                    val pixel = bmp.getPixel(ix, iy) or (0xFF shl 24)
                    val diff = abs(relativeLuminance(pixel) - bgLum)
                    if (diff > maxLumDiff) {
                        maxLumDiff = diff
                        bestTextColor = pixel
                    }
                    ix += innerStepX
                }
                iy += innerStepY
            }

            // Require strong readability contrast (>= 0.42) so text is always sharp and comfortable
            val finalTextColor = if (maxLumDiff >= 0.42) {
                bestTextColor
            } else {
                defaultContrastTextColor(bgColor)
            }

            SampledVisualStyle(
                backgroundColor = bgColor,
                textColor = finalTextColor,
                fromLivePixels = true
            )
        } catch (_: Exception) {
            fallbackStyle(isSystemDarkMode)
        }
    }

    /**
     * Runs on-device ML Kit OCR on the current captured screen frame (used as fallback when
     * Accessibility nodes have no readable text, e.g., games, WebViews, comics, or images).
     */
    suspend fun recognizeTextFromLatestFrame(preferredSourceLang: String): List<OcrTextBlock> {
        val bmp = latestFrameRef.get() ?: return emptyList()
        if (bmp.isRecycled) return emptyList()

        val recognizer = when (preferredSourceLang) {
            TranslateLanguage.CHINESE, "zh-TW", "yue" -> chineseRecognizer
            TranslateLanguage.JAPANESE -> japaneseRecognizer
            TranslateLanguage.KOREAN -> koreanRecognizer
            else -> latinRecognizer
        }

        return try {
            val image = InputImage.fromBitmap(bmp, 0)
            val visionText = recognizer.process(image).await()
            val blocks = ArrayList<OcrTextBlock>(32)
            for (block in visionText.textBlocks) {
                val rect = block.boundingBox ?: continue
                val txt = block.text.trim()
                if (txt.isNotEmpty() && rect.width() > 8 && rect.height() > 8) {
                    blocks.add(OcrTextBlock(text = txt, bounds = rect))
                }
            }
            blocks
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun recordSample(
        pixel: Int,
        counts: HashMap<Int, Int>,
        exact: HashMap<Int, Int>
    ) {
        // Quantize to 5-bit per channel so subtle JPEG/surface noise clusters cleanly
        val r = (Color.red(pixel) shr 3)
        val g = (Color.green(pixel) shr 3)
        val b = (Color.blue(pixel) shr 3)
        val key = (r shl 10) or (g shl 5) or b
        counts[key] = (counts[key] ?: 0) + 1
        if (!exact.containsKey(key)) {
            exact[key] = pixel
        }
    }

    fun relativeLuminance(color: Int): Double {
        val r = Color.red(color) / 255.0
        val g = Color.green(color) / 255.0
        val b = Color.blue(color) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun defaultContrastTextColor(bgColor: Int): Int {
        return if (relativeLuminance(bgColor) > 0.52) {
            Color.rgb(24, 24, 24)
        } else {
            Color.rgb(245, 245, 245)
        }
    }

    private fun fallbackStyle(isDark: Boolean): SampledVisualStyle {
        return if (isDark) {
            SampledVisualStyle(
                backgroundColor = Color.rgb(24, 24, 26),
                textColor = Color.rgb(242, 242, 244),
                fromLivePixels = false
            )
        } else {
            SampledVisualStyle(
                backgroundColor = Color.rgb(255, 255, 255),
                textColor = Color.rgb(26, 26, 28),
                fromLivePixels = false
            )
        }
    }
}
