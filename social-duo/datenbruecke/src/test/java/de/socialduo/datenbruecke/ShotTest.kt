package de.socialduo.datenbruecke

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import de.socialduo.core.Demo
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
class ShotTest {
    private val out = File("../shots").apply { mkdirs() }
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    private fun all(v: View, o: MutableList<View> = mutableListOf()): List<View> { o += v; if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), o); return o }

    private fun shot(a: Activity, name: String) {
        idle()
        val sv = all(a.window.decorView).filterIsInstance<ScrollView>().first()
        val c = sv.getChildAt(0)
        c.measure(View.MeasureSpec.makeMeasureSpec(sv.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        c.layout(0, 0, c.measuredWidth, c.measuredHeight)
        val root = a.window.decorView.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        val bar = root.getChildAt(root.childCount - 1)
        val b = Bitmap.createBitmap(sv.width, c.measuredHeight + bar.height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b); root.background?.let { it.setBounds(0, 0, b.width, b.height); it.draw(cv) }
        c.draw(cv); cv.translate(0f, c.measuredHeight.toFloat()); bar.draw(cv)
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tab(a: Activity, title: String) {
        all(a.window.decorView).filterIsInstance<TextView>().first { it.text == title && it.textSize < 40 }.let { (it.parent as View).performClick() }; idle()
    }

    @Test fun screens() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        Demo.seed(app)
        val c = Robolectric.buildActivity(MainActivity::class.java).setup(); idle()
        shot(c.get(), "db_1_uebersicht")
        assertTrue(all(c.get().window.decorView).filterIsInstance<TextView>().any { it.text == "Follower gesamt" })
        tab(c.get(), "Beiträge"); shot(c.get(), "db_2_beitraege")
        tab(c.get(), "Zielgruppe"); shot(c.get(), "db_3_zielgruppe")
        tab(c.get(), "Export"); shot(c.get(), "db_4_export")
        tab(c.get(), "Konten"); shot(c.get(), "db_5_konten")
    }
}
