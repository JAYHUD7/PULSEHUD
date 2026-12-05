package dev.pulsehud

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process

/**
 * Decides whether the app in front deserves the pill.
 *
 * With Usage access: we know the foreground package, so launchers (Daijisho, ES-DE, the stock
 * home screen), PulseHUD itself and system UI are always hidden, and anything Android tags as a
 * game is always shown. Everything else (emulators, streaming apps) falls back to "is it fullscreen".
 * Without Usage access: fullscreen alone decides.
 *
 * Cost: one incremental UsageEvents query per second on the poll thread, only while games-only is on.
 */
class GameDetector(private val ctx: Context) {
    enum class Verdict { SHOW, HIDE, FULLSCREEN_DECIDES }

    private val usm = ctx.getSystemService(UsageStatsManager::class.java)
    private val pm = ctx.packageManager
    private var lastQuery = 0L
    private var lastCheck = 0L
    private val verdicts = HashMap<String, Verdict>()
    private var launchers: Set<String>? = null

    @Volatile var foreground: String? = null; private set

    /** Refreshes the foreground package at most once a second. Returns true if it changed. */
    fun poll(): Boolean {
        if (!hasUsageAccess(ctx)) { val had = foreground != null; foreground = null; return had }
        val now = System.currentTimeMillis()
        if (now - lastCheck < 900) return false
        lastCheck = now
        // First query looks back far enough to find whatever is already open.
        val from = if (lastQuery == 0L) now - 6 * 60 * 60 * 1000L else lastQuery - 2000
        lastQuery = now
        var pkg: String? = null
        try {
            val events = usm?.queryEvents(from, now) ?: return false
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType == RESUMED) pkg = e.packageName
            }
        } catch (_: Throwable) { return false }
        if (pkg == null || pkg == foreground) return false
        foreground = pkg
        return true
    }

    fun verdict(): Verdict {
        val pkg = foreground ?: return Verdict.FULLSCREEN_DECIDES
        return verdicts.getOrPut(pkg) { classify(pkg) }
    }

    private fun classify(pkg: String): Verdict {
        if (pkg == ctx.packageName || pkg == "com.android.systemui" || pkg == "android") return Verdict.HIDE
        if (pkg in homeApps()) return Verdict.HIDE
        val ai = try { pm.getApplicationInfo(pkg, 0) } catch (_: Throwable) { return Verdict.FULLSCREEN_DECIDES }
        @Suppress("DEPRECATION")
        val game = (Build.VERSION.SDK_INT >= 26 && ai.category == ApplicationInfo.CATEGORY_GAME) ||
            (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        return if (game) Verdict.SHOW else Verdict.FULLSCREEN_DECIDES
    }

    private fun homeApps(): Set<String> = launchers ?: run {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val set = try {
            pm.queryIntentActivities(i, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.toSet()
        } catch (_: Throwable) { emptySet() }
        launchers = set
        set
    }

    /** Call when apps are installed/removed so a new launcher is picked up. */
    fun forget() { verdicts.clear(); launchers = null }

    companion object {
        @Suppress("DEPRECATION")
        private val RESUMED = if (Build.VERSION.SDK_INT >= 29) UsageEvents.Event.ACTIVITY_RESUMED else UsageEvents.Event.MOVE_TO_FOREGROUND

        fun hasUsageAccess(ctx: Context): Boolean {
            val ops = ctx.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = if (Build.VERSION.SDK_INT >= 29)
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            return mode == AppOpsManager.MODE_ALLOWED
        }
    }
}
