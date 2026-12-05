package dev.pulsehud

import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's shell-uid process (started via app_process, not as an Android
 * app process), which is what lets it read SurfaceFlinger's dumpsys without root.
 */
class ShellService : IShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(cmd: String): String {
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        return try {
            val out = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor(2, TimeUnit.SECONDS)
            out
        } finally {
            p.destroy()
        }
    }
}
