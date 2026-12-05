package dev.pulsehud

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The quick menu (long-press a PulseHUD tile): every setting from the app, in a floating card,
 * so nothing needs the full app mid-game. Every change applies to the live pill at once.
 */
class QuickPanel(
    private val ctx: Context,
    private val startPill: () -> Unit,
    private val openApp: () -> Unit,
    private val onChanged: () -> Unit,
) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = (v * d + 0.5f).toInt()
    private val sans = Typeface.create("sans-serif", Typeface.NORMAL)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private val refreshers = ArrayList<() -> Unit>()
    private lateinit var dialog: Dialog
    private var scrollY = 0

    private val wide get() = ctx.resources.configuration.let { it.screenWidthDp >= 600 && it.screenWidthDp > it.screenHeightDp }

    fun build(): Dialog {
        dialog = Dialog(ctx, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        rebuild()
        return dialog
    }

    /** Colours are baked into the views, so a new accent simply rebuilds the card. */
    private fun rebuild() {
        refreshers.clear()
        dialog.setContentView(content())
        val dm = ctx.resources.displayMetrics
        dialog.window?.setLayout(
            (if (wide) dp(820f) else dp(440f)).coerceAtMost((dm.widthPixels * 0.94f).toInt()),
            (dm.heightPixels * 0.9f).toInt())
        refresh()
    }

    private fun refresh() = refreshers.forEach { it() }

    private fun changed() {
        Look.load()
        OverlayService.instance?.onSettingsChanged()
        refresh()
        onChanged()
    }

    // ------------------------------------------------------------------ layout

    private fun content(): View = FrameLayout(ctx).apply {
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            background = rounded(0xF70D1318.toInt(), Look.a(Look.base, 0x55), 26f)
            addView(header())
            addView(View(ctx).apply { setBackgroundColor(0x12FFFFFF) }, LinearLayout.LayoutParams(-1, dp(1f)))
            val body = if (wide) LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(pillColumn(), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(14f) })
                addView(styleColumn(), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14f) })
            } else LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(pillColumn()); addView(styleColumn())
            }
            body.setPadding(dp(20f), dp(2f), dp(20f), dp(20f))
            addView(ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                addView(body)
                post { scrollTo(0, scrollY) }
                setOnScrollChangeListener { _, _, y, _, _ -> scrollY = y }
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        setOnClickListener { dialog.dismiss() }
    }

    private fun header(): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20f), dp(16f), dp(16f), dp(14f))
        isClickable = true
        addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_mark); imageTintList = ColorStateList.valueOf(Look.bright)
        }, LinearLayout.LayoutParams(dp(30f), dp(30f)).apply { marginEnd = dp(12f) })
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("PulseHUD", 17f, TEXT, medium))
            val status = text("", 12.5f, MUTED)
            addView(status, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3f) })
            refreshers += {
                val svc = OverlayService.instance
                status.text = when {
                    svc == null -> "Off"
                    svc.waitingForGame -> "On · waiting for a game"
                    svc.source == OverlayService.Source.VSYNC -> "On · estimated FPS"
                    else -> "On · measured FPS"
                }
                status.setTextColor(if (svc != null) Look.bright else MUTED)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(iconButton(R.drawable.ic_mark, "App") { dialog.dismiss(); openApp() },
            LinearLayout.LayoutParams(-2, dp(40f)).apply { marginEnd = dp(10f) })
        addView(powerSwitch())
        addView(iconButton(0, "✕") { dialog.dismiss() }, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { marginStart = dp(10f) })
    }

    private fun pillColumn(): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        addView(caption("ON THE PILL"))
        metricRow(this, "PERFORMANCE", listOf(Metric.FRAME_TIME))
        metricRow(this, "CPU", listOf(Metric.CPU_LOAD, Metric.CPU_CLOCK, Metric.CPU_TEMP))
        metricRow(this, "GPU", listOf(Metric.GPU_LOAD, Metric.GPU_CLOCK, Metric.GPU_TEMP))
        metricRow(this, "SYSTEM", listOf(Metric.RAM, Metric.CLOCK))
        metricRow(this, "BATTERY", listOf(Metric.BATTERY, Metric.POWER, Metric.BATT_TEMP))

        addView(toggleRow("Only show in games", "Hidden on home screen and in apps", { Prefs.gamesOnly }) {
            Prefs.gamesOnly = it; OverlayService.instance?.updateVisibility()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16f) })
        addView(toggleRow("Hold pill to move", "Press and hold the pill to drag it", { Prefs.holdToMove }) {
            Prefs.holdToMove = it; OverlayService.instance?.onTouchSettingChanged()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })

        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            val move = action(R.drawable.ic_move2, "Move pill") {
                val svc = OverlayService.instance
                if (svc == null) startPill() else svc.setMoveMode(true)
                dialog.dismiss()
            }
            refreshers += { move.alpha = if (OverlayService.instance != null) 1f else 0.45f }
            addView(move, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { marginEnd = dp(6f) })
            addView(action(R.drawable.ic_reset, "Reset spot") {
                OverlayService.instance?.resetPosition() ?: run { Prefs.sideRight = false; Prefs.posY = -1 }
            }, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { marginStart = dp(6f) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })
    }

    private fun styleColumn(): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        addView(caption("COLOUR"))
        addView(swatches())
        addView(pair(
            labeled("LAYOUT", segmented(Look.LAYOUTS, { Prefs.pillLayout }) { Prefs.pillLayout = it }),
            labeled("SHAPE", segmented(Look.SHAPES, { Prefs.pillShape }) { Prefs.pillShape = it })))
        addView(pair(
            labeled("SIZE", segmented(Look.SIZES.map { it.first }, { Prefs.pillSize }) { Prefs.pillSize = it }),
            labeled("BACKGROUND", segmented(Look.BACKGROUNDS.map { it.first }, { Prefs.pillBg }) { Prefs.pillBg = it })))
        addView(pair(
            labeled("OUTLINE", segmented(Look.OUTLINES, { Prefs.pillOutline }) { Prefs.pillOutline = it }),
            labeled("FONT", segmented(Look.FONTS, { Prefs.pillFont }) { Prefs.pillFont = it })))
    }

    // ------------------------------------------------------------------ pieces

    private fun metricRow(parent: LinearLayout, title: String, metrics: List<Metric>) {
        parent.addView(text(title, 10.5f, DIM, medium).apply { letterSpacing = 0.1f },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10f); bottomMargin = dp(6f) })
        parent.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            metrics.forEachIndexed { i, m ->
                addView(metricChip(m), LinearLayout.LayoutParams(0, dp(38f), 1f).apply { if (i > 0) marginStart = dp(8f) })
            }
            // Keep chip widths consistent across rows.
            repeat(3 - metrics.size) { addView(View(ctx), LinearLayout.LayoutParams(0, dp(38f), 1f).apply { marginStart = dp(8f) }) }
        })
    }

    private fun metricChip(m: Metric): View {
        val label = text(chipName(m), 13f, TEXT, medium).apply { gravity = Gravity.CENTER }
        refreshers += {
            val on = Prefs.isOn(m)
            label.setTextColor(if (on) TEXT else MUTED)
            label.background = ripple(if (on) rounded(Look.a(Look.base, 0x2A), Look.a(Look.base, 0x99), 11f) else rounded(GLASS, STROKE, 11f))
        }
        label.setOnClickListener { Prefs.setOn(m, !Prefs.isOn(m)); changed() }
        return label
    }

    private fun chipName(m: Metric) = when (m) {
        Metric.FRAME_TIME -> "Frametime"
        Metric.CPU_LOAD, Metric.GPU_LOAD -> "Load %"
        Metric.CPU_CLOCK, Metric.GPU_CLOCK -> "Clock"
        Metric.CPU_TEMP, Metric.GPU_TEMP, Metric.BATT_TEMP -> "Temp"
        Metric.RAM -> "RAM used"
        Metric.BATTERY -> "Level %"
        Metric.POWER -> "Watts"
        Metric.CLOCK -> "Time"
    }

    private fun swatches(): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
        background = rounded(GLASS, STROKE, 14f)
        Look.ACCENTS.forEachIndexed { i, a ->
            addView(FrameLayout(ctx).apply {
                val sel = Prefs.accent == i
                addView(View(ctx).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        colors = intArrayOf(a.soft, a.base)
                    }
                }, FrameLayout.LayoutParams(dp(22f), dp(22f), Gravity.CENTER))
                if (sel) background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setStroke(dp(2f), a.bright)
                }
                setOnClickListener {
                    if (Prefs.accent != i) { Prefs.accent = i; Look.load(); OverlayService.instance?.onSettingsChanged(); onChanged(); rebuild() }
                }
            }, LinearLayout.LayoutParams(0, dp(32f), 1f))
        }
    }

    private fun toggleRow(title: String, sub: String, get: () -> Boolean, set: (Boolean) -> Unit): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14f), dp(10f), dp(12f), dp(10f))
        background = ripple(rounded(GLASS, STROKE, 12f))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(title, 13.5f, TEXT, medium))
            addView(text(sub, 11.5f, MUTED), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3f) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val sw = Switchy(ctx, d)
        addView(sw, LinearLayout.LayoutParams(dp(42f), dp(26f)))
        refreshers += { sw.set(get()) }
        setOnClickListener { set(!get()); refresh() }
    }

    private fun powerSwitch(): View {
        val label = text("", 14f, TEXT, medium)
        val icon = ImageView(ctx).apply { setImageResource(R.drawable.ic_power) }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(14f), 0, dp(16f), 0)
            minimumHeight = dp(40f)
            addView(icon, LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginEnd = dp(8f) })
            addView(label)
            setOnClickListener {
                val svc = OverlayService.instance
                if (svc != null) svc.shutdown() else startPill()
                // The service comes up asynchronously; re-check a couple of times.
                for (t in longArrayOf(250, 800, 1600)) postDelayed({ refresh(); onChanged() }, t)
            }
        }
        refreshers += {
            val on = OverlayService.instance != null
            label.text = if (on) "On" else "Off"
            val fg = if (on) Look.onAccent else MUTED
            label.setTextColor(fg); icon.imageTintList = ColorStateList.valueOf(fg)
            box.background = ripple(if (on) rounded(Look.bright, 0, 20f) else rounded(GLASS, STROKE, 20f))
        }
        return box
    }

    private fun segmented(options: List<String>, get: () -> Int, set: (Int) -> Unit): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
        background = rounded(GLASS, STROKE, 12f)
        options.forEachIndexed { i, name ->
            val t = text(name, 12.5f, MUTED, medium).apply {
                gravity = Gravity.CENTER
                setOnClickListener { set(i); changed() }
            }
            refreshers += {
                val sel = get() == i
                t.setTextColor(if (sel) Look.bright else MUTED)
                t.background = if (sel) rounded(Look.a(Look.base, 0x2A), Look.a(Look.base, 0x80), 9f) else null
            }
            addView(t, LinearLayout.LayoutParams(0, dp(32f), 1f))
        }
    }

    private fun labeled(title: String, v: View) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(text(title, 10.5f, DIM, medium).apply { letterSpacing = 0.1f },
            LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(6f) })
        addView(v)
    }

    private fun pair(a: View, b: View) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(5f) })
        addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(5f) })
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f) }
    }

    private fun action(icon: Int, label: String, click: () -> Unit): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        background = ripple(rounded(GLASS, STROKE, 12f))
        addView(ImageView(ctx).apply {
            setImageResource(icon); imageTintList = ColorStateList.valueOf(TEXT)
        }, LinearLayout.LayoutParams(dp(17f), dp(17f)).apply { marginEnd = dp(8f) })
        addView(text(label, 13.5f, TEXT, medium))
        setOnClickListener { click() }
    }

    /** Small glass button: an icon + label, or just a glyph when icon is 0. */
    private fun iconButton(icon: Int, label: String, click: () -> Unit): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        setPadding(dp(if (icon == 0) 0f else 12f), 0, dp(if (icon == 0) 0f else 14f), 0)
        background = ripple(rounded(GLASS, STROKE, 20f))
        if (icon != 0) addView(ImageView(ctx).apply {
            setImageResource(icon); imageTintList = ColorStateList.valueOf(TEXT)
        }, LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginEnd = dp(7f) })
        addView(text(label, if (icon == 0) 15f else 13.5f, if (icon == 0) MUTED else TEXT, medium))
        setOnClickListener { click() }
    }

    private fun caption(s: String) = text(s, 11f, MUTED, medium).apply {
        letterSpacing = 0.12f
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16f); bottomMargin = dp(4f) }
    }

    private fun rounded(fill: Int, stroke: Int = 0, r: Float = 14f) = GradientDrawable().apply {
        cornerRadius = dp(r).toFloat(); setColor(fill)
        if (stroke != 0) setStroke(dp(1f), stroke)
    }
    private fun ripple(bg: GradientDrawable) = RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), bg, null)

    private fun text(s: String, sp: Float, color: Int, face: Typeface = sans) = TextView(ctx).apply {
        text = s; textSize = sp; setTextColor(color); typeface = face; includeFontPadding = false
    }

    private companion object {
        const val TEXT = 0xFFF1F5F9.toInt()
        const val MUTED = 0xFF8B98A5.toInt()
        const val DIM = 0xFF5B6874.toInt()
        const val GLASS = 0x0FFFFFFF
        const val STROKE = 0x1AFFFFFF
    }
}
