package com.shiftlens.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.shiftlens.core.Box
import com.shiftlens.core.DateDetector
import com.shiftlens.core.OverlayModel
import com.shiftlens.data.Settings
import com.shiftlens.data.SettingsRepository
import com.shiftlens.tile.ShiftLensTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Event-driven: nothing runs unless the system reports a window change, a scroll or new content.
 * Work is debounced, done on one background thread, and results are drawn by a single
 * non-touchable accessibility overlay view. Nothing read from the screen is stored or sent anywhere.
 */
class ShiftLensAccessibilityService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var scanThread: HandlerThread
    private lateinit var scan: Handler
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var repo: SettingsRepository
    private lateinit var guard: SensitiveGuard
    private lateinit var renderer: BadgeRenderer
    private lateinit var scanner: NodeScanner
    private lateinit var model: OverlayModel
    private var overlay: BadgeOverlayView? = null
    private var windowManager: WindowManager? = null

    @Volatile private var settings: Settings = Settings()
    @Volatile private var generation = 0
    @Volatile private var screenBox = Box(0, 0, 0, 0)

    // Scan scheduling (touched on the scan thread only).
    private var scanPending = false
    private var scanForContentOnly = false
    private var lastSignature = 0
    /**
     * Pages that keep changing (tickers, videos, live scores) would otherwise be rescanned every second.
     * While content-only rescans keep finding the same dates, the maximum wait doubles up to 5 s.
     */
    @Volatile private var contentMaxWait = CONTENT_MAX_WAIT_MIN
    private var firstRequestAt = 0L
    private var repositionPending = false
    private var lastTracked: List<NodeScanner.Tracked> = emptyList()
    private var lastOccluders: List<Box> = emptyList()
    private var lastPackage: String? = null

    private val scanRunnable = Runnable { runScan() }
    private val repositionRunnable = Runnable { runReposition() }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) clearNow()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        repo = SettingsRepository.get(this)
        settings = repo.current
        guard = SensitiveGuard(this)
        val density = resources.displayMetrics.density
        renderer = BadgeRenderer(density)
        scanner = NodeScanner(density)
        scanThread = HandlerThread("shiftlens-scan").apply { start() }
        scan = Handler(scanThread.looper)
        updateScreen()
        model = OverlayModel(renderer, { settings.schedule }, screenBox, settings.position, gapPx = (4 * density).toInt())
        addOverlay()
        registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        scope.launch {
            repo.state.collect { applySettings(it) }
        }
        ShiftLensTileService.requestUpdate(this)
    }

    private fun applySettings(s: Settings) {
        val old = settings
        settings = s
        renderer.scale = s.badgeScale
        renderer.opacity = s.badgeOpacity
        model.position = s.position
        if (old.allowYearless != s.allowYearless || old.dayFirst != s.dayFirst || !detectorReady) {
            val det = DateDetector(DateDetector.Options(allowYearless = s.allowYearless, dayFirst = s.dayFirst))
            scan.post { scanner.detector = det }
            detectorReady = true
        }
        setListening(s.enabled)
        if (!s.enabled) {
            clearNow()
        } else {
            render(model.relayout(), force = true)
            requestScan(0, 0)
        }
        ShiftLensTileService.requestUpdate(this)
    }
    private var detectorReady = false

    /** While paused, ask the system for no events at all so the service costs nothing. */
    private fun setListening(on: Boolean) {
        val info = serviceInfo ?: return
        val wanted = if (on) EVENTS else 0
        if (info.eventTypes == wanted) return
        info.eventTypes = wanted
        serviceInfo = info
    }

    private fun addOverlay() {
        val wm = getSystemService(WindowManager::class.java)
        windowManager = wm
        val view = BadgeOverlayView(this, renderer)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "ShiftLens badges"
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            wm.addView(view, lp)
            overlay = view
        } catch (e: Exception) {
            Log.w(TAG, "Could not add overlay", e)
        }
    }

    private fun updateScreen() {
        val wm = getSystemService(WindowManager::class.java)
        val r: Rect = if (Build.VERSION.SDK_INT >= 30) {
            wm.currentWindowMetrics.bounds
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
        screenBox = Box(r.left, r.top, r.right, r.bottom)
        if (::model.isInitialized) model.screen = screenBox
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateScreen()
        clearNow()
        requestScan(250, 250)
    }

    // ------------------------------------------------------------------ events (main thread)

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!settings.enabled) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // Window list changed (popup, keyboard, split screen, shade): re-check what is in front.
            requestScan(150, 300)
            return
        }
        val pkg = event.packageName?.toString() ?: return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (guard.isIme(pkg)) { requestScan(120, 120); return } // keyboard: recompute occlusion
                if (pkg != model.packageName) clearNow()
                requestScan(150, 300)
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (pkg != model.packageName) return
                applyScrollDelta(event, pkg)
                requestReposition()
                requestScan(220, 600)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val current = model.packageName
                if (current != null && pkg != current) return
                if (current == null && (pkg == "com.android.systemui" || guard.isIme(pkg))) return
                requestScan(300, contentMaxWait, contentOnly = true)
            }
        }
    }

    /** Moves badges together with plain Android scrolling containers before the precise refresh arrives. */
    private fun applyScrollDelta(event: AccessibilityEvent, pkg: String) {
        if (Build.VERSION.SDK_INT < 28) return
        val dx = event.scrollDeltaX
        val dy = event.scrollDeltaY
        if ((dx == -1 && dy == -1) || (dx == 0 && dy == 0)) return
        val cls = event.className?.toString() ?: ""
        if (cls.contains("WebView") || BROWSER_HINTS.any { pkg.contains(it) }) return
        val src = event.source ?: return
        val r = Rect()
        src.getBoundsInScreen(r)
        val container = Box(r.left, r.top, r.right, r.bottom)
        render(model.onScroll(container, if (dx == -1) 0 else dx, if (dy == -1) 0 else dy))
    }

    override fun onInterrupt() {}

    private fun clearNow() {
        if (!::model.isInitialized) return
        val changed = model.clear()
        generation = model.generation
        scan.post { lastTracked = emptyList(); lastOccluders = emptyList(); lastPackage = null }
        render(changed)
    }

    private fun render(changed: Boolean, force: Boolean = false) {
        if (!changed && !force) return
        val v = overlay ?: return
        v.show(model.badges)
        if (force) v.invalidate()
    }

    // ------------------------------------------------------------------ scheduling

    /** Debounce with a maximum wait so a constantly changing screen still gets refreshed. */
    private fun requestScan(delayMs: Long, maxWaitMs: Long, contentOnly: Boolean = false) {
        if (!::scan.isInitialized) return
        if (!contentOnly) contentMaxWait = CONTENT_MAX_WAIT_MIN
        scan.post {
            if (!contentOnly) scanForContentOnly = false
            val now = SystemClock.uptimeMillis()
            if (!scanPending) {
                scanPending = true
                firstRequestAt = now
                scanForContentOnly = contentOnly
            }
            val due = minOf(now + delayMs, firstRequestAt + maxWaitMs)
            scan.removeCallbacks(scanRunnable)
            scan.postAtTime(scanRunnable, due)
        }
    }

    private fun requestReposition() {
        scan.post {
            if (repositionPending) return@post
            repositionPending = true
            scan.postDelayed(repositionRunnable, 34)
        }
    }

    // ------------------------------------------------------------------ work (scan thread)

    private fun runScan() {
        scanPending = false
        val gen = generation
        val s = settings
        if (!s.enabled) return
        val root = try { rootInActiveWindow } catch (e: Exception) { null } ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg == "com.android.systemui" || guard.isBlockedPackage(pkg, s.excludedPackages)) {
            lastTracked = emptyList()
            main.post {
                if (gen != generation) return@post
                val changed = model.clear()
                model.onPackageChanged(pkg)
                generation = model.generation
                render(changed)
            }
            return
        }
        val started = SystemClock.uptimeMillis()
        val result = try {
            scanner.scan(root, LocalDate.now())
        } catch (e: Exception) {
            Log.w(TAG, "scan failed", e)
            return
        }
        val occluders = occludersFor(root.windowId)
        if (DEBUG) Log.d(TAG, "scan $pkg nodes=${result.nodesVisited} dates=${result.anchors.size} in ${SystemClock.uptimeMillis() - started}ms")
        lastTracked = if (result.sensitive) emptyList() else result.tracked
        lastOccluders = occluders
        lastPackage = pkg
        val anchors = if (result.sensitive) emptyList() else result.anchors
        val signature = (pkg.hashCode() * 31 + anchors.hashCode()) * 31 + occluders.hashCode()
        contentMaxWait = if (scanForContentOnly && signature == lastSignature) {
            (contentMaxWait * 2).coerceAtMost(CONTENT_MAX_WAIT_MAX)
        } else {
            CONTENT_MAX_WAIT_MIN
        }
        lastSignature = signature
        main.post {
            if (gen != generation || !settings.enabled) return@post
            val changed = model.onScan(gen, pkg, anchors, occluders)
            if (model.generation != gen) {
                // The foreground app changed under us: start over for the new one.
                generation = model.generation
                requestScan(0, 0)
            }
            render(changed)
        }
    }

    private fun runReposition() {
        repositionPending = false
        val gen = generation
        val pkg = lastPackage ?: return
        val tracked = lastTracked
        if (tracked.isEmpty()) return
        val anchors = tracked.mapNotNull { runCatching { scanner.refresh(it) }.getOrNull() }
        val occ = lastOccluders
        main.post {
            if (gen != generation || !settings.enabled) return@post
            render(model.onScan(gen, pkg, anchors, occ))
        }
    }

    /** Windows drawn above the app (keyboard, system bars, popups) hide the badges they would cover. */
    private fun occludersFor(appWindowId: Int): List<Box> {
        val list = try { windows } catch (e: Exception) { return emptyList() }
        val app = list.firstOrNull { it.id == appWindowId } ?: return emptyList()
        val screenArea = screenBox.area().coerceAtLeast(1)
        val r = Rect()
        val out = ArrayList<Box>()
        for (w in list) {
            if (w.id == appWindowId) continue
            if (w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
            if (w.layer <= app.layer) continue
            w.getBoundsInScreen(r)
            val b = Box(r.left, r.top, r.right, r.bottom)
            if (b.isEmpty) continue
            // A window above the app covering (almost) the whole screen, such as the notification shade
            // or a full-screen dialog, hides the app entirely: no badges at all.
            if (b.area() > screenArea * 0.9) return listOf(screenBox)
            out += b
        }
        return out
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private var tornDown = false
    private fun teardown() {
        if (tornDown) return
        tornDown = true
        running = false
        scope.cancel()
        runCatching { unregisterReceiver(screenReceiver) }
        overlay?.let { v -> runCatching { windowManager?.removeView(v) } }
        overlay = null
        if (::scanThread.isInitialized) scanThread.quitSafely()
        ShiftLensTileService.requestUpdate(this)
    }

    companion object {
        private const val TAG = "ShiftLens"
        private const val DEBUG = false
        private const val CONTENT_MAX_WAIT_MIN = 900L
        private const val CONTENT_MAX_WAIT_MAX = 5000L

        /** True while the system has the service bound (used by the app UI and the tile). */
        @Volatile var running: Boolean = false
            private set

        const val EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
            AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_WINDOWS_CHANGED

        private val BROWSER_HINTS = listOf("chrome", "browser", "firefox", "opera", "brave", "edge", "duckduckgo", "vivaldi")
    }
}
