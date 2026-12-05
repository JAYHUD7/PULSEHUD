package dev.pulsehud

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

/** Long-press target for the tiles: shows the quick menu as a floating card over the game. */
class PanelActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        QuickPanel(this,
            startPill = {
                if (!Settings.canDrawOverlays(this)) startActivity(Intent(this, MainActivity::class.java))
                else { Prefs.enabled = true; OverlayService.start(this) }
            },
            openApp = { startActivity(Intent(this, MainActivity::class.java)) },
            onChanged = { OverlayService.refreshTiles(this) },
        ).build().apply {
            setOnDismissListener { finish() }
            show()
        }
    }
}
