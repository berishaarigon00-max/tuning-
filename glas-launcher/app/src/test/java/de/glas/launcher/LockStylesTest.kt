package de.glas.launcher

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = GlasApp::class, qualifiers = "w360dp-h780dp-xxhdpi")
class LockStylesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val out = File("build/shots").apply { mkdirs() }

    /** Beispiel-„Fotos“ (Farbverläufe mit Kreisen) in den Sperrbildschirm-Ordner legen. */
    private fun fakePhoto(name: String, a: Int, b: Int): String {
        val bmp = Bitmap.createBitmap(540, 1170, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRect(0f, 0f, 540f, 1170f, Paint().apply { shader = LinearGradient(0f, 0f, 540f, 1170f, a, b, Shader.TileMode.CLAMP) })
        c.drawCircle(380f, 820f, 170f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF })
        c.drawCircle(150f, 1000f, 90f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF })
        File(LockStyles.dir(app), name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return name
    }

    @Before fun setUp() {
        val p1 = fakePhoto("a.jpg", 0xFF0F3057.toInt(), 0xFF00A8CC.toInt())
        val p2 = fakePhoto("b.jpg", 0xFF5B247A.toInt(), 0xFF1BCEDF.toInt())
        val p3 = fakePhoto("c.jpg", 0xFFF83600.toInt(), 0xFFF9D423.toInt())
        LockStyles.saveAll(app, listOf(
            LockConfig(id = "shuffle", type = LockStyles.SHUFFLE, images = mutableListOf(p1, p2, p3), font = "duenn", shuffle = "wake"),
            LockConfig(id = "photo", type = LockStyles.PHOTO, images = mutableListOf(p3), font = "serif", clockColor = 0xFFFFD60A.toInt()),
            LockConfig(id = "color", type = LockStyles.COLOR, colors = 5, font = "schwer", clockColor = LockStyles.GLASS_INK),
        ))
        LockStyles.setActive(app, "shuffle")
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    private fun shot(a: android.app.Activity, name: String) {
        idle()
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(0xFF203040.toInt()); v.draw(c)
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun shuffleAdvancesOnlyOnItsEvent() {
        val cfg = LockStyles.active(app)
        val first = LockStyles.currentImage(app, cfg, "show")!!.name
        assertEquals("show darf nicht weiterschalten", first, LockStyles.currentImage(app, cfg, "show")!!.name)
        val second = LockStyles.currentImage(app, cfg, "wake")!!.name
        assertTrue("wake soll weiterschalten", second != first)
        assertEquals("Index wird gespeichert", 1, LockStyles.active(app).index)
        cfg.shuffle = "tap"; LockStyles.upsert(app, cfg)
        assertEquals("bei 'tap' schaltet Einschalten nicht", second, LockStyles.currentImage(app, cfg, "wake")!!.name)
        assertTrue(LockStyles.currentImage(app, cfg, "tap")!!.name != second)
    }

    @Test fun deleteKeepsOneAndCleansFiles() {
        LockStyles.delete(app, "photo")
        assertEquals(2, LockStyles.all(app).size)
        LockStyles.delete(app, "shuffle"); LockStyles.delete(app, "color")
        assertEquals("einer bleibt immer", 1, LockStyles.all(app).size)
        assertTrue("Fotos ohne Sperrbildschirm werden gelöscht", LockStyles.dir(app).listFiles().isNullOrEmpty())
    }

    @Test fun galleryEditorAndLockScreen() {
        // Sperrbildschirm mit Fotoshuffle + dünner Schrift
        val lock = Robolectric.buildActivity(LockScreenActivity::class.java).setup(); shot(lock.get(), "60_sperr_fotoshuffle")
        lock.pause().stop().destroy()
        LockStyles.setActive(app, "color")
        val lock2 = Robolectric.buildActivity(LockScreenActivity::class.java).setup(); shot(lock2.get(), "61_sperr_farbe_glasuhr")
        lock2.pause().stop().destroy()

        val g = Robolectric.buildActivity(LockGalleryActivity::class.java).setup(); shot(g.get(), "62_galerie")
        // „+“ öffnet die Auswahl neuer Typen
        val plus = all(g.get().window.decorView).last { it.hasOnClickListeners() && it.width in 1..(52 * g.get().resources.displayMetrics.density).toInt() }
        plus.performClick(); shot(g.get(), "63_galerie_neu")
        g.pause().stop().destroy()

        val e = Robolectric.buildActivity(LockEditorActivity::class.java, Intent().putExtra("id", "shuffle")).setup()
        shot(e.get(), "64_editor_fotoshuffle")
        val clock = all(e.get().window.decorView).filterIsInstance<android.widget.TextClock>().first { it.textSize > 100 }
        clock.performClick(); shot(e.get(), "65_editor_schrift")
        // Schrift „Mono“ wählen, Farbe ändern, Fertig → Dialog → „Nur für den Sperrbildschirm“
        val mono = all(e.get().window.decorView).filterIsInstance<TextView>().first { it.text == "Mono" }
        (mono.parent as View).performClick(); idle()
        assertEquals("mono", LockStyles.all(app).first { it.id == "shuffle" }.font.let { _ -> (e.get().javaClass.getDeclaredField("cfg").apply { isAccessible = true }.get(e.get()) as LockConfig).font })
        e.pause().stop().destroy()

        val n = Robolectric.buildActivity(LockEditorActivity::class.java, Intent().putExtra("new", LockStyles.COLOR)).setup()
        shot(n.get(), "66_editor_farbe")
        n.pause().stop().destroy()
        assertNotNull(LockStyles.active(app))
    }

    private fun all(v: View, out: MutableList<View> = mutableListOf()): List<View> {
        out += v; if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out); return out
    }
}
