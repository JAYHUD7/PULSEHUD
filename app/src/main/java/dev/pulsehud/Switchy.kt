package dev.pulsehud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** A small accent-coloured on/off switch (display only; the row around it handles taps). */
class Switchy(context: Context, private val density: Float) : View(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var on = false
    private var pos = 0f

    fun set(value: Boolean) {
        if (value == on && pos == (if (on) 1f else 0f)) return
        on = value
        animate().cancel()
        val from = pos
        android.animation.ValueAnimator.ofFloat(from, if (on) 1f else 0f).apply {
            duration = 160
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val w = width.toFloat()
        r.set(0f, 0f, w, h)
        track.color = if (on) Look.base else 0x33FFFFFF
        c.drawRoundRect(r, h / 2, h / 2, track)
        val pad = 3f * density
        val kr = h / 2 - pad
        knob.color = if (on) 0xFFFFFFFF.toInt() else 0xFFB6C0CA.toInt()
        c.drawCircle(pad + kr + pos * (w - 2 * (pad + kr)), h / 2, kr, knob)
    }
}
