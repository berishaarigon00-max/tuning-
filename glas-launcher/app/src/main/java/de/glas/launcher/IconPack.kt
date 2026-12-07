package de.glas.launcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Bitmap
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Calendar
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.security.auth.x500.X500Principal

/**
 * Speichert die Glas-Symbole als eigenes Symbol-Paket („Glas Symbole“), das Theme Park (Good Lock)
 * und andere Launcher als Symbol-Paket erkennen.
 *
 * Aufbau: Eine fertige leere Vorlage (assets/iconpack.tpl) mit 500 Platzhalter-Bildern i0…i499.
 * Glas ersetzt die Bilder durch die eigenen Symbole, schreibt die Zuordnung App → Bild (appfilter.xml)
 * und signiert das Paket mit einem Schlüssel, der nur auf diesem Handy liegt.
 */
object IconPack {
    const val PKG = "de.glas.iconpack"
    const val SLOTS = 500
    private const val ALIAS = "glas_iconpack"
    private val SLOT_RE = Regex("res/drawable[^/]*/i(\\d+)\\.png")

    data class Entry(val component: String, val label: String, val icon: Bitmap)

    /** Alle Apps des Hauptprofils mit ihrem aktuellen Glas-Symbol. */
    fun entries(size: Int = 192): List<Entry> = Apps.list
        .filter { it.user == android.os.Process.myUserHandle() }
        .distinctBy { it.component }
        .take(SLOTS)
        .map { a ->
            val d = try { Apps.ctx.packageManager.getActivityIcon(a.component) } catch (_: Exception) { null }
            Entry(a.component.flattenToString(), a.label, if (d != null) IconFactory.render(d, size) else a.icon)
        }

    /** Unsigniertes Paket bauen. */
    fun build(template: InputStream, entries: List<Entry>, out: File) {
        val used = entries.take(SLOTS)
        val counter = Counting(out.outputStream().buffered())
        ZipInputStream(template).use { zin ->
            ZipOutputStream(counter).use { zout ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val slot = SLOT_RE.matchEntire(e.name)?.groupValues?.get(1)?.toInt()
                    val data: ByteArray = when {
                        slot != null && slot < used.size -> png(used[slot].icon)
                        e.name == "res/xml/appfilter.xml" -> Axml.encode(appfilter(used))
                        e.name == "res/xml/drawable.xml" -> Axml.encode(drawableList(used))
                        e.name == "assets/appfilter.xml" -> appfilterText(used).toByteArray()
                        else -> zin.readBytes()
                    }
                    // alles unkomprimiert ablegen (Bilder sind schon gepackt, resources.arsc muss es sein)
                    val ne = ZipEntry(e.name).apply {
                        method = ZipEntry.STORED; size = data.size.toLong(); compressedSize = data.size.toLong()
                        crc = CRC32().also { it.update(data) }.value
                        // Daten auf 4 Byte ausrichten (Pflicht für resources.arsc), wie es zipalign macht
                        val base = counter.count + 30 + e.name.toByteArray().size
                        val len = 6 + ((4 - ((base + 6) % 4).toInt()) % 4)
                        extra = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
                            .putShort(0xD935.toShort()).putShort((len - 4).toShort()).putShort(4).array()
                    }
                    zout.putNextEntry(ne); zout.write(data); zout.closeEntry()
                }
            }
        }
    }

    private class Counting(private val o: java.io.OutputStream) : java.io.FilterOutputStream(o) {
        var count = 0L
        override fun write(b: Int) { o.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { o.write(b, off, len); count += len }
    }

    private fun png(b: Bitmap) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    fun appfilter(e: List<Entry>) = Axml.Node("resources", children = e.mapIndexed { i, x ->
        Axml.Node("item", listOf("component" to "ComponentInfo{${x.component}}", "drawable" to "i$i"))
    })

    fun drawableList(e: List<Entry>) = Axml.Node("resources", children =
        listOf(Axml.Node("version", text = "1"), Axml.Node("category", listOf("title" to "Glas"))) +
            e.indices.map { Axml.Node("item", listOf("drawable" to "i$it")) })

    fun appfilterText(e: List<Entry>) = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
        e.forEachIndexed { i, x ->
            append("  <!-- ").append(x.label.replace("--", "–")).append(" -->\n")
            append("  <item component=\"ComponentInfo{").append(esc(x.component)).append("}\" drawable=\"i").append(i).append("\"/>\n")
        }
        append("</resources>\n")
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")

    // ---------- Signieren & installieren ----------
    private fun key(): KeyStore.PrivateKeyEntry {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            val end = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }.time
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setKeySize(2048)
                    .setCertificateSubject(X500Principal("CN=Glas Symbole"))
                    .setCertificateSerialNumber(BigInteger.ONE)
                    .setCertificateNotAfter(end)
                    .build())
            }.generateKeyPair()
        }
        return ks.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
    }

    fun sign(unsigned: File, signed: File) {
        val k = key()
        sign(unsigned, signed, k.privateKey, k.certificate as X509Certificate)
    }

    fun sign(unsigned: File, signed: File, pk: java.security.PrivateKey, cert: X509Certificate) {
        val cfg = ApkSigner.SignerConfig.Builder("glas", pk, listOf(cert)).build()
        ApkSigner.Builder(listOf(cfg))
            .setInputApk(unsigned).setOutputApk(signed)
            .setMinSdkVersion(26)
            .setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(false)
            .setAlignmentPreserved(true)
            .build().sign()
    }

    /** Komplett: bauen, signieren, Installation anstoßen. Läuft im Hintergrund; [done] mit Fehlertext oder null. */
    fun createAndInstall(ctx: Context, done: (String?) -> Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val err = try {
                val list = entries()
                if (list.isEmpty()) throw IllegalStateException("Keine Apps gefunden")
                val dir = File(ctx.cacheDir, "iconpack").apply { mkdirs() }
                val raw = File(dir, "raw.apk"); val apk = File(dir, "glas-symbole.apk")
                ctx.assets.open("iconpack.tpl").use { build(it, list, raw) }
                sign(raw, apk)
                install(ctx, apk)
                null
            } catch (e: Throwable) { e.message ?: e.javaClass.simpleName }
            main.post { done(err) }
        }.start()
    }

    private fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(PKG) }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("glas-symbole", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            val cb = PendingIntent.getBroadcast(ctx, 7, Intent(ctx, InstallResult::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            s.commit(cb.intentSender)
        }
    }

    fun installed(ctx: Context) = try { ctx.packageManager.getPackageInfo(PKG, 0); true } catch (_: Exception) { false }

    /** Antwort des Installers: Bestätigungsdialog zeigen bzw. Ergebnis melden. */
    class InstallResult : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val confirm = i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) ?: return
                    c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS ->
                    android.widget.Toast.makeText(c, "„Glas Symbole“ installiert – jetzt in Theme Park auswählen", android.widget.Toast.LENGTH_LONG).show()
                else -> android.widget.Toast.makeText(c, "Symbol-Paket: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "nicht installiert"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** Kleiner Schreiber für Androids binäres XML-Format (wie es in fertigen Paketen unter res/xml liegt). */
object Axml {
    class Node(val name: String, val attrs: List<Pair<String, String>> = emptyList(),
               val children: List<Node> = emptyList(), val text: String? = null)

    fun encode(root: Node): ByteArray {
        val strings = LinkedHashMap<String, Int>()
        fun idx(s: String) = strings.getOrPut(s) { strings.size }
        fun collect(n: Node) { idx(n.name); n.attrs.forEach { idx(it.first); idx(it.second) }; n.text?.let(::idx); n.children.forEach(::collect) }
        collect(root)

        val body = ByteArrayOutputStream()
        fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        var line = 1
        fun element(n: Node) {
            val ln = line++
            val start = le(36 + 20 * n.attrs.size)
            start.putShort(0x0102).putShort(16).putInt(36 + 20 * n.attrs.size)
            start.putInt(ln).putInt(-1)
            start.putInt(-1).putInt(idx(n.name))
            start.putShort(20).putShort(20).putShort(n.attrs.size.toShort()).putShort(0).putShort(0).putShort(0)
            for ((k, v) in n.attrs) {
                start.putInt(-1).putInt(idx(k)).putInt(idx(v))
                start.putShort(8).put(0).put(0x03).putInt(idx(v))
            }
            body.write(start.array())
            n.text?.let { t ->
                val c = le(28)
                c.putShort(0x0104).putShort(16).putInt(28).putInt(ln).putInt(-1)
                c.putInt(idx(t)).putShort(8).put(0).put(0x03).putInt(0)
                body.write(c.array())
            }
            n.children.forEach(::element)
            val end = le(24)
            end.putShort(0x0103).putShort(16).putInt(24).putInt(line++).putInt(-1).putInt(-1).putInt(idx(n.name))
            body.write(end.array())
        }
        element(root)

        // String-Pool (UTF-8)
        val data = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        for ((s, i) in strings) {
            offsets[i] = data.size()
            val b = s.toByteArray(Charsets.UTF_8)
            fun len(n: Int) { if (n > 0x7F) { data.write(0x80 or (n shr 8)); data.write(n and 0xFF) } else data.write(n) }
            len(s.length); len(b.size); data.write(b); data.write(0)
        }
        while (data.size() % 4 != 0) data.write(0)
        val headerSize = 28
        val stringsStart = headerSize + 4 * strings.size
        val poolSize = stringsStart + data.size()
        val pool = le(stringsStart)
        pool.putShort(0x0001).putShort(headerSize.toShort()).putInt(poolSize)
        pool.putInt(strings.size).putInt(0).putInt(1 shl 8).putInt(stringsStart).putInt(0)
        offsets.forEach { pool.putInt(it) }

        val total = 8 + poolSize + body.size()
        val out = ByteArrayOutputStream(total)
        out.write(le(8).putShort(0x0003).putShort(8).putInt(total).array())
        out.write(pool.array()); out.write(data.toByteArray()); out.write(body.toByteArray())
        return out.toByteArray()
    }
}
