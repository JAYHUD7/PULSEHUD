package dev.pulsehud

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.io.File
import kotlin.math.abs

/**
 * Vendor-agnostic hardware readings from the app sandbox (no root, no setup).
 * Sources are probed once and remembered; only the metrics that are switched on are read.
 * If Shizuku happens to be connected, blocked sysfs nodes are read through it as a bonus.
 */
class SystemStats(private val ctx: Context) {
    private val bm = ctx.getSystemService(BatteryManager::class.java)
    private val am = ctx.getSystemService(ActivityManager::class.java)
    private val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    private val memInfo = ActivityManager.MemoryInfo()

    private val cpus: List<String> by lazy {
        val dirs = File("/sys/devices/system/cpu").list()?.filter { it.matches(Regex("cpu\\d+")) }
        (dirs ?: (0 until 16).map { "cpu$it" }).map { "/sys/devices/system/cpu/$it/cpufreq/scaling_cur_freq" }
    }
    private var gpuLoadPath: String? = null
    private var gpuClockPath: String? = null
    private var cpuZones: List<String> = emptyList()
    private var gpuZones: List<String> = emptyList()
    private var probed = false
    private var lastBusy = -1L
    private var lastTotal = -1L

    fun read(on: Set<Metric>): Stats {
        if (!probed) probe()
        val bat = if (on.any { it.group == Metric.Group.BAT }) ctx.registerReceiver(null, batteryFilter) else null
        return Stats(
            cpuLoad = if (Metric.CPU_LOAD in on) cpuLoad() else null,
            cpuMhz = if (Metric.CPU_CLOCK in on) cpuMhz() else null,
            cpuTemp = if (Metric.CPU_TEMP in on) avgTemp(cpuZones) else null,
            gpuLoad = if (Metric.GPU_LOAD in on) gpuLoadPath?.let { parseGpuLoad(it, rd(it)) } else null,
            gpuMhz = if (Metric.GPU_CLOCK in on) gpuClockPath?.let { toMhz(rd(it)) } else null,
            gpuTemp = if (Metric.GPU_TEMP in on) avgTemp(gpuZones) else null,
            ramUsedGb = if (Metric.RAM in on) ramUsed() else null,
            batteryPct = if (Metric.BATTERY in on) bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 } else null,
            watts = if (Metric.POWER in on) watts(bat) else null,
            battTemp = if (Metric.BATT_TEMP in on) bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.div(10f) else null,
        )
    }

    /** Which metrics actually produce a value on this device. */
    fun available(): Set<Metric> {
        probe()
        val s = read(Metric.entries.toSet())
        val procStat = rd("/proc/stat")?.startsWith("cpu") == true
        return buildSet {
            add(Metric.FRAME_TIME); add(Metric.RAM); add(Metric.CLOCK)
            if (procStat) add(Metric.CPU_LOAD) // load needs two samples; readability is enough
            if (s.cpuMhz != null) add(Metric.CPU_CLOCK)
            if (s.cpuTemp != null) add(Metric.CPU_TEMP)
            if (s.gpuLoad != null) add(Metric.GPU_LOAD)
            if (s.gpuMhz != null) add(Metric.GPU_CLOCK)
            if (s.gpuTemp != null) add(Metric.GPU_TEMP)
            if (s.batteryPct != null) add(Metric.BATTERY)
            if (s.watts != null) add(Metric.POWER)
            if (s.battTemp != null) add(Metric.BATT_TEMP)
        }
    }

    /** Re-probe (e.g. once Shizuku connects and can reach nodes the sandbox can't). */
    fun reprobe() { probed = false }

    private fun probe() {
        probed = true
        gpuLoadPath = GPU_LOAD_PATHS.firstOrNull { parseGpuLoad(it, rd(it)) != null }
        gpuClockPath = GPU_CLOCK_PATHS.firstOrNull { toMhz(rd(it)) != null }
        val zones = ArrayList<Pair<String, String>>()
        val names = File("/sys/class/thermal").list()?.filter { it.startsWith("thermal_zone") }
            ?: (0 until 120).map { "thermal_zone$it" }
        for (n in names) {
            val p = "/sys/class/thermal/$n"
            val type = rd("$p/type")?.trim() ?: continue
            zones += p to type.lowercase()
        }
        fun pick(vararg keys: String) = zones.filter { (_, t) -> keys.any { t.contains(it) } }
            .map { it.first }.filter { norm(rd("$it/temp")) != null }.take(24)
        gpuZones = pick("gpu", "g3d", "mali")
        cpuZones = pick("cpu-").ifEmpty { pick("cpu") }.ifEmpty { pick("soc", "tsens", "ap-therm", "mtktscpu") }
    }

    private fun cpuLoad(): Int? {
        val line = rd("/proc/stat") ?: return null
        val v = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (v.size < 4) return null
        val idle = v[3] + (v.getOrNull(4) ?: 0L)
        val total = v.sum()
        val busy = total - idle
        val r = if (lastTotal > 0 && total > lastTotal) ((busy - lastBusy) * 100 / (total - lastTotal)).toInt().coerceIn(0, 100) else null
        lastBusy = busy; lastTotal = total
        return r
    }

    private fun cpuMhz(): Int? {
        var best = -1L
        for (p in cpus) { val k = rd(p)?.trim()?.toLongOrNull() ?: continue; if (k > best) best = k }
        return if (best > 0) (best / 1000).toInt() else null
    }

    /** Average across every sensor of that chip, the way Afterburner / RivaTuner report it. */
    private fun avgTemp(zones: List<String>): Float? {
        var sum = 0f; var n = 0
        for (z in zones) {
            val t = norm(rd("$z/temp")) ?: continue
            if (t <= 0f || t > 150f) continue // offline or bogus sensor
            sum += t; n++
        }
        return if (n > 0) sum / n else null
    }

    private fun ramUsed(): Float {
        am.getMemoryInfo(memInfo)
        return (memInfo.totalMem - memInfo.availMem) / 1_073_741_824f
    }

    private fun watts(bat: Intent?): Float? {
        var ua = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (ua == Int.MIN_VALUE || ua == 0) return null
        ua = abs(ua)
        if (ua < 20_000) ua *= 1000 // some kernels report mA
        val mv = bat?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        if (mv <= 0) return null
        return ua / 1e6f * (mv / 1000f)
    }

    private fun parseGpuLoad(path: String, raw: String?): Int? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty()) return null
        if (path.endsWith("/gpubusy")) {
            val p = t.split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
            return if (p.size >= 2 && p[1] > 0) (p[0] * 100 / p[1]).toInt().coerceIn(0, 100) else null
        }
        val n = Regex("""\d+""").find(t)?.value?.toIntOrNull() ?: return null
        return n.takeIf { it in 0..100 }
    }

    /** GPU clocks come as Hz, kHz or MHz depending on vendor. MediaTek prints "idx freqKHz". */
    private fun toMhz(raw: String?): Int? {
        val nums = raw?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toLongOrNull() } ?: return null
        val v = nums.maxOrNull() ?: return null
        val mhz = when { v >= 10_000_000 -> v / 1_000_000; v >= 10_000 -> v / 1000; else -> v }
        return mhz.toInt().takeIf { it in 1..5000 }
    }

    private fun norm(raw: String?): Float? {
        val v = raw?.trim()?.toFloatOrNull() ?: return null
        val c = if (abs(v) >= 1000f) v / 1000f else v
        return c.takeIf { it in 5f..130f }
    }

    /** First line of a file; falls back to the Shizuku shell only when it's already connected. */
    private fun rd(path: String): String? {
        try { return File(path).bufferedReader().use { it.readLine() } } catch (_: Throwable) {}
        if (!ShizukuBridge.isConnected()) return null
        return ShizukuBridge.exec("head -n1 $path 2>/dev/null")?.takeIf { it.isNotBlank() }
    }

    companion object {
        private val GPU_LOAD_PATHS = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", // Qualcomm Adreno
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/kernel/gpu/gpu_busy",
            "/sys/class/misc/mali0/device/utilization",     // Exynos / Tensor Mali
            "/sys/kernel/ged/hal/gpu_utilization",          // MediaTek
            "/sys/module/ged/parameters/gpu_loading",
            "/proc/mali/utilization",
        )
        private val GPU_CLOCK_PATHS = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpuclk",              // Qualcomm (Hz)
            "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
            "/sys/kernel/gpu/gpu_clock",                    // MHz
            "/sys/class/misc/mali0/device/clock",
            "/sys/kernel/ged/hal/current_freqency",         // MediaTek (sic)
            "/proc/gpufreq/gpufreq_var_dump",
        )
    }
}
