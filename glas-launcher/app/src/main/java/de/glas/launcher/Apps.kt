package de.glas.launcher

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.view.View
import android.widget.Toast
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Executors

class AppInfo(
    val key: String, val label: String, val pkg: String, val component: ComponentName, val user: UserHandle,
    val icon: Bitmap, val category: Int, val installed: Long, val system: Boolean,
)

/** Alle startbaren Apps (inkl. Arbeitsprofil/Secure Folder), Symbole, Nutzung, Benachrichtigungs-Zähler. */
object Apps {
    lateinit var ctx: Context
    private lateinit var la: LauncherApps
    private lateinit var um: UserManager
    private val main = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    private val iconCache = HashMap<String, Bitmap>()
    private val prefs by lazy { ctx.getSharedPreferences("usage", Context.MODE_PRIVATE) }

    @Volatile var list: List<AppInfo> = emptyList(); private set
    @Volatile var map: Map<String, AppInfo> = emptyMap(); private set
    var loaded = false; private set
    val listeners = mutableListOf<() -> Unit>()
    val badgeListeners = mutableListOf<() -> Unit>()
    var badges: Map<String, Int> = emptyMap(); private set
    val iconPx get() = 72.dp

    fun init(c: Context) {
        ctx = c.applicationContext
        la = ctx.getSystemService(LauncherApps::class.java)
        um = ctx.getSystemService(UserManager::class.java)
        la.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(p: String, u: UserHandle) = changed(p)
            override fun onPackageAdded(p: String, u: UserHandle) = changed(p)
            override fun onPackageChanged(p: String, u: UserHandle) = changed(p)
            override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = p.forEach { changed(it) }
            override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = p.forEach { changed(it) }
        }, main)
        reload()
    }

    private fun changed(pkg: String) {
        synchronized(iconCache) { iconCache.keys.removeAll { it.startsWith("$pkg/") } }
        reload()
    }

    /** Symbol-Stil geändert: alle Symbole neu zeichnen. */
    fun restyle() { synchronized(iconCache) { iconCache.clear() }; reload() }

    fun reload() = exec.execute {
        val l = load()
        main.post {
            list = l; map = l.associateBy { it.key }; loaded = true
            listeners.toList().forEach { it() }
        }
    }

    fun keyOf(info: LauncherActivityInfo) =
        info.componentName.flattenToShortString() + "#" + um.getSerialNumberForUser(info.user)

    private fun load(): List<AppInfo> {
        val out = ArrayList<AppInfo>()
        val me = Process.myUserHandle()
        for (user in la.profiles) {
            for (info in la.getActivityList(null, user)) {
                if (info.componentName.packageName == ctx.packageName &&
                    info.componentName.className == LauncherActivity::class.java.name) continue
                val key = keyOf(info)
                val icon = synchronized(iconCache) { iconCache[key] } ?: run {
                    var d = info.getIcon(0)
                    if (user != me) d = ctx.packageManager.getUserBadgedIcon(d, user)
                    IconFactory.render(d, iconPx, Look.iconStyle, Look.tint).also { synchronized(iconCache) { iconCache[key] = it } }
                }
                val ai = info.applicationInfo
                out += AppInfo(key, info.label.toString().trim(), info.componentName.packageName, info.componentName, user,
                    icon, ai.category, info.firstInstallTime, ai.flags and ApplicationInfo.FLAG_SYSTEM != 0)
            }
        }
        val col = Collator.getInstance(Locale.GERMANY)
        return out.sortedWith { a, b -> col.compare(a.label, b.label) }
    }

    operator fun get(key: String) = map[key]

    /** Nur für Tests: Beispiel-Apps einsetzen. */
    internal fun injectForTest(apps: List<AppInfo>) { list = apps; map = apps.associateBy { it.key } }

    // ---------- Starten ----------
    fun launch(key: String, from: View?) {
        val a = map[key] ?: return
        val r = Rect()
        val opts = from?.let {
            it.getGlobalVisibleRect(r)
            ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle()
        }
        try {
            la.startMainActivity(a.component, a.user, if (from != null) r else null, opts)
            used(key)
        } catch (e: Exception) {
            Toast.makeText(ctx, "„${a.label}“ lässt sich nicht öffnen.", Toast.LENGTH_SHORT).show()
        }
    }

    fun appInfo(key: String) {
        val a = map[key] ?: return
        try { la.startAppDetailsActivity(a.component, a.user, null, null) } catch (_: Exception) {}
    }

    fun uninstall(key: String) {
        val a = map[key] ?: return
        ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}"))
            .putExtra(Intent.EXTRA_USER, a.user).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---------- Schnellaktionen (App-Shortcuts) – nur wenn Glas der Standard-Launcher ist ----------
    fun shortcuts(key: String): List<ShortcutInfo> {
        val a = map[key] ?: return emptyList()
        return try {
            if (!la.hasShortcutHostPermission()) return emptyList()
            val q = LauncherApps.ShortcutQuery().setPackage(a.pkg).setActivity(a.component).setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST)
            (la.getShortcuts(q, a.user) ?: emptyList()).sortedBy { it.rank }.take(4)
        } catch (e: Exception) { emptyList() }
    }

    fun shortcutIcon(si: ShortcutInfo) = try { la.getShortcutIconDrawable(si, 0) } catch (e: Exception) { null }

    fun startShortcut(si: ShortcutInfo) {
        try { la.startShortcut(si, null, null) } catch (e: Exception) {
            Toast.makeText(ctx, "Aktion nicht verfügbar.", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- Nutzung (für Vorschläge) ----------
    private fun used(key: String) {
        prefs.edit().putInt("n:$key", prefs.getInt("n:$key", 0) + 1).putLong("t:$key", System.currentTimeMillis()).apply()
    }

    fun suggestions(n: Int): List<AppInfo> {
        val now = System.currentTimeMillis()
        val scored = list.map { a ->
            val cnt = prefs.getInt("n:${a.key}", 0)
            val age = (now - prefs.getLong("t:${a.key}", 0)) / 3_600_000.0
            a to cnt / (1 + age / 24)
        }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
        return (scored + list.filter { it !in scored }.sortedByDescending { it.installed }).take(n)
    }

    // ---------- Kennzeichen (Benachrichtigungen) ----------
    fun setBadges(b: Map<String, Int>) = main.post {
        badges = b
        badgeListeners.toList().forEach { it() }
    }

    fun badge(key: String): Int = map[key]?.let { badges[it.pkg] } ?: 0
}
