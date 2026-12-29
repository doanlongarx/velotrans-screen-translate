package com.velotrans.screentranslate.engine

import com.velotrans.screentranslate.data.SupportedLanguages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

data class OnlineTranslationResult(
    val translatedText: String,
    val detectedSourceLang: String?
)

/**
 * High-speed batched online translation client providing full Google Translate
 * language coverage (150+ languages) for language pairs not covered by ML Kit's
 * 59 offline models, or as instant zero-wait fallback while an offline model downloads.
 */
object GoogleOnlineTranslator {

    private const val CONNECT_TIMEOUT_MS = 2500
    private const val READ_TIMEOUT_MS = 3500
    private const val BATCH_DELIMITER = "987654321"
    private const val MAX_ITEMS_PER_BATCH = 10
    private const val MAX_CHARS_PER_BATCH = 1200

    private val SPLIT_REGEX = Regex("""\s*987654321\s*""")

    suspend fun translateBatch(
        texts: List<String>,
        sourceCode: String,
        targetCode: String
    ): Map<String, OnlineTranslationResult> = coroutineScope {
        if (texts.isEmpty()) return@coroutineScope emptyMap()

        val sl = SupportedLanguages.toGoogleTranslateParam(sourceCode)
        val tl = SupportedLanguages.toGoogleTranslateParam(targetCode)

        // Pack into compact batches so an entire screen translates in 1-2 round trips
        val batches = packBatches(texts)
        val out = HashMap<String, OnlineTranslationResult>(texts.size)

        val deferred = batches.map { batch ->
            async(Dispatchers.IO) {
                translateChunk(batch, sl, tl)
            }
        }
        for (chunkResult in deferred.awaitAll()) {
            out.putAll(chunkResult)
        }
        out
    }

    suspend fun translateSingle(
        text: String,
        sourceCode: String,
        targetCode: String
    ): OnlineTranslationResult? = withContext(Dispatchers.IO) {
        val sl = SupportedLanguages.toGoogleTranslateParam(sourceCode)
        val tl = SupportedLanguages.toGoogleTranslateParam(targetCode)
        executeHttpTranslate(text, sl, tl)
    }

    private suspend fun translateChunk(
        chunk: List<String>,
        sl: String,
        tl: String
    ): Map<String, OnlineTranslationResult> = coroutineScope {
        if (chunk.size == 1) {
            val single = executeHttpTranslate(chunk[0], sl, tl)
            return@coroutineScope if (single != null) mapOf(chunk[0] to single) else emptyMap()
        }

        // Only batch items that don't themselves contain the numeric sentinel
        if (chunk.none { it.contains(BATCH_DELIMITER) }) {
            val joined = chunk.joinToString(separator = "\n$BATCH_DELIMITER\n")
            val combined = executeHttpTranslate(joined, sl, tl)
            if (combined != null) {
                val parts = SPLIT_REGEX.split(combined.translatedText.trim())
                if (parts.size == chunk.size) {
                    val map = HashMap<String, OnlineTranslationResult>(chunk.size)
                    for (i in chunk.indices) {
                        val cleaned = parts[i].trim()
                        if (cleaned.isNotEmpty()) {
                            map[chunk[i]] = OnlineTranslationResult(
                                translatedText = cleaned,
                                detectedSourceLang = combined.detectedSourceLang
                            )
                        }
                    }
                    return@coroutineScope map
                }
            }
        }

        // Safe parallel single-item fallback if delimiter split count diverged
        val fallbackDeferred = chunk.map { item ->
            async(Dispatchers.IO) {
                val res = executeHttpTranslate(item, sl, tl)
                if (res != null) item to res else null
            }
        }
        val out = HashMap<String, OnlineTranslationResult>(chunk.size)
        for (pair in fallbackDeferred.awaitAll()) {
            if (pair != null) out[pair.first] = pair.second
        }
        out
    }

    private fun executeHttpTranslate(
        text: String,
        sl: String,
        tl: String
    ): OnlineTranslationResult? {
        var conn: HttpURLConnection? = null
        return try {
            val encodedQ = URLEncoder.encode(text, "UTF-8")
            val urlStr =
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$tl&dt=t&q=$encodedQ"
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept-Encoding", "gzip")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android)")
            }

            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null

            val rawStream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
                GZIPInputStream(conn.inputStream)
            } else {
                conn.inputStream
            }

            val body = BufferedReader(InputStreamReader(rawStream, Charsets.UTF_8)).use {
                it.readText()
            }
            parseGtxResponse(body)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parseGtxResponse(jsonBody: String): OnlineTranslationResult? {
        return try {
            val root = JSONArray(jsonBody)
            val segments = root.optJSONArray(0) ?: return null
            val sb = StringBuilder()
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONArray(i) ?: continue
                val piece = seg.optString(0, "")
                if (piece.isNotEmpty() && piece != "null") {
                    sb.append(piece)
                }
            }
            val translated = sb.toString().trim()
            if (translated.isEmpty()) return null

            val rawDetected = root.optString(2, "").takeIf { it.isNotBlank() && it != "null" }
            val normalizedDetected = rawDetected?.let { SupportedLanguages.normalizeCode(it) }

            OnlineTranslationResult(
                translatedText = translated,
                detectedSourceLang = normalizedDetected
            )
        } catch (_: Exception) {
            null
        }
    }

    internal fun packBatches(texts: List<String>): List<List<String>> {
        val result = ArrayList<List<String>>()
        var current = ArrayList<String>(MAX_ITEMS_PER_BATCH)
        var currentChars = 0

        for (t in texts) {
            if (current.isNotEmpty() &&
                (current.size >= MAX_ITEMS_PER_BATCH || currentChars + t.length > MAX_CHARS_PER_BATCH)
            ) {
                result.add(current)
                current = ArrayList(MAX_ITEMS_PER_BATCH)
                currentChars = 0
            }
            current.add(t)
            currentChars += t.length + BATCH_DELIMITER.length + 2
        }
        if (current.isNotEmpty()) {
            result.add(current)
        }
        return result
    }
}
