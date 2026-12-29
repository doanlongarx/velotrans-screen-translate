package com.velotrans.screentranslate.ui

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.velotrans.screentranslate.VeloTransApp
import com.velotrans.screentranslate.data.AppTranslationConfig
import com.velotrans.screentranslate.data.BidirectionalMode
import com.velotrans.screentranslate.data.GlobalSettings
import com.velotrans.screentranslate.data.InstalledAppInfo
import com.velotrans.screentranslate.data.RuntimeTranslationState
import com.velotrans.screentranslate.data.TranslationRuntimeBus
import com.velotrans.screentranslate.engine.MessagingAppDetector
import com.velotrans.screentranslate.engine.SecurityGuard
import com.velotrans.screentranslate.service.ScreenTranslateAccessibilityService
import com.velotrans.screentranslate.updater.AppUpdateManager
import com.velotrans.screentranslate.updater.ReleaseInfo
import com.velotrans.screentranslate.updater.UpdateUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as VeloTransApp
    private val repo = app.prefsRepository
    private val engine = app.translationEngine

    val settings: StateFlow<GlobalSettings> = repo.settings
    val runtime: StateFlow<RuntimeTranslationState> = TranslationRuntimeBus.state

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _isLoadingApps = MutableStateFlow(true)
    val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

    private val _downloadedModels = MutableStateFlow<Set<String>>(emptySet())
    val downloadedModels: StateFlow<Set<String>> = _downloadedModels.asStateFlow()

    private val _downloadingModels = MutableStateFlow<Set<String>>(emptySet())
    val downloadingModels: StateFlow<Set<String>> = _downloadingModels.asStateFlow()

    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private var downloadJob: Job? = null
    private var hasAutoCheckedUpdate = false

    private val iconCache = HashMap<String, Drawable?>()

    init {
        loadInstalledApps()
        refreshModels()
    }

    fun loadInstalledApps() {
        viewModelScope.launch {
            _isLoadingApps.value = true
            val list = withContext(Dispatchers.IO) {
                val pm = app.packageManager
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val activities = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
                val seen = HashSet<String>()
                val userBlocked = repo.current.userBlockedPackages

                activities.mapNotNull { resolveInfo ->
                    val pkg = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == app.packageName || !seen.add(pkg)) return@mapNotNull null
                    val label = resolveInfo.loadLabel(pm)?.toString()?.trim().orEmpty()
                        .ifEmpty { pkg.substringAfterLast('.') }
                    val security = SecurityGuard.checkPackage(pkg, label, userBlocked)
                    val isMessaging = MessagingAppDetector.isMessagingApp(pkg)
                    InstalledAppInfo(
                        packageName = pkg,
                        label = label,
                        isMessagingApp = isMessaging,
                        isSecurityBlocked = security.isBlocked,
                        securityReason = security.reason
                    )
                }.sortedWith(
                    compareByDescending<InstalledAppInfo> { repo.current.isAppAutoTranslateEnabled(it.packageName) }
                        .thenBy { it.isSecurityBlocked }
                        .thenBy { it.label.lowercase() }
                )
            }
            _installedApps.value = list
            _isLoadingApps.value = false
        }
    }

    fun getAppIcon(packageName: String): Drawable? {
        if (iconCache.containsKey(packageName)) return iconCache[packageName]
        val drawable = try {
            app.packageManager.getApplicationIcon(packageName)
        } catch (_: Exception) {
            null
        }
        iconCache[packageName] = drawable
        return drawable
    }

    fun refreshModels() {
        viewModelScope.launch {
            _downloadedModels.value = engine.refreshDownloadedModels()
        }
    }

    fun downloadModel(code: String) {
        viewModelScope.launch {
            _downloadingModels.value = _downloadingModels.value + code
            engine.downloadLanguageModel(code)
            _downloadedModels.value = engine.refreshDownloadedModels()
            _downloadingModels.value = _downloadingModels.value - code
        }
    }

    fun deleteModel(code: String) {
        viewModelScope.launch {
            engine.deleteLanguageModel(code)
            _downloadedModels.value = engine.refreshDownloadedModels()
        }
    }

    fun isAccessibilityEnabledInSystem(): Boolean {
        val enabledServices = Settings.Secure.getString(
            app.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expected = "${app.packageName}/${ScreenTranslateAccessibilityService::class.java.name}"
        val shortExpected = "${app.packageName}/.service.ScreenTranslateAccessibilityService"
        return enabledServices.contains(expected) || enabledServices.contains(shortExpected)
    }

    // Preference mutations
    fun setMasterEnabled(enabled: Boolean) {
        repo.setMasterEnabled(enabled)
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun setSourceLanguage(code: String) {
        repo.setSourceLanguage(code)
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun setTargetLanguage(code: String) {
        repo.setTargetLanguage(code)
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun addExcludedLanguage(code: String) {
        repo.addExcludedLanguage(code)
        engine.clearCache()
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun removeExcludedLanguage(code: String) {
        repo.removeExcludedLanguage(code)
        engine.clearCache()
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun setAutoSuggestForeignApps(enabled: Boolean) {
        repo.setAutoSuggestForeignApps(enabled)
    }

    fun clearDismissedSuggestPackages() {
        repo.clearDismissedSuggestPackages()
    }

    fun setBidirectionalEnabled(enabled: Boolean) {
        repo.setBidirectionalEnabled(enabled)
        TranslationRuntimeBus.clearSessionBidirectionalOverride(runtime.value.activePackage)
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun setAutoBidirectionalForMessaging(enabled: Boolean) {
        repo.setAutoBidirectionalForMessaging(enabled)
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun setPreserveTechnicalTerms(enabled: Boolean) {
        repo.setPreserveTechnicalTerms(enabled)
        engine.clearCache()
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun addCustomTechnicalTerm(term: String) {
        repo.addCustomTechnicalTerm(term)
        engine.clearCache()
    }

    fun removeCustomTechnicalTerm(term: String) {
        repo.removeCustomTechnicalTerm(term)
        engine.clearCache()
    }

    fun setSkipAppSettingsScreens(enabled: Boolean) {
        repo.setSkipAppSettingsScreens(enabled)
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun setFontScalePercent(percent: Int) {
        repo.setFontScalePercent(percent)
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun setEnableColorSamplingOcr(enabled: Boolean) {
        repo.setEnableColorSamplingOcr(enabled)
    }

    fun setAppEnabled(pkg: String, enabled: Boolean) {
        // Double-check security guard so banking apps can never be enabled
        val appInfo = _installedApps.value.firstOrNull { it.packageName == pkg }
        if (enabled && appInfo?.isSecurityBlocked == true) return
        repo.setAppEnabled(pkg, enabled)
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun updateAppConfig(
        pkg: String,
        enabled: Boolean,
        sourceLang: String?,
        targetLang: String?,
        bidiMode: BidirectionalMode
    ) {
        repo.updateAppConfig(
            AppTranslationConfig(
                packageName = pkg,
                enabled = enabled,
                sourceLanguage = sourceLang,
                targetLanguage = targetLang,
                bidirectionalMode = bidiMode
            )
        )
        TranslationRuntimeBus.clearSessionBidirectionalOverride(pkg)
        ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
    }

    fun clearTranslationCache() {
        engine.clearCache()
    }

    // === In-App Direct GitHub Update ===
    fun checkForUpdateSilentlyOnce() {
        if (hasAutoCheckedUpdate) return
        hasAutoCheckedUpdate = true
        viewModelScope.launch {
            val result = AppUpdateManager.checkForUpdate()
            // Only surface automatically if a newer version is actually available
            if (result is UpdateUiState.UpdateAvailable) {
                _updateState.value = result
            }
        }
    }

    fun checkForUpdateManually() {
        viewModelScope.launch {
            _updateState.value = UpdateUiState.Checking
            _updateState.value = AppUpdateManager.checkForUpdate()
        }
    }

    fun startUpdateDownload(release: ReleaseInfo) {
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _updateState.value = UpdateUiState.Downloading(
                release = release,
                downloadedBytes = 0L,
                totalBytes = release.apkSizeBytes,
                progressPercent = 0
            )
            val result = AppUpdateManager.downloadReleaseApk(app, release) { dl, total, pct ->
                _updateState.value = UpdateUiState.Downloading(
                    release = release,
                    downloadedBytes = dl,
                    totalBytes = total,
                    progressPercent = pct
                )
            }
            result.onSuccess { apkFile ->
                val canInstall = AppUpdateManager.canInstallPackages(app)
                _updateState.value = UpdateUiState.ReadyToInstall(
                    release = release,
                    apkFile = apkFile,
                    needsInstallPermission = !canInstall
                )
                if (canInstall) {
                    AppUpdateManager.launchApkInstaller(app, apkFile)
                } else {
                    AppUpdateManager.openInstallPermissionSettings(app)
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) {
                    _updateState.value = UpdateUiState.UpdateAvailable(release)
                } else {
                    _updateState.value = UpdateUiState.Error(
                        err.message ?: "Không thể tải tệp cập nhật APK"
                    )
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun triggerPendingApkInstall() {
        val current = _updateState.value
        if (current is UpdateUiState.ReadyToInstall) {
            if (AppUpdateManager.canInstallPackages(app)) {
                _updateState.value = current.copy(needsInstallPermission = false)
                AppUpdateManager.launchApkInstaller(app, current.apkFile)
            } else {
                AppUpdateManager.openInstallPermissionSettings(app)
            }
        }
    }

    fun onResumeCheckPendingInstall() {
        val current = _updateState.value
        if (current is UpdateUiState.ReadyToInstall &&
            current.needsInstallPermission &&
            AppUpdateManager.canInstallPackages(app)
        ) {
            _updateState.value = current.copy(needsInstallPermission = false)
            AppUpdateManager.launchApkInstaller(app, current.apkFile)
        }
    }
}
