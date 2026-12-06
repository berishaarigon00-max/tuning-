package de.glas.launcher

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.ViewConfiguration
import kotlin.math.hypot

/** Raster mit festen Plätzen. Ändert sich die Reihenfolge, gleiten die Symbole an ihren neuen Platz. */
@SuppressLint("ViewConstructor")
class CellLayout(val l: LauncherActivity, val cols: Int, val rows: Int, val place: IconView.Place) : ViewGroup(l) {
    var items: List<Item> = emptyList(); private set
    var folder: FolderItem? = null
    private val views = HashMap<String, IconView>()
    private val lastPos = HashMap<String, Pair<Int, Int>>()

    val cellW get() = if (place == IconView.Place.DOCK) width / 4 else width / cols
    val cellH get() = if (place == IconView.Place.DOCK) height else height / rows

    fun setItems(list: List<Item>) {
        items = list.toList()
        val ids = items.map { it.id }.toSet()
        for ((id, v) in views.toList()) if (id !in ids) { removeView(v); views.remove(id); lastPos.remove(id) }
        for (it in items) {
            val v = views[it.id] ?: IconView(l, it, place).also { nv -> views[it.id] = nv; addView(nv) }
            v.item = it
            v.folder = folder
            v.alpha = if (l.drag.item?.id == it.id) 0f else 1f
            v.setJiggle(l.editMode)
            v.invalidate()
        }
        requestLayout()
    }

    fun refresh() { views.values.forEach { it.setJiggle(l.editMode); it.invalidate() } }

    fun viewFor(id: String) = views[id]

    private fun offsetX() = if (place == IconView.Place.DOCK) (width - cellW * items.size) / 2 else 0

    override fun onMeasure(w: Int, h: Int) {
        val W = MeasureSpec.getSize(w)
        val H = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) rows * (W / cols + 22.dp) else MeasureSpec.getSize(h)
        setMeasuredDimension(W, H)
        val cw = if (place == IconView.Place.DOCK) W / 4 else W / cols
        val ch = if (place == IconView.Place.DOCK) H else H / rows
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l0: Int, t: Int, r: Int, b: Int) {
        val ox = offsetX()
        items.forEachIndexed { i, it ->
            val v = views[it.id] ?: return@forEachIndexed
            val x = ox + (i % cols) * cellW
            val y = (i / cols) * cellH
            val old = lastPos[it.id]
            v.layout(x, y, x + cellW, y + cellH)
            if (old != null && (old.first != x || old.second != y) && v.alpha > 0f) {
                v.translationX = (old.first - x).toFloat(); v.translationY = (old.second - y).toFloat()
                v.animate().translationX(0f).translationY(0f).setDuration(260).start()
            }
            lastPos[it.id] = x to y
        }
    }

    /** Zielplatz für eine Position (lokale Koordinaten). */
    fun indexAt(x: Float, y: Float, appending: Boolean): Int {
        val col = ((x - offsetX()) / cellW).toInt().coerceIn(0, if (place == IconView.Place.DOCK) items.size else cols - 1)
        val row = (y / cellH).toInt().coerceIn(0, rows - 1)
        val max = if (appending) items.size else items.size - 1
        return (row * cols + col).coerceIn(0, maxOf(0, max))
    }

    /** Symbol, dessen Mitte unter dem Finger liegt (für „Ordner erstellen“). */
    fun iconAtCenter(x: Float, y: Float): IconView? = views.values.firstOrNull { v ->
        val cx = v.left + v.iconLeft + v.iconSize / 2f; val cy = v.top + v.iconTop + v.iconSize / 2f
        hypot(x - cx, y - cy) < v.iconSize * 0.32f
    }

    // ---------- leere Fläche: lang drücken = bearbeiten, tippen = fertig ----------
    private var dx = 0f; private var dy = 0f
    private val slop = ViewConfiguration.get(l).scaledTouchSlop
    private val longPress = Runnable { if (place == IconView.Place.HOME) l.onEmptyLongPress() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dx = e.x; dy = e.y; postDelayed(longPress, 500) }
            MotionEvent.ACTION_MOVE -> if (hypot(e.x - dx, e.y - dy) > slop) removeCallbacks(longPress)
            MotionEvent.ACTION_UP -> { removeCallbacks(longPress); if (hypot(e.x - dx, e.y - dy) <= slop) l.onEmptyTap() }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return true
    }
}
