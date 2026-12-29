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
import com.velotrans.screentranslate.engine.TranslationResult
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
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
    val packageName: String,
    val textNodes: List<ExtractedNode>,
    val topBarTexts: List<String>,
    val viewIds: List<String>,
    val hasPasswordField: Boolean,
    val focusedEditableDraft: ExtractedDraftNode?
)

private data class TraversalItem(
    val node: AccessibilityNodeInfo,
    val parentBounds: Rect?,
    val clipRect: Rect
)

/**
 * Core zero-latency real-time screen translation AccessibilityService.
 * Uses a 2-phase rendering pipeline:
 *  - Phase A (Instant < 5ms): Synchronous L1 cache repaint so translated text sticks at 60 FPS during scrolling.
 *  - Phase B (Background): Translates uncached texts (Offline ML Kit or single-POST multi-q online),
 *    then RE-EXTRACTS live bounds right before painting so text NEVER renders at stale pre-scroll coordinates!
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
    private var statusBarHeightPx: Int = 72
    private var density: Float = 3f

    // Separate conflated channels: fastRepaint tracks live scroll at 60 FPS; translateChannel settles & translates uncached text
    private val fastRepaintSignal = Channel<Unit>(Channel.CONFLATED)
    private val translateSignal = Channel<Long>(Channel.CONFLATED)
    private val passGeneration = AtomicLong(0L)
    private val isShadeOpen = AtomicBoolean(false)
    private val lastScrollEventMs = AtomicLong(0L)

    private var fastRepaintJob: Job? = null
    private var translateLoopJob: Job? = null
    private var positionSyncJob: Job? = null
    private var lastOcrTimestampMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AccessibilityAutoRestore.markGranted(this)

        windowManager = getSystemService(WindowManager::class.java)
        updateDisplayMetrics()
        launcherPackages = resolveLauncherPackages()

        ensureOverlayAttached()
        startWorkerLoops()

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

        TranslationForegroundService.start(this)

        serviceScope.launch {
            VeloTransApp.instance.prefsRepository.settings.collect {
                requestFullRefresh(debounceMs = 0L)
            }
        }
    }

    private fun startWorkerLoops() {
        fastRepaintJob?.cancel()
        fastRepaintJob = serviceScope.launch {
            for (unit in fastRepaintSignal) {
                while (fastRepaintSignal.tryReceive().isSuccess) { /* conflate */ }
                try {
                    runFastCacheRepaintPass()
                } catch (_: Exception) {
                }
            }
        }

        translateLoopJob?.cancel()
        translateLoopJob = serviceScope.launch {
            for (debounceMs in translateSignal) {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                while (translateSignal.tryReceive().isSuccess) { /* conflate */ }

                // If the user is still mid-fling scrolling, wait briefly for scroll to settle
                val sinceScroll = System.currentTimeMillis() - lastScrollEventMs.get()
                if (sinceScroll in 0L until 130L) {
                    delay(130L - sinceScroll)
                    while (translateSignal.tryReceive().isSuccess) { /* conflate */ }
                }

                val gen = passGeneration.get()
                try {
                    runBackgroundTranslateAndFreshPaint(expectedGen = gen)
                } catch (e: Exception) {
                    Log.w(TAG, "Translation pass error: ${e.message}")
                }
            }
        }

        // Lightweight coordinate sync ticker (every 350ms ONLY while actively translating an enabled app)
        // Keeps overlay boxes locked 1:1 when browsers (Opera/Chrome) silently hide/show their URL bar!
        positionSyncJob?.cancel()
        positionSyncJob = serviceScope.launch {
            while (true) {
                delay(350L)
                val runtime = TranslationRuntimeBus.state.value
                if (runtime.status == EngineStatus.ACTIVE_TRANSLATING &&
                    runtime.translatedNodeCount > 0 &&
                    !isShadeOpen.get()
                ) {
                    fastRepaintSignal.trySend(Unit)
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val eventPkg = event.packageName?.toString()
        val eventClass = event.className?.toString()

        // Monitor window-list changes so closing NotificationShade / Lockscreen IMMEDIATELY restores translation!
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val shadeCovering = isSystemOverlayCoveringScreen()
            if (shadeCovering) {
                isShadeOpen.set(true)
                clearOverlayOnMain()
            } else if (isShadeOpen.getAndSet(false)) {
                requestFullRefresh(debounceMs = 20L)
            }
            return
        }

        if (eventPkg == SYSTEM_UI_PACKAGE) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                if (eventClass?.contains("Keyguard", ignoreCase = true) == true ||
                    eventClass?.contains("NotificationShade", ignoreCase = true) == true ||
                    eventClass?.contains("StatusBar", ignoreCase = true) == true ||
                    eventClass?.contains("Recents", ignoreCase = true) == true
                ) {
                    isShadeOpen.set(true)
                    clearOverlayOnMain()
                } else if (!isSystemOverlayCoveringScreen() && isShadeOpen.getAndSet(false)) {
                    requestFullRefresh(debounceMs = 20L)
                }
            }
            return
        }

        // Ignore software keyboard packages (IME) so typing never wipes chat overlay
        if (eventPkg != null && isInputMethodPackage(eventPkg)) {
            return
        }

        // Ignore events from our own overlay window! Only clear overlay when the user actually
        // opens our own UI Activity (MainActivity / QuickControlActivity), NEVER when our own
        // TranslationOverlayView updates or renders on HarmonyOS/EMUI/Android!
        if (eventPkg == packageName) {
            val isOwnUiActivity = !eventClass.isNullOrBlank() && (
                eventClass.contains("MainActivity", ignoreCase = true) ||
                    eventClass.contains("QuickControlActivity", ignoreCase = true)
                )
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && isOwnUiActivity) {
                isShadeOpen.set(false)
                activeAppPackage = packageName
                passGeneration.incrementAndGet()
                clearOverlayOnMain()
                updateIdleState(
                    VeloTransApp.instance.prefsRepository.current,
                    packageName,
                    EngineStatus.IDLE_UNSELECTED_APP
                )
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
            requestFullRefresh(debounceMs = 25L)
            return
        }

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            lastScrollEventMs.set(System.currentTimeMillis())
            // Phase A: Instantly reposition cached translations at 60 FPS
            fastRepaintSignal.trySend(Unit)
            // Phase B: Translate newly scrolled-in texts once scroll settles
            translateSignal.trySend(140L)
            return
        }

        // Content changed / text changed / focus changed
        fastRepaintSignal.trySend(Unit)
        val settleDelay = if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) 80L else 55L
        translateSignal.trySend(settleDelay)
    }

    override fun onInterrupt() {
        clearOverlayOnMain()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateDisplayMetrics()
        requestFullRefresh(debounceMs = 40L)
    }

    override fun onDestroy() {
        instance = null
        fastRepaintJob?.cancel()
        translateLoopJob?.cancel()
        positionSyncJob?.cancel()
        fastRepaintSignal.close()
        translateSignal.close()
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
        requestFullRefresh(debounceMs = 0L)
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
            requestFullRefresh(debounceMs = 20L)
        }
        return ok
    }

    private fun requestFullRefresh(debounceMs: Long) {
        fastRepaintSignal.trySend(Unit)
        translateSignal.trySend(debounceMs)
    }

    private fun isSystemOverlayCoveringScreen(): Boolean {
        return try {
            val allWindows = windows ?: return false
            val hasFullSystemCover = allWindows.any { win ->
                if (win.type != AccessibilityWindowInfo.TYPE_SYSTEM) return@any false
                val r = Rect()
                win.getBoundsInScreen(r)
                val pkg = win.root?.packageName?.toString()
                pkg == SYSTEM_UI_PACKAGE &&
                    r.height() > (screenHeightPx * 0.45f) &&
                    r.width() > (screenWidthPx * 0.6f)
            }
            hasFullSystemCover
        } catch (_: Exception) {
            false
        }
    }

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
        }
        val fallback = rootInActiveWindow
        val fallbackPkg = fallback?.packageName?.toString()
        if (fallback != null && fallbackPkg != SYSTEM_UI_PACKAGE && (fallbackPkg == null || !isInputMethodPackage(fallbackPkg))) {
            return fallback
        }
        return null
    }

    /**
     * Phase A: Ultra-fast synchronous cache repaint (< 4ms) so already-translated text moves
     * lock-step with the page during scrolling with ZERO ghosting or stale coordinates!
     */
    private suspend fun runFastCacheRepaintPass() {
        if (isShadeOpen.get() || isSystemOverlayCoveringScreen()) {
            clearOverlayOnMain()
            return
        }

        val app = VeloTransApp.instance
        val settings = app.prefsRepository.current
        if (!settings.masterEnabled) return

        val root = findActiveApplicationRoot() ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg == packageName || pkg in launcherPackages || pkg == SYSTEM_UI_PACKAGE) {
            clearOverlayOnMain()
            return
        }
        if (!settings.isAppAutoTranslateEnabled(pkg)) return
        if (SecurityGuard.checkPackage(pkg, null, settings.userBlockedPackages).isBlocked) {
            clearOverlayOnMain()
            return
        }

        val snapshot = extractWindowSnapshot(root, pkg)
        if (snapshot.hasPasswordField) {
            clearOverlayOnMain()
            return
        }
        if (settings.skipAppSettingsScreens && SettingsScreenDetector.isSettingsScreen(
                packageName = pkg,
                activityClassName = activeActivityClass,
                topBarTexts = snapshot.topBarTexts,
                viewIds = snapshot.viewIds
            )
        ) {
            clearOverlayOnMain()
            return
        }

        val effectiveSource = settings.getEffectiveSourceLang(pkg)
        val effectiveTarget = settings.getEffectiveTargetLang(pkg)
        val (cachedHits, _) = app.translationEngine.lookupCacheInstant(
            texts = snapshot.textNodes.map { it.text },
            configuredSourceLang = effectiveSource,
            targetLang = effectiveTarget,
            preserveTechnicalTerms = settings.preserveTechnicalTerms,
            customTechnicalTerms = settings.customTechnicalTerms
        )

        val overlayItems = buildOverlayItems(snapshot.textNodes, cachedHits)
        renderOverlayOnMain(overlayItems, settings.fontScalePercent, reverseBanner = null)
    }

    /**
     * Phase B: Full pass that validates security/settings, translates any uncached texts,
     * and ALWAYS re-extracts fresh live screen coordinates right before painting!
     */
    private suspend fun runBackgroundTranslateAndFreshPaint(expectedGen: Long) {
        if (isShadeOpen.get() || isSystemOverlayCoveringScreen()) {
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
                    extractedCandidateCount = 0,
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

        // 3. Per-App Auto-Translate Check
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

        // 4. Extract live accessibility tree
        val snapshot = extractWindowSnapshot(root, pkg)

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

        // 6. Skip "Settings" Screen Check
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

        // 7. Primary Accessibility nodes OR OCR fallback when view exposes zero text (games/images)
        val usedOcr: Boolean
        val candidates: List<ExtractedNode> = if (snapshot.textNodes.isNotEmpty()) {
            usedOcr = false
            snapshot.textNodes
        } else if (settings.enableColorSamplingOcr && ScreenColorSampler.hasFreshFrame()) {
            val now = System.currentTimeMillis()
            if (now - lastOcrTimestampMs >= 320L) {
                lastOcrTimestampMs = now
                usedOcr = true
                ScreenColorSampler.recognizeTextFromLatestFrame(effectiveSource).mapIndexed { idx, block ->
                    val lines = max(1, block.text.count { it == '\n' } + 1)
                    val estSize = ((block.bounds.height() / lines.toFloat()) * 0.65f)
                        .coerceIn(10f * density, 20f * density)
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
                usedOcr = false
                emptyList()
            }
        } else {
            usedOcr = false
            emptyList()
        }

        // 8. Translate (returns instant L1 cache hits + newly translated results)
        val translations = engine.translateBatch(
            texts = candidates.map { it.text },
            configuredSourceLang = effectiveSource,
            targetLang = effectiveTarget,
            preserveTechnicalTerms = settings.preserveTechnicalTerms,
            customTechnicalTerms = settings.customTechnicalTerms
        )

        if (passGeneration.get() != expectedGen || isShadeOpen.get() || isSystemOverlayCoveringScreen()) {
            return
        }

        // 9. CRITICAL ANTI-MISALIGNMENT STEP:
        //    Re-query FRESH LIVE node bounds right after translation returns so if the user scrolled
        //    even 1 pixel while translation was in flight, text ALWAYS paints on its EXACT LIVE Rect!
        val liveNodes: List<ExtractedNode>
        val liveTranslations: Map<String, TranslationResult>
        val liveDraft: ExtractedDraftNode?

        if (!usedOcr) {
            val freshRoot = findActiveApplicationRoot()
            val freshPkg = freshRoot?.packageName?.toString()
            if (freshRoot != null && freshPkg == pkg) {
                val freshSnapshot = extractWindowSnapshot(freshRoot, pkg)
                if (freshSnapshot.hasPasswordField) {
                    clearOverlayOnMain()
                    return
                }
                liveNodes = freshSnapshot.textNodes
                liveDraft = freshSnapshot.focusedEditableDraft
                val (freshHits, _) = engine.lookupCacheInstant(
                    texts = liveNodes.map { it.text },
                    configuredSourceLang = effectiveSource,
                    targetLang = effectiveTarget,
                    preserveTechnicalTerms = settings.preserveTechnicalTerms,
                    customTechnicalTerms = settings.customTechnicalTerms
                )
                liveTranslations = if (freshHits.isNotEmpty()) freshHits else translations
            } else {
                // User already left this app! Abort cleanly.
                clearOverlayOnMain()
                return
            }
        } else {
            liveNodes = candidates
            liveTranslations = translations
            liveDraft = snapshot.focusedEditableDraft
        }

        val detectedLangCounts = HashMap<String, Int>()
        for (res in liveTranslations.values) {
            res.detectedSourceLang?.let { lang ->
                if (lang != effectiveTarget) {
                    detectedLangCounts[lang] = (detectedLangCounts[lang] ?: 0) + 1
                }
            }
        }
        val dominantDetectedLang = detectedLangCounts.maxByOrNull { it.value }?.key
            ?: TranslationRuntimeBus.state.value.detectedConversationLang

        val overlayItems = buildOverlayItems(liveNodes, liveTranslations)

        // 10. Bidirectional Reverse Translation for focused editable chat input (Target -> Source)
        var reverseBanner: ReversePreviewBanner? = null
        var pendingOrig: String? = null
        var pendingRev: String? = null

        if (effectiveBidi && liveDraft != null) {
            val reverseTarget = when {
                effectiveSource != SupportedLanguages.AUTO_CODE -> effectiveSource
                !dominantDetectedLang.isNullOrBlank() && dominantDetectedLang != effectiveTarget -> dominantDetectedLang
                effectiveTarget != TranslateLanguage.ENGLISH -> TranslateLanguage.ENGLISH
                else -> null
            }

            if (reverseTarget != null && reverseTarget != effectiveTarget) {
                val revResult = engine.translateSingle(
                    rawText = liveDraft.text,
                    configuredSourceLang = effectiveTarget,
                    targetLang = reverseTarget,
                    preserveTechnicalTerms = settings.preserveTechnicalTerms,
                    customTechnicalTerms = settings.customTechnicalTerms
                )
                if (revResult != null) {
                    val tgtShort = SupportedLanguages.findByCode(effectiveTarget).shortCode
                    val revShort = SupportedLanguages.findByCode(reverseTarget).shortCode
                    reverseBanner = ReversePreviewBanner(
                        anchorBounds = liveDraft.bounds,
                        directionLabel = "$tgtShort ↔ $revShort",
                        reverseTranslatedText = revResult.translatedText
                    )
                    pendingOrig = liveDraft.text
                    pendingRev = revResult.translatedText
                }
            }
        }

        if (passGeneration.get() != expectedGen || isShadeOpen.get() || isSystemOverlayCoveringScreen()) {
            return
        }

        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        renderOverlayOnMain(overlayItems, settings.fontScalePercent, reverseBanner)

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
                extractedCandidateCount = liveNodes.size,
                securityBlockReason = null,
                pendingReverseOriginal = pendingOrig,
                pendingReverseTranslated = pendingRev
            )
        }
    }

    private fun buildOverlayItems(
        nodes: List<ExtractedNode>,
        translations: Map<String, TranslationResult>
    ): List<OverlayTextItem> {
        val isDarkTheme = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val items = ArrayList<OverlayTextItem>(translations.size)
        for (node in nodes) {
            val res = translations[node.text] ?: continue
            val style = ScreenColorSampler.sampleStyle(node.bounds, isDarkTheme)
            items.add(
                OverlayTextItem(
                    id = node.id,
                    bounds = node.bounds,
                    originalText = node.text,
                    translatedText = res.translatedText,
                    backgroundColor = style.backgroundColor,
                    textColor = style.textColor,
                    estimatedTextSizePx = node.estimatedFontPx,
                    isSingleLineHint = node.isSingleLine,
                    isBoldHint = node.isBold,
                    alignment = node.alignment
                )
            )
        }
        return items
    }

    private suspend fun renderOverlayOnMain(
        items: List<OverlayTextItem>,
        fontScalePercent: Int,
        reverseBanner: ReversePreviewBanner?
    ) {
        withContext(Dispatchers.Main.immediate) {
            ensureOverlayAttachedSync()
            overlayView?.let { view ->
                // Keep overlay view stably VISIBLE (transparent when empty) so toggling visibility
                // never triggers HarmonyOS/OEM TYPE_WINDOW_STATE_CHANGED self-clear storms!
                if (view.visibility != View.VISIBLE) {
                    view.visibility = View.VISIBLE
                }
                view.updateContent(
                    items = items,
                    fontScalePercent = fontScalePercent,
                    reverseBanner = reverseBanner
                )
            }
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

    /**
     * Surgical BFS Accessibility Tree extractor with:
     * - Viewport clipping through WebView / RecyclerView / ScrollView containers (never bleeds onto URL/nav bars!)
     * - Deep text-descendant check (never turns a whole video card `<a>` into a giant black rectangle!)
     * - Overlap deduplication (smallest/innermost leaf text wins)
     * - API 30+ exact `extraRenderingInfo.textSizeInPx` + CJK-weighted font estimation
     */
    private fun extractWindowSnapshot(root: AccessibilityNodeInfo, pkg: String): ExtractionSnapshot {
        val rawNodes = ArrayList<ExtractedNode>(64)
        val topBarTexts = ArrayList<String>(10)
        val viewIds = ArrayList<String>(24)
        var hasPassword = false
        var focusedDraft: ExtractedDraftNode? = null

        val screenViewport = Rect(0, statusBarHeightPx, screenWidthPx, screenHeightPx)
        val topBarLimitY = (screenHeightPx * 0.18f).toInt()
        val queue = ArrayDeque<TraversalItem>(128)
        queue.addLast(TraversalItem(root, null, Rect(screenViewport)))

        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES_PER_PASS) {
            val (node, parentBounds, currentClip) = queue.removeFirst()
            visited++

            if (node.isPassword) {
                hasPassword = true
            }

            node.viewIdResourceName?.let { id ->
                if (viewIds.size < 48) viewIds.add(id)
            }

            val rect = Rect()
            node.getBoundsInScreen(rect)
            val className = node.className?.toString().orEmpty()

            // Clip child viewport when entering a WebView or scrollable container so scrolled-off
            // items behind browser URL bars or bottom toolbars are cleanly excluded!
            val nextClip = if (isClippingContainer(node, className) && rect.width() > 40 && rect.height() > 40) {
                Rect(currentClip).apply { intersect(rect) }
            } else {
                currentClip
            }

            val clipped = Rect(rect)
            val insideViewport = clipped.intersect(currentClip) &&
                clipped.width() >= (8 * density).toInt() &&
                clipped.height() >= (8 * density).toInt()

            // Require at least 80% of the text node's height to be visible inside viewport,
            // AND drop partially clipped cards bleeding off the top/bottom edges of a WebView/ScrollView
            val edgeClippedTop = rect.top < currentClip.top - (16 * density).toInt()
            val edgeClippedBottom = rect.bottom > currentClip.bottom + (16 * density).toInt()
            val mostlyVisible = insideViewport &&
                !edgeClippedTop &&
                !edgeClippedBottom &&
                (rect.height() <= 0 || clipped.height().toFloat() / rect.height().toFloat() >= 0.80f)

            val directText = node.text?.toString()?.trim()
            val isImageWidget = className.contains("ImageView", ignoreCase = true) ||
                className.contains("ImageButton", ignoreCase = true) ||
                className.contains("WebView", ignoreCase = true)

            // STRICT RULE: Only use contentDescription on true leaf nodes (childCount == 0) that are
            // text-proportioned (NOT huge media card wrappers!)
            val fallbackDesc = if (directText.isNullOrEmpty() &&
                node.childCount == 0 &&
                !isImageWidget &&
                !node.isEditable &&
                !node.isCheckable &&
                mostlyVisible &&
                clipped.height() <= (92 * density).toInt()
            ) {
                node.contentDescription?.toString()?.trim()?.takeIf { desc ->
                    desc.length >= 2 &&
                        clipped.width() >= (36 * density).toInt() &&
                        (clipped.height() <= (48 * density).toInt() || desc.length >= 8)
                }
            } else {
                null
            }

            val rawText = directText?.takeIf { it.isNotEmpty() } ?: fallbackDesc

            if (mostlyVisible && !rawText.isNullOrEmpty()) {
                if (clipped.top <= topBarLimitY && topBarTexts.size < 14) {
                    topBarTexts.add(rawText)
                }

                if (node.isEditable) {
                    if (node.isFocused && !node.isPassword && rawText.length >= 2) {
                        focusedDraft = ExtractedDraftNode(text = rawText, bounds = Rect(clipped))
                    }
                } else if (!node.isPassword &&
                    node.isVisibleToUser &&
                    !isOversizedContainerForText(rawText, clipped) &&
                    !hasTextDescendant(node, maxDepth = 5)
                ) {
                    val (estFontPx, singleLine) = resolveFontMetrics(node, rawText, clipped)
                    val isButtonOrTab = className.contains("Button", ignoreCase = true) ||
                        className.contains("Tab", ignoreCase = true)
                    val isNarrowCentered = singleLine &&
                        rawText.length <= 16 &&
                        parentBounds != null &&
                        clipped.width() < (parentBounds.width() * 0.72f) &&
                        abs(clipped.centerX() - parentBounds.centerX()) <= (14 * density)
                    val isCentered = isButtonOrTab || isNarrowCentered
                    val isHeadingOrBold = isButtonOrTab ||
                        (clipped.top <= topBarLimitY && rawText.length <= 24) ||
                        estFontPx >= 17.5f * density

                    rawNodes.add(
                        ExtractedNode(
                            id = "${clipped.left}_${clipped.top}_${clipped.right}_${clipped.bottom}",
                            text = rawText,
                            bounds = Rect(clipped),
                            estimatedFontPx = estFontPx,
                            isSingleLine = singleLine,
                            isBold = isHeadingOrBold,
                            alignment = if (isCentered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
                        )
                    )
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChild(i) ?: continue
                queue.addLast(TraversalItem(child, rect, nextClip))
            }
        }

        // Deduplicate overlapping nodes: smallest (innermost leaf) always wins, dropping container wrappers!
        val deduplicated = deduplicateOverlappingNodes(rawNodes)

        return ExtractionSnapshot(
            packageName = pkg,
            textNodes = deduplicated,
            topBarTexts = topBarTexts,
            viewIds = viewIds,
            hasPasswordField = hasPassword,
            focusedEditableDraft = focusedDraft
        )
    }

    private fun isClippingContainer(node: AccessibilityNodeInfo, className: String): Boolean {
        if (node.isScrollable) return true
        return className.contains("WebView", ignoreCase = true) ||
            className.contains("RecyclerView", ignoreCase = true) ||
            className.contains("ScrollView", ignoreCase = true) ||
            className.contains("ListView", ignoreCase = true) ||
            className.contains("ViewPager", ignoreCase = true)
    }

    /**
     * Deeply checks whether any descendant node up to [maxDepth] levels down holds visible text.
     * Prevents parent HTML `<a>` / card containers from drawing giant boxes over thumbnails!
     */
    private fun hasTextDescendant(node: AccessibilityNodeInfo, maxDepth: Int): Boolean {
        if (maxDepth <= 0) return false
        val count = node.childCount
        if (count == 0) return false
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            if (!child.text.isNullOrBlank()) return true
            if (child.childCount > 0 && hasTextDescendant(child, maxDepth - 1)) return true
        }
        return false
    }

    /**
     * Rejects huge media-card wrappers whose pixel area is wildly too tall for a short label
     * (e.g. a 180dp-tall video card containing thumbnail + 1 short line of text).
     */
    private fun isOversizedContainerForText(text: String, bounds: Rect): Boolean {
        val heightDp = bounds.height() / density
        val widthDp = max(1f, bounds.width() / density)
        val emLen = computeWeightedEmLength(text)
        // Expected max lines at comfortable 16dp text size
        val expectedLinesAt16dp = max(1f, ceil(emLen / max(3f, widthDp / 16f)))
        val maxReasonableHeightDp = expectedLinesAt16dp * 34f + 26f
        return heightDp > max(120f, maxReasonableHeightDp)
    }

    private fun deduplicateOverlappingNodes(nodes: List<ExtractedNode>): List<ExtractedNode> {
        if (nodes.size <= 1) return nodes
        val sorted = nodes.sortedBy { it.bounds.width().toLong() * it.bounds.height().toLong() }
        val accepted = ArrayList<ExtractedNode>(sorted.size)
        for (candidate in sorted) {
            val candArea = max(1L, candidate.bounds.width().toLong() * candidate.bounds.height().toLong())
            val overlapsExisting = accepted.any { kept ->
                val inter = Rect()
                if (!inter.setIntersect(candidate.bounds, kept.bounds)) return@any false
                val interArea = inter.width().toLong() * inter.height().toLong()
                val keptArea = max(1L, kept.bounds.width().toLong() * kept.bounds.height().toLong())
                val ratioOfKept = interArea.toFloat() / keptArea.toFloat()
                val ratioOfCand = interArea.toFloat() / candArea.toFloat()
                ratioOfKept >= 0.35f || ratioOfCand >= 0.35f
            }
            if (!overlapsExisting) {
                accepted.add(candidate)
            }
        }
        // Return in descending area order so smaller floating pills (e.g. "Mở trong ứng dụng")
        // ALWAYS render cleanly on top if any subtle edge touches
        return accepted.sortedByDescending { it.bounds.width().toLong() * it.bounds.height().toLong() }
    }

    /**
     * Synchronizes font size 1:1 with original text:
     * 1. On Android 11+ (API 30+), reads native `node.extraRenderingInfo?.textSizeInPx` directly when available.
     * 2. For WebViews/Compose, uses CJK-weighted character width & realistic Android typography bounds.
     */
    private fun resolveFontMetrics(
        node: AccessibilityNodeInfo,
        text: String,
        bounds: Rect
    ): Pair<Float, Boolean> {
        val h = bounds.height().toFloat()
        val w = bounds.width().toFloat()
        val hDp = h / density
        val wDp = max(1f, w / density)
        val explicitLines = text.count { it == '\n' } + 1

        // 1. Exact native text size from Android 11+ AccessibilityNodeInfo.ExtraRenderingInfo!
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val exactPx = runCatching { node.extraRenderingInfo?.textSizeInPx ?: -1f }.getOrDefault(-1f)
            if (exactPx > 4f) {
                val clamped = exactPx.coerceIn(9.5f * density, 26f * density)
                val isSingle = explicitLines == 1 && h <= clamped * 2.15f
                return clamped to isSingle
            }
        }

        // 2. CJK-aware line count estimation for WebView / Compose / Flutter
        val emLen = computeWeightedEmLength(text)
        val estLinesAt14dp = max(explicitLines.toFloat(), ceil(emLen / max(3f, wDp / 13.8f)))
        val isSingleLine = explicitLines == 1 && (hDp <= 28f || (hDp <= 38f && estLinesAt14dp <= 1.15f))

        if (isSingleLine) {
            val maxSingleCap = if (emLen <= 14f && hDp >= 32f) 20f * density else 16.5f * density
            val estPx = (h * 0.56f).coerceIn(10.5f * density, maxSingleCap)
            return estPx to true
        }

        val linesFromHeight = max(1f, (hDp / 19.5f).roundToInt().toFloat())
        val estLines = max(explicitLines.toFloat(), min(max(estLinesAt14dp, linesFromHeight), 28f))
        val lineHeightPx = h / estLines
        val estPx = (lineHeightPx * 0.64f).coerceIn(10.5f * density, 16.5f * density)
        return estPx to false
    }

    private fun computeWeightedEmLength(text: String): Float {
        var total = 0f
        for (ch in text) {
            val code = ch.code
            total += when {
                code in 0x2E80..0x9FFF || code in 0xAC00..0xD7AF || code in 0xFF00..0xFFEF -> 1.0f
                ch.isWhitespace() -> 0.30f
                ch in ".,:;!|il1'\"`()" -> 0.34f
                else -> 0.56f
            }
        }
        return total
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

        val attached = runCatching {
            wm.addView(view, buildParams(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY))
            overlayView = view
            true
        }.getOrElse { accErr ->
            Log.w(TAG, "TYPE_ACCESSIBILITY_OVERLAY failed: ${accErr.message}")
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
            overlayView?.clearAll()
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
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        statusBarHeightPx = if (resId > 0) {
            resources.getDimensionPixelSize(resId)
        } else {
            (28f * density).toInt()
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
