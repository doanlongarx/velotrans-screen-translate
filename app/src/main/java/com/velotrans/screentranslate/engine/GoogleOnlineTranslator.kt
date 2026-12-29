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
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream

data class OnlineTranslationResult(
    val translatedText: String,
    val detectedSourceLang: String?
)

/**
 * Ultra-fast multi-item batched online translation client providing full Google Translate
 * coverage (240+ languages) with ZERO fragile delimiters:
 * - Primary: `clients5.google.com/translate_a/t?client=dict-chrome-ex` via HTTP POST with native
 *   repeated `q=` parameters (1 single request translates up to 24 screen texts at once, including
 *   mixed languages under `sl=auto`, returning a 1:1 JSON array with per-item detected language!).
 * - Fallback: `translate.googleapis.com/translate_a/single?client=gtx` if primary ever fails.
 * - Built-in 429 rate-limit cooldown so endpoints are never hammered.
 */
object GoogleOnlineTranslator {

    private const val CONNECT_TIMEOUT_MS = 3000
    private const val READ_TIMEOUT_MS = 4500
    private const val MAX_ITEMS_PER_BATCH = 24
    private const val MAX_CHARS_PER_BATCH = 3600
    private const val RATE_LIMIT_COOLDOWN_MS = 12_000L

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val primaryCooldownUntilMs = AtomicLong(0L)
    private val fallbackCooldownUntilMs = AtomicLong(0L)

    suspend fun translateBatch(
        texts: List<String>,
        sourceCode: String,
        targetCode: String
    ): Map<String, OnlineTranslationResult> = coroutineScope {
        if (texts.isEmpty()) return@coroutineScope emptyMap()

        val sl = SupportedLanguages.toGoogleTranslateParam(sourceCode)
        val tl = SupportedLanguages.toGoogleTranslateParam(targetCode)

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
        translateChunk(listOf(text), sl, tl)[text]
    }

    private fun translateChunk(
        chunk: List<String>,
        sl: String,
        tl: String
    ): Map<String, OnlineTranslationResult> {
        val now = System.currentTimeMillis()

        // 1. Primary: clients5 native multi-q POST (translates all items in 1 fast call, zero delimiters)
        if (now >= primaryCooldownUntilMs.get()) {
            val primary = executeClients5BatchPost(chunk, sl, tl)
            if (primary != null && primary.isNotEmpty()) {
                return primary
            }
        }

        // 2. Fallback: gtx endpoint (only for small chunks or single item, never floods on 429)
        if (now >= fallbackCooldownUntilMs.get()) {
            val gtxResult = executeGtxBatch(chunk, sl, tl)
            if (gtxResult != null && gtxResult.isNotEmpty()) {
                return gtxResult
            }
        }

        return emptyMap()
    }

    private fun executeClients5BatchPost(
        chunk: List<String>,
        sl: String,
        tl: String
    ): Map<String, OnlineTranslationResult>? {
        var conn: HttpURLConnection? = null
        return try {
            val urlStr =
                "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=$sl&tl=$tl"
            val formBody = chunk.joinToString(separator = "&") { item ->
                "q=${URLEncoder.encode(item, "UTF-8")}"
            }

            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                setRequestProperty("Accept-Encoding", "gzip")
                setRequestProperty("User-Agent", USER_AGENT)
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(formBody)
                writer.flush()
            }

            val code = conn.responseCode
            if (code == 429) {
                primaryCooldownUntilMs.set(System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS)
                return null
            }
            if (code != HttpURLConnection.HTTP_OK) return null

            val body = readResponseBody(conn)
            val parsedList = parseClients5Response(body, explicitSourceLang = sl.takeIf { it != "auto" })
            if (parsedList.size != chunk.size) return null

            val map = HashMap<String, OnlineTranslationResult>(chunk.size)
            for (i in chunk.indices) {
                val res = parsedList[i] ?: continue
                map[chunk[i]] = res
            }
            map
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun executeGtxBatch(
        chunk: List<String>,
        sl: String,
        tl: String
    ): Map<String, OnlineTranslationResult>? {
        val delim = "\n§§§\n"
        val joined = if (chunk.size == 1) chunk[0] else chunk.joinToString(delim)
        var conn: HttpURLConnection? = null
        return try {
            val encodedQ = URLEncoder.encode(joined, "UTF-8")
            val urlStr =
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$tl&dt=t&q=$encodedQ"
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept-Encoding", "gzip")
                setRequestProperty("User-Agent", USER_AGENT)
            }

            val code = conn.responseCode
            if (code == 429) {
                fallbackCooldownUntilMs.set(System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS)
                return null
            }
            if (code != HttpURLConnection.HTTP_OK) return null

            val parsed = parseGtxResponse(readResponseBody(conn)) ?: return null
            if (chunk.size == 1) {
                return mapOf(chunk[0] to parsed)
            }

            val parts = Regex("""\s*§§§\s*""").split(parsed.translatedText.trim())
            if (parts.size != chunk.size) return null

            val map = HashMap<String, OnlineTranslationResult>(chunk.size)
            for (i in chunk.indices) {
                val text = parts[i].trim()
                if (text.isNotEmpty()) {
                    map[chunk[i]] = OnlineTranslationResult(text, parsed.detectedSourceLang)
                }
            }
            map
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun readResponseBody(conn: HttpURLConnection): String {
        val rawStream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
            GZIPInputStream(conn.inputStream)
        } else {
            conn.inputStream
        }
        return BufferedReader(InputStreamReader(rawStream, Charsets.UTF_8)).use { it.readText() }
    }

    /**
     * Parses both response shapes from `clients5.google.com/translate_a/t?client=dict-chrome-ex`:
     * - `sl=auto`: `[["Xin chào","en"], ["Thất bại y tế","zh-CN"]]`
     * - `sl=zh-CN`: `["Thất bại y tế", "Chương phụ: Lucius"]`
     */
    internal fun parseClients5Response(
        jsonBody: String,
        explicitSourceLang: String?
    ): List<OnlineTranslationResult?> {
        return try {
            val root = JSONArray(jsonBody)
            val normalizedExplicit = explicitSourceLang?.let { SupportedLanguages.normalizeCode(it) }
            val results = ArrayList<OnlineTranslationResult?>(root.length())
            for (i in 0 until root.length()) {
                val elem = root.opt(i)
                when (elem) {
                    is JSONArray -> {
                        val text = elem.optString(0, "").trim()
                        val rawLang = elem.optString(1, "").takeIf { it.isNotBlank() && it != "null" }
                        val detected = rawLang?.let { SupportedLanguages.normalizeCode(it) } ?: normalizedExplicit
                        results.add(
                            if (text.isNotEmpty()) OnlineTranslationResult(text, detected) else null
                        )
                    }
                    is String -> {
                        val text = elem.trim()
                        results.add(
                            if (text.isNotEmpty()) OnlineTranslationResult(text, normalizedExplicit) else null
                        )
                    }
                    else -> results.add(null)
                }
            }
            results
        } catch (_: Exception) {
            emptyList()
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
            currentChars += t.length + 6
        }
        if (current.isNotEmpty()) {
            result.add(current)
        }
        return result
    }
}
