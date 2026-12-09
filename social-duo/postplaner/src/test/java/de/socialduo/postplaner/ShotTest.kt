package de.socialduo.postplaner

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import de.socialduo.core.*
import org.junit.Assert.assertEquals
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

/** Plattform-Attrappe: postet „erfolgreich“ und liefert Beispiel-Kommentare. */
class FakePlatform(ctx: Context, store: Store, override val net: Net, val fail: Boolean = false) : Platform(ctx, store) {
    val posted = mutableListOf<Draft>()
    override fun authUrl(state: String) = "" to ""
    override fun finishAuth(code: String, verifier: String) {}
    override fun useToken(token: String) {}
    override fun keepFresh() {}
    override fun fetch(backDays: Int) = Fetch(emptyList(), emptyList(), emptyList())
    override fun publish(d: Draft, progress: (String) -> Unit): Published {
        if (fail) throw ApiError(net.key, "x", "Zu viele Anfragen")
        posted += d; return Published("id", "https://example.com/${net.key}")
    }
    override fun comments(posts: Int) = if (net == Net.TIKTOK) emptyList() else listOf(
        Comment(net, "c1", "m1", "julia_fotografie", "Wow, das Licht ist traumhaft! 😍", System.currentTimeMillis() - 3_600_000, postCaption = "Golden Hour am See"),
        Comment(net, "c2", "m1", "markus.b", "Wo war das Shooting?", System.currentTimeMillis() - 7_200_000,
            listOf(Comment(net, "c3", "m1", "lena.model", "Am Starnberger See 🙂", System.currentTimeMillis() - 7_000_000)), "Golden Hour am See"))
}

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
        Poster.platformFactory = { c, s, n -> FakePlatform(c, s, n) }
        val ps = PlanStore(app)
        val img = File(ps.mediaDir, "demo.png").apply {
            outputStream().use { Bitmap.createBitmap(200, 250, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFE8A87C.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val now = System.currentTimeMillis()
        ps.save(Planned(time = now + 26 * 3_600_000, nets = mutableListOf(Net.INSTAGRAM, Net.THREADS), text = "Golden Hour am See 🌅 #goldenhour #portrait",
            media = mutableListOf(Media(img, false)), status = "geplant"))
        ps.save(Planned(time = now + 50 * 3_600_000, nets = mutableListOf(Net.TIKTOK, Net.INSTAGRAM), format = Format.REEL, text = "Behind the scenes 🎬 #bts", status = "geplant"))
        ps.save(Planned(time = now - 20 * 3_600_000, nets = mutableListOf(Net.INSTAGRAM), text = "Outfit des Tages #ootd", status = "fertig",
            results = mutableMapOf(Net.INSTAGRAM to NetResult("fertig", "https://instagram.com/p/x", at = now - 20 * 3_600_000))))
        ps.saveHashtagGroups(listOf("Shooting" to "#model #fotoshooting #portrait #photography", "Fashion" to "#ootd #fashion #style"))

        val c = Robolectric.buildActivity(MainActivity::class.java).setup(); idle()
        val texts = { all(c.get().window.decorView).filterIsInstance<TextView>().map { it.text.toString() } }
        shot(c.get(), "pp_1_planen")
        tab(c.get(), "Kalender"); shot(c.get(), "pp_2_kalender")
        assertTrue(texts().any { it.startsWith("Golden Hour") })
        tab(c.get(), "Statistik"); shot(c.get(), "pp_3_statistik")
        tab(c.get(), "Kommentare"); idle(); shot(c.get(), "pp_4_kommentare")
        assertTrue(texts().any { "traumhaft" in it })
        tab(c.get(), "Konten"); shot(c.get(), "pp_5_konten")
    }

    @Test fun duePostIsPublishedEverywhereAndRetriesOnlyFailures() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val fakes = mutableMapOf<Net, FakePlatform>()
        var failThreads = true
        Poster.platformFactory = { c, s, n -> FakePlatform(c, s, n, fail = n == Net.THREADS && failThreads).also { fakes[n] = it } }
        val ps = PlanStore(app)
        val p = Planned(time = System.currentTimeMillis() - 1000, nets = mutableListOf(Net.INSTAGRAM, Net.THREADS), text = "Hallo", threadsText = "Hallo Threads", status = "geplant")
        ps.save(p)
        Poster.runDue(app)
        var r = ps.get(p.id)!!
        assertEquals("fehler", r.status); assertEquals("fertig", r.results[Net.INSTAGRAM]!!.state)
        assertTrue(r.results[Net.THREADS]!!.error.contains("Zu viele"))
        failThreads = false; fakes.clear()
        r = Poster.publish(app, p.id)
        assertEquals("fertig", r.status)
        assertTrue("Instagram nicht doppelt", fakes[Net.INSTAGRAM] == null)
        assertEquals("Hallo Threads", fakes[Net.THREADS]!!.posted.single().text)
    }
}
