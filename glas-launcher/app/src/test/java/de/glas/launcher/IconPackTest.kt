package de.glas.launcher

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = GlasApp::class)
class IconPackTest {
    @Test fun buildsPackFromTemplate() {
        val entries = listOf("com.google.android.apps.maps/com.google.android.maps.MapsActivity" to "Maps",
            "com.android.vending/com.android.vending.AssetBrowserActivity" to "Play Store",
            "com.sec.android.gallery3d/com.samsung.android.gallery.app.activity.GalleryActivity" to "Galerie")
            .mapIndexed { i, (c, l) ->
                IconPack.Entry(c, l, Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888).apply { eraseColor(intArrayOf(Color.RED, Color.GREEN, Color.BLUE)[i]) })
            }
        val out = File("build/iconpack-test.apk")
        File("src/main/assets/iconpack.tpl").inputStream().use { IconPack.build(it, entries, out) }
        ZipFile(out).use { z ->
            assertEquals(z.size(), File("src/main/assets/iconpack.tpl").let { ZipFile(it).use { t -> t.size() } })
            val png = z.getInputStream(z.getEntry("res/drawable-nodpi-v4/i1.png")).readBytes()
            assertTrue("Symbol eingesetzt", png.size > 200)
            val txt = z.getInputStream(z.getEntry("assets/appfilter.xml")).readBytes().decodeToString()
            assertTrue(txt.contains("ComponentInfo{com.android.vending/com.android.vending.AssetBrowserActivity}\" drawable=\"i1\""))
            val axml = z.getInputStream(z.getEntry("res/xml/appfilter.xml")).readBytes()
            assertEquals(0x0003, axml[0].toInt() or (axml[1].toInt() shl 8))
        }
        // Signieren wie auf dem Handy (dort mit Schlüssel aus dem Android-Schlüsselspeicher)
        val jks = File("build/t.jks")
        if (jks.exists()) {
            val ks = java.security.KeyStore.getInstance("JKS").apply { jks.inputStream().use { load(it, "pass123".toCharArray()) } }
            val pk = ks.getKey("a", "pass123".toCharArray()) as java.security.PrivateKey
            val cert = ks.getCertificate("a") as java.security.cert.X509Certificate
            IconPack.sign(out, File("build/iconpack-signed.apk"), pk, cert)
            assertTrue(File("build/iconpack-signed.apk").length() > out.length())
        }
    }
}
