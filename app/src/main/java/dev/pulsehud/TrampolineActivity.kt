package dev.pulsehud

import android.app.Activity
import android.os.Bundle

/** Invisible, instant: starts the pill from the foreground, then disappears. */
class TrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { OverlayService.start(this) } catch (_: Throwable) {}
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
