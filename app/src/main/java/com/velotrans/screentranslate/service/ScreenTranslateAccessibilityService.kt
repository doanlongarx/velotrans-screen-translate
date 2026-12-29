package com.velotrans.screentranslate.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Layout
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.google.mlkit.nl.translate.TranslateLanguage
import com.velotrans.screentranslate.VeloTransApp
import com.velotrans.screentranslate.data.BidirectionalMode
import com.velotrans.screentranslate.data.EngineStatus
import com.velotrans.screentranslate.data.GlobalSettings
import com.velotrans.screentranslate.data.SupportedLanguages
import com.velotrans.screentranslate.data.TranslationRuntimeBus
import com.velotrans.screentranslate.engine.MessagingAppDetector
import com.velotrans.screentranslate.engine.ScreenColorSampler
import com.velotrans.screentranslate.engine.SecurityGuard
import com.velotrans.screentranslate.engine.SettingsScreenDetector
import com.velotrans.screentranslate.overlay.OverlayTextItem
import com.velotrans.screentranslate.overlay.ReversePreviewBanner
import com.velotrans.screentranslate.overlay.TranslationOverlayView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max

private data class ExtractedNode(
    val id: String,
    val text: String,
    val bounds: Rect,
    val estimatedFontPx: Float,
    val isSingleLine: Boolean,
    val isBold: Boolean,
    val alignment: Layout.Alignment
)

private data class ExtractedDraftNode(
    val text: String,
    val bounds: Rect
)

private data class ExtractionSnapshot(
    val textNodes: List<ExtractedNode>,
    val topBarTexts: List<String>,
    val viewIds: List<String>,
    val hasPasswordField: Boolean,
    val focusedEditableDraft: ExtractedDraftNode?
)

/**
 * Core zero-latency real-time screen translation AccessibilityService.
 * Uses a conflated non-cancelling scan loop so rapid UI animations / timers / cursors
 * NEVER starve or abort in-flight translations!
 */
class ScreenTranslateAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var windowManager: WindowManager? = null
    @Volatile
    private var overlayView: TranslationOverlayView? = null

    @Volatile
    private var activeAppPackage: String? = null
    @Volatile
    private var activeActivityClass: String? = null
    private var launcherPackages: Set<String> = emptySet()

    private var screenWidthPx: Int = 1080
    private var screenHeightPx: Int = 2400
    private var density: Float = 3f

    // Conflated scan trigger: prevents continuous TYPE_WINDOW_CONTENT_CHANGED events
    // from cancelling in-flight translations!
    private val scanSignal = Channel<Long>(Channel.CONFLATED)
    private val passGeneration = AtomicLong(0L)
    private val isShadeOpen = AtomicBoolean(false)
    private var scanLoopJob: Job? = null
    private var lastOcrTimestampMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this

        windowManager = getSystemService(WindowManager::class.java)
        updateDisplayMetrics()
        launcherPackages = resolveLauncherPackages()

        ensureOverlayAttached()
        startScanWorkerLoop()

        TranslationRuntimeBus.update {
            val s = VeloTransApp.instance.prefsRepository.current
            it.copy(
                isAccessibilityConnected = true,
                status = if (s.masterEnabled) EngineStatus.IDLE_UNSELECTED_APP else EngineStatus.PAUSED_BY_USER,
                effectiveSourceLang = s.sourceLanguage,
                effectiveTargetLang = s.targetLanguage,
                effectiveBidirectional = s.bidirectionalEnabled
            )
        }

        // Start persistent interactive notification control bar automatically
        TranslationForegroundService.start(this)

        // Observe preference edits live so UI/Notification changes apply immediately
        serviceScope.launch {
            VeloTransApp.instance.prefsRepository.settings.collect {
                requestScan(debounceMs = 0L)
            }
        }
    }

    private fun startScanWorkerLoop() {
        scanLoopJob?.cancel()
        scanLoopJob = serviceScope.launch {
            for (debounceMs in scanSignal) {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                // Drain any newer queued debounce while waiting
                while (scanSignal.tryReceive().isSuccess) {
                    // conflated
                }
                val gen = passGeneration.get()
                try {
                    runTranslationPass(expectedGen = gen)
                } catch (e: Exception) {
                    Log.w(TAG, "Translation pass error: ${e.message}")
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val eventPkg = event.packageName?.toString()
        val eventClass = event.className?.toString()

        // Track SystemUI notification shade / lockscreen cleanly without forgetting active app
        if (eventPkg == SYSTEM_UI_PACKAGE) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                if (eventClass?.contains("Keyguard", ignoreCase = true) == true ||
                    eventClass?.contains("NotificationShade", ignoreCase = true) == true ||
                    eventClass?.contains("StatusBar", ignoreCase = true) == true
                ) {
                    isShadeOpen.set(true)
                    clearOverlayOnMain()
                }
            }
            return
        }

        // Ignore software keyboard packages (IME) so typing never wipes chat overlay
        if (eventPkg != null && isInputMethodPackage(eventPkg)) {
            return
        }

        // Ignore events from our own overlay / app
        if (eventPkg == packageName) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                isShadeOpen.set(false)
                activeAppPackage = packageName
                passGeneration.incrementAndGet()
                clearOverlayOnMain()
                updateIdleState(VeloTransApp.instance.prefsRepository.current, packageName, EngineStatus.IDLE_UNSELECTED_APP)
            }
            return
        }

        isShadeOpen.set(false)

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (!eventPkg.isNullOrBlank()) {
                val switchedApp = eventPkg != activeAppPackage
                activeAppPackage = eventPkg
                if (!eventClass.isNullOrBlank() &&
                    !eventClass.startsWith("android.widget.") &&
                    !eventClass.startsWith("android.view.")
                ) {
                    activeActivityClass = eventClass
                }
                if (switchedApp) {
                    passGeneration.incrementAndGet()
                    clearOverlayOnMain()
                    TranslationRuntimeBus.update {
                        it.copy(
                            detectedConversationLang = null,
                            pendingReverseOriginal = null,
                            pendingReverseTranslated = null
                        )
                    }
                }
            }
            requestScan(debounceMs = 20L)
            return
        }

        val debounce = when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> 35L
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> 60L
            else -> 65L
        }
        requestScan(debounceMs = debounce)
    }

    override fun onInterrupt() {
        clearOverlayOnMain()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateDisplayMetrics()
        requestScan(debounceMs = 40L)
    }

    override fun onDestroy() {
        instance = null
        scanLoopJob?.cancel()
        scanSignal.close()
        serviceScope.cancel()
        detachPassThroughOverlay()
        TranslationRuntimeBus.update {
            it.copy(
                isAccessibilityConnected = false,
                isOverlayAttached = false,
                status = EngineStatus.WAITING_ACCESSIBILITY
            )
        }
        super.onDestroy()
    }

    fun triggerImmediateRefresh() {
        isShadeOpen.set(false)
        requestScan(debounceMs = 0L)
    }

    fun forceClearOverlay() {
        passGeneration.incrementAndGet()
        clearOverlayOnMain()
    }

    fun applyPendingReverseDraftToInput(): Boolean {
        val reverseText = TranslationRuntimeBus.state.value.pendingReverseTranslated ?: return false
        val root = findActiveApplicationRoot() ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (!focused.isEditable || focused.isPassword) return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, reverseText)
        }
        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (ok) {
            TranslationRuntimeBus.update {
                it.copy(pendingReverseOriginal = null, pendingReverseTranslated = null)
            }
            requestScan(debounceMs = 20L)
        }
        return ok
    }

    private fun requestScan(debounceMs: Long) {
        scanSignal.trySend(debounceMs)
    }

    /**
     * Finds the true active application window root cleanly across stock Android, Samsung OneUI,
     * Xiaomi MIUI/HyperOS, and Oppo ColorOS (where `rootInActiveWindow` can return SystemUI or null).
     */
    private fun findActiveApplicationRoot(): AccessibilityNodeInfo? {
        try {
            val allWindows = windows
            if (!allWindows.isNullOrEmpty()) {
                val appWindow = allWindows
                    .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    .sortedWith(
                        compareByDescending<AccessibilityWindowInfo> { it.isActive }
                            .thenByDescending { it.isFocused }
                            .thenByDescending { it.layer }
                    )
                    .firstOrNull { win ->
                        val p = win.root?.packageName?.toString()
                        !p.isNullOrBlank() && p != SYSTEM_UI_PACKAGE && !isInputMethodPackage(p)
                    }
                appWindow?.root?.let { return it }
            }
        } catch (_: Exception) {
            // Fallback to rootInActiveWindow
        }
        val fallback = rootInActiveWindow
        val fallbackPkg = fallback?.packageName?.toString()
        if (fallback != null && fallbackPkg != SYSTEM_UI_PACKAGE && (fallbackPkg == null || !isInputMethodPackage(fallbackPkg))) {
            return fallback
        }
        return null
    }

    private suspend fun runTranslationPass(expectedGen: Long) {
        if (isShadeOpen.get()) {
            clearOverlayOnMain()
            return
        }

        val startNs = System.nanoTime()
        val app = VeloTransApp.instance
        val settings = app.prefsRepository.current
        val root = findActiveApplicationRoot()

        val pkg = root?.packageName?.toString() ?: activeAppPackage
        if (pkg.isNullOrBlank()) {
            clearOverlayOnMain()
            return
        }

        // Never translate our own UI, launchers, or SystemUI
        if (pkg == packageName || pkg in launcherPackages || pkg == SYSTEM_UI_PACKAGE) {
            clearOverlayOnMain()
            updateIdleState(settings, pkg, EngineStatus.IDLE_UNSELECTED_APP)
            return
        }

        activeAppPackage = pkg
        val appLabel = resolveAppLabel(pkg)

        // 1. HIGHEST PRIORITY: Banking / High-Security Package Check
        val pkgSecurity = SecurityGuard.checkPackage(pkg, appLabel, settings.userBlockedPackages)
        if (pkgSecurity.isBlocked) {
            clearOverlayOnMain()
            ScreenColorSampler.clearFrame()
            TranslationRuntimeBus.update {
                it.copy(
                    activePackage = pkg,
                    activeAppName = appLabel,
                    status = EngineStatus.BLOCKED_SECURITY_APP,
                    securityBlockReason = pkgSecurity.reason,
                    translatedNodeCount = 0,
                    pendingReverseOriginal = null,
                    pendingReverseTranslated = null
                )
            }
            return
        }

        val effectiveSource = settings.getEffectiveSourceLang(pkg)
        val effectiveTarget = settings.getEffectiveTargetLang(pkg)
        val isMessaging = MessagingAppDetector.isMessagingApp(pkg)
        val (effectiveBidi, isAutoMessagingBidi) = resolveEffectiveBidirectional(settings, pkg, isMessaging)

        // 2. Master ON/OFF Check
        if (!settings.masterEnabled) {
            clearOverlayOnMain()
            TranslationRuntimeBus.update {
                it.copy(
                    activePackage = pkg,
                    activeAppName = appLabel,
                    status = EngineStatus.PAUSED_BY_USER,
                    effectiveSourceLang = effectiveSource,
                    effectiveTargetLang = effectiveTarget,
                    effectiveBidirectional = effectiveBidi,
                    isAutoMessagingBidirectional = isAutoMessagingBidi,
                    securityBlockReason = null,
                    translatedNodeCount = 0
                )
            }
            return
        }

        // 3. Per-App Auto-Translate Check ("Chỉ hiện lên khi sử dụng App đã chọn")
        if (!settings.isAppAutoTranslateEnabled(pkg)) {
            clearOverlayOnMain()
            TranslationRuntimeBus.update {
                it.copy(
                    activePackage = pkg,
                    activeAppName = appLabel,
                    status = EngineStatus.IDLE_UNSELECTED_APP,
                    effectiveSourceLang = effectiveSource,
                    effectiveTargetLang = effectiveTarget,
                    effectiveBidirectional = effectiveBidi,
                    isAutoMessagingBidirectional = isAutoMessagingBidi,
                    securityBlockReason = null,
                    translatedNodeCount = 0
                )
            }
            return
        }

        if (root == null) {
            clearOverlayOnMain()
            return
        }

        // 4. BFS Accessibility Tree Extraction (up to 1500 nodes -> reaches full WebViews/Feeds!)
        val snapshot = extractWindowSnapshot(root)

        // 5. Runtime Security Screen Check (Password inputs, Biometric, PIN/OTP)
        val screenSecurity = SecurityGuard.checkRuntimeScreen(
            packageName = pkg,
            className = activeActivityClass,
            hasPasswordFieldVisible = snapshot.hasPasswordField
        )
        if (screenSecurity.isBlocked) {
            clearOverlayOnMain()
            ScreenColorSampler.clearFrame()
            TranslationRuntimeBus.update {
                it.copy(
                    activePackage = pkg,
                    activeAppName = appLabel,
                    status = EngineStatus.BLOCKED_SECURITY_APP,
                    securityBlockReason = screenSecurity.reason,
                    translatedNodeCount = 0,
                    pendingReverseOriginal = null,
                    pendingReverseTranslated = null
                )
            }
            return
        }

        // 6. Skip "Settings" Screen Check ("Giữ nguyên ngôn ngữ trong mục Cài đặt của các app")
        if (settings.skipAppSettingsScreens && SettingsScreenDetector.isSettingsScreen(
                packageName = pkg,
                activityClassName = activeActivityClass,
                topBarTexts = snapshot.topBarTexts,
                viewIds = snapshot.viewIds
            )
        ) {
            clearOverlayOnMain()
            TranslationRuntimeBus.update {
                it.copy(
                    activePackage = pkg,
                    activeAppName = appLabel,
                    status = EngineStatus.PAUSED_APP_SETTINGS,
                    effectiveSourceLang = effectiveSource,
                    effectiveTargetLang = effectiveTarget,
                    effectiveBidirectional = effectiveBidi,
                    isAutoMessagingBidirectional = isAutoMessagingBidi,
                    securityBlockReason = null,
                    translatedNodeCount = 0
                )
            }
            return
        }

        val engine = app.translationEngine
        val isDarkTheme = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        // 7. Primary Accessibility text nodes, OR ML Kit OCR fallback when view exposes no text (games/images/canvas)
        val candidates: List<ExtractedNode> = if (snapshot.textNodes.isNotEmpty()) {
            snapshot.textNodes
        } else if (settings.enableColorSamplingOcr && ScreenColorSampler.hasFreshFrame()) {
            val now = System.currentTimeMillis()
            if (now - lastOcrTimestampMs >= 250L) {
                lastOcrTimestampMs = now
                ScreenColorSampler.recognizeTextFromLatestFrame(effectiveSource).mapIndexed { idx, block ->
                    val lines = max(1, block.text.count { it == '\n' } + 1)
                    val estSize = (block.bounds.height() / lines.toFloat()) * 0.72f
                    ExtractedNode(
                        id = "ocr_$idx",
                        text = block.text,
                        bounds = block.bounds,
                        estimatedFontPx = estSize,
                        isSingleLine = lines == 1,
                        isBold = false,
                        alignment = Layout.Alignment.ALIGN_NORMAL
                    )
                }
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }

        // 8. Hybrid On-Device ML Kit + Batched Online Translation
        val translations = engine.translateBatch(
            texts = candidates.map { it.text },
            configuredSourceLang = effectiveSource,
            targetLang = effectiveTarget,
            preserveTechnicalTerms = settings.preserveTechnicalTerms,
            customTechnicalTerms = settings.customTechnicalTerms
        )

        // Abort render cleanly if the user switched away from this app while translation was in flight
        if (passGeneration.get() != expectedGen || isShadeOpen.get()) {
            return
        }

        val detectedLangCounts = HashMap<String, Int>()
        val overlayItems = ArrayList<OverlayTextItem>(translations.size)

        for (node in candidates) {
            val result = translations[node.text] ?: continue
            result.detectedSourceLang?.let { lang ->
                if (lang != effectiveTarget) {
                    detectedLangCounts[lang] = (detectedLangCounts[lang] ?: 0) + 1
                }
            }

            val style = ScreenColorSampler.sampleStyle(node.bounds, isDarkTheme)
            overlayItems.add(
                OverlayTextItem(
                    id = node.id,
                    bounds = node.bounds,
                    originalText = node.text,
                    translatedText = result.translatedText,
                    backgroundColor = style.backgroundColor,
                    textColor = style.textColor,
                    estimatedTextSizePx = node.estimatedFontPx,
                    isSingleLineHint = node.isSingleLine,
                    isBoldHint = node.isBold,
                    alignment = node.alignment
                )
            )
        }

        val dominantDetectedLang = detectedLangCounts.maxByOrNull { it.value }?.key
            ?: TranslationRuntimeBus.state.value.detectedConversationLang

        // 9. Bidirectional Reverse Translation for focused editable chat input (Target -> Source)
        var reverseBanner: ReversePreviewBanner? = null
        var pendingOrig: String? = null
        var pendingRev: String? = null

        if (effectiveBidi && snapshot.focusedEditableDraft != null) {
            val draft = snapshot.focusedEditableDraft
            val reverseTarget = when {
                effectiveSource != SupportedLanguages.AUTO_CODE -> effectiveSource
                !dominantDetectedLang.isNullOrBlank() && dominantDetectedLang != effectiveTarget -> dominantDetectedLang
                effectiveTarget != TranslateLanguage.ENGLISH -> TranslateLanguage.ENGLISH
                else -> null
            }

            if (reverseTarget != null && reverseTarget != effectiveTarget) {
                val revResult = engine.translateSingle(
                    rawText = draft.text,
                    configuredSourceLang = effectiveTarget,
                    targetLang = reverseTarget,
                    preserveTechnicalTerms = settings.preserveTechnicalTerms,
                    customTechnicalTerms = settings.customTechnicalTerms
                )
                if (revResult != null) {
                    val tgtShort = SupportedLanguages.findByCode(effectiveTarget).shortCode
                    val revShort = SupportedLanguages.findByCode(reverseTarget).shortCode
                    reverseBanner = ReversePreviewBanner(
                        anchorBounds = draft.bounds,
                        directionLabel = "$tgtShort ↔ $revShort",
                        reverseTranslatedText = revResult.translatedText
                    )
                    pendingOrig = draft.text
                    pendingRev = revResult.translatedText
                }
            }
        }

        if (passGeneration.get() != expectedGen || isShadeOpen.get()) {
            return
        }

        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

        // 10. Auto-ensure overlay window is attached and paint on main thread
        withContext(Dispatchers.Main.immediate) {
            ensureOverlayAttachedSync()
            overlayView?.let { view ->
                view.visibility = if (overlayItems.isEmpty() && reverseBanner == null) {
                    View.INVISIBLE
                } else {
                    View.VISIBLE
                }
                view.updateContent(
                    items = overlayItems,
                    fontScalePercent = settings.fontScalePercent,
                    reverseBanner = reverseBanner
                )
            }
        }

        TranslationRuntimeBus.update {
            it.copy(
                activePackage = pkg,
                activeAppName = appLabel,
                status = EngineStatus.ACTIVE_TRANSLATING,
                effectiveSourceLang = effectiveSource,
                effectiveTargetLang = effectiveTarget,
                detectedConversationLang = dominantDetectedLang,
                effectiveBidirectional = effectiveBidi,
                isAutoMessagingBidirectional = isAutoMessagingBidi,
                lastLatencyMs = elapsedMs,
                translatedNodeCount = overlayItems.size,
                extractedCandidateCount = candidates.size,
                securityBlockReason = null,
                pendingReverseOriginal = pendingOrig,
                pendingReverseTranslated = pendingRev
            )
        }
    }

    private fun resolveEffectiveBidirectional(
        settings: GlobalSettings,
        pkg: String,
        isMessaging: Boolean
    ): Pair<Boolean, Boolean> {
        TranslationRuntimeBus.getSessionBidirectionalOverride(pkg)?.let { manual ->
            return manual to false
        }
        val appCfg = settings.appConfigs[pkg]
        when (appCfg?.bidirectionalMode) {
            BidirectionalMode.FORCE_ON -> return true to false
            BidirectionalMode.FORCE_OFF -> return false to false
            else -> Unit
        }
        if (settings.autoBidirectionalForMessaging && isMessaging) {
            return true to true
        }
        return settings.bidirectionalEnabled to false
    }

    private fun extractWindowSnapshot(root: AccessibilityNodeInfo): ExtractionSnapshot {
        val textNodes = ArrayList<ExtractedNode>(64)
        val topBarTexts = ArrayList<String>(10)
        val viewIds = ArrayList<String>(24)
        val seenBoundsKeys = HashSet<String>(64)
        var hasPassword = false
        var focusedDraft: ExtractedDraftNode? = null

        val topBarLimitY = (screenHeightPx * 0.18f).toInt()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Rect?>>(128)
        queue.addLast(root to null)

        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES_PER_PASS) {
            val (node, parentBounds) = queue.removeFirst()
            visited++

            if (node.isPassword) {
                hasPassword = true
            }

            node.viewIdResourceName?.let { id ->
                if (viewIds.size < 48) viewIds.add(id)
            }

            val rect = Rect()
            node.getBoundsInScreen(rect)

            val onScreen = rect.width() > 6 && rect.height() > 6 &&
                rect.right > 0 && rect.left < screenWidthPx &&
                rect.bottom > 0 && rect.top < screenHeightPx

            // Extract text from node.text first, or fallback to contentDescription for
            // Flutter / React Native / Facebook / Telegram / WebView text nodes
            val directText = node.text?.toString()?.trim()
            val className = node.className?.toString().orEmpty()
            val isImageWidget = className.contains("ImageView", ignoreCase = true) ||
                className.contains("ImageButton", ignoreCase = true)
            val fallbackDesc = if (directText.isNullOrEmpty() && !isImageWidget && !node.isEditable) {
                node.contentDescription?.toString()?.trim()?.takeIf { desc ->
                    desc.length >= 3 &&
                        !node.isCheckable &&
                        rect.width() >= (52 * density) &&
                        (rect.width() > rect.height() * 1.4f || desc.length >= 10)
                }
            } else {
                null
            }
            val rawText = directText?.takeIf { it.isNotEmpty() } ?: fallbackDesc

            if (onScreen && !rawText.isNullOrEmpty()) {
                if (rect.top <= topBarLimitY && topBarTexts.size < 14) {
                    topBarTexts.add(rawText)
                }

                if (node.isEditable) {
                    if (node.isFocused && !node.isPassword && rawText.length >= 2) {
                        focusedDraft = ExtractedDraftNode(text = rawText, bounds = Rect(rect))
                    }
                } else if (!node.isPassword && node.isVisibleToUser && hasNoTextChildren(node)) {
                    val boundsKey = "${rect.left}_${rect.top}_${rect.right}_${rect.bottom}"
                    if (seenBoundsKeys.add(boundsKey)) {
                        val isButtonOrTab = className.contains("Button", ignoreCase = true) ||
                            className.contains("Tab", ignoreCase = true)
                        val isCentered = isButtonOrTab || (parentBounds != null &&
                            parentBounds.width() > rect.width() + 20 &&
                            abs((rect.centerX() - parentBounds.centerX())) <= 18)

                        val (estFontPx, singleLine) = estimateFontMetrics(rawText, rect)
                        val isHeadingOrBold = isButtonOrTab ||
                            rect.top <= topBarLimitY ||
                            estFontPx >= 17.5f * density

                        textNodes.add(
                            ExtractedNode(
                                id = boundsKey,
                                text = rawText,
                                bounds = Rect(rect),
                                estimatedFontPx = estFontPx,
                                isSingleLine = singleLine,
                                isBold = isHeadingOrBold,
                                alignment = if (isCentered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
                            )
                        )
                    }
                }
            }

            // Always traverse children of containers (WebViews / Compose / Flutter parents may report
            // isVisibleToUser = false even when their child text nodes are visible!)
            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChild(i) ?: continue
                queue.addLast(child to rect)
            }
        }

        return ExtractionSnapshot(
            textNodes = textNodes,
            topBarTexts = topBarTexts,
            viewIds = viewIds,
            hasPasswordField = hasPassword,
            focusedEditableDraft = focusedDraft
        )
    }

    private fun hasNoTextChildren(node: AccessibilityNodeInfo): Boolean {
        val count = node.childCount
        if (count == 0) return true
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            if (!child.text.isNullOrBlank()) return false
        }
        return true
    }

    private fun estimateFontMetrics(text: String, bounds: Rect): Pair<Float, Boolean> {
        val h = bounds.height().toFloat()
        val w = bounds.width().toFloat()
        val explicitLines = text.count { it == '\n' } + 1

        val typicalSingleLineMaxH = 44f * density
        val likelySingleLine = explicitLines == 1 &&
            (h <= typicalSingleLineMaxH && (w / max(1f, h) >= 1.6f || text.length <= 28))

        if (likelySingleLine) {
            val estPx = (h * 0.62f).coerceIn(10f * density, 30f * density)
            return estPx to true
        }

        val assumedCharWidth = 7.6f * density
        val charsPerLine = max(6f, w / assumedCharWidth)
        val estWrappedLines = max(explicitLines.toFloat(), kotlin.math.ceil(text.length / charsPerLine))
            .coerceIn(1f, 30f)
        val lineHeight = h / estWrappedLines
        val estPx = (lineHeight * 0.72f).coerceIn(11f * density, 22f * density)
        return estPx to false
    }

    private fun ensureOverlayAttached() {
        mainHandler.post { ensureOverlayAttachedSync() }
    }

    private fun ensureOverlayAttachedSync() {
        val existing = overlayView
        if (existing != null && existing.isAttachedToWindow) {
            return
        }
        val wm = windowManager ?: return
        val view = TranslationOverlayView(this)

        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        fun buildParams(windowType: Int): WindowManager.LayoutParams {
            return WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                windowType,
                baseFlags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }

        // Primary: TYPE_ACCESSIBILITY_OVERLAY (zero extra permissions, passes Android 12+ touch rules)
        val attached = runCatching {
            wm.addView(view, buildParams(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY))
            overlayView = view
            true
        }.getOrElse { accErr ->
            Log.w(TAG, "TYPE_ACCESSIBILITY_OVERLAY failed: ${accErr.message}")
            // Fallback for restrictive OEM ROMs (MIUI/HyperOS/ColorOS): TYPE_APPLICATION_OVERLAY if granted
            if (Settings.canDrawOverlays(this)) {
                runCatching {
                    wm.addView(view, buildParams(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY))
                    overlayView = view
                    true
                }.getOrElse { appErr ->
                    Log.e(TAG, "TYPE_APPLICATION_OVERLAY fallback failed: ${appErr.message}")
                    false
                }
            } else {
                false
            }
        }

        TranslationRuntimeBus.update { it.copy(isOverlayAttached = attached) }
    }

    private fun detachPassThroughOverlay() {
        mainHandler.post {
            val view = overlayView ?: return@post
            runCatching { windowManager?.removeViewImmediate(view) }
            overlayView = null
        }
    }

    private fun clearOverlayOnMain() {
        mainHandler.post {
            overlayView?.let { view ->
                view.clearAll()
                view.visibility = View.INVISIBLE
            }
        }
    }

    private fun updateIdleState(settings: GlobalSettings, pkg: String, status: EngineStatus) {
        TranslationRuntimeBus.update {
            it.copy(
                activePackage = pkg,
                activeAppName = resolveAppLabel(pkg),
                status = status,
                effectiveSourceLang = settings.sourceLanguage,
                effectiveTargetLang = settings.targetLanguage,
                effectiveBidirectional = settings.bidirectionalEnabled,
                isAutoMessagingBidirectional = false,
                translatedNodeCount = 0,
                extractedCandidateCount = 0,
                securityBlockReason = null,
                pendingReverseOriginal = null,
                pendingReverseTranslated = null
            )
        }
    }

    private fun updateDisplayMetrics() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager?.defaultDisplay?.getRealMetrics(metrics)
        if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
            screenWidthPx = metrics.widthPixels
            screenHeightPx = metrics.heightPixels
            density = metrics.density.coerceAtLeast(1f)
        }
    }

    private fun resolveLauncherPackages(): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val matches = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return matches.mapNotNull { it.activityInfo?.packageName }.toSet()
    }

    private fun resolveAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.')
        }
    }

    private fun isInputMethodPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower.contains("inputmethod") ||
            lower.contains("keyboard") ||
            lower.contains("gboard") ||
            lower.contains("labankey") ||
            lower.contains("swiftkey") ||
            lower.contains("honeyboard")
    }

    companion object {
        private const val TAG = "VeloTransService"
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val MAX_NODES_PER_PASS = 1500

        @Volatile
        var instance: ScreenTranslateAccessibilityService? = null
            private set
    }
}
