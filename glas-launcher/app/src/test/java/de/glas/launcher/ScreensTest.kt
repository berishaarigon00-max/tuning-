package de.glas.launcher

import android.content.Intent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Startet jeden Bildschirm einmal, damit Abstürze beim Öffnen auffallen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = GlasApp::class)
class ScreensTest {
    @Test fun settingsOpens() { Robolectric.buildActivity(SettingsActivity::class.java).setup().pause().stop().destroy() }
    @Test fun settingsWelcomeOpens() {
        Robolectric.buildActivity(SettingsActivity::class.java, Intent().putExtra("welcome", true)).setup().pause().stop().destroy()
    }
    /** Jede Zeile der Einstellungen antippen (öffnet alle Unterseiten) und wieder zurück. */
    @Test fun settingsAllPages() {
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val a = c.get()
        fun clickables(v: android.view.View, out: MutableList<android.view.View>) {
            if (v.hasOnClickListeners() && v !is android.widget.EditText) out += v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) clickables(v.getChildAt(i), out)
        }
        val root = a.findViewById<android.view.ViewGroup>(android.R.id.content)
        val n = mutableListOf<android.view.View>().also { clickables(root, it) }.size
        for (i in 0 until n) {
            val list = mutableListOf<android.view.View>().also { clickables(root, it) }
            if (i >= list.size) break
            list[i].performClick()
            // eine Ebene tiefer ebenfalls alles antippen
            val sub = mutableListOf<android.view.View>().also { clickables(root, it) }
            sub.drop(list.size).take(40).forEach { try { it.performClick() } catch (e: android.content.ActivityNotFoundException) {} }
            @Suppress("DEPRECATION") repeat(3) { a.onBackPressed() }
            if (a.isFinishing) break
        }
        c.pause().stop().destroy()
    }
    @Test fun controlCenterOpens() { Robolectric.buildActivity(ControlCenterActivity::class.java).setup().pause().stop().destroy() }
    @Test fun notificationCenterOpens() { Robolectric.buildActivity(NotificationCenterActivity::class.java).setup().pause().stop().destroy() }
    @Test fun launcherOpens() { Robolectric.buildActivity(LauncherActivity::class.java).setup().pause().stop().destroy() }
}
