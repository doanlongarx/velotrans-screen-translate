package com.velotrans.screentranslate.engine

import android.util.LruCache
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.velotrans.screentranslate.data.SupportedLanguages
import com.velotrans.screentranslate.data.TranslationRuntimeBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class TranslationResult(
    val translatedText: String,
    val detectedSourceLang: String?,
    val fromCache: Boolean
)

private data class PreparedTranslationRequest(
    val originalText: String,
    val masked: MaskedText,
    val resolvedSource: String,
    val cacheKey: String
)

/**
 * Hybrid Ultra-Fast Translation Engine with full Google Translate–level language coverage (150+ languages):
 * - Tier 0: L1 RAM LRU cache (10,000 entries -> < 0.2ms lookup).
 * - Tier 1: On-Device ML Kit Neural Translation for all 59 offline-capable languages (5–20ms, zero network).
 * - Tier 2: Batched Online Google Translate client for all 150+ languages (Khmer, Lao, Myanmar,
 *           Traditional Chinese, Cantonese, Mongolian, Kazakh, Serbian, Nepali, Sinhala, Hmong, etc.)
 *           AND instant zero-wait fallback while an offline ML Kit model finishes downloading in background.
 */
class TranslationEngine {

    private val translationCache = LruCache<String, String>(10000)
    private val langIdCache = LruCache<String, String>(5000)
    private val translators = ConcurrentHashMap<String, Translator>()
    private val downloadedModels = ConcurrentHashMap.newKeySet<String>()
    private val downloadingModels = ConcurrentHashMap.newKeySet<String>()
    private val backgroundDownloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val languageIdentifier = LanguageIdentification.getClient(
        LanguageIdentificationOptions.Builder()
            .setConfidenceThreshold(0.32f)
            .build()
    )

    private val modelManager = RemoteModelManager.getInstance()

    suspend fun refreshDownloadedModels(): Set<String> = withContext(Dispatchers.IO) {
        try {
            val models = modelManager.getDownloadedModels(TranslateRemoteModel::class.java).await()
            downloadedModels.clear()
            models.forEach { downloadedModels.add(it.language) }
        } catch (_: Exception) {
            // Keep existing set if Play Services temporarily unavailable
        }
        downloadedModels.toSet()
    }

    suspend fun downloadLanguageModel(langCode: String): Boolean = withContext(Dispatchers.IO) {
        val mlKitCode = SupportedLanguages.getMlKitCode(langCode) ?: return@withContext false
        if (mlKitCode in downloadedModels) return@withContext true
        if (!downloadingModels.add(mlKitCode)) return@withContext false

        val displayName = SupportedLanguages.findByCode(langCode).displayName
        TranslationRuntimeBus.update {
            it.copy(modelDownloadMessage = "Đang tải gói offline $displayName...")
        }
        return@withContext try {
            val model = TranslateRemoteModel.Builder(mlKitCode).build()
            val conditions = DownloadConditions.Builder().build()
            modelManager.download(model, conditions).await()
            downloadedModels.add(mlKitCode)
            TranslationRuntimeBus.update { it.copy(modelDownloadMessage = null) }
            true
        } catch (_: Exception) {
            TranslationRuntimeBus.update {
                it.copy(modelDownloadMessage = "Cần mạng để tải gói offline $displayName")
            }
            false
        } finally {
            downloadingModels.remove(mlKitCode)
        }
    }

    suspend fun deleteLanguageModel(langCode: String): Boolean = withContext(Dispatchers.IO) {
        val mlKitCode = SupportedLanguages.getMlKitCode(langCode) ?: return@withContext false
        return@withContext try {
            val model = TranslateRemoteModel.Builder(mlKitCode).build()
            modelManager.deleteDownloadedModel(model).await()
            downloadedModels.remove(mlKitCode)
            val toRemove = translators.keys.filter {
                it.startsWith("$mlKitCode->") || it.endsWith("->$mlKitCode")
            }
            toRemove.forEach { key -> translators.remove(key)?.close() }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun isModelDownloaded(langCode: String): Boolean {
        val mlKitCode = SupportedLanguages.getMlKitCode(langCode) ?: return false
        return mlKitCode in downloadedModels
    }

    fun clearCache() {
        translationCache.evictAll()
    }

    fun shouldSkipText(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return true
        if (text.length == 1 && !isCjkChar(text[0])) return true
        var hasLetter = false
        for (ch in text) {
            if (Character.isLetter(ch)) {
                hasLetter = true
                break
            }
        }
        if (!hasLetter) return true
        if (NUMERIC_UNIT_REGEX.matches(text)) return true
        return false
    }

    /**
     * Detects language with sub-millisecond multi-script heuristic + ML Kit Language ID (100+ langs).
     */
    suspend fun detectLanguage(text: String): String? {
        val sample = text.trim().take(160)
        if (sample.isEmpty()) return null

        langIdCache.get(sample)?.let { return if (it == UND_TAG) null else it }

        detectByScriptFast(sample)?.let { fastLang ->
            langIdCache.put(sample, fastLang)
            return fastLang
        }

        return try {
            val tag = languageIdentifier.identifyLanguage(sample).await()
            val resolved = if (tag == UND_TAG || tag.isBlank()) {
                null
            } else {
                val normalized = SupportedLanguages.normalizeCode(tag)
                val baseNormalized = SupportedLanguages.normalizeCode(tag.substringBefore("-"))
                when {
                    SupportedLanguages.isSupportedLanguageCode(normalized) -> normalized
                    SupportedLanguages.isSupportedLanguageCode(baseNormalized) -> baseNormalized
                    else -> null
                }
            }
            langIdCache.put(sample, resolved ?: UND_TAG)
            resolved
        } catch (_: Exception) {
            null
        }
    }

    suspend fun translateSingle(
        rawText: String,
        configuredSourceLang: String,
        targetLang: String,
        preserveTechnicalTerms: Boolean,
        customTechnicalTerms: Set<String>
    ): TranslationResult? {
        val map = translateBatch(
            texts = listOf(rawText),
            configuredSourceLang = configuredSourceLang,
            targetLang = targetLang,
            preserveTechnicalTerms = preserveTechnicalTerms,
            customTechnicalTerms = customTechnicalTerms
        )
        return map[rawText.trim()] ?: map[rawText]
    }

    /**
     * Ultra-fast hybrid batch pipeline:
     * 1. Resolves L1 cache hits synchronously (< 0.2ms).
     * 2. Translates offline-ready ML Kit pairs in parallel on-device (~5–20ms).
     * 3. Batches extended Google Translate languages (or not-yet-downloaded pairs) into
     *    a single fast HTTP call while triggering background offline model download for ML Kit pairs!
     */
    suspend fun translateBatch(
        texts: List<String>,
        configuredSourceLang: String,
        targetLang: String,
        preserveTechnicalTerms: Boolean,
        customTechnicalTerms: Set<String>
    ): Map<String, TranslationResult> = coroutineScope {
        val normalizedTarget = SupportedLanguages.normalizeCode(targetLang)
        if (!SupportedLanguages.isSupportedLanguageCode(normalizedTarget)) return@coroutineScope emptyMap()

        val normalizedConfigSource = if (configuredSourceLang == SupportedLanguages.AUTO_CODE) {
            SupportedLanguages.AUTO_CODE
        } else {
            SupportedLanguages.normalizeCode(configuredSourceLang)
        }

        val uniqueTexts = texts.distinct()
        val results = HashMap<String, TranslationResult>(uniqueTexts.size)
        val offlineRequests = ArrayList<PreparedTranslationRequest>()
        val onlineRequests = ArrayList<PreparedTranslationRequest>()

        val customHash = customTechnicalTerms.hashCode()

        // Step 1: Pre-filter, mask technical terms, detect language, and serve L1 cache hits immediately
        val prepDeferred = uniqueTexts.map { raw ->
            async(Dispatchers.Default) {
                val text = raw.trim()
                if (shouldSkipText(text)) return@async null

                val masked = TechnicalTermPreserver.mask(
                    text = text,
                    enabled = preserveTechnicalTerms,
                    customTerms = customTechnicalTerms
                )
                if (masked.skipTranslationCompletely) return@async null

                val resolvedSource = if (normalizedConfigSource == SupportedLanguages.AUTO_CODE) {
                    detectLanguage(text) ?: SupportedLanguages.AUTO_CODE
                } else {
                    normalizedConfigSource
                }

                if (resolvedSource == normalizedTarget) return@async null

                val cacheKey = buildCacheKey(
                    source = resolvedSource,
                    target = normalizedTarget,
                    preserveTech = preserveTechnicalTerms,
                    customHash = customHash,
                    text = text
                )

                val cached = translationCache.get(cacheKey)
                if (cached != null) {
                    return@async Pair(
                        raw,
                        TranslationResult(
                            translatedText = cached,
                            detectedSourceLang = resolvedSource.takeIf { it != SupportedLanguages.AUTO_CODE },
                            fromCache = true
                        )
                    )
                }

                PreparedTranslationRequest(
                    originalText = raw,
                    masked = masked,
                    resolvedSource = resolvedSource,
                    cacheKey = cacheKey
                )
            }
        }

        for (item in prepDeferred.awaitAll()) {
            when (item) {
                is Pair<*, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    val p = item as Pair<String, TranslationResult>
                    results[p.first] = p.second
                }
                is PreparedTranslationRequest -> {
                    val srcMl = SupportedLanguages.getMlKitCode(item.resolvedSource)
                    val tgtMl = SupportedLanguages.getMlKitCode(normalizedTarget)
                    val canRunOfflineNow = srcMl != null && tgtMl != null &&
                        srcMl in downloadedModels && tgtMl in downloadedModels

                    if (canRunOfflineNow) {
                        offlineRequests.add(item)
                    } else {
                        // If pair supports offline ML Kit but model isn't downloaded yet, kick off
                        // silent background download while serving INSTANTLY via Tier 2 online!
                        if (srcMl != null && tgtMl != null) {
                            triggerBackgroundModelWarmup(item.resolvedSource, normalizedTarget)
                        }
                        onlineRequests.add(item)
                    }
                }
            }
        }

        // Step 2: Run Tier 1 On-Device ML Kit offline requests in parallel (with automatic online fallback if ML Kit fails)
        val offlineFailedFallback = ArrayList<PreparedTranslationRequest>()
        val offlineDeferred = offlineRequests.map { req ->
            async(Dispatchers.Default) {
                val srcMl = SupportedLanguages.getMlKitCode(req.resolvedSource)
                    ?: return@async (req to null)
                val tgtMl = SupportedLanguages.getMlKitCode(normalizedTarget)
                    ?: return@async (req to null)
                val translator = getOrCreateTranslator(srcMl, tgtMl)
                try {
                    val rawTranslated = translator.translate(req.masked.maskedText).await()
                    val finalTranslated = TechnicalTermPreserver
                        .restore(rawTranslated, req.masked.placeholders)
                        .trim()
                    if (finalTranslated.isNotEmpty() && !finalTranslated.equals(req.originalText.trim(), ignoreCase = true)) {
                        translationCache.put(req.cacheKey, finalTranslated)
                        req to TranslationResult(
                            translatedText = finalTranslated,
                            detectedSourceLang = req.resolvedSource,
                            fromCache = false
                        )
                    } else {
                        req to null
                    }
                } catch (_: Exception) {
                    req to null
                }
            }
        }

        for ((req, res) in offlineDeferred.awaitAll()) {
            if (res != null) {
                results[req.originalText] = res
            } else {
                offlineFailedFallback.add(req)
            }
        }
        if (offlineFailedFallback.isNotEmpty()) {
            onlineRequests.addAll(offlineFailedFallback)
        }

        // Step 3: Run Tier 2 Batched Online Google Translate grouped by resolved source language
        val onlineBySource = onlineRequests.groupBy { it.resolvedSource }
        val onlineDeferred = onlineBySource.map { (srcCode, reqList) ->
            async(Dispatchers.IO) {
                val maskedInputs = reqList.map { it.masked.maskedText }
                val batchMap = GoogleOnlineTranslator.translateBatch(
                    texts = maskedInputs,
                    sourceCode = srcCode,
                    targetCode = normalizedTarget
                )
                val resolvedList = ArrayList<Pair<String, TranslationResult>>(reqList.size)
                for (req in reqList) {
                    val onlineRes = batchMap[req.masked.maskedText] ?: continue
                    val detected = onlineRes.detectedSourceLang
                        ?: req.resolvedSource.takeIf { it != SupportedLanguages.AUTO_CODE }
                    if (detected == normalizedTarget) continue

                    val finalTranslated = TechnicalTermPreserver
                        .restore(onlineRes.translatedText, req.masked.placeholders)
                        .trim()
                    if (finalTranslated.isNotEmpty() && !finalTranslated.equals(req.originalText.trim(), ignoreCase = true)) {
                        translationCache.put(req.cacheKey, finalTranslated)
                        resolvedList.add(
                            req.originalText to TranslationResult(
                                translatedText = finalTranslated,
                                detectedSourceLang = detected,
                                fromCache = false
                            )
                        )
                    }
                }
                resolvedList
            }
        }

        for (list in onlineDeferred.awaitAll()) {
            for ((k, v) in list) {
                results[k] = v
            }
        }

        results
    }

    private fun triggerBackgroundModelWarmup(sourceCode: String, targetCode: String) {
        val srcMl = SupportedLanguages.getMlKitCode(sourceCode) ?: return
        val tgtMl = SupportedLanguages.getMlKitCode(targetCode) ?: return
        if (srcMl !in downloadedModels) {
            backgroundDownloadScope.launch { downloadLanguageModel(sourceCode) }
        }
        if (tgtMl !in downloadedModels) {
            backgroundDownloadScope.launch { downloadLanguageModel(targetCode) }
        }
    }

    private fun getOrCreateTranslator(sourceMlKit: String, targetMlKit: String): Translator {
        val key = "$sourceMlKit->$targetMlKit"
        return translators.computeIfAbsent(key) {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(sourceMlKit)
                .setTargetLanguage(targetMlKit)
                .build()
            Translation.getClient(options)
        }
    }

    fun release() {
        translators.values.forEach { runCatching { it.close() } }
        translators.clear()
        runCatching { languageIdentifier.close() }
    }

    companion object {
        private const val UND_TAG = "und"

        private val NUMERIC_UNIT_REGEX = Regex(
            """^\s*[+\-~$€£¥₫]?\d+(?:[.,:/\-]\d+)*\s*(?:%|°[CF]?|AM|PM|am|pm|[kKmMbBgGtT]|[sSmMhHdDwW]|đ|vnd|usd|eur|ms|fps|Hz)?\s*$"""
        )

        private val VIETNAMESE_UNIQUE_CHARS = setOf(
            'ă', 'â', 'đ', 'ê', 'ô', 'ơ', 'ư',
            'Ă', 'Â', 'Đ', 'Ê', 'Ô', 'Ơ', 'Ư',
            'ạ', 'ả', 'ã', 'ầ', 'ấ', 'ậ', 'ẩ', 'ẫ', 'ằ', 'ắ', 'ặ', 'ẳ', 'ẵ',
            'ẹ', 'ẻ', 'ẽ', 'ề', 'ế', 'ệ', 'ể', 'ễ', 'ị', 'ỉ', 'ĩ',
            'ọ', 'ỏ', 'õ', 'ồ', 'ố', 'ộ', 'ổ', 'ỗ', 'ờ', 'ớ', 'ợ', 'ở', 'ỡ',
            'ụ', 'ủ', 'ũ', 'ừ', 'ứ', 'ự', 'ử', 'ữ', 'ỳ', 'ý', 'ỵ', 'ỷ', 'ỹ'
        )

        /**
         * Sub-millisecond script detector covering 20+ non-Latin writing systems
         * (Japanese, Korean, Chinese, Khmer, Lao, Myanmar, Thai, Vietnamese, Arabic,
         * Hebrew, Georgian, Armenian, Amharic, Bengali, Punjabi, Gujarati, Tamil,
         * Telugu, Kannada, Malayalam, Sinhala, Odia, Tibetan, Hindi, Greek, Cyrillic).
         */
        fun detectByScriptFast(text: String): String? {
            var hiraganaKatakana = 0
            var hangul = 0
            var cjk = 0
            var khmer = 0
            var lao = 0
            var myanmar = 0
            var thai = 0
            var tibetan = 0
            var hebrew = 0
            var arabic = 0
            var georgian = 0
            var armenian = 0
            var ethiopic = 0
            var bengali = 0
            var gurmukhi = 0
            var gujarati = 0
            var oriya = 0
            var tamil = 0
            var telugu = 0
            var kannada = 0
            var malayalam = 0
            var sinhala = 0
            var devanagari = 0
            var greek = 0
            var cyrillic = 0
            var vietUnique = 0

            for (ch in text) {
                val code = ch.code
                when {
                    code in 0x3040..0x30FF -> hiraganaKatakana++
                    code in 0xAC00..0xD7AF || code in 0x1100..0x11FF -> hangul++
                    code in 0x4E00..0x9FFF -> cjk++
                    code in 0x1780..0x17FF -> khmer++
                    code in 0x0E80..0x0EFF -> lao++
                    code in 0x1000..0x109F -> myanmar++
                    code in 0x0E00..0x0E7F -> thai++
                    code in 0x0F00..0x0FFF -> tibetan++
                    code in 0x0590..0x05FF -> hebrew++
                    code in 0x0600..0x06FF -> arabic++
                    code in 0x10A0..0x10FF -> georgian++
                    code in 0x0530..0x058F -> armenian++
                    code in 0x1200..0x137F -> ethiopic++
                    code in 0x0980..0x09FF -> bengali++
                    code in 0x0A00..0x0A7F -> gurmukhi++
                    code in 0x0A80..0x0AFF -> gujarati++
                    code in 0x0B00..0x0B7F -> oriya++
                    code in 0x0B80..0x0BFF -> tamil++
                    code in 0x0C00..0x0C7F -> telugu++
                    code in 0x0C80..0x0CFF -> kannada++
                    code in 0x0D00..0x0D7F -> malayalam++
                    code in 0x0D80..0x0DFF -> sinhala++
                    code in 0x0900..0x097F -> devanagari++
                    code in 0x0370..0x03FF -> greek++
                    code in 0x0400..0x04FF -> cyrillic++
                    ch in VIETNAMESE_UNIQUE_CHARS -> vietUnique++
                }
            }

            return when {
                hiraganaKatakana >= 1 -> "ja"
                hangul >= 1 -> "ko"
                cjk >= 1 -> "zh"
                khmer >= 2 -> "km"
                lao >= 2 -> "lo"
                myanmar >= 2 -> "my"
                thai >= 2 -> "th"
                tibetan >= 2 -> "bo"
                georgian >= 2 -> "ka"
                armenian >= 2 -> "hy"
                ethiopic >= 2 -> "am"
                hebrew >= 2 -> "he"
                bengali >= 2 -> "bn"
                gurmukhi >= 2 -> "pa"
                gujarati >= 2 -> "gu"
                oriya >= 2 -> "or"
                tamil >= 2 -> "ta"
                telugu >= 2 -> "te"
                kannada >= 2 -> "kn"
                malayalam >= 2 -> "ml"
                sinhala >= 2 -> "si"
                greek >= 2 -> "el"
                vietUnique >= 1 -> "vi"
                // Scripts shared by multiple languages (Arabic/Persian/Urdu, Cyrillic, Devanagari)
                // fall through when short or let ML Kit / Google auto-detect differentiate them;
                // only fast-pick when clearly present and unambiguous
                arabic >= 3 -> null // Could be ar, fa, ur, ps, sd, ug -> let Language ID / Google detect exact language!
                devanagari >= 3 -> null // Could be hi, mr, ne, sa, mai, bho -> let Language ID / Google detect!
                cyrillic >= 3 -> null // Could be ru, uk, bg, sr, kk, mn, be, mk -> let Language ID / Google detect!
                else -> null
            }
        }

        private fun isCjkChar(ch: Char): Boolean {
            val code = ch.code
            return code in 0x4E00..0x9FFF || code in 0x3040..0x30FF || code in 0xAC00..0xD7AF
        }

        private fun buildCacheKey(
            source: String,
            target: String,
            preserveTech: Boolean,
            customHash: Int,
            text: String
        ): String = "$source|$target|${if (preserveTech) 1 else 0}|$customHash|$text"
    }
}
