package de.socialzentrale

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** Startet den Python-Teil (Webserver + Agent) genau einmal pro Prozess. */
class ZentraleApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Hintergrund", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Hält die Social-Zentrale aktiv, damit sie zur geplanten Zeit postet."
            })
    }

    val zentraleDir: File get() = File(filesDir, "data").apply { mkdirs() }

    @Synchronized
    fun ensureStarted() {
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
        Python.getInstance().getModule("agent.android_main").callAttr("start", zentraleDir.absolutePath, PORT)
    }

    fun tick() {
        ensureStarted()
        Python.getInstance().getModule("agent.android_main").callAttr("tick")
    }

    companion object {
        const val PORT = 8766
        const val BASE = "http://localhost:$PORT"
        const val CHANNEL = "zentrale"

        fun serverUp(): Boolean = try {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", PORT), 300); true }
        } catch (e: Exception) {
            false
        }
    }
}
