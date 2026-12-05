package dev.pulsehud

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("pulsehud", Context.MODE_PRIVATE)
    }

    /** User wants the pill on screen. */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    fun isOn(m: Metric) = sp.getBoolean("m_" + m.key, m.default)
    fun setOn(m: Metric, on: Boolean) = sp.edit().putBoolean("m_" + m.key, on).apply()
    fun metrics(): Set<Metric> = Metric.entries.filterTo(LinkedHashSet()) { isOn(it) }

    var accent: Int
        get() = sp.getInt("accent", 0)
        set(v) = sp.edit().putInt("accent", v).apply()

    var pillSize: Int
        get() = sp.getInt("size", 1)
        set(v) = sp.edit().putInt("size", v).apply()

    var pillBg: Int
        get() = sp.getInt("bg", 1)
        set(v) = sp.edit().putInt("bg", v).apply()

    var pillLayout: Int
        get() = sp.getInt("layout", 0)
        set(v) = sp.edit().putInt("layout", v).apply()

    var pillShape: Int
        get() = sp.getInt("shape", 0)
        set(v) = sp.edit().putInt("shape", v).apply()

    var pillOutline: Int
        get() = sp.getInt("outline", 0)
        set(v) = sp.edit().putInt("outline", v).apply()

    var pillFont: Int
        get() = sp.getInt("font", 0)
        set(v) = sp.edit().putInt("font", v).apply()

    /** First-launch permission setup has been shown. */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    /** Press and hold the pill to drag it (the pill then catches taps on its own small area). */
    var holdToMove: Boolean
        get() = sp.getBoolean("holdToMove", true)
        set(v) = sp.edit().putBoolean("holdToMove", v).apply()

    /** Only show the pill while an app is fullscreen (games, emulators, streams). */
    var gamesOnly: Boolean
        get() = sp.getBoolean("gamesOnly", true)
        set(v) = sp.edit().putBoolean("gamesOnly", v).apply()

    /** The on/off Quick Settings tile has been added to the shade. */
    var tileAdded: Boolean
        get() = sp.getBoolean("tileAdded", false)
        set(v) = sp.edit().putBoolean("tileAdded", v).apply()

    /** Pill is snapped to the right edge (else left). */
    var sideRight: Boolean
        get() = sp.getBoolean("right", false)
        set(v) = sp.edit().putBoolean("right", v).apply()

    /** Pill top offset in px; -1 = default top corner. */
    var posY: Int
        get() = sp.getInt("y", -1)
        set(v) = sp.edit().putInt("y", v).apply()
}
