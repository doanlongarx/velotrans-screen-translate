package com.velotrans.screentranslate

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.velotrans.screentranslate.service.AccessibilityAutoRestore
import com.velotrans.screentranslate.service.ScreenCaptureService
import com.velotrans.screentranslate.service.TranslationForegroundService
import com.velotrans.screentranslate.ui.MainViewModel
import com.velotrans.screentranslate.ui.components.InAppUpdateBottomSheet
import com.velotrans.screentranslate.ui.components.VeloBottomNavBar
import com.velotrans.screentranslate.ui.screens.AppsManagerScreen
import com.velotrans.screentranslate.ui.screens.HomeDashboardScreen
import com.velotrans.screentranslate.ui.screens.SettingsGearScreen
import com.velotrans.screentranslate.ui.theme.VeloColors
import com.velotrans.screentranslate.ui.theme.VeloTransTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var selectedTabState by mutableIntStateOf(TAB_HOME)
    private var isAccessibilityGranted by mutableStateOf(false)
    private var isNotificationGranted by mutableStateOf(true)
    private var isOverlayGranted by mutableStateOf(true)
    private var showUpdateSheet by mutableStateOf(false)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        isNotificationGranted = granted
        if (granted) {
            TranslationForegroundService.start(this)
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            ScreenCaptureService.start(this, result.resultCode, data)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        refreshPermissionFlags()

        if (isNotificationGranted) {
            TranslationForegroundService.start(this)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            VeloTransTheme {
                val settings by viewModel.settings.collectAsState()
                val runtime by viewModel.runtime.collectAsState()
                val installedApps by viewModel.installedApps.collectAsState()
                val isLoadingApps by viewModel.isLoadingApps.collectAsState()
                val downloadedModels by viewModel.downloadedModels.collectAsState()
                val downloadingModels by viewModel.downloadingModels.collectAsState()
                val updateState by viewModel.updateState.collectAsState()

                LaunchedEffect(Unit) {
                    viewModel.checkForUpdateSilentlyOnce()
                }

                LaunchedEffect(runtime.isAccessibilityConnected) {
                    isAccessibilityGranted = runtime.isAccessibilityConnected || viewModel.isAccessibilityEnabledInSystem()
                }

                Scaffold(
                    containerColor = VeloColors.CanvasWhite,
                    bottomBar = {
                        VeloBottomNavBar(
                            selectedTab = selectedTabState,
                            onSelectTab = { selectedTabState = it }
                        )
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (selectedTabState) {
                            TAB_HOME -> HomeDashboardScreen(
                                settings = settings,
                                runtime = runtime,
                                isAccessibilityGranted = isAccessibilityGranted,
                                isNotificationGranted = isNotificationGranted,
                                isOverlayGranted = isOverlayGranted,
                                updateState = updateState,
                                onOpenUpdateSheet = { showUpdateSheet = true },
                                onOpenOverlaySettings = { openOverlayPermissionSettings() },
                                onToggleMaster = { enabled ->
                                    if (enabled && !isAccessibilityGranted) {
                                        openAccessibilitySettings()
                                    } else {
                                        viewModel.setMasterEnabled(enabled)
                                        TranslationForegroundService.start(this@MainActivity)
                                    }
                                },
                                onToggleBidirectional = { viewModel.setBidirectionalEnabled(it) },
                                onTogglePreserveTech = { viewModel.setPreserveTechnicalTerms(it) },
                                onToggleSkipAppSettings = { viewModel.setSkipAppSettingsScreens(it) },
                                onSelectSourceLang = { viewModel.setSourceLanguage(it) },
                                onSelectTargetLang = { viewModel.setTargetLanguage(it) },
                                onOpenAccessibilitySettings = { openAccessibilitySettings() },
                                onRequestNotificationPermission = { requestNotificationPermission() },
                                onRequestColorSampler = { requestMediaProjection() },
                                onOpenSettingsTab = { selectedTabState = TAB_SETTINGS },
                                onOpenAppsTab = { selectedTabState = TAB_APPS }
                            )

                            TAB_APPS -> AppsManagerScreen(
                                settings = settings,
                                installedApps = installedApps,
                                isLoading = isLoadingApps,
                                getAppIcon = { viewModel.getAppIcon(it) },
                                onToggleAppEnabled = { pkg, en -> viewModel.setAppEnabled(pkg, en) },
                                onUpdateAppConfig = { pkg, en, src, tgt, bidi ->
                                    viewModel.updateAppConfig(pkg, en, src, tgt, bidi)
                                }
                            )

                            TAB_SETTINGS -> SettingsGearScreen(
                                settings = settings,
                                runtime = runtime,
                                installedApps = installedApps,
                                isLoadingApps = isLoadingApps,
                                downloadedModels = downloadedModels,
                                downloadingModels = downloadingModels,
                                getAppIcon = { viewModel.getAppIcon(it) },
                                onNavigateBack = { selectedTabState = TAB_HOME },
                                onToggleMaster = { enabled ->
                                    if (enabled && !isAccessibilityGranted) {
                                        openAccessibilitySettings()
                                    } else {
                                        viewModel.setMasterEnabled(enabled)
                                    }
                                },
                                onSelectSourceLang = { viewModel.setSourceLanguage(it) },
                                onSelectTargetLang = { viewModel.setTargetLanguage(it) },
                                onAddExcludedLang = { viewModel.addExcludedLanguage(it) },
                                onRemoveExcludedLang = { viewModel.removeExcludedLanguage(it) },
                                onToggleAutoSuggestForeign = { viewModel.setAutoSuggestForeignApps(it) },
                                onResetDismissedSuggestApps = { viewModel.clearDismissedSuggestPackages() },
                                onToggleBidirectional = { viewModel.setBidirectionalEnabled(it) },
                                onToggleAutoBidiMessaging = { viewModel.setAutoBidirectionalForMessaging(it) },
                                onTogglePreserveTech = { viewModel.setPreserveTechnicalTerms(it) },
                                onAddCustomTechTerm = { viewModel.addCustomTechnicalTerm(it) },
                                onRemoveCustomTechTerm = { viewModel.removeCustomTechnicalTerm(it) },
                                onToggleSkipAppSettings = { viewModel.setSkipAppSettingsScreens(it) },
                                onFontScaleChange = { viewModel.setFontScalePercent(it) },
                                onRequestColorSampler = { requestMediaProjection() },
                                onStopColorSampler = { ScreenCaptureService.stop(this@MainActivity) },
                                onToggleAppEnabled = { pkg, en -> viewModel.setAppEnabled(pkg, en) },
                                onUpdateAppConfig = { pkg, en, src, tgt, bidi ->
                                    viewModel.updateAppConfig(pkg, en, src, tgt, bidi)
                                },
                                onDownloadModel = { viewModel.downloadModel(it) },
                                onDeleteModel = { viewModel.deleteModel(it) },
                                onClearCache = { viewModel.clearTranslationCache() },
                                updateState = updateState,
                                onCheckUpdateClick = {
                                    showUpdateSheet = true
                                    viewModel.checkForUpdateManually()
                                }
                            )
                        }
                    }

                    if (showUpdateSheet) {
                        InAppUpdateBottomSheet(
                            updateState = updateState,
                            onCheckAgain = { viewModel.checkForUpdateManually() },
                            onStartDownload = { release -> viewModel.startUpdateDownload(release) },
                            onCancelDownload = { viewModel.cancelUpdateDownload() },
                            onInstallNow = { viewModel.triggerPendingApkInstall() },
                            onDismiss = { showUpdateSheet = false }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        AccessibilityAutoRestore.restoreIfNeeded(this, fromPackageReplacedOrBoot = false) {
            runOnUiThread { refreshPermissionFlags() }
        }
        refreshPermissionFlags()
        viewModel.onResumeCheckPendingInstall()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val requestedTab = intent?.getIntExtra(EXTRA_OPEN_TAB, -1) ?: -1
        if (requestedTab in TAB_HOME..TAB_SETTINGS) {
            selectedTabState = requestedTab
        }
    }

    private fun refreshPermissionFlags() {
        isAccessibilityGranted = viewModel.isAccessibilityEnabledInSystem() ||
            viewModel.runtime.value.isAccessibilityConnected
        isNotificationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        isOverlayGranted = Settings.canDrawOverlays(this)
    }

    private fun openOverlayPermissionSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }
    }

    private fun openAccessibilitySettings() {
        if (AccessibilityAutoRestore.hasWriteSecureSettings(this) &&
            AccessibilityAutoRestore.enableDirectlyNow(this, forceCycleIfStuck = true)
        ) {
            refreshPermissionFlags()
            return
        }
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestMediaProjection() {
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return
        mediaProjectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    companion object {
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        const val TAB_HOME = 0
        const val TAB_APPS = 1
        const val TAB_SETTINGS = 2
    }
}
