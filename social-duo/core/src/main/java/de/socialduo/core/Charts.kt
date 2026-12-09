package de.socialduo.core

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

data class Series(val name: String, val color: Int, val points: List<Pair<String, Double>>)

/** Liniendiagramm: eine Achse, dünne Linien, Legende unten, Antippen zeigt die Werte des Tages. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class LineChart(ctx: Context, private val p: Palette, private val series: List<Series>, private val fmt: (Double) -> String = { Fmt.num(it) }) : View(ctx) {
    private val xs = series.flatMap { s -> s.points.map { it.first } }.distinct().sorted()
    private val maxV = max(1.0, series.flatMap { s -> s.points.map { it.second } }.maxOrNull() ?: 1.0)
    private val minV = minOf(0.0, series.flatMap { s -> s.points.map { it.second } }.minOrNull() ?: 0.0)
    private var hover = -1
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f.dp; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val grid = Paint().apply { color = p.line; strokeWidth = 1f }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.text2; textSize = 11f.dp }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val legendH = if (series.size > 1) 22.dp else 0

    init {
        minimumHeight = 190.dp + legendH
        contentDescription = series.joinToString("; ") { s -> s.name + ": " + s.points.joinToString(", ") { "${it.first} ${fmt(it.second)}" } }
        setOnTouchListener { _, e ->
            if (xs.isEmpty()) return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    hover = (((e.x - left0()) / max(1f, plotW())) * (xs.size - 1)).roundToInt().coerceIn(0, xs.size - 1); invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { hover = -1; invalidate() }
            }
            true
        }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), 190.dp + legendH)
    private fun left0() = 44f.dp
    private fun plotW() = width - left0() - 8f.dp
    private fun plotH() = height - legendH - 28f.dp
    private fun x(i: Int) = left0() + if (xs.size <= 1) plotW() / 2 else plotW() * i / (xs.size - 1)
    private fun y(v: Double) = 8f.dp + plotH() * (1 - ((v - minV) / (maxV - minV)).toFloat())

    override fun onDraw(c: Canvas) {
        if (xs.isEmpty()) { label.textAlign = Paint.Align.CENTER; c.drawText("Noch keine Daten", width / 2f, height / 2f, label); return }
        label.textAlign = Paint.Align.RIGHT
        for (k in 0..3) {
            val v = minV + (maxV - minV) * k / 3
            val yy = y(v); c.drawLine(left0(), yy, width - 8f.dp, yy, grid)
            c.drawText(Fmt.axis(v), left0() - 6f.dp, yy + 4f.dp, label)
        }
        label.textAlign = Paint.Align.CENTER
        val step = max(1, xs.size / 5)
        for (i in xs.indices step step) c.drawText(Fmt.shortDay(xs[i]), x(i), 8f.dp + plotH() + 16f.dp, label)
        series.forEach { s ->
            line.color = s.color
            val pts = s.points.associate { it.first to it.second }
            val path = Path(); var started = false
            xs.forEachIndexed { i, d -> val v = pts[d] ?: return@forEachIndexed
                if (!started) { path.moveTo(x(i), y(v)); started = true } else path.lineTo(x(i), y(v)) }
            c.drawPath(path, line)
            if (xs.size == 1) pts[xs[0]]?.let { dot.color = s.color; c.drawCircle(x(0), y(it), 4f.dp, dot) }
        }
        if (series.size > 1) {
            var lx = left0(); val ly = height - 6f.dp
            label.textAlign = Paint.Align.LEFT
            series.forEach { s ->
                dot.color = s.color; c.drawRoundRect(RectF(lx, ly - 9f.dp, lx + 14f.dp, ly - 5f.dp), 2f.dp, 2f.dp, dot)
                label.color = p.text; c.drawText(s.name, lx + 18f.dp, ly, label); lx += 30f.dp + label.measureText(s.name)
            }
            label.color = p.text2
        }
        if (hover >= 0) {
            val hx = x(hover)
            c.drawLine(hx, 8f.dp, hx, 8f.dp + plotH(), grid)
            val lines = listOf(Fmt.shortDay(xs[hover])) + series.mapNotNull { s -> s.points.firstOrNull { it.first == xs[hover] }?.let { "${s.name}: ${fmt(it.second)}" } }
            series.forEach { s -> s.points.firstOrNull { it.first == xs[hover] }?.let {
                dot.color = p.card; c.drawCircle(hx, y(it.second), 6f.dp, dot); dot.color = s.color; c.drawCircle(hx, y(it.second), 4f.dp, dot) } }
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12.5f.dp; color = p.text }
            val w = lines.maxOf { tp.measureText(it) } + 20f.dp; val h = lines.size * 17f.dp + 10f.dp
            val bx = (if (hx + w + 10f.dp > width) hx - w - 10f.dp else hx + 10f.dp).coerceAtLeast(0f)
            dot.color = p.card2; c.drawRoundRect(RectF(bx, 8f.dp, bx + w, 8f.dp + h), 10f.dp, 10f.dp, dot)
            lines.forEachIndexed { i, s -> tp.isFakeBoldText = i == 0; c.drawText(s, bx + 10f.dp, 8f.dp + 20f.dp + i * 17f.dp, tp) }
        }
    }
}

/** Waagerechte Balken (Zielgruppe, Top-Länder …), Wert steht daneben. */
@SuppressLint("ViewConstructor")
class BarList(ctx: Context, private val p: Palette, private val rows: List<Pair<String, Double>>, private val color: Int,
              private val fmt: (Double) -> String = { Fmt.num(it) }) : View(ctx) {
    private val rowH = 30.dp
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f.dp; color = p.text }
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG)
    init { contentDescription = rows.joinToString(", ") { "${it.first} ${fmt(it.second)}" } }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), max(1, rows.size) * rowH)
    override fun onDraw(c: Canvas) {
        val mx = rows.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1.0
        val labW = minOf(width * 0.45f, (rows.maxOfOrNull { tp.measureText(it.first) } ?: 0f) + 12f.dp).coerceAtLeast(60f.dp); val valW = 64f.dp
        rows.forEachIndexed { i, (k, v) ->
            val cy = i * rowH + rowH / 2f
            tp.textAlign = Paint.Align.LEFT; tp.color = p.text
            var lab = k; while (lab.length > 3 && tp.measureText(lab) > labW - 10f.dp) lab = lab.dropLast(2) + "…"
            c.drawText(lab, 0f, cy + 5f.dp, tp)
            val w = ((width - labW - valW) * (v / mx)).toFloat().coerceAtLeast(3f.dp)
            bp.color = color; c.drawRoundRect(RectF(labW, cy - 7f.dp, labW + w, cy + 7f.dp), 4f.dp, 4f.dp, bp)
            tp.textAlign = Paint.Align.RIGHT; tp.color = p.text2; c.drawText(fmt(v), width.toFloat(), cy + 5f.dp, tp)
        }
    }
}

/** Wochentag × Stunde, eine Farbe hell → kräftig (je besser, desto kräftiger). Antippen zeigt den Wert. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Heatmap(ctx: Context, private val p: Palette, private val cells: Array<DoubleArray>, private val counts: Array<IntArray>,
              private val color: Int, private val unit: String) : View(ctx) {
    private var sel: Pair<Int, Int>? = null
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.5f.dp; color = p.text2 }
    private val cp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val days = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
    init {
        setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                parent?.requestDisallowInterceptTouchEvent(true)
                val cw = (width - 26f.dp) / 24; val ch = 22f.dp
                val h = ((e.x - 26f.dp) / cw).toInt(); val d = ((e.y - 14f.dp) / ch).toInt()
                sel = if (h in 0..23 && d in 0..6) d to h else null; invalidate()
            }
            true
        }
    }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (14 + 7 * 22 + 34).dp)
    override fun onDraw(c: Canvas) {
        val cw = (width - 26f.dp) / 24; val ch = 22f.dp
        val mx = cells.maxOf { r -> r.maxOrNull() ?: 0.0 }.takeIf { it > 0 } ?: 1.0
        tp.textAlign = Paint.Align.CENTER
        for (h in 0..23 step 3) c.drawText("$h", 26f.dp + cw * h + cw / 2, 10f.dp, tp)
        for (d in 0..6) {
            tp.textAlign = Paint.Align.LEFT; c.drawText(days[d], 0f, 14f.dp + d * ch + ch / 2 + 4f.dp, tp)
            for (h in 0..23) {
                val v = cells[d][h]
                val a = if (counts[d][h] == 0) 0 else (40 + 215 * (v / mx)).toInt().coerceIn(40, 255)
                cp.color = if (a == 0) p.card2 else (color and 0x00FFFFFF) or (a shl 24)
                c.drawRoundRect(RectF(26f.dp + h * cw + 1, 14f.dp + d * ch + 1, 26f.dp + (h + 1) * cw - 1, 14f.dp + (d + 1) * ch - 1), 3f.dp, 3f.dp, cp)
            }
        }
        val s = sel
        val ty = 14f.dp + 7 * ch + 22f.dp
        tp.textAlign = Paint.Align.LEFT
        if (s != null) {
            tp.color = p.text; tp.textSize = 13f.dp
            val n = counts[s.first][s.second]
            c.drawText("${days[s.first]} ${s.second}–${s.second + 1} Uhr: " + (if (n == 0) "keine Beiträge" else "Ø " + (if (unit == "%") Fmt.pct(cells[s.first][s.second]) else Fmt.num(cells[s.first][s.second]) + " " + unit) + " ($n Beitr.)"), 0f, ty, tp)
            tp.color = p.text2; tp.textSize = 10.5f.dp
        } else c.drawText("Kräftiger = besser · Feld antippen für Details", 0f, ty, tp)
    }
}
