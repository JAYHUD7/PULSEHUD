package dev.pulsehud

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Shared tile plumbing. */
abstract class BaseTile : TileService() {
    override fun onStartListening() { if (this is PulseTileService && !Prefs.tileAdded) Prefs.tileAdded = true; refresh() }
    override fun onTileAdded() { if (this is PulseTileService) Prefs.tileAdded = true }
    override fun onTileRemoved() { if (this is PulseTileService) Prefs.tileAdded = false }

    protected fun setState(active: Boolean, subtitle: String? = null) {
        val t = qsTile ?: return
        t.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = subtitle
        t.updateTile()
    }

    abstract fun refresh()

    /** Start the pill; if the OS blocks a background FGS start, bounce through an invisible activity. */
    protected fun startPill() {
        if (!Settings.canDrawOverlays(this)) { launch(Intent(this, MainActivity::class.java)); return }
        Prefs.enabled = true
        try { OverlayService.start(this) } catch (_: Throwable) {
            launch(Intent(this, TrampolineActivity::class.java))
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    protected fun launch(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(i)
        }
    }
}

/**
 * The PulseHUD tile. Tap = pill on/off. Long-press = the quick menu (PanelActivity) with every
 * setting from the app, floating over the game.
 */
class PulseTileService : BaseTile() {
    override fun refresh() {
        val svc = OverlayService.instance
        setState(svc != null, if (svc == null) "Off" else "On · hold for menu")
    }

    override fun onClick() {
        val svc = OverlayService.instance
        if (svc != null) svc.shutdown() else startPill()
        setState(svc == null, if (svc != null) "Off" else "On · hold for menu")
    }
}

/** Unlocks the pill so it can be dragged; it re-locks itself shortly after you let go. */
class MoveTileService : BaseTile() {
    override fun refresh() {
        val svc = OverlayService.instance
        setState(svc?.moveMode == true, if (svc == null) "Pill off" else null)
    }

    override fun onClick() {
        val svc = OverlayService.instance ?: run { startPill(); return }
        svc.setMoveMode(!svc.moveMode)
        setState(!svc.moveMode)
    }
}
