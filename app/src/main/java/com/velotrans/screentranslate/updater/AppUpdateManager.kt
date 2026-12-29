package com.velotrans.screentranslate.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.velotrans.screentranslate.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val changelog: String,
    val publishedAt: String,
    val apkDownloadUrl: String?,
    val apkFileName: String?,
    val apkSizeBytes: Long,
    val releaseHtmlUrl: String
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val currentVersion: String, val latestVersion: String) : UpdateUiState
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateUiState
    data class Downloading(
        val release: ReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val progressPercent: Int
    ) : UpdateUiState
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val apkFile: File,
        val needsInstallPermission: Boolean
    ) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

object VersionComparator {
    fun normalize(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    /**
     * Returns true strictly when [remoteRaw] is semantically newer than [currentRaw].
     * Supports standard semver (e.g., 1.0.0, v1.2.10, 2.0.0-beta1).
     */
    fun isNewer(remoteRaw: String, currentRaw: String): Boolean {
        val remote = normalize(remoteRaw)
        val current = normalize(currentRaw)
        if (remote.isBlank() || current.isBlank()) return false

        val remoteCore = remote.substringBefore("-")
        val currentCore = current.substringBefore("-")
        val remotePre = remote.substringAfter("-", "")
        val currentPre = current.substringAfter("-", "")

        val rParts = remoteCore.split(".").map { it.toIntOrNull() ?: 0 }
        val cParts = currentCore.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, cParts.size)

        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0 }
            val cv = cParts.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }

        // Same numeric core: stable release > pre-release
        if (currentPre.isNotEmpty() && remotePre.isEmpty()) return true
        if (currentPre.isEmpty() && remotePre.isNotEmpty()) return false
        return remotePre > currentPre
    }
}

/**
 * Direct In-App Self-Updater backed by GitHub Releases API.
 * - Checks `releases/latest` from this project's GitHub repository.
 * - Downloads the signed `.apk` asset with real-time progress and ZIP/APK integrity verification.
 * - Prompts unknown-sources install permission if needed and launches Android's native installer directly.
 */
object AppUpdateManager {

    private const val CONNECT_TIMEOUT_MS = 6000
    private const val READ_TIMEOUT_MS = 12000
    private const val MAX_REDIRECTS = 6

    val repoSlug: String
        get() = "${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}"

    val latestReleaseApiUrl: String
        get() = "https://api.github.com/repos/$repoSlug/releases/latest"

    val releasesWebUrl: String
        get() = "https://github.com/$repoSlug/releases"

    suspend fun checkForUpdate(
        currentVersionName: String = BuildConfig.VERSION_NAME
    ): UpdateUiState = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(latestReleaseApiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "VeloTrans-Android/$currentVersionName")
            }

            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext UpdateUiState.UpToDate(currentVersionName, currentVersionName)
            }
            if (code != HttpURLConnection.HTTP_OK) {
                return@withContext UpdateUiState.Error("Không thể kiểm tra cập nhật (HTTP $code)")
            }

            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use {
                it.readText()
            }
            val release = parseReleaseJson(body)
                ?: return@withContext UpdateUiState.Error("Dữ liệu bản phát hành không hợp lệ")

            if (VersionComparator.isNewer(release.versionName, currentVersionName)) {
                UpdateUiState.UpdateAvailable(release)
            } else {
                UpdateUiState.UpToDate(currentVersionName, release.versionName)
            }
        } catch (e: Exception) {
            UpdateUiState.Error("Không có kết nối mạng hoặc GitHub tạm thời không phản hồi")
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parseReleaseJson(jsonBody: String): ReleaseInfo? {
        return try {
            val obj = JSONObject(jsonBody)
            val tag = obj.optString("tag_name", "").trim()
            if (tag.isEmpty()) return null

            val version = VersionComparator.normalize(tag)
            val title = obj.optString("name", "").trim().ifEmpty { "VeloTrans $tag" }
            val changelog = obj.optString("body", "").trim()
                .ifEmpty { "Cải thiện hiệu năng dịch màn hình và sửa lỗi." }
            val publishedAt = obj.optString("published_at", "").take(10)
            val htmlUrl = obj.optString("html_url", releasesWebUrl)

            var apkUrl: String? = null
            var apkName: String? = null
            var apkSize = 0L

            val assets = obj.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        // Prefer release/universal APK if multiple exist
                        val candidateUrl = asset.optString("browser_download_url", "")
                        if (candidateUrl.isNotBlank()) {
                            apkUrl = candidateUrl
                            apkName = name
                            apkSize = asset.optLong("size", 0L)
                            if (!name.contains("debug", ignoreCase = true)) break
                        }
                    }
                }
            }

            ReleaseInfo(
                tagName = tag,
                versionName = version,
                title = title,
                changelog = changelog,
                publishedAt = publishedAt,
                apkDownloadUrl = apkUrl,
                apkFileName = apkName,
                apkSizeBytes = apkSize,
                releaseHtmlUrl = htmlUrl
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun downloadReleaseApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val downloadUrl = release.apkDownloadUrl
            ?: return@withContext Result.failure(IllegalStateException("Bản phát hành chưa có file APK đính kèm"))

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean previous cached updates
        updatesDir.listFiles()?.forEach { file ->
            runCatching { file.delete() }
        }

        val safeName = "VeloTrans-${release.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk"
        val targetFile = File(updatesDir, safeName)
        val tempFile = File(updatesDir, "$safeName.tmp")

        var conn: HttpURLConnection? = null
        try {
            conn = openFollowingRedirects(downloadUrl)
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext Result.failure(
                    IllegalStateException("Tải bản cập nhật thất bại (HTTP ${conn.responseCode})")
                )
            }

            val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var downloaded = 0L
            var lastReportedPercent = -1

            BufferedInputStream(conn.inputStream, 32 * 1024).use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read

                        val percent = if (totalBytes > 0L) {
                            ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                        if (percent != lastReportedPercent) {
                            lastReportedPercent = percent
                            onProgress(downloaded, totalBytes, percent)
                        }
                    }
                    output.flush()
                }
            }

            if (!isValidApkZipHeader(tempFile)) {
                tempFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("File APK tải về không hợp lệ hoặc bị gián đoạn")
                )
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            onProgress(downloaded, maxOf(downloaded, totalBytes), 100)
            Result.success(targetFile)
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists()) return false
        com.velotrans.screentranslate.service.AccessibilityAutoRestore.prepareForUpgrade(context)
        return try {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb)
    }

    private fun openFollowingRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "VeloTrans-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IllegalStateException("Redirect missing Location")
                currentUrl = location
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects while downloading APK")
    }

    private fun isValidApkZipHeader(file: File): Boolean {
        if (!file.exists() || file.length() < 1024L) return false
        val header = ByteArray(4)
        file.inputStream().use { stream ->
            if (stream.read(header) < 4) return false
        }
        // Standard ZIP / APK signature: 0x50 0x4B 0x03 0x04 ("PK\u0003\u0004")
        return header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
    }
}
