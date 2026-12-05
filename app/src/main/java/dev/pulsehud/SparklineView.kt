package dev.pulsehud

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import kotlin.math.max

/** Smooth FPS history graph with a soft gradient fill and a glowing head dot. */
class SparklineView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private var values = FloatArray(0)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * dp
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x0FFFFFFF; strokeWidth = max(1f, dp) }
    private val path = Path()
    private val area = Path()
    private var color = Look.bright

    fun setData(v: FloatArray, accent: Int) {
        values = v; color = accent
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { fill.shader = null }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        for (i in 1..3) { val y = h * i / 4f; c.drawLine(0f, y, w, y, grid) }
        val n = values.size
        if (n < 2) return
        var top = 30f
        for (v in values) top = max(top, v)
        top *= 1.15f
        val pad = 4f * dp
        fun x(i: Int) = w * i / (n - 1).toFloat()
        fun y(v: Float) = pad + (h - 2 * pad) * (1f - (v / top).coerceIn(0f, 1f))

        path.reset(); area.reset()
        path.moveTo(x(0), y(values[0]))
        for (i in 1 until n) {
            val x0 = x(i - 1); val y0 = y(values[i - 1]); val x1 = x(i); val y1 = y(values[i])
            val mx = (x0 + x1) / 2f
            path.cubicTo(mx, y0, mx, y1, x1, y1)
        }
        area.addPath(path)
        area.lineTo(w, h); area.lineTo(0f, h); area.close()

        fill.shader = LinearGradient(0f, 0f, 0f, h, (color and 0x00FFFFFF) or 0x40000000, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawPath(area, fill)
        line.color = color
        c.drawPath(path, line)

        val hx = x(n - 1); val hy = y(values[n - 1])
        dot.color = (color and 0x00FFFFFF) or 0x40000000
        c.drawCircle(hx - 3f * dp, hy, 7f * dp, dot)
        dot.color = color
        c.drawCircle(hx - 3f * dp, hy, 3.5f * dp, dot)
    }
}
