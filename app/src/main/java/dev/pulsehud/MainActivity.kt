package dev.pulsehud

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Settings screen. Landscape: hero dashboard + controls on the left, metric tiles on the right.
 * Portrait: stacked. Plain framework views only (no AndroidX) to keep the APK tiny.
 */
@Suppress("SetTextI18n")
class MainActivity : Activity() {
    private object C {
        const val BG = 0xFF05080B.toInt()
        const val GLASS = 0x0AFFFFFF
        const val GLASS_HI = 0x12FFFFFF
        const val GLASS_STROKE = 0x14FFFFFF
        const val TEXT = 0xFFF1F5F9.toInt()
        const val MUTED = 0xFF8B98A5.toInt()
        const val DIM = 0xFF5B6874.toInt()
    }

    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * d + 0.5f).toInt()
    private val sans by lazy { Typeface.create("sans-serif", Typeface.NORMAL) }
    private val sansMedium by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val sansLight by lazy { Typeface.create("sans-serif-light", Typeface.NORMAL) }
    private val mono by lazy { Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }

    private lateinit var preview: PillView
    private lateinit var liveTag: TextView
    private lateinit var bigFps: TextView
    private lateinit var heroCaption: TextView
    private lateinit var graph: SparklineView
    private lateinit var powerBtn: LinearLayout
    private lateinit var powerIcon: ImageView
    private lateinit var powerText: TextView
    private lateinit var moveBtn: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var shizukuText: TextView
    private val tiles = LinkedHashMap<Metric, Tile>()
    private val groupCounts = ArrayList<Pair<TextView, List<Metric>>>()
    private var available: Set<Metric>? = null
    private val demoClock = SimpleDateFormat("h:mm", Locale.getDefault())
    private val demo = FloatArray(60)
    private var demoT = 0
    private val ui = Handler(Looper.getMainLooper())
    private val refresher: () -> Unit = { refresh() }
    private val liveTick = object : Runnable {
        override fun run() { updateHero(); ui.postDelayed(this, 500) }
    }

    private class Tile(val root: LinearLayout, val chip: FrameLayout, val icon: ImageView, val value: TextView)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Prefs.onboarded) {
            startActivity(Intent(this, SetupActivity::class.java)); finish(); return
        }
        window.decorView.background = backdrop()
        repeat(demo.size) { demo[it] = demoValue(it) }; demoT = demo.size
        val cfg = resources.configuration
        val wide = cfg.screenWidthDp >= 600 && cfg.screenWidthDp > cfg.screenHeightDp

        val left = buildControls()
        val right = buildMetrics()
        val root: View = if (wide) {
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(scroll(left, dp(28f), dp(22f), dp(14f)), LinearLayout.LayoutParams(0, -1, 0.44f))
                addView(scroll(right, dp(14f), dp(22f), dp(28f)), LinearLayout.LayoutParams(0, -1, 0.56f))
            }
        } else {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(left)
                addView(right, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(28f) })
            }
            scroll(col, dp(20f), dp(20f), dp(20f))
        }
        root.fitsSystemWindows = true
        setContentView(root)

        Thread {
            val a = try { SystemStats(applicationContext).available() } catch (_: Throwable) { Metric.entries.toSet() }
            runOnUiThread { available = a; refresh() }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        ShizukuBridge.addListener(refresher)
        refresh()
        ui.post(liveTick)
    }

    override fun onPause() {
        ui.removeCallbacks(liveTick)
        ShizukuBridge.removeListener(refresher)
        super.onPause()
    }

    // ------------------------------------------------------------------ left: hero + controls

    private fun buildControls() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL

        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_mark); imageTintList = ColorStateList.valueOf(Look.bright) },
                LinearLayout.LayoutParams(dp(32f), dp(20f)).apply { marginEnd = dp(10f) })
            addView(tv("", 22f, C.TEXT, sansMedium).apply {
                text = SpannableString("PulseHUD").apply {
                    setSpan(ForegroundColorSpan(Look.bright), 5, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                letterSpacing = -0.01f
            })
        })
        addView(tv("Performance overlay for any game", 13f, C.MUTED, sans).apply { setPadding(0, dp(3f), 0, 0) })

        addView(buildHero(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18f) })

        powerIcon = ImageView(this@MainActivity)
        powerText = tv("", 15.5f, Look.onAccent, sansMedium)
        powerBtn = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(powerIcon, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { marginEnd = dp(10f) })
            addView(powerText)
            setOnClickListener { onPower() }
        }
        addView(powerBtn, LinearLayout.LayoutParams(-1, dp(54f)).apply { topMargin = dp(16f) })

        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            moveBtn = secondary(R.drawable.ic_move2, "Move pill") {
                OverlayService.instance?.let { it.setMoveMode(!it.moveMode) }
                ui.postDelayed({ refresh() }, 150)
            }
            val reset = secondary(R.drawable.ic_reset, "Reset spot") {
                OverlayService.instance?.resetPosition() ?: run { Prefs.sideRight = false; Prefs.posY = -1 }
            }
            addView(moveBtn, LinearLayout.LayoutParams(0, dp(46f), 1f).apply { marginEnd = dp(5f) })
            addView(reset, LinearLayout.LayoutParams(0, dp(46f), 1f).apply { marginStart = dp(5f) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })

        addView(gamesOnlyCard(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })
        addView(holdCard(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })

        statusDot = View(this@MainActivity)
        statusText = tv("", 12.5f, C.MUTED, sans).apply { setLineSpacing(0f, 1.2f) }
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(statusDot, LinearLayout.LayoutParams(dp(7f), dp(7f)).apply { topMargin = dp(6f); marginEnd = dp(10f) })
            addView(statusText, LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16f) })

        if (Build.VERSION.SDK_INT >= 33) {
            addTileBtn = secondary(R.drawable.ic_tile, "Add on/off switch to Quick Settings") { requestTile() }
            addView(addTileBtn, LinearLayout.LayoutParams(-1, dp(46f)).apply { topMargin = dp(14f) })
        }
    }

    private var addTileBtn: View? = null
    private var gamesSwitch: Switchy? = null
    private var usageHint: TextView? = null
    private var holdSwitch: Switchy? = null

    private fun holdCard() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16f), dp(12f), dp(14f), dp(12f))
        background = ripple(rounded(C.GLASS, C.GLASS_STROKE, 14f))
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv("Hold pill to move", 14.5f, C.TEXT, sansMedium))
            addView(tv("Press and hold the pill any time to drag it. Taps right on the pill go to the pill; turn off for 100% touch pass-through.", 12f, C.MUTED, sans).apply {
                setLineSpacing(0f, 1.15f)
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(14f) })
        val sw = Switchy(this@MainActivity, d)
        holdSwitch = sw
        addView(sw, LinearLayout.LayoutParams(dp(46f), dp(28f)))
        setOnClickListener {
            Prefs.holdToMove = !Prefs.holdToMove
            OverlayService.instance?.onTouchSettingChanged()
            refresh()
        }
    }

    private fun gamesOnlyCard() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16f), dp(12f), dp(14f), dp(12f))
        background = ripple(rounded(C.GLASS, C.GLASS_STROKE, 14f))
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv("Only show in games", 14.5f, C.TEXT, sansMedium))
            addView(tv("Hidden on your home screen and in apps. Appears when a game, emulator or stream goes fullscreen.", 12f, C.MUTED, sans).apply {
                setLineSpacing(0f, 1.15f)
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
            usageHint = tv("Allow Usage access so it can also tell launchers apart from games ›", 12f, Palette.AMBER, sansMedium).apply {
                setLineSpacing(0f, 1.15f)
                setOnClickListener { startActivity(Intent(this@MainActivity, SetupActivity::class.java)) }
            }
            addView(usageHint, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(14f) })
        val sw = Switchy(this@MainActivity, d)
        gamesSwitch = sw
        addView(sw, LinearLayout.LayoutParams(dp(46f), dp(28f)))
        setOnClickListener {
            Prefs.gamesOnly = !Prefs.gamesOnly
            OverlayService.instance?.updateVisibility()
            refresh()
        }
    }

    /** Android 13+: one-tap system prompt that drops the PulseHUD tile into the notification shade. */
    private fun requestTile() {
        if (Build.VERSION.SDK_INT < 33) return
        val sbm = getSystemService(android.app.StatusBarManager::class.java) ?: return
        try {
            sbm.requestAddTileService(
                android.content.ComponentName(this, PulseTileService::class.java),
                getString(R.string.tile_pulse),
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile),
                mainExecutor,
            ) { result ->
                if (result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                    result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) Prefs.tileAdded = true
                refresh()
            }
        } catch (_: Throwable) {}
    }

    /** Mini game-screen dashboard: your pill in the corner, a big FPS readout and a live graph. */
    private fun buildHero(): View {
        val r = dp(22f).toFloat()
        val hero = AspectFrame(this, 0.62f).apply {
            background = LayerDrawable(arrayOf(
                GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF0B1A1F.toInt(), 0xFF080E14.toInt(), 0xFF070A10.toInt()))
                    .apply { cornerRadius = r },
                glow(0.15f, 0.0f, 220f, Look.a(Look.base, 0x33), r),
                glow(0.95f, 0.85f, 260f, 0x223B82F6, r),
                glow(0.55f, 1.1f, 200f, Look.a(Look.bright, 0x1A), r),
                GradientDrawable().apply { cornerRadius = r; setColor(0); setStroke(dp(1f), C.GLASS_STROKE) },
            ))
            clipToOutline = true
        }
        preview = PillView(this)
        hero.addView(preview, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(12f), dp(12f), dp(12f), 0) })
        placePreview()

        liveTag = tv("", 10f, C.MUTED, sansMedium).apply {
            letterSpacing = 0.14f
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            background = rounded(0x33000000, C.GLASS_STROKE, 99f)
        }

        graph = SparklineView(this)
        hero.addView(graph, FrameLayout.LayoutParams(-1, dp(70f), Gravity.BOTTOM))

        bigFps = tv("120", 54f, C.TEXT, sansLight).apply {
            includeFontPadding = false
            fontFeatureSettings = "tnum"
            letterSpacing = -0.03f
        }
        heroCaption = tv("", 11.5f, C.MUTED, sans)
        hero.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
                addView(bigFps)
                addView(tv("FPS", 14f, Look.bright, sansMedium).apply { setPadding(dp(6f), 0, 0, dp(7f)) })
            })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(liveTag, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) })
                addView(heroCaption)
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(18f), 0, 0, dp(78f)) })
        // Shrink the preview pill to fit when lots of metrics are on.
        hero.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreview(hero) }
        preview.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreview(hero) }
        return hero
    }

    // ------------------------------------------------------------------ right: metric tiles

    private fun buildMetrics() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(tv("Style", 18f, C.TEXT, sansMedium))
        addView(tv("Make the pill yours. The whole app follows your colour.", 13f, C.MUTED, sans)
            .apply { setPadding(0, dp(3f), 0, 0) })
        addView(swatches(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f) })
        addView(segmentPair(
            segmented("LAYOUT", Look.LAYOUTS, Prefs.pillLayout) { Prefs.pillLayout = it; styleChanged(false) },
            segmented("SHAPE", Look.SHAPES, Prefs.pillShape) { Prefs.pillShape = it; styleChanged(false) }))
        addView(segmentPair(
            segmented("SIZE", Look.SIZES.map { it.first }, Prefs.pillSize) { Prefs.pillSize = it; styleChanged(false) },
            segmented("BACKGROUND", Look.BACKGROUNDS.map { it.first }, Prefs.pillBg) { Prefs.pillBg = it; styleChanged(false) }))
        addView(segmentPair(
            segmented("OUTLINE", Look.OUTLINES, Prefs.pillOutline) { Prefs.pillOutline = it; styleChanged(false) },
            segmented("FONT", Look.FONTS, Prefs.pillFont) { Prefs.pillFont = it; styleChanged(false) }))

        addView(tv("On the pill", 18f, C.TEXT, sansMedium), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(30f) })
        addView(tv("Tap to show or hide. Only what's switched on gets read.", 13f, C.MUTED, sans)
            .apply { setPadding(0, dp(3f), 0, 0) })

        group(this, "PERFORMANCE", listOf(null, Metric.FRAME_TIME))
        group(this, "CPU", listOf(Metric.CPU_LOAD, Metric.CPU_CLOCK, Metric.CPU_TEMP))
        group(this, "GPU", listOf(Metric.GPU_LOAD, Metric.GPU_CLOCK, Metric.GPU_TEMP))
        group(this, "SYSTEM", listOf(Metric.RAM, Metric.BATTERY, Metric.POWER, Metric.BATT_TEMP, Metric.CLOCK))

        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = rounded(C.GLASS, C.GLASS_STROKE, 14f)
            legend(this, Look.smooth, "Smooth", true)
            legend(this, Palette.AMBER, "Dip", true)
            legend(this, Palette.CORAL, "Stutter", true)
            legend(this, Palette.MUTED_DOT, "Estimated", false)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22f) })

        shizukuText = tv("", 11.5f, C.DIM, sans).apply {
            setLineSpacing(0f, 1.2f)
            setOnClickListener { if (ShizukuBridge.state() == ShizukuBridge.State.NEEDS_PERMISSION) ShizukuBridge.requestPermission() }
        }
        addView(shizukuText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12f) })
    }

    /** Accent colour picker: one swatch per preset, the current one ringed. */
    private fun swatches() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
        background = rounded(C.GLASS, C.GLASS_STROKE, 16f)
        Look.ACCENTS.forEachIndexed { i, acc ->
            val selected = i == Prefs.accent
            addView(FrameLayout(this@MainActivity).apply {
                contentDescription = acc.name
                if (selected) addView(View(this@MainActivity).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0); setStroke(dp(2f), acc.bright) }
                }, FrameLayout.LayoutParams(dp(34f), dp(34f), Gravity.CENTER))
                addView(View(this@MainActivity).apply {
                    background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(acc.soft, acc.base)).apply { shape = GradientDrawable.OVAL }
                }, FrameLayout.LayoutParams(dp(24f), dp(24f), Gravity.CENTER))
                setOnClickListener { if (Prefs.accent != i) { Prefs.accent = i; styleChanged(true) } }
            }, LinearLayout.LayoutParams(0, dp(38f), 1f))
        }
    }

    /** Small labelled segmented control. */
    private fun segmented(label: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(tv(label, 11f, C.MUTED, sansMedium).apply { letterSpacing = 0.14f; setPadding(dp(2f), 0, 0, dp(7f)) })
        val row = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            background = rounded(C.GLASS, C.GLASS_STROKE, 12f)
        }
        val items = ArrayList<TextView>()
        fun paint(sel: Int) = items.forEachIndexed { i, t ->
            val on = i == sel
            t.setTextColor(if (on) Look.bright else C.MUTED)
            t.background = if (on) rounded(Look.a(Look.base, 0x26), Look.a(Look.base, 0x80), 9f) else null
        }
        options.forEachIndexed { i, o ->
            val t = tv(o, 12.5f, C.MUTED, sansMedium).apply {
                gravity = Gravity.CENTER
                setOnClickListener { paint(i); onPick(i) }
            }
            items += t
            row.addView(t, LinearLayout.LayoutParams(0, dp(34f), 1f))
        }
        paint(selected)
        addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun segmentPair(a: View, b: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6f) })
        addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6f) })
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f) }
    }

    private fun styleChanged(accentChanged: Boolean) {
        Look.load()
        OverlayService.instance?.onSettingsChanged()
        if (accentChanged) recreate() else { placePreview(); updateHero() }
    }

    /** A titled grid of tiles, three per row. `null` = the always-on FPS tile. */
    private fun group(parent: LinearLayout, title: String, items: List<Metric?>) {
        val count = tv("", 11f, C.DIM, sansMedium)
        parent.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), dp(18f), dp(2f), dp(9f))
            addView(tv(title, 11f, C.MUTED, sansMedium).apply { letterSpacing = 0.14f }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(count)
        })
        groupCounts += count to items.filterNotNull()
        for (rowItems in items.chunked(3)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until 3) {
                val lp = LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (i > 0) marginStart = dp(5f); if (i < 2) marginEnd = dp(5f)
                }
                val m = rowItems.getOrNull(i)
                when {
                    i >= rowItems.size -> row.addView(View(this), lp)
                    m == null -> row.addView(fpsTile().root, lp)
                    else -> { val t = tile(m); tiles[m] = t; row.addView(t.root, lp) }
                }
            }
            parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f) })
        }
    }

    private fun makeTile(iconRes: Int, title: String, valueText: String): Tile {
        val icon = ImageView(this).apply { setImageResource(iconRes) }
        val chip = FrameLayout(this).apply {
            addView(icon, FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER))
        }
        val value = tv(valueText, 13.5f, C.DIM, mono).apply { maxLines = 1 }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(12f), dp(10f), dp(12f))
            addView(chip, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginEnd = dp(11f) })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(title, 13.5f, C.TEXT, sansMedium).apply { maxLines = 1 })
                addView(value, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2f) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return Tile(root, chip, icon, value)
    }

    private fun fpsTile() = makeTile(R.drawable.ic_m_fps, "FPS", "Always on").also { styleTile(it, true); it.value.typeface = sans }

    private fun tile(m: Metric) = makeTile(iconFor(m), shortTitle(m), sample(m)).also { t ->
        t.root.setOnClickListener {
            if (available?.contains(m) == false) return@setOnClickListener
            Prefs.setOn(m, !Prefs.isOn(m))
            OverlayService.instance?.onSettingsChanged()
            t.chip.animate().cancel()
            t.chip.scaleX = 0.85f; t.chip.scaleY = 0.85f
            t.chip.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
            refresh()
        }
    }

    private fun styleTile(t: Tile, on: Boolean) {
        t.root.background = ripple(
            if (on) GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Look.a(Look.base, 0x26), Look.a(Look.base, 0x0A))).apply {
                cornerRadius = dp(16f).toFloat(); setStroke(dp(1f), Look.a(Look.base, 0x66))
            } else rounded(C.GLASS, C.GLASS_STROKE, 16f)
        )
        t.chip.background = if (on)
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Look.soft, Look.base)).apply { cornerRadius = dp(11f).toFloat() }
        else rounded(C.GLASS_HI, 0, 11f)
        t.icon.imageTintList = ColorStateList.valueOf(if (on) Look.onAccent else C.MUTED)
        t.value.setTextColor(if (on) Look.bright else C.DIM)
    }

    // ------------------------------------------------------------------ state

    private fun onPower() {
        val svc = OverlayService.instance
        when {
            svc != null -> svc.shutdown()
            !Settings.canDrawOverlays(this) ->
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            else -> { Prefs.enabled = true; try { OverlayService.start(this) } catch (_: Throwable) {} }
        }
        ui.postDelayed({ refresh() }, 250)
    }

    private fun refresh() {
        val svc = OverlayService.instance
        val canDraw = Settings.canDrawOverlays(this)
        val r = dp(16f).toFloat()

        powerIcon.setImageResource(R.drawable.ic_power)
        when {
            svc != null -> {
                powerText.text = "Stop overlay"
                powerText.setTextColor(Look.bright)
                powerIcon.imageTintList = ColorStateList.valueOf(Look.bright)
                powerBtn.background = ripple(rounded(C.GLASS, Look.a(Look.base, 0x80), 16f))
            }
            !canDraw -> {
                powerText.text = "Allow overlay to start"
                powerText.setTextColor(0xFF2A1A00.toInt())
                powerIcon.imageTintList = ColorStateList.valueOf(0xFF2A1A00.toInt())
                powerBtn.background = ripple(GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xFFFCD34D.toInt(), Palette.AMBER)).apply { cornerRadius = r })
            }
            else -> {
                powerText.text = "Start overlay"
                powerText.setTextColor(Look.onAccent)
                powerIcon.imageTintList = ColorStateList.valueOf(Look.onAccent)
                powerBtn.background = ripple(GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Look.soft, Look.base)).apply { cornerRadius = r })
            }
        }

        val moving = svc?.moveMode == true
        moveBtn.isEnabled = svc != null
        moveBtn.alpha = if (svc != null) 1f else 0.4f
        (moveBtn.getChildAt(1) as TextView).apply {
            text = if (moving) "Done moving" else "Move pill"
            setTextColor(if (moving) Look.bright else C.TEXT)
        }
        (moveBtn.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(if (moving) Look.bright else C.MUTED)
        moveBtn.background = ripple(rounded(if (moving) Look.a(Look.base, 0x1A) else C.GLASS, if (moving) Look.a(Look.base, 0x80) else C.GLASS_STROKE, 14f))

        val (dot, msg) = when {
            svc != null && moving -> Look.bright to "Drag the pill anywhere. It snaps to the nearest edge and locks itself 3 s after you let go."
            svc != null && Prefs.gamesOnly -> Look.bright to ("Running. The pill appears when a game goes fullscreen; touches pass straight through it." +
                if (Prefs.tileAdded) "\nUse the PulseHUD tile in your notification shade to change it mid-game." else "")
            svc != null -> Look.bright to ("Running. Touches pass straight through the pill." +
                if (Prefs.tileAdded) "\nUse the PulseHUD tile in your notification shade to turn it on and off mid-game." else "")
            !canDraw -> Palette.AMBER to "One-time step: allow “Display over other apps” so the pill can sit on top of games."
            else -> C.DIM to if (Prefs.tileAdded) "Off. Swipe down and tap the PulseHUD tile to turn it on mid-game."
                else if (Build.VERSION.SDK_INT >= 33) "Off. Add the on/off switch to Quick Settings to control it mid-game."
                else "Off. Tip: edit Quick Settings and add the PulseHUD tile to control it mid-game."
        }
        statusDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dot) }
        statusText.text = msg

        addTileBtn?.visibility = if (Prefs.tileAdded) View.GONE else View.VISIBLE
        gamesSwitch?.set(Prefs.gamesOnly)
        holdSwitch?.set(Prefs.holdToMove)
        usageHint?.visibility = if (Prefs.gamesOnly && !GameDetector.hasUsageAccess(this)) View.VISIBLE else View.GONE

        val avail = available
        for ((m, t) in tiles) {
            val ok = avail == null || m in avail
            t.root.isClickable = ok
            t.root.alpha = if (ok) 1f else 0.35f
            t.value.text = if (ok) sample(m) else "N/A"
            styleTile(t, ok && Prefs.isOn(m))
        }
        for ((label, ms) in groupCounts) {
            val usable = ms.filter { avail == null || it in avail }
            val on = usable.count { Prefs.isOn(it) } + if (ms.contains(Metric.FRAME_TIME)) 1 else 0
            val total = usable.size + if (ms.contains(Metric.FRAME_TIME)) 1 else 0
            label.text = "$on/$total ON"
            label.setTextColor(if (on > 0) Look.base else C.DIM)
        }

        shizukuText.text = when (ShizukuBridge.state()) {
            ShizukuBridge.State.CONNECTED -> "✓ Shizuku connected: stutter detection checks every single frame."
            ShizukuBridge.State.NEEDS_PERMISSION -> "Shizuku is running. Tap here to let PulseHUD use it for frame-by-frame stutter detection."
            else -> "Already use Shizuku? PulseHUD picks it up automatically for frame-by-frame stutter detection."
        }
        updateHero()
    }

    private fun updateHero() {
        val svc = OverlayService.instance
        val live = svc?.liveGroups
        if (svc != null && live != null) {
            preview.setReadout(live, svc.liveDot, svc.liveFilled)
            preview.moveMode = svc.moveMode
            val hist = svc.fpsHistory()
            val fps = hist.lastOrNull() ?: 0f
            bigFps.text = fps.roundToInt().toString()
            graph.setData(hist, if (svc.liveDot == Palette.IDLE) Palette.MUTED_DOT else svc.liveDot)
            heroCaption.text = when (svc.source) {
                OverlayService.Source.SURFACEFLINGER -> "Every frame via SurfaceFlinger"
                OverlayService.Source.DISPLAY -> "Measured by the display"
                OverlayService.Source.VSYNC -> "Estimated from refresh rate"
            }
            liveTag.text = "● LIVE"
            liveTag.setTextColor(Look.bright)
        } else {
            System.arraycopy(demo, 1, demo, 0, demo.size - 1)
            demo[demo.size - 1] = demoValue(demoT++)
            val avail = available
            val on = Prefs.metrics().filterTo(LinkedHashSet()) { avail == null || it in avail }
            val v = demo.last()
            preview.setReadout(Readout.groups(FrameSample(v, 1000f / v, 9f, true), DEMO, on, demoClock), Look.smooth, true)
            preview.moveMode = false
            bigFps.text = v.roundToInt().toString()
            graph.setData(demo, Look.bright)
            heroCaption.text = "Start the overlay to see live data"
            liveTag.text = "PREVIEW"
            liveTag.setTextColor(C.MUTED)
        }
    }

    private fun placePreview() {
        val lp = preview.layoutParams as? FrameLayout.LayoutParams ?: return
        val g = Gravity.TOP or (if (Look.layout == 1) Gravity.END else Gravity.START)
        if (lp.gravity != g) { lp.gravity = g; preview.layoutParams = lp }
    }

    /** Shrinks the preview pill to fit the hero card (wide rows, or tall stacks). */
    private fun fitPreview(hero: View) {
        val availW = hero.width - dp(24f)
        val availH = (hero.height * 0.5f).toInt()
        val w = preview.measuredWidth; val h = preview.measuredHeight
        var sc = 1f
        if (availW > 0 && w > availW) sc = availW.toFloat() / w
        if (Look.layout == 1 && availH > 0 && h * sc > availH) sc = availH.toFloat() / h
        val px = if (Look.layout == 1) w.toFloat() else 0f
        if (preview.scaleX != sc || preview.pivotX != px) {
            preview.pivotX = px; preview.pivotY = 0f
            preview.scaleX = sc; preview.scaleY = sc
        }
    }

    /** Gentle synthetic FPS for the preview graph: steady ~120 with an occasional dip. */
    private fun demoValue(t: Int): Float {
        val dip = if (t % 40 in 24..27) 18f * sin((t % 40 - 24) / 3f * Math.PI).toFloat() else 0f
        return 119f + 1.2f * sin(t * 0.7).toFloat() - dip
    }

    // ------------------------------------------------------------------ view kit

    private fun backdrop(): Drawable = LayerDrawable(arrayOf(
        GradientDrawable().apply { setColor(C.BG) },
        glow(0.05f, 0.0f, 520f, Look.a(Look.base, 0x1F), 0f),
        glow(1.0f, 1.0f, 560f, 0x173B82F6, 0f),
    ))

    private fun glow(cx: Float, cy: Float, radiusDp: Float, color: Int, corner: Float) = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        gradientRadius = dp(radiusDp).toFloat()
        setGradientCenter(cx, cy)
        colors = intArrayOf(color, color and 0x00FFFFFF)
        cornerRadius = corner
    }

    private fun tv(s: String, sp: Float, color: Int, face: Typeface) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = face
    }

    private fun scroll(child: View, l: Int, t: Int, r: Int) = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        setPadding(l, t, r, dp(28f))
        addView(child, ViewGroup.LayoutParams(-1, -2))
    }

    private fun rounded(fill: Int, stroke: Int, radiusDp: Float) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(fill)
        if (stroke != 0) setStroke(dp(1f), stroke)
    }

    private fun ripple(content: Drawable) = RippleDrawable(ColorStateList.valueOf(Look.a(Look.bright, 0x2E)), content, null)

    private fun secondary(iconRes: Int, label: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        addView(ImageView(this@MainActivity).apply {
            setImageResource(iconRes); imageTintList = ColorStateList.valueOf(C.MUTED)
        }, LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(8f) })
        addView(tv(label, 13.5f, C.TEXT, sansMedium))
        background = ripple(rounded(C.GLASS, C.GLASS_STROKE, 14f))
        setOnClickListener { onClick() }
    }

    private fun legend(parent: LinearLayout, color: Int, label: String, filled: Boolean) {
        parent.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (filled) setColor(color) else { setColor(0); setStroke(dp(1.5f), color) }
            }
        }, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { marginEnd = dp(7f) })
        parent.addView(tv(label, 12f, C.MUTED, sans), LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun iconFor(m: Metric) = when (m) {
        Metric.FRAME_TIME -> R.drawable.ic_m_frame
        Metric.CPU_LOAD, Metric.GPU_LOAD -> R.drawable.ic_m_load
        Metric.CPU_CLOCK, Metric.GPU_CLOCK -> R.drawable.ic_m_clock
        Metric.CPU_TEMP, Metric.GPU_TEMP, Metric.BATT_TEMP -> R.drawable.ic_m_temp
        Metric.RAM -> R.drawable.ic_m_ram
        Metric.BATTERY -> R.drawable.ic_m_battery
        Metric.POWER -> R.drawable.ic_m_power
        Metric.CLOCK -> R.drawable.ic_m_time
    }

    private fun shortTitle(m: Metric) = when (m) {
        Metric.FRAME_TIME -> "Frametime"
        Metric.CPU_LOAD, Metric.GPU_LOAD -> "Load"
        Metric.CPU_CLOCK, Metric.GPU_CLOCK -> "Clock"
        Metric.CPU_TEMP, Metric.GPU_TEMP -> "Temp"
        Metric.RAM -> "RAM"
        Metric.BATTERY -> "Battery"
        Metric.POWER -> "Power"
        Metric.BATT_TEMP -> "Batt temp"
        Metric.CLOCK -> "Time"
    }

    private fun sample(m: Metric) = when (m) {
        Metric.FRAME_TIME -> "8.3ms"
        Metric.CPU_LOAD -> "38%"
        Metric.CPU_CLOCK -> "3.5GHz"
        Metric.CPU_TEMP -> "46°C"
        Metric.GPU_LOAD -> "64%"
        Metric.GPU_CLOCK -> "1050MHz"
        Metric.GPU_TEMP -> "41°C"
        Metric.RAM -> "3.2G"
        Metric.BATTERY -> "82%"
        Metric.POWER -> "6.4W"
        Metric.BATT_TEMP -> "33°C"
        Metric.CLOCK -> demoClock.format(java.util.Date())
    }

    /** FrameLayout with a fixed height/width ratio. */
    private class AspectFrame(ctx: Context, private val ratio: Float) : FrameLayout(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec((w * ratio).toInt(), MeasureSpec.EXACTLY))
        }
    }

    companion object {
        private val DEMO = Stats(
            cpuLoad = 38, cpuMhz = 3500, cpuTemp = 46f, gpuLoad = 64, gpuMhz = 1050, gpuTemp = 41f,
            ramUsedGb = 3.2f, batteryPct = 82, watts = 6.4f, battTemp = 33f,
        )
    }
}
