package dev.pulsehud

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object Palette {
    const val AMBER = 0xFFFBBF24.toInt()
    const val CORAL = 0xFFF87171.toInt()
    const val IDLE = 0xFF64748B.toInt()
    const val SEP = 0xFF475569.toInt()
    const val LABEL = 0xFF94A3B8.toInt()
    const val VALUE = 0xFFE2E8F0.toInt()
    const val MUTED_DOT = 0xFF94A3B8.toInt()
}

/**
 * One measurement window. [perFrame] = worstMs is a real single-frame time
 * (SurfaceFlinger / vsync); false = only a per-second rate is known (display counter).
 */
data class FrameSample(val fps: Float, val avgMs: Float, val worstMs: Float, val perFrame: Boolean)

object Readout {
    /** Below this the display counter isn't seeing a game, so frame time is meaningless. */
    private const val STILL_FPS = 20f

    /**
     * Teal = smooth, amber = minor dip, coral = stutter (> 25 ms frames).
     * @param recentPeak highest FPS of the last few seconds, used when per-frame times aren't known.
     */
    fun status(f: FrameSample?, recentPeak: Float): Int = when {
        f == null || f.fps < 0.5f -> Palette.IDLE
        // Display counter: under 20 FPS nothing is really rendering (menus, scrolling, still screens).
        !f.perFrame && f.fps < STILL_FPS -> Palette.IDLE
        f.perFrame && f.worstMs > 25f -> Palette.CORAL
        f.perFrame && f.worstMs > f.avgMs * 1.5f && f.worstMs - f.avgMs > 2f -> Palette.AMBER
        // Per-second rate only: judge against this game's own recent peak, so a steady 30 or 60 stays teal.
        !f.perFrame && f.fps < recentPeak * 0.6f -> Palette.CORAL
        !f.perFrame && f.fps < recentPeak * 0.88f -> Palette.AMBER
        else -> Look.smooth
    }

    private fun load(v: Int?) = when { v == null -> Palette.VALUE; v >= 90 -> Palette.CORAL; v >= 70 -> Palette.AMBER; else -> Palette.VALUE }
    private fun temp(v: Float?, warm: Float, hot: Float) = when { v == null -> Palette.VALUE; v >= hot -> Palette.CORAL; v >= warm -> Palette.AMBER; else -> Palette.VALUE }

    /**
     * The pill's content as labelled groups. Every value carries its own unit
     * (%, GHz, MHz, °C, GB, W), so nothing on the pill is ambiguous.
     */
    fun groups(f: FrameSample?, st: Stats?, on: Set<Metric>, clock: SimpleDateFormat? = null): List<PillView.Group> {
        val out = ArrayList<PillView.Group>(6)
        val head = ArrayList<PillView.Item>(2)
        head += PillView.Item(if (f == null) "--" else f.fps.roundToInt().toString(), "FPS", Look.bright)
        if (Metric.FRAME_TIME in on) {
            head += PillView.Item(
                if (f == null || f.avgMs <= 0f || (!f.perFrame && f.fps < STILL_FPS)) "--" else String.format(Locale.US, "%.1f", f.avgMs),
                "ms", Palette.VALUE)
        }
        out += PillView.Group(null, head)

        fun deg(v: Float?, warm: Float, hot: Float) = PillView.Item(v?.roundToInt()?.toString() ?: "--", "°C", temp(v, warm, hot))
        fun pct(v: Int?, color: Int) = PillView.Item(v?.toString() ?: "--", "%", color)

        if (Metric.CPU_LOAD in on || Metric.CPU_CLOCK in on || Metric.CPU_TEMP in on) {
            val g = ArrayList<PillView.Item>(3)
            if (Metric.CPU_LOAD in on) g += pct(st?.cpuLoad, load(st?.cpuLoad))
            if (Metric.CPU_CLOCK in on) g += PillView.Item(st?.cpuMhz?.let { String.format(Locale.US, "%.1f", it / 1000f) } ?: "--", "GHz", Palette.VALUE)
            if (Metric.CPU_TEMP in on) g += deg(st?.cpuTemp, 70f, 85f)
            out += PillView.Group("CPU", g)
        }
        if (Metric.GPU_LOAD in on || Metric.GPU_CLOCK in on || Metric.GPU_TEMP in on) {
            val g = ArrayList<PillView.Item>(3)
            if (Metric.GPU_LOAD in on) g += pct(st?.gpuLoad, load(st?.gpuLoad))
            if (Metric.GPU_CLOCK in on) g += PillView.Item(st?.gpuMhz?.toString() ?: "--", "MHz", Palette.VALUE)
            if (Metric.GPU_TEMP in on) g += deg(st?.gpuTemp, 65f, 80f)
            out += PillView.Group("GPU", g)
        }
        if (Metric.RAM in on) {
            out += PillView.Group("RAM", listOf(PillView.Item(st?.ramUsedGb?.let { String.format(Locale.US, "%.1f", it) } ?: "--", "GB", Palette.VALUE)))
        }
        if (Metric.BATTERY in on || Metric.POWER in on || Metric.BATT_TEMP in on) {
            val g = ArrayList<PillView.Item>(3)
            if (Metric.BATTERY in on) {
                val b = st?.batteryPct
                g += pct(b, when { b == null -> Palette.VALUE; b <= 15 -> Palette.CORAL; b <= 30 -> Palette.AMBER; else -> Palette.VALUE })
            }
            if (Metric.POWER in on) g += PillView.Item(st?.watts?.let { String.format(Locale.US, "%.1f", it) } ?: "--", "W", Palette.VALUE)
            if (Metric.BATT_TEMP in on) g += deg(st?.battTemp, 40f, 45f)
            out += PillView.Group("BAT", g)
        }
        if (Metric.CLOCK in on && clock != null) {
            out += PillView.Group(null, listOf(PillView.Item(clock.format(Date()), "", Palette.VALUE)))
        }
        return out
    }
}
