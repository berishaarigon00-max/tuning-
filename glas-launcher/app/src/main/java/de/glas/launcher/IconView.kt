package de.glas.launcher

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** Ein Symbol auf dem Home-Bildschirm, im Dock oder in einem Ordner (App oder Ordner). */
@SuppressLint("ViewConstructor")
class IconView(val l: LauncherActivity, var item: Item, val place: Place) : View(l) {
    enum class Place { HOME, DOCK, FOLDER, LIBRARY }

    var folder: FolderItem? = null        // Ordner, in dem das Symbol liegt (bei Place.FOLDER)
    var showLabel = place != Place.DOCK
    var folderHover = false
        set(v) { field = v; animate().scaleX(if (v) 1.12f else 1f).scaleY(if (v) 1.12f else 1f).setDuration(150).start() }

    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 11.5f.dp; textAlign = Paint.Align.CENTER
        setShadowLayer(3f.dp, 0f, 0.5f.dp, 0x66000000)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.RED }
    private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 12f.dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true
    }
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x4DFFFFFF }
    private var jiggle: ObjectAnimator? = null
    private var pressedDim = false

    var sizeOverride: Int? = null
    val iconSize get() = sizeOverride ?: l.iconSize
    val iconLeft get() = (width - iconSize) / 2f
    val iconTop get() = if (showLabel) ((height - iconSize - 18.dp) / 2f).coerceAtLeast(2f.dp) else (height - iconSize) / 2f

    fun label(): String = when (val it = item) {
        is AppItem -> Apps[it.key]?.label ?: ""
        is FolderItem -> it.name
    }

    private fun badge(): Int = when (val it = item) {
        is AppItem -> Apps.badge(it.key)
        is FolderItem -> it.apps.sumOf { k -> Apps.badge(k) }
    }

    override fun onDraw(c: Canvas) {
        drawIcon(c, iconLeft, iconTop)
        if (pressedDim) c.drawPath(IconFactory.squircle(iconSize.toFloat()).apply {
            offset(iconLeft, iconTop) }, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 })
        if (showLabel) {
            val t = TextUtils.ellipsize(label(), labelPaint, width - 4f.dp, TextUtils.TruncateAt.END).toString()
            c.drawText(t, width / 2f, iconTop + iconSize + 15.dp, labelPaint)
        }
        val b = badge()
        if (b > 0 && l.showBadges) {
            val txt = if (b > 99) "99+" else b.toString()
            val w = maxOf(22f.dp, badgeText.measureText(txt) + 12f.dp)
            val r = RectF(iconLeft + iconSize - w + 7f.dp, iconTop - 6f.dp, iconLeft + iconSize + 7f.dp, iconTop - 6f.dp + 22f.dp)
            c.drawRoundRect(r, 11f.dp, 11f.dp, badgePaint)
            c.drawText(txt, r.centerX(), r.centerY() + 4.3f.dp, badgeText)
        }
        if (l.editMode && place != Place.LIBRARY) {
            val cx = iconLeft + 3f.dp; val cy = iconTop + 3f.dp
            c.drawCircle(cx, cy, 11f.dp, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6505055.toInt() })
            c.save(); c.translate(cx - 8f.dp, cy - 8f.dp); Glyphs.draw("minus", c, 16f.dp, Color.WHITE); c.restore()
        }
    }

    fun drawIcon(c: Canvas, x: Float, y: Float) {
        val s = iconSize.toFloat()
        when (val it = item) {
            is AppItem -> Apps[it.key]?.icon?.let { bmp -> c.drawBitmap(bmp, null, RectF(x, y, x + s, y + s), iconPaint) }
            is FolderItem -> {
                val path = IconFactory.squircle(s).apply { offset(x, y) }
                c.drawPath(path, glassPaint)
                val pad = s * 0.12f; val gap = s * 0.06f
                val cell = (s - 2 * pad - 2 * gap) / 3
                it.apps.take(9).forEachIndexed { i, k ->
                    val bmp = Apps[k]?.icon ?: return@forEachIndexed
                    val cx = x + pad + (i % 3) * (cell + gap); val cy = y + pad + (i / 3) * (cell + gap)
                    c.drawBitmap(bmp, null, RectF(cx, cy, cx + cell, cy + cell), iconPaint)
                }
            }
        }
    }

    fun iconBitmap(): Bitmap {
        val b = Bitmap.createBitmap(iconSize, iconSize, Bitmap.Config.ARGB_8888)
        drawIcon(Canvas(b), 0f, 0f)
        return b
    }

    // ---------- Wackeln im Bearbeiten-Modus ----------
    fun setJiggle(on: Boolean) {
        if (on && place != Place.LIBRARY) {
            if (jiggle == null) jiggle = ObjectAnimator.ofFloat(this, "rotation", -1.6f, 1.6f).apply {
                duration = 120L + Random.nextLong(40); repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE; startDelay = Random.nextLong(100); start()
            }
        } else { jiggle?.cancel(); jiggle = null; rotation = 0f }
        invalidate()
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); jiggle?.cancel(); jiggle = null }

    // ---------- Berührung: Tippen, langes Drücken, Ziehen ----------
    private var downX = 0f; private var downY = 0f
    private var longFired = false
    private var dragStarted = false
    private val slop = ViewConfiguration.get(l).scaledTouchSlop
    private val longPress = Runnable {
        longFired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        setPressedDim(false)
        if (l.editMode && place != Place.LIBRARY) startDrag() else l.menus.showFor(this)
    }

    private fun setPressedDim(v: Boolean) { if (pressedDim != v) { pressedDim = v; invalidate() } }

    private fun startDrag() {
        if (dragStarted || place == Place.LIBRARY) return
        dragStarted = true
        l.menus.dismiss()
        l.drag.start(this, downRawX, downRawY)
    }
    private var downRawX = 0f; private var downRawY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downRawX = e.rawX; downRawY = e.rawY
                longFired = false; dragStarted = false
                setPressedDim(!l.editMode)
                postDelayed(longPress, if (l.editMode) 160L else 420L)
            }
            MotionEvent.ACTION_MOVE -> {
                val d = hypot(e.x - downX, e.y - downY)
                if (d > slop) {
                    setPressedDim(false)
                    if (!longFired) removeCallbacks(longPress)
                    else if (place != Place.LIBRARY) { downRawX = e.rawX; downRawY = e.rawY; startDrag() }
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress); setPressedDim(false)
                if (!longFired && hypot(e.x - downX, e.y - downY) <= slop) onTap(e.x, e.y)
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); setPressedDim(false) }
        }
        return true
    }

    private fun onTap(x: Float, y: Float) {
        if (l.editMode && place != Place.LIBRARY) {
            if (abs(x - iconLeft) < 22.dp && abs(y - iconTop) < 22.dp) l.menus.askRemove(this)
            else if (item is FolderItem) l.openFolder(this)
            return
        }
        when (val it = item) {
            is AppItem -> Apps.launch(it.key, this)
            is FolderItem -> l.openFolder(this)
        }
    }
}
