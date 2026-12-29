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
import android.os.SystemClock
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
import com.velotrans.screentranslate.overlay.ForeignAppSuggestController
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
import java.util.concurrent.ConcurrentHashMap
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
    val viewportClip: Rect,
    val insideScrollable: Boolean,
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
    val lookaheadTexts: List<String>,
    val topBarTexts: List<String>,
    val viewIds: List<String>,
    val hasPasswordField: Boolean,
    val focusedEditableDraft: ExtractedDraftNode?
)

private data class TraversalItem(
    val node: AccessibilityNodeInfo,
    val parentBounds: Rect?,
    val clipRect: Rect,
    val insideScrollable: Boolean,
    val insideWebView: Boolean
)

/**
 * Core zero-latency real-time screen translation AccessibilityService.
 * - Seamless 55 FPS active scroll tracking + viewport-clipped rendering so translated text glides
 *   pixel-locked over scrolling pages without exposing original text.
 * - Predictive Lookahead Pre-Translation warms upcoming off-screen WebView / RecyclerView texts
 *   in L1 RAM cache BEFORE the user scrolls to them.
 * - Respects Excluded Languages (never translates excluded languages or target language).
 * - Automatically suggests enabling translation when opening any unselected app that uses a
 *   non-excluded foreign language.
 */
class ScreenTranslateAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var windowManager: WindowManager? = null
    @Volatile
    private var overlayView: TranslationOverlayView? = null
    private var suggestController: ForeignAppSuggestController? = null

    @Volatile
    private var activeAppPackage: String? = null
    @Volatile
    private var activeActivityClass: String? = null
    private var launcherPackages: Set<String> = emptySet()

    private var screenWidthPx: Int = 1080
    private var screenHeightPx: Int = 2400
    private var statusBarHeightPx: Int = 72
    private var density: Float = 3f

    private val fastRepaintSignal = Channel<Unit>(Channel.CONFLATED)
    private val translateSignal = Channel<Long>(Channel.CONFLATED)
    private val passGeneration = AtomicLong(0L)
    private val isShadeOpen = AtomicBoolean(false)
    private val lastScrollEventMs = AtomicLong(0L)
    private val lastDeltaEventMs = AtomicLong(0L)
    private val activeScrollUntilMs = AtomicLong(0L)
    private val lastWebViewScrollY = AtomicLong(-1L)

    // Tracks last anchored node Y positions to auto-detect CSS sticky headers & reject stale pre-scroll trees!
    private val lastAnchoredYByText = ConcurrentHashMap<String, Int>()
    private val stickyTexts = ConcurrentHashMap.newKeySet<String>()

    // Packages snoozed for the current session via "Để sau" on the foreign-app suggest banner
    private val sessionSnoozedSuggestPackages = ConcurrentHashMap.newKeySet<String>()
    private val lastSuggestCheckMsByPkg = ConcurrentHashMap<String, Long>()

    private var fastRepaintJob: Job? = null
    private var translateLoopJob: Job? = null
    private var positionSyncJob: Job? = null
    private var lookaheadJob: Job? = null
    private var lastOcrTimestampMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AccessibilityAutoRestore.markGranted(this)

        windowManager = getSystemService(WindowManager::class.java)
        windowManager?.let { wm ->
            suggestController = ForeignAppSuggestController(this, wm)
        }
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

                // Brief settle wait only when mid-scroll so we don't fire redundant HTTP calls during a fling
                val sinceScroll = SystemClock.uptimeMillis() - lastScrollEventMs.get()
                if (sinceScroll in 0L until 70L) {
                    delay(70L - sinceScroll)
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

        // Dynamic coordinate-sync ticker:
        // - During active scroll/fling (~950ms window): 18ms (~55 FPS!) pure-cache coordinate lock
        //   so translated text glides seamlessly over original text without exposing a single frame!
        // - When stationary: 320ms low-power sync catches browser URL-bar auto-collapse cleanly.
        positionSyncJob?.cancel()
        positionSyncJob = serviceScope.launch {
            while (true) {
                val now = SystemClock.uptimeMillis()
                val scrollingNow = now < activeScrollUntilMs.get()
                delay(if (scrollingNow) 18L else 320L)

                val runtime = TranslationRuntimeBus.state.value
                if (runtime.status == EngineStatus.ACTIVE_TRANSLATING &&
                    !isShadeOpen.get()
                ) {
                    if (scrollingNow || runtime.translatedNodeCount > 0) {
                        fastRepaintSignal.trySend(Unit)
                    }
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val eventPkg = event.packageName?.toString()
        val eventClass = event.className?.toString()

        // Monitor window-list changes so closing NotificationShade / Lockscreen IMMEDIATELY restores translation
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val shadeCovering = isSystemOverlayCoveringScreen()
            if (shadeCovering) {
                isShadeOpen.set(true)
                clearOverlayOnMain()
                suggestController?.dismiss()
            } else if (isShadeOpen.getAndSet(false)) {
                requestFullRefresh(debounceMs = 15L)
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
                    suggestController?.dismiss()
                } else if (!isSystemOverlayCoveringScreen() && isShadeOpen.getAndSet(false)) {
                    requestFullRefresh(debounceMs = 15L)
                }
            }
            return
        }

        // Ignore software keyboard packages (IME) so typing never wipes chat overlay
        if (eventPkg != null && isInputMethodPackage(eventPkg)) {
            return
        }

        // Ignore events from our own overlay / suggest banner! Only clear when user opens MainActivity / QuickControlActivity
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
                suggestController?.dismiss()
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
                    lastWebViewScrollY.set(-1L)
                    lastAnchoredYByText.clear()
                    stickyTexts.clear()
                    clearOverlayOnMain()
                    if (suggestController?.showingForPackage != eventPkg) {
                        suggestController?.dismiss()
                    }
                    TranslationRuntimeBus.update {
                        it.copy(
                            detectedConversationLang = null,
                            pendingReverseOriginal = null,
                            pendingReverseTranslated = null
                        )
                    }
                }
            }
            requestFullRefresh(debounceMs = 20L)
            return
        }

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val now = SystemClock.uptimeMillis()
            lastScrollEventMs.set(now)
            activeScrollUntilMs.set(now + 950L)

            val rawDx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) event.scrollDeltaX else -1
            val rawDy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) event.scrollDeltaY else -1
            val hasDirectDelta = (rawDy != -1 && rawDy != 0) || (rawDx != -1 && rawDx != 0)

            if (hasDirectDelta) {
                lastDeltaEventMs.set(now)
                val dx = if (rawDx != -1) rawDx.toFloat() else 0f
                val dy = if (rawDy != -1) rawDy.toFloat() else 0f
                // INSTANT GPU-LEVEL 1:1 SCROLL SHIFT (< 0.1ms on Main thread, ZERO IPC lag!)
                overlayView?.applyLiveScrollDelta(dx, dy)
            } else {
                // Fallback for WebViews that report scrollY without scrollDeltaY
                val sy = event.scrollY
                if (sy >= 0) {
                    val prevSy = lastWebViewScrollY.getAndSet(sy.toLong())
                    // Only apply scrollY delta if direct scrollDeltaY wasn't already shifting us!
                    if (prevSy >= 0L && (now - lastDeltaEventMs.get()) > 260L) {
                        val deltaY = (sy - prevSy).toFloat()
                        if (abs(deltaY) in 1f..2200f) {
                            overlayView?.applyLiveScrollDelta(0f, deltaY)
                        }
                    }
                }
            }

            // Re-anchor with fresh tree coordinates as soon as Chromium/RecyclerView flushes bounds
            fastRepaintSignal.trySend(Unit)
            translateSignal.trySend(90L)
            return
        }

        // Content changed / text changed / focus changed
        val now = SystemClock.uptimeMillis()
        // Brief scroll-lock window handles smooth animations / browser toolbar hide
        activeScrollUntilMs.set(max(activeScrollUntilMs.get(), now + 260L))
        fastRepaintSignal.trySend(Unit)
        val settleDelay = if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) 75L else 45L
        translateSignal.trySend(settleDelay)
    }

    override fun onInterrupt() {
        clearOverlayOnMain()
        suggestController?.dismiss()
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
        lookaheadJob?.cancel()
        fastRepaintSignal.close()
        translateSignal.close()
        serviceScope.cancel()
        suggestController?.dismiss()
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
        suggestController?.dismiss()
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
            allWindows.any { win ->
                if (win.type != AccessibilityWindowInfo.TYPE_SYSTEM) return@any false
                val r = Rect()
                win.getBoundsInScreen(r)
                val pkg = win.root?.packageName?.toString()
                pkg == SYSTEM_UI_PACKAGE &&
                    r.height() > (screenHeightPx * 0.45f) &&
                    r.width() > (screenWidthPx * 0.6f)
            }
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
     * Phase A (55 FPS Scroll-Lock Pass, < 3ms):
     * Reads current live Accessibility node rects and immediately repaints ALL cached translations
     * (including lookahead pre-translated items!) clipped smoothly to the live WebView/ScrollView viewport.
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

        val snapshot = extractWindowSnapshot(root, pkg, collectLookahead = false)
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

        // ANTI-STALE-TREE GUARD:
        // If our GPU overlay has shifted via live scrollDeltaY, and Chromium/Android STILL handed back
        // the exact same stale pre-scroll node coordinates, DO NOT snap the overlay backward!
        val activeShiftY = abs(overlayView?.liveScrollShiftY ?: 0f)
        val sinceScrollMs = SystemClock.uptimeMillis() - lastScrollEventMs.get()
        if (activeShiftY > 14f && sinceScrollMs < 220L && isSnapshotStaleComparedToLastAnchor(snapshot.textNodes)) {
            return
        }

        updateStickyDetectionAndAnchors(snapshot.textNodes)

        val effectiveSource = settings.getEffectiveSourceLang(pkg)
        val effectiveTarget = settings.getEffectiveTargetLang(pkg)
        val effectiveExcluded = settings.getEffectiveExcludedLanguages(pkg)

        val (cachedHits, misses) = app.translationEngine.lookupCacheInstant(
            texts = snapshot.textNodes.map { it.text },
            configuredSourceLang = effectiveSource,
            targetLang = effectiveTarget,
            preserveTechnicalTerms = settings.preserveTechnicalTerms,
            customTechnicalTerms = settings.customTechnicalTerms,
            excludedLanguages = effectiveExcluded
        )

        val overlayItems = buildOverlayItems(snapshot.textNodes, cachedHits)
        renderOverlayOnMain(overlayItems, settings.fontScalePercent, reverseBanner = null)

        if (misses.isNotEmpty()) {
            translateSignal.trySend(60L)
        }
    }

    /**
     * Phase B: Validates security/settings, handles Auto-Suggest on unselected foreign-language apps,
     * translates uncached visible texts, re-queries live bounds, and warms off-screen lookahead items!
     */
    private suspend fun runBackgroundTranslateAndFreshPaint(expectedGen: Long) {
        if (isShadeOpen.get() || isSystemOverlayCoveringScreen()) {
            clearOverlayOnMain()
            suggestController?.dismiss()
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
            suggestController?.dismiss()
            updateIdleState(settings, pkg, EngineStatus.IDLE_UNSELECTED_APP)
            return
        }

        activeAppPackage = pkg
        val appLabel = resolveAppLabel(pkg)

        // 1. HIGHEST PRIORITY: Banking / High-Security Package Check
        val pkgSecurity = SecurityGuard.checkPackage(pkg, appLabel, settings.userBlockedPackages)
        if (pkgSecurity.isBlocked) {
            clearOverlayOnMain()
            suggestController?.dismiss()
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
        val effectiveExcluded = settings.getEffectiveExcludedLanguages(pkg)
        val isMessaging = MessagingAppDetector.isMessagingApp(pkg)
        val (effectiveBidi, isAutoMessagingBidi) = resolveEffectiveBidirectional(settings, pkg, isMessaging)

        // 2. Master ON/OFF Check
        if (!settings.masterEnabled) {
            clearOverlayOnMain()
            suggestController?.dismiss()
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

        // 3. Per-App Auto-Translate Check + Smart Auto-Suggest when opening an unselected foreign-language app!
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
            if (root != null && settings.autoSuggestForeignApps) {
                maybeSuggestTranslationForUnselectedApp(
                    root = root,
                    pkg = pkg,
                    appLabel = appLabel,
                    settings = settings,
                    effectiveTarget = effectiveTarget,
                    effectiveExcluded = effectiveExcluded
                )
            }
            return
        }

        // App IS enabled for translation -> dismiss any lingering suggest banner for it
        if (suggestController?.showingForPackage == pkg) {
            suggestController?.dismiss()
        }

        if (root == null) {
            clearOverlayOnMain()
            return
        }

        // 4. Extract live accessibility tree + off-screen lookahead texts
        val snapshot = extractWindowSnapshot(root, pkg, collectLookahead = true)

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

        // 7. Primary Accessibility nodes OR OCR fallback for games/canvas/images
        val usedOcr: Boolean
        val candidates: List<ExtractedNode> = if (snapshot.textNodes.isNotEmpty()) {
            usedOcr = false
            snapshot.textNodes
        } else if (settings.enableColorSamplingOcr && ScreenColorSampler.hasFreshFrame()) {
            val now = System.currentTimeMillis()
            if (now - lastOcrTimestampMs >= 320L) {
                lastOcrTimestampMs = now
                usedOcr = true
                val fullViewport = Rect(0, statusBarHeightPx, screenWidthPx, screenHeightPx)
                ScreenColorSampler.recognizeTextFromLatestFrame(effectiveSource).mapIndexed { idx, block ->
                    val lines = max(1, block.text.count { it == '\n' } + 1)
                    val estSize = ((block.bounds.height() / lines.toFloat()) * 0.65f)
                        .coerceIn(10f * density, 20f * density)
                    ExtractedNode(
                        id = "ocr_$idx",
                        text = block.text,
                        bounds = block.bounds,
                        viewportClip = fullViewport,
                        insideScrollable = false,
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

        // 8. Translate visible texts (respecting excludedLanguages!)
        val translations = engine.translateBatch(
            texts = candidates.map { it.text },
            configuredSourceLang = effectiveSource,
            targetLang = effectiveTarget,
            preserveTechnicalTerms = settings.preserveTechnicalTerms,
            customTechnicalTerms = settings.customTechnicalTerms,
            excludedLanguages = effectiveExcluded
        )

        if (passGeneration.get() != expectedGen || isShadeOpen.get() || isSystemOverlayCoveringScreen()) {
            return
        }

        // 9. Re-query FRESH LIVE bounds right before painting so boxes NEVER land at stale positions
        val liveNodes: List<ExtractedNode>
        val liveTranslations: Map<String, TranslationResult>
        val liveDraft: ExtractedDraftNode?
        val lookaheadTexts: List<String>

        if (!usedOcr) {
            val freshRoot = findActiveApplicationRoot()
            val freshPkg = freshRoot?.packageName?.toString()
            if (freshRoot != null && freshPkg == pkg) {
                val freshSnapshot = extractWindowSnapshot(freshRoot, pkg, collectLookahead = true)
                if (freshSnapshot.hasPasswordField) {
                    clearOverlayOnMain()
                    return
                }
                liveNodes = freshSnapshot.textNodes
                liveDraft = freshSnapshot.focusedEditableDraft
                lookaheadTexts = freshSnapshot.lookaheadTexts
                val (freshHits, _) = engine.lookupCacheInstant(
                    texts = liveNodes.map { it.text },
                    configuredSourceLang = effectiveSource,
                    targetLang = effectiveTarget,
                    preserveTechnicalTerms = settings.preserveTechnicalTerms,
                    customTechnicalTerms = settings.customTechnicalTerms,
                    excludedLanguages = effectiveExcluded
                )
                liveTranslations = if (freshHits.isNotEmpty()) freshHits else translations
            } else {
                clearOverlayOnMain()
                return
            }
        } else {
            liveNodes = candidates
            liveTranslations = translations
            liveDraft = snapshot.focusedEditableDraft
            lookaheadTexts = emptyList()
        }

        val detectedLangCounts = HashMap<String, Int>()
        for (res in liveTranslations.values) {
            res.detectedSourceLang?.let { lang ->
                if (lang !in effectiveExcluded) {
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
                    customTechnicalTerms = settings.customTechnicalTerms,
                    excludedLanguages = emptySet()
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
        updateStickyDetectionAndAnchors(liveNodes)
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

        // 11. PREDICTIVE LOOKAHEAD PRE-TRANSLATION:
        // Silently pre-translate upcoming off-screen WebView / RecyclerView texts into L1 cache
        // BEFORE the user scrolls to them, so scrolling reveals already-translated text seamlessly!
        if (lookaheadTexts.isNotEmpty()) {
            scheduleLookaheadPretranslation(
                upcomingTexts = lookaheadTexts,
                sourceLang = effectiveSource,
                targetLang = effectiveTarget,
                preserveTech = settings.preserveTechnicalTerms,
                customTerms = settings.customTechnicalTerms,
                excludedLangs = effectiveExcluded
            )
        }
    }

    private fun scheduleLookaheadPretranslation(
        upcomingTexts: List<String>,
        sourceLang: String,
        targetLang: String,
        preserveTech: Boolean,
        customTerms: Set<String>,
        excludedLangs: Set<String>
    ) {
        if (lookaheadJob?.isActive == true) return
        lookaheadJob = serviceScope.launch(Dispatchers.Default) {
            try {
                VeloTransApp.instance.translationEngine.pretranslateLookahead(
                    upcomingTexts = upcomingTexts,
                    configuredSourceLang = sourceLang,
                    targetLang = targetLang,
                    preserveTechnicalTerms = preserveTech,
                    customTechnicalTerms = customTerms,
                    excludedLanguages = excludedLangs
                )
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Checks an unselected non-banking app for visible text in any language NOT in [effectiveExcluded].
     * If detected, displays a non-intrusive top floating prompt asking whether to enable translation!
     */
    private suspend fun maybeSuggestTranslationForUnselectedApp(
        root: AccessibilityNodeInfo,
        pkg: String,
        appLabel: String,
        settings: GlobalSettings,
        effectiveTarget: String,
        effectiveExcluded: Set<String>
    ) {
        if (pkg in settings.dismissedSuggestPackages) return
        if (pkg in sessionSnoozedSuggestPackages) return
        if (suggestController?.showingForPackage == pkg) return

        // Throttle detection checks per package to at most once every 3.5 seconds
        val now = SystemClock.uptimeMillis()
        val lastCheck = lastSuggestCheckMsByPkg[pkg] ?: 0L
        if (now - lastCheck < 3500L) return
        lastSuggestCheckMsByPkg[pkg] = now

        val snapshot = extractWindowSnapshot(root, pkg, collectLookahead = false)
        if (snapshot.hasPasswordField || snapshot.textNodes.isEmpty()) return

        // Don't prompt while inside an app's Settings screen if user chose to skip Settings
        if (settings.skipAppSettingsScreens && SettingsScreenDetector.isSettingsScreen(
                packageName = pkg,
                activityClassName = activeActivityClass,
                topBarTexts = snapshot.topBarTexts,
                viewIds = snapshot.viewIds
            )
        ) {
            return
        }

        val detection = VeloTransApp.instance.translationEngine.detectDominantForeignLanguage(
            texts = snapshot.textNodes.map { it.text },
            excludedLanguages = effectiveExcluded
        ) ?: return

        // Double-check the user is still inside this exact app and shade isn't open
        if (activeAppPackage != pkg || isShadeOpen.get() || isSystemOverlayCoveringScreen()) return

        val detectedName = SupportedLanguages.findByCode(detection.languageCode).displayName
        val targetName = SupportedLanguages.findTargetByCode(effectiveTarget).displayName

        suggestController?.show(
            packageName = pkg,
            appName = appLabel,
            detectedLanguageName = detectedName,
            targetLanguageName = targetName,
            topMarginPx = statusBarHeightPx,
            onAccept = {
                val repo = VeloTransApp.instance.prefsRepository
                repo.setAppEnabled(pkg, true)
                if (!repo.current.masterEnabled) {
                    repo.setMasterEnabled(true)
                }
                requestFullRefresh(debounceMs = 0L)
            },
            onLater = {
                sessionSnoozedSuggestPackages.add(pkg)
            },
            onNeverAskForApp = {
                sessionSnoozedSuggestPackages.add(pkg)
                VeloTransApp.instance.prefsRepository.dismissSuggestPackageForever(pkg)
            }
        )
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
            val isBottomFloatingCta = node.isSingleLine &&
                node.alignment == Layout.Alignment.ALIGN_CENTER &&
                node.text.length <= 20 &&
                node.bounds.top >= (screenHeightPx - (240 * density).toInt())
            val isPinned = !node.insideScrollable ||
                node.text in stickyTexts ||
                node.bounds.bottom <= (statusBarHeightPx + (96 * density).toInt()) ||
                isBottomFloatingCta
            items.add(
                OverlayTextItem(
                    id = node.id,
                    bounds = node.bounds,
                    viewportClip = node.viewportClip,
                    isPinned = isPinned,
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
     * Surgical BFS Accessibility Tree extractor:
     * - Preserves true unclipped `bounds` + `viewportClip` so partially entering/exiting cards
     *   slide smoothly into/out of WebView edges with ZERO exposed original text!
     * - Optionally collects up to 36 upcoming off-screen DOM / RecyclerView leaf texts for
     *   Predictive Lookahead Pre-Translation!
     */
    private fun extractWindowSnapshot(
        root: AccessibilityNodeInfo,
        pkg: String,
        collectLookahead: Boolean
    ): ExtractionSnapshot {
        val rawNodes = ArrayList<ExtractedNode>(64)
        val lookaheadTexts = ArrayList<String>(36)
        val lookaheadSeen = HashSet<String>(48)
        val topBarTexts = ArrayList<String>(10)
        val viewIds = ArrayList<String>(24)
        var hasPassword = false
        var focusedDraft: ExtractedDraftNode? = null

        // Force Android's AccessibilityInteractionClient to drop stale cached node rects!
        runCatching { root.refresh() }

        val screenViewport = Rect(0, statusBarHeightPx, screenWidthPx, screenHeightPx)
        val topBarLimitY = (screenHeightPx * 0.18f).toInt()
        val queue = ArrayDeque<TraversalItem>(160)
        queue.addLast(
            TraversalItem(
                node = root,
                parentBounds = null,
                clipRect = Rect(screenViewport),
                insideScrollable = false,
                insideWebView = false
            )
        )

        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES_PER_PASS) {
            val (node, parentBounds, currentClip, inScrollable, inWebView) = queue.removeFirst()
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
            val isWebViewNode = className.contains("WebView", ignoreCase = true)
            val isScrollContainer = isClippingContainer(node, className)
            val childInWebView = inWebView || isWebViewNode
            val childInScrollable = inScrollable || isScrollContainer

            val nextClip = if (isScrollContainer && rect.width() > 40 && rect.height() > 40) {
                Rect(currentClip).apply { intersect(rect) }
            } else {
                currentClip
            }

            val clipped = Rect(rect)
            val hasVisibleIntersection = clipped.intersect(currentClip) &&
                clipped.width() >= (8 * density).toInt() &&
                clipped.height() >= (6 * density).toInt()

            val directText = node.text?.toString()?.trim()
            val isImageWidget = className.contains("ImageView", ignoreCase = true) ||
                className.contains("ImageButton", ignoreCase = true) ||
                isWebViewNode

            val fallbackDesc = if (directText.isNullOrEmpty() &&
                node.childCount == 0 &&
                !isImageWidget &&
                !node.isEditable &&
                !node.isCheckable &&
                hasVisibleIntersection &&
                rect.height() <= (96 * density).toInt()
            ) {
                node.contentDescription?.toString()?.trim()?.takeIf { desc ->
                    desc.length >= 2 &&
                        rect.width() >= (36 * density).toInt() &&
                        (rect.height() <= (48 * density).toInt() || desc.length >= 8)
                }
            } else {
                null
            }

            val rawText = directText?.takeIf { it.isNotEmpty() } ?: fallbackDesc
            // Inside Chromium WebViews, off-screen nodes collapse to height==0 while newly scrolled-in
            // nodes can lag on isVisibleToUser for ~200ms even with real visible bounds!
            val effectiveVisible = node.isVisibleToUser || (inWebView && !directText.isNullOrEmpty() && rect.height() >= (10 * density).toInt())

            if (!rawText.isNullOrEmpty()) {
                if (hasVisibleIntersection) {
                    if (clipped.top <= topBarLimitY && topBarTexts.size < 14) {
                        topBarTexts.add(rawText)
                    }

                    if (node.isEditable) {
                        if (node.isFocused && !node.isPassword && rawText.length >= 2) {
                            focusedDraft = ExtractedDraftNode(text = rawText, bounds = Rect(clipped))
                        }
                    } else if (!node.isPassword &&
                        effectiveVisible &&
                        !isOversizedContainerForText(rawText, rect) &&
                        !hasTextDescendant(node, maxDepth = 5)
                    ) {
                        val (estFontPx, singleLine) = resolveFontMetrics(node, rawText, rect)
                        val isButtonOrTab = className.contains("Button", ignoreCase = true) ||
                            className.contains("Tab", ignoreCase = true)
                        val isNarrowCentered = singleLine &&
                            rawText.length <= 16 &&
                            parentBounds != null &&
                            rect.width() < (parentBounds.width() * 0.72f) &&
                            abs(rect.centerX() - parentBounds.centerX()) <= (14 * density)
                        val isCentered = isButtonOrTab || isNarrowCentered
                        val isHeadingOrBold = isButtonOrTab ||
                            (rect.top <= topBarLimitY && rawText.length <= 24) ||
                            estFontPx >= 17.5f * density

                        rawNodes.add(
                            ExtractedNode(
                                id = "${rect.left}_${rect.top}_${rect.right}_${rect.bottom}",
                                text = rawText,
                                bounds = Rect(rect),
                                viewportClip = Rect(currentClip),
                                insideScrollable = inScrollable,
                                estimatedFontPx = estFontPx,
                                isSingleLine = singleLine,
                                isBold = isHeadingOrBold,
                                alignment = if (isCentered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
                            )
                        )
                    }
                } else if (collectLookahead &&
                    lookaheadTexts.size < MAX_LOOKAHEAD_ITEMS &&
                    !node.isPassword &&
                    !node.isEditable &&
                    !directText.isNullOrEmpty() &&
                    node.childCount == 0
                ) {
                    if (lookaheadSeen.add(directText)) {
                        lookaheadTexts.add(directText)
                    }
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChild(i) ?: continue
                queue.addLast(TraversalItem(child, rect, nextClip, childInScrollable, childInWebView))
            }
        }

        val deduplicated = deduplicateOverlappingNodes(rawNodes)

        return ExtractionSnapshot(
            packageName = pkg,
            textNodes = deduplicated,
            lookaheadTexts = lookaheadTexts,
            topBarTexts = topBarTexts,
            viewIds = viewIds,
            hasPasswordField = hasPassword,
            focusedEditableDraft = focusedDraft
        )
    }

    private fun isSnapshotStaleComparedToLastAnchor(nodes: List<ExtractedNode>): Boolean {
        if (lastAnchoredYByText.isEmpty()) return false
        var matchedScrollable = 0
        var movedScrollable = 0
        for (n in nodes) {
            if (!n.insideScrollable || n.text in stickyTexts) continue
            val prevY = lastAnchoredYByText[n.text] ?: continue
            matchedScrollable++
            if (abs(n.bounds.top - prevY) > 10) {
                movedScrollable++
            }
        }
        return matchedScrollable >= 2 && movedScrollable == 0
    }

    private fun updateStickyDetectionAndAnchors(nodes: List<ExtractedNode>) {
        if (lastAnchoredYByText.isNotEmpty()) {
            var movedCount = 0
            val unmovedCandidates = ArrayList<String>()
            for (n in nodes) {
                if (!n.insideScrollable) continue
                val prevY = lastAnchoredYByText[n.text] ?: continue
                val diff = abs(n.bounds.top - prevY)
                if (diff > 28) {
                    movedCount++
                    stickyTexts.remove(n.text)
                } else if (diff <= 4) {
                    unmovedCandidates.add(n.text)
                }
            }
            // If >= 2 feed items moved significantly while another item stayed frozen at the exact pixel,
            // it's a CSS position:fixed / sticky element (header, tab bar, or floating CTA pill)!
            if (movedCount >= 2) {
                for (fixedText in unmovedCandidates) {
                    stickyTexts.add(fixedText)
                }
            }
        }
        lastAnchoredYByText.clear()
        for (n in nodes) {
            lastAnchoredYByText[n.text] = n.bounds.top
        }
    }

    private fun isClippingContainer(node: AccessibilityNodeInfo, className: String): Boolean {
        if (node.isScrollable) return true
        return className.contains("WebView", ignoreCase = true) ||
            className.contains("RecyclerView", ignoreCase = true) ||
            className.contains("ScrollView", ignoreCase = true) ||
            className.contains("ListView", ignoreCase = true) ||
            className.contains("ViewPager", ignoreCase = true)
    }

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

    private fun isOversizedContainerForText(text: String, bounds: Rect): Boolean {
        val heightDp = bounds.height() / density
        val widthDp = max(1f, bounds.width() / density)
        val emLen = computeWeightedEmLength(text)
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
        return accepted.sortedByDescending { it.bounds.width().toLong() * it.bounds.height().toLong() }
    }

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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val exactPx = runCatching { node.extraRenderingInfo?.textSizeInPx ?: -1f }.getOrDefault(-1f)
            if (exactPx > 4f) {
                val clamped = exactPx.coerceIn(9.5f * density, 26f * density)
                val isSingle = explicitLines == 1 && h <= clamped * 2.15f
                return clamped to isSingle
            }
        }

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
        private const val MAX_NODES_PER_PASS = 1600
        private const val MAX_LOOKAHEAD_ITEMS = 36

        @Volatile
        var instance: ScreenTranslateAccessibilityService? = null
            private set
    }
}
