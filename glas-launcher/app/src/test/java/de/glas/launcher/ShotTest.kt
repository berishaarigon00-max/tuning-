package de.glas.launcher

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.os.Process
import android.service.notification.StatusBarNotification
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Öffnet alle Bildschirme, tippt sich durch und speichert Bilder nach build/shots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = GlasApp::class, qualifiers = "w360dp-h780dp-xxhdpi")
class ShotTest {
    private val out = File("build/shots").apply { mkdirs() }

    @After fun reset() { BadgeService.instance = null; BadgeService.connected = false; Look.setIconStyle(org.robolectric.RuntimeEnvironment.getApplication(), Look.STYLE_DEFAULT) }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    /** Bildschirm auf einem Beispiel-Hintergrund (Verlauf) abfotografieren. */
    private fun shot(a: Activity, name: String, wallpaper: Boolean) {
        idle()
        val v = a.window.decorView
        assertTrue("$name hat keine Größe", v.width > 0 && v.height > 0)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (wallpaper) c.drawRect(0f, 0f, v.width.toFloat(), v.height.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, v.width * 0.6f, v.height.toFloat(),
                intArrayOf(0xFF1D2B64.toInt(), 0xFF7B3FA0.toInt(), 0xFFE9745A.toInt()), null, Shader.TileMode.CLAMP)
        })
        if (wallpaper) c.drawColor(0x55000000) // Abdunkelung wie hinter dem unscharfen Fenster
        v.draw(c)
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun all(v: View, out: MutableList<View> = mutableListOf()): List<View> {
        out += v; if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out); return out
    }

    /** Zeile mit diesem Text antippen (nächster anklickbarer Vorfahre). */
    private fun tap(a: Activity, text: String) {
        val tv = all(a.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == text && it.isShown }
        var p: View? = tv
        while (p != null && !p.hasOnClickListeners()) p = p.parent as? View
        requireNotNull(p) { "nichts anklickbar bei „$text“" }.performClick()
        idle()
    }

    private fun <T : Activity> open(c: Class<T>, i: Intent = Intent()): ActivityController<T> =
        Robolectric.buildActivity(c, i).setup().also { idle() }

    @Test fun settingsScreens() {
        val c = open(SettingsActivity::class.java)
        val a = c.get()
        shot(a, "01_einstellungen", false)
        tap(a, "Darstellung & Glas"); shot(a, "02_darstellung", false)
        tap(a, "Getönt"); shot(a, "03_darstellung_getoent", false)
        a.onBackPressed(); idle()
        tap(a, "Kontrollzentrum"); shot(a, "04_einst_kontrollzentrum", false)
        a.onBackPressed(); idle()
        tap(a, "Bedienungshilfen"); shot(a, "05_einst_bedienungshilfen", false)
        a.onBackPressed(); idle()
        tap(a, "Einrichtung abschließen"); shot(a, "06_einrichtung", false)
        a.onBackPressed(); idle()
        // Suche
        val search = all(a.window.decorView).filterIsInstance<android.widget.EditText>().first()
        search.setText("glas"); idle(); shot(a, "07_suche", false)
        c.pause().stop().destroy()
    }

    @Test fun controlCenterScreens() {
        val c = open(ControlCenterActivity::class.java)
        val a = c.get()
        shot(a, "10_kontrollzentrum", true)
        val scroll = all(a.window.decorView).filterIsInstance<ScrollView>().first()
        val pages = (scroll.getChildAt(0) as ViewGroup)
        scroll.scrollTo(0, pages.getChildAt(1).top); shot(a, "11_kz_musik", true)
        scroll.scrollTo(0, pages.getChildAt(2).top); shot(a, "12_kz_verbindungen", true)
        scroll.scrollTo(0, 0); idle()
        // Bearbeiten: "+" ist die erste anklickbare Schaltfläche oben links
        val plus = all(a.window.decorView).first { it.contentDescription == null && it.hasOnClickListeners() && it.width in 1..(40 * a.resources.displayMetrics.density).toInt() }
        plus.performClick(); shot(a, "13_kz_bearbeiten", true)
        c.pause().stop().destroy()
    }

    @Test fun controlCenterGlassLevels() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        Look.setGlass(app, 0f)
        open(ControlCenterActivity::class.java).also { shot(it.get(), "14_kz_glas_klar", true) }.pause().stop().destroy()
        Look.setGlass(app, 1f)
        open(ControlCenterActivity::class.java).also { shot(it.get(), "15_kz_glas_getoent", true) }.pause().stop().destroy()
        Look.setGlass(app, 0.5f)
    }

    private fun shownTexts(a: Activity) = all(a.window.decorView).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }

    @Test fun notificationCenterEmptyAndFull() {
        open(NotificationCenterActivity::class.java).also { shot(it.get(), "20_mitteilungen_ohne_zugriff", true) }.pause().stop().destroy()

        installFakeNotifications()
        val c = open(NotificationCenterActivity::class.java)
        val a = c.get()
        // Zu: EIN Stapel – nur die neueste Mitteilung ist sichtbar
        shot(a, "21_mitteilungen_stapel", true)
        assertTrue("Lena" in shownTexts(a))
        assertTrue("Paket unterwegs" !in shownTexts(a))
        tap(a, "Lena")  // Stapel auffächern
        shot(a, "22_mitteilungen_offen", true)
        assertTrue("Paket unterwegs" in shownTexts(a))
        assertTrue("Weniger anzeigen" in shownTexts(a))
        tap(a, "Instagram")  // App-Gruppe aufklappen
        shot(a, "23_mitteilungen_gruppe", true)
        tap(a, "Antworten"); shot(a, "24_mitteilungen_antworten", true)
        c.pause().stop().destroy()
    }

    @Test fun notificationLayouts() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("launcher", 0)
        installFakeNotifications()
        prefs.edit().putString("notif_layout", "count").commit()
        open(LockScreenActivity::class.java).also {
            shot(it.get(), "25_anzeige_anzahl", true)
            assertTrue("5 Mitteilungen" in shownTexts(it.get()))
        }.pause().stop().destroy()
        prefs.edit().putString("notif_layout", "list").commit()
        open(NotificationCenterActivity::class.java).also {
            shot(it.get(), "26_anzeige_liste", true)
            assertTrue("Paket unterwegs" in shownTexts(it.get()))
        }.pause().stop().destroy()
        prefs.edit().remove("notif_layout").commit()
    }

    /** Beim Scrollen der Mitteilungen bleibt die Uhr stehen – nur die Liste bewegt sich. */
    @Test fun headerStaysWhileListScrolls() {
        installFakeNotifications()
        val c = open(LockScreenActivity::class.java)
        val a = c.get()
        tap(a, "Lena")
        tap(a, "Instagram")
        val clock = all(a.window.decorView).filterIsInstance<TextView>().first { it.isShown && it.textSize > 60 * a.resources.displayMetrics.density }
        val scroll = all(a.window.decorView).filterIsInstance<ScrollView>().first { it.isShown }
        var p: View? = clock
        while (p != null) { assertTrue("Uhr darf nicht in der Liste liegen", p !== scroll); p = p.parent as? View }
        val loc = IntArray(2); clock.getLocationOnScreen(loc); val before = loc[1]
        scroll.scrollTo(0, 10_000); idle()
        clock.getLocationOnScreen(loc)
        assertTrue("Uhr hat sich bewegt", loc[1] == before)
        shot(a, "54_sperrbildschirm_gescrollt", true)
        c.pause().stop().destroy()
    }

    private fun installFakeNotifications() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val pi = PendingIntent.getActivity(app, 0, Intent(app, SettingsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun n(pkg: String, id: Int, title: String, text: String, ago: Long, reply: Boolean = false): StatusBarNotification {
            val b = Notification.Builder(app, "x").setContentTitle(title).setContentText(text).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pi)
            if (reply) b.addAction(Notification.Action.Builder(null, "Antworten", pi)
                .addRemoteInput(RemoteInput.Builder("txt").setLabel("Antworten …").build()).build())
                .addAction(Notification.Action.Builder(null, "Als gelesen markieren", pi).build())
            @Suppress("DEPRECATION")
            return StatusBarNotification(pkg, pkg, id, null, 0, 0, 0, b.build(), Process.myUserHandle(), System.currentTimeMillis() - ago)
        }
        val fake = listOf(
            n("com.whatsapp", 1, "Lena", "Kommst du heute Abend auch? 🙂", 60_000, reply = true),
            n("com.instagram.android", 2, "Instagram", "max_mustermann hat deinen Beitrag kommentiert", 5 * 60_000),
            n("com.instagram.android", 3, "Instagram", "3 neue Follower", 20 * 60_000),
            n("com.instagram.android", 4, "Instagram", "Neue Story von sara", 40 * 60_000),
            n("com.google.android.gm", 5, "Paket unterwegs", "Deine Bestellung kommt morgen zwischen 10 und 14 Uhr.", 2 * 3600_000),
        )
        BadgeService.instance = object : BadgeService() { override fun getActiveNotifications() = fake.toTypedArray() }
        BadgeService.connected = true
    }

    @Test fun lockScreen() {
        open(LockScreenActivity::class.java).also { shot(it.get(), "50_sperrbildschirm_leer", true) }.pause().stop().destroy()
        installFakeNotifications()
        val c = open(LockScreenActivity::class.java)
        shot(c.get(), "51_sperrbildschirm", true)
        assertTrue("Paket unterwegs" !in shownTexts(c.get()))
        tap(c.get(), "Lena"); shot(c.get(), "51b_sperrbildschirm_offen", true)
        // Zurück-Taste darf den Sperrbildschirm nicht schließen
        @Suppress("DEPRECATION") c.get().onBackPressed()
        assertTrue(!c.get().isFinishing)
        c.pause().stop().destroy()
    }

    @Test fun lockAndNavSettings() {
        val c = open(SettingsActivity::class.java)
        val a = c.get()
        tap(a, "Sperrbildschirm"); shot(a, "52_einst_sperrbildschirm", false)
        a.onBackPressed(); idle()
        tap(a, "Navigationsleiste"); shot(a, "53_einst_navigationsleiste", false)
        c.pause().stop().destroy()
    }

    /** Bildschirm aus → Sperrbildschirm wird gestartet, aber nicht während eines Telefonats. */
    @Test fun screenOffStartsLockScreen() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        app.getSharedPreferences("launcher", 0).edit().putBoolean("lock_screen", true).putBoolean("nav_pill", true).commit()
        val svc = Robolectric.setupService(EdgeService::class.java)
        val m = EdgeService::class.java.getDeclaredMethod("onServiceConnected"); m.isAccessible = true; m.invoke(svc)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF)); idle()
        val started = shadowOf(app).nextStartedActivity
        assertTrue("Sperrbildschirm nicht gestartet", started?.component?.className == LockScreenActivity::class.java.name)
        app.getSystemService(android.media.AudioManager::class.java).mode = android.media.AudioManager.MODE_IN_CALL
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF)); idle()
        assertTrue("darf im Telefonat nicht starten", shadowOf(app).nextStartedActivity == null)
        svc.onDestroy()
    }

    @Test fun budsPopup() {
        val c = open(SettingsActivity::class.java)
        val a = c.get()
        tap(a, "Kopfhörer"); shot(a, "60_einst_kopfhoerer", false)
        tap(a, "Vorschau anzeigen"); shot(a, "61_kopfhoerer_fenster", true)
        assertTrue("Links" in all(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() } ||
            all(a.window.decorView).any { it is BudsCard })
        c.pause().stop().destroy()
    }

    @Test fun folderPagesSideways() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val names = listOf("Bahn", "Bank", "Chat", "Fotos", "Karten", "Kamera", "Mail", "Musik", "Notizen", "Podcasts", "Rechner", "Wetter")
        val colors = intArrayOf(0xFFE53935.toInt(), 0xFF1E88E5.toInt(), 0xFF43A047.toInt(), 0xFFFB8C00.toInt(), 0xFF8E24AA.toInt(), 0xFF00897B.toInt())
        val fake = names.mapIndexed { i, n ->
            val bmp = IconFactory.render(android.graphics.drawable.ColorDrawable(colors[i % colors.size]), 72 * 3)
            AppInfo("k$i", n, "p$i", android.content.ComponentName("p$i", "A"), Process.myUserHandle(), bmp, 0, 0L, false)
        }
        val c = open(LauncherActivity::class.java)
        val l = c.get()
        Apps.injectForTest(fake)
        val f = FolderItem("f1", "Alltag", fake.map { it.key }.toMutableList())
        l.openFolder(IconView(l, f, IconView.Place.HOME))
        idle()
        val pager = all(l.window.decorView).filterIsInstance<FolderOverlay>().first().let { o -> all(o).filterIsInstance<Pager>().first() }
        assertTrue("2 Seiten erwartet", pager.childCount == 2)
        shot(l, "31_ordner_seite1", true)
        pager.snapTo(1, false); idle()
        shot(l, "32_ordner_seite2", true)
        c.pause().stop().destroy()
    }

    @Test fun legacyRoundIconFillsShape() {
        val oval = android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.OvalShape()).apply { paint.color = 0xFFD32F2F.toInt() }
        val b = IconFactory.render(oval, 200, withBg = true)
        val p = b.getPixel(30, 30)  // Ecke innerhalb der Symbolform, außerhalb des Kreises
        assertTrue("Ecke sollte rot sein statt weiß: ${Integer.toHexString(p)}", android.graphics.Color.red(p) > 150 && android.graphics.Color.green(p) < 120)
    }

    @Test fun iconsWithoutBackground() {
        fun adaptive(bg: Int, fg: Int) = android.graphics.drawable.AdaptiveIconDrawable(
            android.graphics.drawable.ColorDrawable(bg),
            android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.OvalShape()).apply {
                paint.color = fg; intrinsicWidth = 108; intrinsicHeight = 108
            }.let { android.graphics.drawable.InsetDrawable(it, 0.38f) })
        val white = IconFactory.render(adaptive(0xFF1E88E5.toInt(), 0xFFFFFFFF.toInt()), 200, withBg = false)
        val colored = IconFactory.render(adaptive(0xFFFFFFFF.toInt(), 0xFFE53935.toInt()), 200, withBg = false)
        val withBg = IconFactory.render(adaptive(0xFFFFFFFF.toInt(), 0xFFE53935.toInt()), 200, withBg = true)
        // Ecken durchsichtig – keine Fläche mehr
        assertTrue(android.graphics.Color.alpha(white.getPixel(20, 20)) == 0)
        assertTrue(android.graphics.Color.alpha(colored.getPixel(20, 20)) == 0)
        assertTrue(android.graphics.Color.alpha(withBg.getPixel(30, 30)) == 255)
        // weißes Motiv übernimmt die Farbe des alten Hintergrunds, farbiges bleibt farbig
        val w = white.getPixel(100, 100); assertTrue(android.graphics.Color.blue(w) > 180 && android.graphics.Color.red(w) < 100)
        val r = colored.getPixel(100, 100); assertTrue(android.graphics.Color.red(r) > 180 && android.graphics.Color.green(r) < 100)
        val sheet = Bitmap.createBitmap(3 * 210 + 10, 220, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet); c.drawColor(0xFF5A4A8A.toInt())
        listOf(white, colored, withBg).forEachIndexed { i, b -> c.drawBitmap(b, 10f + i * 210, 10f, null) }
        File(out, "41_symbole_ohne_hintergrund.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Wie Play Store / Maps: Symbol bringt eine weiße Fläche mit → im Dunkel-Stil nur das farbige Motiv. */
    @Test fun darkStyleRemovesBuiltInWhiteArea() {
        fun whiteTileWithDot(dot: Int) = object : android.graphics.drawable.Drawable() {
            override fun draw(c: Canvas) {
                val b = bounds; c.drawRect(android.graphics.RectF(b), Paint().apply { color = android.graphics.Color.WHITE })
                c.drawCircle(b.exactCenterX(), b.exactCenterY(), b.width() * 0.22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dot })
            }
            override fun setAlpha(a: Int) {}
            override fun setColorFilter(f: android.graphics.ColorFilter?) {}
            @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
        }
        val legacy = whiteTileWithDot(0xFF43A047.toInt())                       // altes Symbol (wie Maps)
        val adaptive = android.graphics.drawable.AdaptiveIconDrawable(           // Vordergrund deckt alles (wie Play Store)
            android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE), whiteTileWithDot(0xFF1E88E5.toInt()))
        val sz = 200
        val a = IconFactory.render(legacy, sz, Look.STYLE_DARK)
        val b = IconFactory.render(adaptive, sz, Look.STYLE_DARK)
        for (bmp in listOf(a, b)) {
            val corner = bmp.getPixel(40, 40)
            assertTrue("Ecke muss dunkel sein: ${Integer.toHexString(corner)}", android.graphics.Color.red(corner) < 90)
        }
        assertTrue(android.graphics.Color.green(a.getPixel(100, 100)) > 120 && android.graphics.Color.red(a.getPixel(100, 100)) < 120)
        assertTrue(android.graphics.Color.blue(b.getPixel(100, 100)) > 180)
        val bare = IconFactory.render(legacy, sz, Look.STYLE_DEFAULT, withBg = false)
        assertTrue(android.graphics.Color.alpha(bare.getPixel(25, 25)) == 0)
        val sheet = Bitmap.createBitmap(4 * 210 + 10, 220, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet); c.drawColor(0xFF8A9AA8.toInt())
        listOf(IconFactory.render(legacy, sz, Look.STYLE_DEFAULT, withBg = true), a, b, bare).forEachIndexed { i, bm -> c.drawBitmap(bm, 10f + i * 210, 10f, null) }
        File(out, "42_dunkel_ohne_weisse_flaeche.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun glassWallpapers() {
        val w = 270; val h = 585
        val sheet = Bitmap.createBitmap(Walls.ALL.size * (w + 10) + 10, 2 * (h + 10) + 10, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet); c.drawColor(android.graphics.Color.WHITE)
        Walls.ALL.indices.forEach { i ->
            listOf(false, true).forEachIndexed { r, dark -> c.drawBitmap(Walls.render(i, w, h, dark), 10f + i * (w + 10), 10f + r * (h + 10), null) }
        }
        File(out, "70_glas_hintergruende.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val s = open(SettingsActivity::class.java)
        tap(s.get(), "Hintergrundbild"); shot(s.get(), "71_einst_hintergrund", false)
        s.pause().stop().destroy()
    }

    private fun liveNotifications(): List<StatusBarNotification> {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val pi = PendingIntent.getActivity(app, 0, Intent(app, SettingsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun sbn(pkg: String, id: Int, b: Notification.Builder) = @Suppress("DEPRECATION")
            StatusBarNotification(pkg, pkg, id, null, 0, 0, 0, b.build(), Process.myUserHandle(), System.currentTimeMillis())
        val timer = Notification.Builder(app, "x").setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true)
            .setContentTitle("Timer").setContentText("Nudeln").setUsesChronometer(true).setChronometerCountDown(true)
            .setWhen(System.currentTimeMillis() + 4 * 60_000 + 32_000).setContentIntent(pi)
            .addAction(Notification.Action.Builder(null, "Pause", pi).build()).addAction(Notification.Action.Builder(null, "Stopp", pi).build())
        val call = Notification.Builder(app, "x").setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true)
            .setCategory(Notification.CATEGORY_CALL).setContentTitle("Lena").setContentText("Laufender Anruf")
            .setUsesChronometer(true).setWhen(System.currentTimeMillis() - 83_000).setContentIntent(pi)
            .addAction(Notification.Action.Builder(null, "Lautsprecher", pi).build()).addAction(Notification.Action.Builder(null, "Auflegen", pi).build())
        val dl = Notification.Builder(app, "x").setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true)
            .setContentTitle("Paket.zip").setContentText("Download läuft").setProgress(100, 62, false)
        return listOf(sbn("com.sec.android.app.clockpackage", 10, timer), sbn("com.samsung.android.dialer", 11, call), sbn("com.android.providers.downloads", 12, dl))
    }

    @Test fun liveActivityDetection() {
        val n = liveNotifications()
        val kinds = n.mapNotNull { LiveActivity.from(it, "de.glas.launcher")?.kind }
        assertTrue(kinds == listOf("timer", "call", "progress"))
        val t = LiveActivity.from(n[0], "de.glas.launcher")!!
        assertTrue(t.chronoText()!!.startsWith("4:3"))
        BadgeService.instance = object : BadgeService() { override fun getActiveNotifications() = n.toTypedArray() }
        BadgeService.connected = true
        assertTrue(LiveActivity.detect(org.robolectric.RuntimeEnvironment.getApplication())?.kind == "call") // Anruf hat Vorrang
    }

    @Test fun islandLooks() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val n = liveNotifications()
        val call = LiveActivity.from(n[1], "x")!!; val timer = LiveActivity.from(n[0], "x")!!; val dl = LiveActivity.from(n[2], "x")!!
        val art = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFE53935.toInt()) }
        val media = LiveActivity("media", "p", "Song Titel", "Künstlerin", art = art, playing = true)
        val W = 1080; val rows = mutableListOf<Bitmap>()
        fun render(a: LiveActivity?, f: Island.Flash?, expand: Boolean): Bitmap {
            val v = IslandView(app, 72, 72, {}, {})
            v.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(560, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, W, 560)
            v.set(a, f); idle()
            if (expand) { v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, W / 2f, 40f, 0)); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600)); idle()
                v.dispatchTouchEvent(MotionEvent.obtain(0, 700, MotionEvent.ACTION_UP, W / 2f, 40f, 0)) }
            idle()
            return Bitmap.createBitmap(W, 560, Bitmap.Config.ARGB_8888).also { b -> Canvas(b).apply { drawColor(0xFF8899AA.toInt()); v.draw(this) } }
        }
        listOf(render(call, null, false), render(timer, null, false), render(media, null, false), render(dl, null, false),
            render(null, Island.Flash("bellslash", "Lautlos", 0xFFFF453A.toInt(), 0), false)).forEach { rows += Bitmap.createBitmap(it, 0, 0, W, 140) }
        rows += render(call, null, true); rows += render(media, null, true)
        val sheet = Bitmap.createBitmap(W, rows.sumOf { it.height }, Bitmap.Config.ARGB_8888)
        var y = 0f; Canvas(sheet).apply { rows.forEach { drawBitmap(it, 0f, y, null); y += it.height } }
        File(out, "80_dynamic_island.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun lockScreenLiveActivity() {
        installFakeNotifications()
        val fake = liveNotifications().take(1) + (BadgeService.instance!!.activeNotifications.toList())
        BadgeService.instance = object : BadgeService() { override fun getActiveNotifications() = fake.toTypedArray() }
        val c = open(LockScreenActivity::class.java)
        shot(c.get(), "55_sperrbildschirm_live", true)
        assertTrue("Timer" in all(c.get().window.decorView).filterIsInstance<TextView>().map { it.text.toString() })
        c.pause().stop().destroy()
    }

    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test fun standby() {
        val c = Robolectric.buildActivity(StandByActivity::class.java).setup().also { idle() }
        shot(c.get(), "90_standby_uhr", false)
        all(c.get().window.decorView).filterIsInstance<Pager>().first().snapTo(1, false); shot(c.get(), "91_standby_widgets", false)
        all(c.get().window.decorView).filterIsInstance<Pager>().first().snapTo(2, false); shot(c.get(), "92_standby_hintergrund", false)
        c.pause().stop().destroy()
    }

    @Test fun idleIslandGetsRealSize() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        var size: android.graphics.Rect? = null
        val v = IslandView(app, 72, 72, { size = it }, {})
        v.set(null, null)            // nur die kleine Pille, nichts läuft
        assertTrue("Pille bekommt eine Größe", (size?.width() ?: 0) > 50)
    }

    @Test fun standbyTryOutStaysWhileHeldUpright() {
        val c = Robolectric.buildActivity(StandByActivity::class.java).setup().also { idle() }
        val sensor = shadowOf(c.get().getSystemService(android.hardware.SensorManager::class.java))
            .let { org.robolectric.shadows.ShadowSensor.newInstance(android.hardware.Sensor.TYPE_ACCELEROMETER) }
        fun feed(x: Float, y: Float, z: Float) {
            val e = org.robolectric.shadows.SensorEventBuilder.newBuilder().setSensor(sensor).setValues(floatArrayOf(x, y, z)).build()
            c.get().onSensorChanged(e)
        }
        repeat(3) { feed(0f, 9.8f, 0.5f); org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(1000)) }
        assertTrue("Ausprobieren darf hochkant nicht sofort schließen", !c.get().isFinishing)
        feed(9.8f, 0f, 0.5f)
        repeat(3) { feed(0f, 9.8f, 0.5f); org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(1000)) }
        assertTrue("nach Querlegen + hochkant wird beendet", c.get().isFinishing)
    }

    @Test fun launcherHome() {
        val c = open(LauncherActivity::class.java)
        shot(c.get(), "30_home", true)
        c.pause().stop().destroy()
    }

    @Test fun iconStyles() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val d = app.packageManager.getDefaultActivityIcon()
        val sz = 180
        val sheet = Bitmap.createBitmap(sz * 4 + 50, sz + 20, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet); c.drawColor(0xFF5A4A8A.toInt())
        listOf(Look.STYLE_DEFAULT, Look.STYLE_DARK, Look.STYLE_CLEAR, Look.STYLE_TINTED).forEachIndexed { i, s ->
            c.drawBitmap(IconFactory.render(d, sz, s, Look.TINTS[0]), 10f + i * (sz + 10), 10f, null)
        }
        File(out, "40_symbol_stile.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
