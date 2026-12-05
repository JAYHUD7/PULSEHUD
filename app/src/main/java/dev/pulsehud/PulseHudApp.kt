package dev.pulsehud

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class PulseHudApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Look.load()
        ShizukuBridge.init()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(OverlayService.CHANNEL, "FPS pill", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                description = "Shown while the FPS pill is on screen"
            }
        )
    }
}
