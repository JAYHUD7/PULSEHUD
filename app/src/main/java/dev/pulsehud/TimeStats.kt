package dev.pulsehud

import kotlin.math.max

/**
 * Parses `dumpsys SurfaceFlinger --timestats -dump`. TimeStats is part of AOSP SurfaceFlinger,
 * so this works across vendors (Qualcomm, MediaTek, Exynos, Tensor) with shell privileges.
 */
object TimeStatsParser {
    class Layer(val name: String) {
        var pkg = ""
        var totalFrames = 0L
        val hist = HashMap<Int, Long>()
    }

    class Dump(val valid: Boolean, val statsStart: Long, val statsEnd: Long, val layers: List<Layer>)

    private val bucket = Regex("""(\d+)ms=(\d+)""")

    fun parse(text: String): Dump {
        val layers = ArrayList<Layer>()
        var cur: Layer? = null
        var histNext = false
        var start = -1L
        var end = -1L
        var valid = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (histNext) {
                histNext = false
                val l = cur
                if (l != null) addBuckets(l, line)
                continue
            }
            if (line.startsWith("statsStart = ")) { start = line.substringAfter("= ").toLongOrNull() ?: -1; valid = true; continue }
            if (line.startsWith("statsEnd = ")) { end = line.substringAfter("= ").toLongOrNull() ?: -1; continue }
            if (line.startsWith("layerName = ")) {
                val l = Layer(line.substringAfter("= "))
                layers += l; cur = l
                continue
            }
            val l = cur ?: continue
            when {
                line.startsWith("packageName = ") -> l.pkg = line.substringAfter("= ")
                line.startsWith("totalFrames = ") -> l.totalFrames = line.substringAfter("= ").toLongOrNull() ?: 0L
                line.startsWith("present2present histogram") -> { histNext = true; addBuckets(l, line) }
            }
        }
        return Dump(valid, start, end, layers)
    }

    private fun addBuckets(l: Layer, line: String) {
        for (m in bucket.findAll(line)) {
            l.hist[m.groupValues[1].toInt()] = m.groupValues[2].toLongOrNull() ?: 0L
        }
    }
}

/**
 * Turns successive TimeStats dumps into per-window FPS / frame time for the busiest
 * non-PulseHUD layer (the game's SurfaceView in practice).
 */
class SurfaceFlingerTracker(private val ownPkg: String) {
    private var lastT = 0L
    private var prev: Map<String, TimeStatsParser.Layer> = emptyMap()

    fun reset() { lastT = 0L; prev = emptyMap() }

    /** @param t elapsedRealtimeNanos when the dump (and its clear) completed. */
    fun update(text: String, t: Long): FrameSample? {
        val dt = if (lastT == 0L) 0f else (t - lastT) / 1e9f
        lastT = t
        val dump = TimeStatsParser.parse(text)
        if (!dump.valid) return null
        // If -clear isn't honoured on this build the stats stay cumulative: diff against the last dump.
        val cumulative = dump.statsStart >= 0 && dump.statsEnd - dump.statsStart > 3
        val last = prev
        prev = dump.layers.associateBy { it.name }
        if (dt < 0.1f) return null
        if (cumulative && last.isEmpty()) return null
        val layers = if (cumulative) dump.layers.map { delta(it, last[it.name]) } else dump.layers

        var best: TimeStatsParser.Layer? = null
        for (l in layers) {
            if (l.totalFrames <= 0) continue
            if (l.pkg == ownPkg || l.name.contains(ownPkg)) continue
            if (best == null || l.totalFrames > best.totalFrames) best = l
        }
        if (best == null) return FrameSample(0f, 0f, 0f, true)
        val fps = best.totalFrames / dt
        val avg = 1000f / fps
        var worst = 0
        for ((ms, n) in best.hist) if (n > 0 && ms > worst) worst = ms
        return FrameSample(fps, avg, max(worst.toFloat(), avg), true)
    }

    private fun delta(cur: TimeStatsParser.Layer, old: TimeStatsParser.Layer?): TimeStatsParser.Layer {
        if (old == null || cur.totalFrames < old.totalFrames) return cur
        val d = TimeStatsParser.Layer(cur.name)
        d.pkg = cur.pkg
        d.totalFrames = cur.totalFrames - old.totalFrames
        for ((k, v) in cur.hist) {
            val dv = v - (old.hist[k] ?: 0L)
            if (dv > 0) d.hist[k] = dv
        }
        return d
    }

    companion object {
        /** Dump the busiest layers, then clear and (re-)enable collection for the next window. */
        const val CMD_POLL = "dumpsys SurfaceFlinger --timestats -dump -maxlayers 8 -clear -enable"
        const val CMD_OFF = "dumpsys SurfaceFlinger --timestats -disable -clear"
    }
}
