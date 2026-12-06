package de.glas.launcher

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ScrollView
import kotlin.math.ceil

/** Geöffneter Ordner (oder eine Kategorie der App-Mediathek) über unscharfem Home-Bildschirm. */
@SuppressLint("ViewConstructor")
class FolderOverlay(
    private val l: LauncherActivity, val folder: FolderItem?, private val title: String,
    private val keys: () -> List<String>, private val anchor: IconView?,
) : FrameLayout(l) {
    private val cols = if (folder != null) 3 else 4
    private val titleView = Ui.text(l, title, 30f, weight = 700).apply { gravity = Gravity.CENTER }
    private val panel = FrameLayout(l).apply { background = Ui.glass(38f.dp, 0x4DFFFFFF, 0x66FFFFFF); isClickable = true }
    private val scroll = ScrollView(l).apply { isVerticalScrollBarEnabled = false }
    /** Ordner: Seiten mit je 3 × 3 Apps, waagerecht blättern (wie beim Original). Mediathek-Kategorien scrollen weiter senkrecht. */
    private val paged = folder != null
    private val perPage = 9
    private val pager = Pager(l)
    private val dots = PageDots(l)
    private var pageCells = listOf<CellLayout>()
    private var cells = makeCells()

    init {
        addView(titleView, Ui.flp(-1, -2, Gravity.TOP, 24.dp, 0, 24.dp))
        if (paged) {
            buildPages()
            panel.addView(pager, Ui.flp(-1, -1, Gravity.TOP, 14.dp, 14.dp, 14.dp, 14.dp))
            pager.onScroll = { dots.position = it }
            addView(panel, LayoutParams(-1, -1))
            addView(dots, Ui.flp(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        } else {
            scroll.addView(cells, LayoutParams(-1, -2))
            panel.addView(scroll, Ui.flp(-1, -2, Gravity.TOP, 14.dp, 14.dp, 14.dp, 14.dp))
            addView(panel, LayoutParams(-1, -1))
        }
        if (folder != null) titleView.setOnClickListener { l.menus.rename(folder) }
        isClickable = true
    }

    private fun makeCells(): CellLayout {
        val list = keys()
        val rows = maxOf(1, ceil(list.size / cols.toDouble()).toInt())
        return CellLayout(l, cols, rows, if (folder != null) IconView.Place.FOLDER else IconView.Place.LIBRARY).also {
            it.folder = folder
            it.setItems(list.map { k -> AppItem(k) })
        }
    }

    private fun buildPages() {
        val list = keys()
        val chunks = list.chunked(perPage).ifEmpty { listOf(emptyList()) }
        val keep = pager.page
        pager.removeAllViews()
        pageCells = chunks.map { chunk ->
            CellLayout(l, cols, 3, IconView.Place.FOLDER).also {
                it.folder = folder
                it.setItems(chunk.map { k -> AppItem(k) })
                pager.addView(it)
            }
        }
        dots.count = chunks.size
        dots.visibility = if (chunks.size > 1) VISIBLE else GONE
        dots.isClickable = false
        pager.snapTo(keep.coerceAtMost(chunks.size - 1), false)
    }

    fun refresh() {
        if (folder != null && folder.apps.isEmpty()) { l.closeFolder(); return }
        titleView.text = folder?.name ?: title
        if (paged) buildPages()
        else { scroll.removeAllViews(); cells = makeCells(); scroll.addView(cells, LayoutParams(-1, -2)) }
        requestLayout()
    }

    fun refreshIcons() { if (paged) pageCells.forEach { it.refresh() } else cells.refresh() }

    override fun onMeasure(w: Int, h: Int) {
        val W = MeasureSpec.getSize(w); val H = MeasureSpec.getSize(h)
        val pw = W - 2 * 30.dp
        val rows = if (paged) 3 else maxOf(1, ceil(keys().size / cols.toDouble()).toInt())
        val cellH = (pw - 28.dp) / cols + 22.dp
        val ph = (rows * cellH + 28.dp).coerceAtMost((H * 0.62f).toInt())
        if (paged) (dots.layoutParams as LayoutParams).topMargin = (H - ph) / 2 + 20.dp + ph + 14.dp
        (panel.layoutParams as LayoutParams).apply { width = pw; height = ph; leftMargin = 30.dp; topMargin = (H - ph) / 2 + 20.dp; gravity = Gravity.TOP or Gravity.START }
        (cells.layoutParams as? LayoutParams)?.height = rows * cellH
        (titleView.layoutParams as LayoutParams).topMargin = (H - ph) / 2 - 36.dp
        super.onMeasure(w, h)
    }

    fun animateIn() {
        val loc = IntArray(2)
        if (anchor != null) {
            anchor.getLocationOnScreen(loc)
            panel.pivotX = loc[0] + anchor.width / 2f - 30.dp
            panel.pivotY = 0f
        }
        panel.scaleX = 0.3f; panel.scaleY = 0.3f; panel.alpha = 0f; titleView.alpha = 0f
        panel.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).start()
        titleView.animate().alpha(1f).setDuration(260).start()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) l.closeFolder()
        return true
    }
}
