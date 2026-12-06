package de.glas.launcher

import android.os.SystemClock
import android.view.MotionEvent
import android.widget.ImageView

/** Ziehen von Symbolen: live umsortieren, Seiten wechseln am Rand, Ordner bilden, ins Dock legen. */
class DragController(private val l: LauncherActivity) {
    var item: Item? = null; private set
    val active get() = item != null
    private var floating: ImageView? = null
    private var offX = 0f; private var offY = 0f
    private var lastRawX = 0f; private var lastRawY = 0f
    private var pending: Pair<MutableList<Item>, Int>? = null
    private var pendingAt = 0L
    private var hover: IconView? = null
    private var hoverAt = 0L
    private var folderTarget: IconView? = null
    private var edgeAt = 0L
    private var edgeSide = 0
    private val loc = IntArray(2)

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            evaluate(lastRawX, lastRawY)
            l.root.postDelayed(this, 60)
        }
    }

    fun start(v: IconView, rawX: Float, rawY: Float) {
        if (active) return
        if (!l.editMode) l.setEdit(true)
        val it = v.item
        // aus einem Ordner herausziehen → Symbol kommt auf die aktuelle Home-Seite
        v.folder?.let { f ->
            if (it !is AppItem) return@let
            f.apps.remove(it.key)
            l.closeFolder()
            val page = l.currentHomeIndex() ?: 0
            val target = l.layout.pages[page]
            target.add(it)
            l.layout.cascade(l.cap, page)
        }
        item = it
        l.pager.pagingEnabled = false
        v.getLocationOnScreen(loc)
        val ix = loc[0] + v.iconLeft; val iy = loc[1] + v.iconTop
        offX = rawX - ix; offY = rawY - iy
        floating = ImageView(l).apply {
            setImageBitmap(v.iconBitmap())
            scaleX = 1.12f; scaleY = 1.12f; elevation = 12f.dp
        }
        l.root.addView(floating, Ui.flp(v.iconSize, v.iconSize))
        moveFloating(rawX, rawY)
        l.refreshHome(animate = false)
        lastRawX = rawX; lastRawY = rawY
        l.root.postDelayed(tick, 60)
    }

    private fun moveFloating(x: Float, y: Float) {
        floating?.translationX = x - offX
        floating?.translationY = y - offY
    }

    fun onTouch(e: MotionEvent) {
        if (!active) return
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> { lastRawX = e.rawX; lastRawY = e.rawY; moveFloating(e.rawX, e.rawY); evaluate(e.rawX, e.rawY) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> drop()
        }
    }

    private fun evaluate(x: Float, y: Float) {
        val it = item ?: return
        val now = SystemClock.uptimeMillis()
        // 1) Seitenwechsel am Bildschirmrand
        val side = when { x < 22.dp -> -1; x > l.root.width - 22.dp -> 1; else -> 0 }
        if (side != edgeSide) { edgeSide = side; edgeAt = now }
        if (side != 0 && now - edgeAt > 650) { edgeAt = now; l.flipWhileDragging(side) }

        // 2) Ziel: Dock oder aktuelle Home-Seite
        val dock = l.dockCells
        dock.getLocationOnScreen(loc)
        val inDock = y > loc[1] - 8.dp
        val cell: CellLayout
        val list: MutableList<Item>
        if (inDock && (l.layout.dock.any { d -> d === it } || l.layout.dock.size < 4)) {
            cell = dock; list = l.layout.dock
        } else if (!inDock) {
            val idx = l.currentHomeIndex() ?: return
            cell = l.homeCells.getOrNull(idx) ?: return
            list = l.layout.pages[idx]
            cell.getLocationOnScreen(loc)
        } else return
        val lx = x - loc[0]; val ly = y - loc[1]

        // 3) Über einem anderen Symbol verweilen → Ordner
        val over = cell.iconAtCenter(lx, ly)?.takeIf { v -> v.item !== it && it is AppItem }
        if (over != hover) { hover = over; hoverAt = now; folderTarget?.folderHover = false; folderTarget = null }
        if (over != null) {
            if (now - hoverAt > 420 && folderTarget == null) { folderTarget = over; over.folderHover = true }
            return
        }

        // 4) Umsortieren, sobald der Zielplatz kurz stabil bleibt
        val contains = list.any { i -> i === it }
        val idx = cell.indexAt(lx, ly, appending = !contains)
        val target = list to idx
        if (pending?.first !== target.first || pending?.second != target.second) { pending = target; pendingAt = now; return }
        if (now - pendingAt < 110) return
        val cur = l.layout.containerOf(it)
        if (cur === list && list.indexOfFirst { i -> i === it } == idx) return
        cur?.removeAll { i -> i === it }
        list.add(idx.coerceIn(0, list.size), it)
        val p = l.layout.pages.indexOfFirst { pg -> pg === list }
        if (p >= 0) l.layout.cascade(l.cap, p)
        l.refreshHome(animate = true)
    }

    private fun drop() {
        val it = item ?: return
        l.root.removeCallbacks(tick)
        val ft = folderTarget
        if (ft != null && it is AppItem) {
            val container = l.layout.containerOf(ft.item)
            when (val t = ft.item) {
                is FolderItem -> t.apps.add(it.key)
                is AppItem -> if (container != null) {
                    val pos = container.indexOfFirst { x -> x === t }
                    container[pos] = FolderItem("f" + System.currentTimeMillis(), l.folderName(t.key, it.key), mutableListOf(t.key, it.key))
                }
            }
            l.layout.containerOf(it)?.removeAll { x -> x === it }
            ft.folderHover = false
        }
        folderTarget = null; hover = null; pending = null; edgeSide = 0
        val f = floating
        item = null
        l.pager.pagingEnabled = true
        l.layout.clean(l.cap, keepTrailingEmpty = true)
        l.refreshHome(animate = true)
        l.save()
        // schwebendes Symbol an seinen Platz gleiten lassen
        val dest = l.findIconView(it)
        if (f != null && dest != null && ft == null) {
            dest.alpha = 0f
            dest.getLocationOnScreen(loc)
            f.animate().translationX(loc[0] + dest.iconLeft).translationY(loc[1] + dest.iconTop).scaleX(1f).scaleY(1f)
                .setDuration(220).withEndAction { dest.alpha = 1f; l.root.removeView(f) }.start()
        } else if (f != null) {
            f.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(180).withEndAction { l.root.removeView(f) }.start()
        }
    }
}
