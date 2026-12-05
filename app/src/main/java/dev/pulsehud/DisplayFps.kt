package dev.pulsehud

import java.io.File

/**
 * Zero-setup real FPS: the display driver's count of frames actually sent to the panel
 * (Qualcomm SDE `measured_fps`). While a game is fullscreen this is the game's presented
 * frame rate. One value per second, so there is no per-frame stutter detail.
 */
class DisplayFps {
    private val nodes: List<File> by lazy {
        val c = ArrayList<File>()
        File("/sys/class/drm").listFiles()?.filter { it.name.contains("crtc") }?.forEach { c += File(it, "measured_fps") }
        c += File("/sys/class/graphics/fb0/measured_fps")
        c.filter { read(it) != null }
    }
    private val num = Regex("""fps:\s*([\d.]+)""")

    val available get() = nodes.isNotEmpty()

    /** Highest rate across displays (the active panel), or null if unreadable. */
    fun fps(): Float? {
        var best: Float? = null
        for (n in nodes) { val v = read(n) ?: continue; if (best == null || v > best) best = v }
        return best
    }

    private fun read(f: File): Float? = try {
        f.bufferedReader().use { it.readLine() }?.let { num.find(it)?.groupValues?.get(1)?.toFloatOrNull() }
    } catch (_: Throwable) { null }
}
