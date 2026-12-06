package de.glas.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/** Waagerecht blätternde Seiten (Heute | Home-Seiten | App-Mediathek) + „nach unten wischen“. */
class Pager(ctx: Context) : ViewGroup(ctx) {
    var page = 0; private set
    var pagingEnabled = true
    var onScroll: (Float) -> Unit = {}
    var onPage: (Int) -> Unit = {}
    var canSwipeDown: (Int) -> Boolean = { false }
    var onSwipeDown: (Float, Float) -> Unit = { _, _ -> }

    private val scroller = OverScroller(ctx, DecelerateInterpolator(2.2f))
    private var vt: VelocityTracker? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val minFling = ViewConfiguration.get(ctx).scaledMinimumFlingVelocity * 3
    private var downX = 0f; private var downY = 0f; private var lastX = 0f
    private var dragging = false
    private var swallow = false

    override fun onMeasure(w: Int, h: Int) {
        val W = MeasureSpec.getSize(w); val H = MeasureSpec.getSize(h)
        setMeasuredDimension(W, H)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(W, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(H, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) getChildAt(i).layout(i * width, 0, (i + 1) * width, height)
        if (page > childCount - 1) page = maxOf(0, childCount - 1)
        if (!dragging && scroller.isFinished) scrollTo(page * width, 0)
    }

    fun snapTo(i: Int, animate: Boolean = true) {
        val target = i.coerceIn(0, maxOf(0, childCount - 1))
        val changedPage = target != page
        page = target
        if (width == 0) { requestLayout(); onPage(page); return }
        scroller.forceFinished(true)
        if (animate) {
            val dist = page * width - scrollX
            scroller.startScroll(scrollX, 0, dist, 0, (220 + abs(dist) * 180 / width).coerceAtMost(520))
            postInvalidateOnAnimation()
        } else scrollTo(page * width, 0)
        if (changedPage || !animate) onPage(page)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) { scrollTo(scroller.currX, 0); postInvalidateOnAnimation() }
    }

    override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) {
        super.onScrollChanged(l, t, ol, ot)
        if (width > 0) onScroll(l / width.toFloat())
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; swallow = false
                dragging = !scroller.isFinished && pagingEnabled
                if (dragging) scroller.forceFinished(true)
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
                return dragging
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val dx = e.x - downX; val dy = e.y - downY
                if (pagingEnabled && abs(dx) > slop && abs(dx) > abs(dy)) {
                    dragging = true; lastX = e.x; parent?.requestDisallowInterceptTouchEvent(true); return true
                }
                if (dy > slop * 2 && dy > abs(dx) * 1.3f && canSwipeDown(page)) {
                    swallow = true; onSwipeDown(downX, downY); return true
                }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (swallow) { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) swallow = false; return true }
        vt?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastX = e.x; return true }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && pagingEnabled && abs(e.x - downX) > slop) dragging = true
                if (dragging) {
                    var delta = lastX - e.x
                    val max = (childCount - 1) * width
                    if (scrollX + delta < 0 || scrollX + delta > max) delta /= 3f // Gummiband am Rand
                    scrollBy(delta.roundToInt(), 0)
                    lastX = e.x
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    vt?.computeCurrentVelocity(1000)
                    val v = vt?.xVelocity ?: 0f
                    val pos = scrollX / width.toFloat()
                    val target = when {
                        v < -minFling -> kotlin.math.floor(pos).toInt() + 1
                        v > minFling -> kotlin.math.ceil(pos).toInt() - 1
                        else -> pos.roundToInt()
                    }
                    dragging = false
                    snapTo(target)
                }
                vt?.recycle(); vt = null
            }
        }
        return true
    }
}
