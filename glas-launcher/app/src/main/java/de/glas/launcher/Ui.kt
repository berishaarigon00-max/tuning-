package de.glas.launcher

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

val Int.dp: Int get() = (this * Resources.getSystem().displayMetrics.density + 0.5f).toInt()
val Float.dp: Float get() = this * Resources.getSystem().displayMetrics.density

object Ui {
    const val GLASS = 0x38FFFFFF          // helles Glas (Dock, Ordner, Widgets)
    const val GLASS_EDGE = 0x55FFFFFF
    const val PANEL = 0xF02C2C2E.toInt()  // dunkles Menü
    const val TILE = 0x52000000           // Kachel im Kontrollzentrum
    const val TEXT2 = 0xB3FFFFFF.toInt()
    const val RED = 0xFFFF3B30.toInt()
    const val BLUE = 0xFF0A84FF.toInt()

    fun glass(radius: Float, tint: Int = GLASS, edge: Int = GLASS_EDGE): android.graphics.drawable.Drawable =
        GlassDrawable(radius, tint, (edge ushr 24).coerceAtLeast(0x40))

    fun glassCircle(tint: Int = GLASS): android.graphics.drawable.Drawable = GlassDrawable(-1f, tint, 0x80)

    fun round(radius: Float, color: Int): GradientDrawable =
        GradientDrawable().apply { cornerRadius = radius; setColor(color) }

    fun text(ctx: Context, s: CharSequence, sp: Float, color: Int = Color.WHITE, weight: Int = 400): TextView =
        TextView(ctx).apply {
            text = s
            textSize = sp
            setTextColor(color)
            typeface = Typeface.create(Typeface.DEFAULT, weight, false)
            includeFontPadding = false
        }

    fun vbox(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun hbox(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun lp(w: Int, h: Int, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        ViewGroup.MarginLayoutParams(w, h).apply { setMargins(l, t, r, b) }

    fun llp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(l, t, r, b) }

    fun flp(w: Int, h: Int, gravity: Int = Gravity.TOP or Gravity.START, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        FrameLayout.LayoutParams(w, h, gravity).apply { setMargins(l, t, r, b) }

    /** Kleine Feder-Animation beim Antippen (wie Glas, das nachgibt). */
    fun pressable(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
            false
        }
    }
}
