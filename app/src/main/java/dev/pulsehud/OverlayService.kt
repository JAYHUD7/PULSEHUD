package dev.pulsehud

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.MotionEvent
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.roundToInt

class OverlayService : Service() {
    companion object {
        const val CHANNEL = "pill"
        private const val NOTIF_ID = 1
        private const val ACTION_STOP = "dev.pulsehud.STOP"
        private const val ACTION_MOVE = "dev.pulsehud.MOVE"
        private const val POLL_MS = 500L
        private const val AUTO_LOCK_MS = 3000L
        private const val HOLD_MS = 450L
        private const val HOLD_RELOCK_MS = 700L
        private const val IDLE_LOCK_MS = 15000L

        @Volatile var instance: OverlayService? = null
            private set

        /** Starts the pill. Throws if the OS refuses a background foreground-service start. */
        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java))
        }

        fun refreshTiles(ctx: Context) {
            for (c in listOf(PulseTileService::class.java, MoveTileService::class.java)) {
                try { TileService.requestListeningState(ctx, ComponentName(ctx, c)) } catch (_: Throwable) {}
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var pill: PillView
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var worker: HandlerThread
    private lateinit var bg: Handler
    private lateinit var stats: SystemStats
    private val display = DisplayFps()
    private lateinit var clockFmt: java.text.SimpleDateFormat
    @Volatile private var metrics: Set<Metric> = emptySet()
    private val sf by lazy { SurfaceFlingerTracker(packageName) }
    private val meter = FrameMeter()

    @Volatile private var alive = false
    @Volatile private var screenOn = true
    private var attached = false
    private var tick = 0
    private var sfFails = 0
    private var lastStats: Stats? = null
    private var shellWasConnected = false
    private val recentFps = FloatArray(10)
    private var recentIdx = 0
    private var holdColor = Palette.IDLE
    private var holdTicks = 0

    var moveMode = false
        private set

    enum class Source(val label: String) {
        SURFACEFLINGER("SurfaceFlinger: every frame"),
        DISPLAY("Display frame counter"),
        VSYNC("Estimate (display vsync)"),
    }

    /** Latest pill content, mirrored by the settings screen's live preview. */
    @Volatile var liveGroups: List<PillView.Group>? = null
        private set
    @Volatile var liveDot = Palette.IDLE
        private set
    @Volatile var liveFilled = true
        private set

    private val history = FloatArray(60)
    private var histCount = 0
    private var histHead = 0

    /** Last ~30 s of FPS readings, oldest first (for the settings screen's graph). */
    @Synchronized fun fpsHistory(): FloatArray {
        val out = FloatArray(histCount)
        val start = (histHead - histCount + history.size) % history.size
        for (i in 0 until histCount) out[i] = history[(start + i) % history.size]
        return out
    }

    @Synchronized private fun pushHistory(v: Float) {
        history[histHead] = v; histHead = (histHead + 1) % history.size
        if (histCount < history.size) histCount++
    }

    /** Which FPS source the pill is currently showing. */
    @Volatile var source = Source.VSYNC
        private set

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> pause()
                Intent.ACTION_SCREEN_ON -> resume()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WindowManager::class.java)
        stats = SystemStats(this)
        metrics = Prefs.metrics()
        clockFmt = java.text.SimpleDateFormat(
            if (android.text.format.DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm", java.util.Locale.getDefault())
        worker = HandlerThread("pulse").apply { start() }
        bg = Handler(worker.looper)
        createPill()
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        })
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        alive = true
        if (screenOn) resume()
        refreshTiles(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        when (intent?.action) {
            ACTION_STOP -> { shutdown(); return START_NOT_STICKY }
            ACTION_MOVE -> setMoveMode(!moveMode)
        }
        if (!Settings.canDrawOverlays(this)) { shutdown(); return START_NOT_STICKY }
        Prefs.enabled = true
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        alive = false
        instance = null
        try { unregisterReceiver(screenReceiver) } catch (_: Throwable) {}
        main.removeCallbacksAndMessages(null)
        meter.stop()
        if (attached) { try { wm.removeView(pill) } catch (_: Throwable) {}; attached = false }
        bg.removeCallbacksAndMessages(null)
        // Leave SurfaceFlinger exactly as we found it, then release the shell process.
        bg.post {
            if (ShizukuBridge.isConnected()) ShizukuBridge.exec(SurfaceFlingerTracker.CMD_OFF)
            ShizukuBridge.unbind()
            worker.quitSafely()
        }
        refreshTiles(this)
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (attached) main.post { applyPosition() }
    }

    /** User-initiated stop (tile, app, notification). */
    fun shutdown() {
        Prefs.enabled = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    fun onSettingsChanged() {
        metrics = Prefs.metrics()
        lastStats = null
        bg.post { if (alive) render(null, force = true) }
    }

    // ------------------------------------------------------------------ window

    private fun createPill() {
        pill = PillView(this)
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, lockedFlags(), PixelFormat.TRANSLUCENT
        ).apply {
            title = "PulseHUD"
            // Android 12+ drops touches that pass through an untrusted overlay above 0.8 opacity.
            alpha = 0.8f
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        setupTouch()
        applyPosition(update = false)
        wm.addView(pill, params)
        attached = true
        pill.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ ->
            if (r - l != or - ol && !dragging) applyPosition()
        }
        // Games-only: the status bar is hidden in games, emulators and streams, and shown on the
        // home screen and in normal apps. The pill's own window hears about it for free (no
        // permissions, no polling).
        pill.setOnApplyWindowInsetsListener { v, insets ->
            val bar = if (Build.VERSION.SDK_INT >= 30) insets.isVisible(android.view.WindowInsets.Type.statusBars())
                else @Suppress("DEPRECATION") (insets.systemWindowInsetTop > 0)
            if (bar != statusBarShown) { statusBarShown = bar; updateVisibility() }
            v.onApplyWindowInsets(insets)
        }
        updateVisibility()
    }

    /** True while the status bar is on screen, i.e. not a fullscreen game. */
    @Volatile var statusBarShown = true; private set
    /** The pill is currently hidden because no game is fullscreen. */
    val waitingForGame: Boolean get() {
        if (!Prefs.gamesOnly || moveMode) return false
        return when (detector.verdict()) {
            GameDetector.Verdict.SHOW -> false
            GameDetector.Verdict.HIDE -> true
            GameDetector.Verdict.FULLSCREEN_DECIDES -> statusBarShown
        }
    }
    private val detector by lazy { GameDetector(applicationContext) }

    private val hideNow = Runnable {
        if (attached && waitingForGame) { pill.visibility = View.INVISIBLE; applyFlags() }
    }

    /** Shows at once when a game goes fullscreen; hides after a beat so a quick shade peek doesn't flicker it. */
    fun updateVisibility() {
        main.post {
            if (!attached) return@post
            main.removeCallbacks(hideNow)
            if (waitingForGame) main.postDelayed(hideNow, 1200)
            else { pill.visibility = View.VISIBLE; applyFlags() }
        }
    }

    /**
     * Window flags for the current state. A hidden pill, or one with hold-to-move off, is fully
     * touch-transparent. Otherwise only the pill's own small rectangle catches touches (for the
     * hold); everything else on screen, and all controller input, goes straight to the game.
     */
    private fun applyFlags() {
        if (!attached) return
        val f = when {
            moveMode -> moveFlags()
            pill.visibility != View.VISIBLE || !Prefs.holdToMove -> lockedFlags()
            else -> holdFlags()
        }
        if (params.flags != f) {
            params.flags = f
            try { wm.updateViewLayout(pill, params) } catch (_: Throwable) {}
        }
    }

    private fun lockedFlags() =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

    private fun holdFlags() =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

    private fun moveFlags() =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

    private val margin get() = (6 * resources.displayMetrics.density).roundToInt()

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    /** Places the pill from prefs: anchored to the left or right edge, so rotation just works. */
    private fun applyPosition(update: Boolean = true) {
        val (_, sh) = screenSize()
        val ph = if (pill.height > 0) pill.height else pill.measuredHeight
        params.gravity = Gravity.TOP or (if (Prefs.sideRight) Gravity.RIGHT else Gravity.LEFT)
        params.x = margin
        val y = Prefs.posY
        params.y = if (y < 0) margin else y.coerceIn(0, (sh - ph).coerceAtLeast(0))
        if (update && attached) try { wm.updateViewLayout(pill, params) } catch (_: Throwable) {}
    }

    fun resetPosition() {
        Prefs.sideRight = false; Prefs.posY = -1
        main.post { if (attached) applyPosition() }
    }

    fun setMoveMode(on: Boolean) {
        main.post { applyMoveMode(on) }
        updateVisibility()
    }

    /** Main thread only. */
    private fun applyMoveMode(on: Boolean) {
        if (!attached) return
        moveMode = on
        pill.moveMode = on
        if (on) pill.visibility = View.VISIBLE
        params.alpha = if (on) 1f else 0.8f
        params.flags = 0 // force applyFlags to push the new alpha too
        applyFlags()
        main.removeCallbacks(autoLock)
        if (on) main.postDelayed(autoLock, IDLE_LOCK_MS)
        postNotification()
        refreshTiles(this)
    }

    /** Settings changed in the app or the tile menu (hold-to-move on/off). */
    fun onTouchSettingChanged() { main.post { applyFlags() } }

    private val autoLock = Runnable { setMoveMode(false) }
    private var dragging = false

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouch() {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var fromHold = false
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop * 2

        fun beginDrag() {
            main.removeCallbacks(autoLock)
            val (sw, _) = screenSize()
            // Switch to absolute left-anchored coordinates for the drag.
            startX = if (params.gravity and Gravity.RIGHT == Gravity.RIGHT) sw - pill.width - params.x else params.x
            startY = params.y
            params.gravity = Gravity.TOP or Gravity.LEFT
            params.x = startX
            dragging = true
            try { wm.updateViewLayout(pill, params) } catch (_: Throwable) {}
        }
        // Press and hold anywhere on the pill: a buzz, the dashed outline, and it follows your finger.
        val hold = Runnable {
            if (!attached || moveMode) return@Runnable
            pill.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            fromHold = true
            applyMoveMode(true)
            beginDrag()
        }

        pill.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    if (moveMode) { fromHold = false; beginDrag() }
                    else main.postDelayed(hold, HOLD_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        val (sw, sh) = screenSize()
                        params.x = (startX + (e.rawX - downX)).roundToInt().coerceIn(0, (sw - pill.width).coerceAtLeast(0))
                        params.y = (startY + (e.rawY - downY)).roundToInt().coerceIn(0, (sh - pill.height).coerceAtLeast(0))
                        try { wm.updateViewLayout(pill, params) } catch (_: Throwable) {}
                    } else if (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop) {
                        main.removeCallbacks(hold) // a swipe across the pill, not a hold
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(hold)
                    if (dragging) {
                        dragging = false
                        snap()
                        // Held in: settle back right after the snap. Unlocked from the menu: give a moment more.
                        main.postDelayed(autoLock, if (fromHold) HOLD_RELOCK_MS else AUTO_LOCK_MS)
                    }
                }
            }
            true
        }
    }

    /** Snap to the nearest side; near the top it locks into the top-left / top-right corner. */
    private fun snap() {
        val (sw, sh) = screenSize()
        val right = params.x + pill.width / 2 > sw / 2
        val targetX = if (right) sw - pill.width - margin else margin
        val targetY = if (params.y < sh / 5) margin else params.y
        val fromX = params.x; val fromY = params.y
        Prefs.sideRight = right
        Prefs.posY = if (targetY == margin) -1 else targetY
        if (abs(targetX - fromX) + abs(targetY - fromY) < 2) { applyPosition(); return }
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 160
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                if (!attached || dragging) return@addUpdateListener
                val f = it.animatedValue as Float
                params.x = (fromX + (targetX - fromX) * f).roundToInt()
                params.y = (fromY + (targetY - fromY) * f).roundToInt()
                try { wm.updateViewLayout(pill, params) } catch (_: Throwable) {}
                if (f >= 1f) applyPosition()
            }
            start()
        }
    }

    // ------------------------------------------------------------------ telemetry

    private val pollTask = object : Runnable {
        override fun run() {
            if (!alive || !screenOn) return
            val t0 = SystemClock.uptimeMillis()
            try { poll() } catch (_: Throwable) {}
            bg.postDelayed(this, (POLL_MS - (SystemClock.uptimeMillis() - t0)).coerceIn(50L, POLL_MS))
        }
    }

    private fun resume() {
        screenOn = true
        if (!alive) return
        sf.reset(); sfFails = 0
        bg.removeCallbacks(pollTask)
        bg.post(pollTask)
    }

    /** Screen off: stop everything (no polling, no vsync callbacks, no shell commands). */
    private fun pause() {
        screenOn = false
        bg.removeCallbacks(pollTask)
        main.post { meter.stop() }
    }

    private fun poll() {
        tick++
        if (Prefs.gamesOnly && detector.poll()) updateVisibility()
        val connected = ShizukuBridge.isConnected()
        if (connected != shellWasConnected) { shellWasConnected = connected; stats.reprobe() }

        var sample: FrameSample? = null
        if (connected) {
            val out = ShizukuBridge.exec(SurfaceFlingerTracker.CMD_POLL)
            sample = if (out != null) sf.update(out, SystemClock.elapsedRealtimeNanos()) else null
            sfFails = if (sample != null) 0 else sfFails + 1
        } else {
            sf.reset(); sfFails = 99
            ShizukuBridge.ensureBound() // silent bonus if the user already runs Shizuku
        }
        val src = when {
            sfFails < 4 -> Source.SURFACEFLINGER
            display.available -> Source.DISPLAY
            else -> Source.VSYNC
        }
        if (src != source || tick == 1) {
            source = src
            main.post { if (src == Source.VSYNC && alive && screenOn) meter.start() else meter.stop() }
            refreshTiles(this)
        }
        when (src) {
            Source.SURFACEFLINGER -> if (sample == null) return // warming up: keep last reading
            Source.DISPLAY -> sample = display.fps()?.let { FrameSample(it, if (it > 0.5f) 1000f / it else 0f, 0f, false) }
            Source.VSYNC -> sample = meter.snapshot()
        }

        val on = metrics
        if (on.any { it != Metric.FRAME_TIME && it != Metric.CLOCK } && (tick % 2 == 0 || lastStats == null)) {
            lastStats = stats.read(on)
        }
        render(sample, force = false)
    }

    private var lastSample: FrameSample? = null

    private fun render(sample: FrameSample?, force: Boolean) {
        val s = sample ?: lastSample
        if (sample != null) {
            lastSample = sample
            recentFps[recentIdx] = sample.fps; recentIdx = (recentIdx + 1) % recentFps.size
            pushHistory(sample.fps)
        }
        var color = Readout.status(s, recentFps.max())
        // Keep a stutter/dip colour visible for ~1.5 s so it can actually be seen.
        if (!force) {
            if (color == Palette.CORAL || (color == Palette.AMBER && holdColor != Palette.CORAL)) {
                holdColor = color; holdTicks = 3
            } else if (holdTicks > 0) { holdTicks--; color = holdColor }
        }
        val groups = Readout.groups(s, lastStats, metrics, clockFmt)
        val filled = source != Source.VSYNC
        liveGroups = groups; liveDot = color; liveFilled = filled
        main.post { if (attached) pill.setReadout(groups, color, filled) }
    }

    // ------------------------------------------------------------------ notification

    private fun goForeground() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun postNotification() {
        try { getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, buildNotification()) } catch (_: Throwable) {}
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val move = PendingIntent.getService(this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_MOVE), flags)
        val stop = PendingIntent.getService(this, 2, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), flags)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("FPS pill on")
            .setContentText(if (moveMode) "Move mode: drag the pill" else "Touches pass straight through")
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_move), if (moveMode) "Lock" else "Move", move).build())
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), "Hide", stop).build())
            .build()
    }
}
