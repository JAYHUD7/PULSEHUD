package dev.pulsehud

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * The overlay pill. Drawn straight onto a Canvas (no layouts, no TextViews); positions are
 * computed only when the content or style changes, and it only invalidates when something
 * actually changed, so it costs next to nothing per update.
 *
 * Content is a list of groups ("CPU": 38 %, 3.5 GHz, 46 °C). Labels are accent-coloured tags,
 * values are bright, units are smaller and dimmer, so every number says what it is.
 */
@SuppressLint("ViewConstructor")
class PillView(context: Context) : View(context) {
    data class Item(val value: String, val unit: String, val color: Int)
    data class Group(val label: String?, val items: List<Item>)

    private val dp = resources.displayMetrics.density
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * dp }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, dp) }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.SEP; strokeWidth = max(1f, dp) }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dash = DashPathEffect(floatArrayOf(4f * dp, 3f * dp), 0f)
    private val rect = RectF()

    private val glow = 2.5f * dp
    private var scale = 1f
    private val padH get() = 9f * dp * scale
    private val padV get() = 4f * dp * scale
    private val dotR get() = 3f * dp * scale

    private var groups: List<Group> = Readout.groups(null, null, emptySet())
    private var dotColor = Palette.IDLE
    private var dotFilled = true
    private var lookVersion = -1

    // Pre-computed draw list
    private class Op(val text: String, val x: Float, val row: Int, val kind: Int, val color: Int)
    private val ops = ArrayList<Op>(32)
    private val dividers = ArrayList<Float>(6)
    private var rows = 1
    private var lineH = 0f
    private var rowGap = 0f
    private var contentW = 0f
    private var dotX = 0f

    var moveMode = false
        set(v) {
            if (field == v) return
            field = v
            applyLook(force = true)
            requestLayout(); invalidate()
        }

    init { applyLook(force = true); layoutContent() }

    /** @param filled false = hollow dot, meaning the FPS is an estimate rather than measured. */
    fun setReadout(newGroups: List<Group>, dot: Int, filled: Boolean) {
        val restyled = applyLook()
        if (!restyled && newGroups == groups && dot == dotColor && filled == dotFilled) return
        val oldW = contentW; val oldRows = rows
        groups = newGroups; dotColor = dot; dotFilled = filled
        layoutContent()
        if (restyled || ceil(oldW) != ceil(contentW) || oldRows != rows) requestLayout()
        invalidate()
    }

    private fun applyLook(force: Boolean = false): Boolean {
        if (!force && lookVersion == Look.version) return false
        lookVersion = Look.version
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, Look.textSp, resources.displayMetrics)
        scale = Look.textSp / 11f
        val face = if (Look.font == 0) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            else Typeface.create("sans-serif-medium", Typeface.NORMAL)
        valuePaint.typeface = face; valuePaint.textSize = px
        unitPaint.typeface = if (Look.font == 0) Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
        unitPaint.textSize = px * 0.78f; unitPaint.color = Palette.LABEL
        labelPaint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        labelPaint.textSize = px * 0.72f; labelPaint.letterSpacing = 0.08f
        labelPaint.color = Look.bright
        if (Look.font == 1) valuePaint.fontFeatureSettings = "tnum"
        bgPaint.color = Look.pillBg
        glowPaint.color = Look.a(Look.base, 0x40)
        borderPaint.color = if (moveMode) Look.bright else Look.base
        borderPaint.pathEffect = if (moveMode) dash else null
        layoutContent()
        return true
    }

    /** Computes every text position for the current layout. */
    private fun layoutContent() {
        ops.clear(); dividers.clear()
        val fm = valuePaint.fontMetrics
        lineH = fm.descent - fm.ascent
        rowGap = 3f * dp * scale
        val unitGap = 1.5f * dp * scale
        val itemGap = 7f * dp * scale
        val labelGap = 5f * dp * scale
        val groupGap = 8f * dp * scale
        val dotSpace = dotR * 2 + 6f * dp * scale

        fun itemsWidth(g: Group): Float {
            var w = 0f
            g.items.forEachIndexed { i, it ->
                if (i > 0) w += itemGap
                w += valuePaint.measureText(it.value)
                if (it.unit.isNotEmpty()) w += unitGap + unitPaint.measureText(it.unit)
            }
            return w
        }
        fun placeItems(g: Group, startX: Float, row: Int): Float {
            var x = startX
            g.items.forEachIndexed { i, it ->
                if (i > 0) x += itemGap
                ops += Op(it.value, x, row, 0, it.color); x += valuePaint.measureText(it.value)
                if (it.unit.isNotEmpty()) { x += unitGap; ops += Op(it.unit, x, row, 1, Palette.LABEL); x += unitPaint.measureText(it.unit) }
            }
            return x
        }

        if (Look.layout == 0) {
            rows = 1
            var x = dotSpace
            dotX = dotR
            groups.forEachIndexed { gi, g ->
                if (gi > 0) { x += groupGap; dividers += x; x += groupGap }
                if (g.label != null) { ops += Op(g.label, x, 0, 2, Look.bright); x += labelPaint.measureText(g.label) + labelGap }
                x = placeItems(g, x, 0)
            }
            contentW = x
        } else {
            rows = groups.size
            var labelCol = dotSpace
            for (g in groups) if (g.label != null) labelCol = max(labelCol, labelPaint.measureText(g.label) + labelGap + 2f * dp * scale)
            dotX = dotR
            var w = 0f
            groups.forEachIndexed { gi, g ->
                if (g.label != null) ops += Op(g.label, 0f, gi, 2, Look.bright)
                w = max(w, placeItems(g, labelCol, gi))
            }
            contentW = max(w, labelCol + itemsWidth(groups.firstOrNull() ?: Group(null, emptyList())))
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = ceil(glow * 2 + padH * 2 + contentW).toInt()
        val h = ceil(glow * 2 + padV * 2 + rows * lineH + (rows - 1) * rowGap).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(c: Canvas) {
        rect.set(glow, glow, width - glow, height - glow)
        val r = when (Look.shape) {
            0 -> min(rect.height() / 2f, if (rows > 1) 16f * dp * scale else Float.MAX_VALUE)
            1 -> 8f * dp * scale
            else -> 3f * dp
        }
        c.drawRoundRect(rect, r, r, bgPaint)
        if (!moveMode && Look.outline == 0) c.drawRoundRect(rect, r, r, glowPaint)
        if (moveMode || Look.outline <= 1) c.drawRoundRect(rect, r, r, borderPaint)

        val left = rect.left + padH
        val top = rect.top + padV
        val fm = valuePaint.fontMetrics
        fun baseline(row: Int) = top + row * (lineH + rowGap) + (lineH - (fm.ascent + fm.descent)) / 2f

        // Status dot (first row)
        val cx = left + dotX
        val cy = top + lineH / 2f
        dotPaint.color = dotColor
        if (dotFilled) {
            dotPaint.style = Paint.Style.FILL
            dotPaint.alpha = 0x40; c.drawCircle(cx, cy, dotR * 1.8f, dotPaint)
            dotPaint.alpha = 0xFF; c.drawCircle(cx, cy, dotR, dotPaint)
        } else {
            dotPaint.style = Paint.Style.STROKE; dotPaint.strokeWidth = 1.2f * dp
            c.drawCircle(cx, cy, dotR - 0.6f * dp, dotPaint)
        }

        for (d in dividers) {
            val x = left + d
            c.drawLine(x, cy - lineH * 0.28f, x, cy + lineH * 0.28f, dividerPaint)
        }
        for (op in ops) {
            val p = when (op.kind) { 0 -> valuePaint; 1 -> unitPaint; else -> labelPaint }
            p.color = op.color
            c.drawText(op.text, left + op.x, baseline(op.row), p)
        }
    }
}
