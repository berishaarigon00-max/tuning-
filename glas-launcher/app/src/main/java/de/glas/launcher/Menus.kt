package de.glas.launcher

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow

/** Kontextmenü (lang drücken) mit Schnellaktionen, Entfernen-Dialog, Unschärfe dahinter. */
class Menus(private val l: LauncherActivity) {
    private var popup: PopupWindow? = null
    private var lifted: View? = null
    private var dim: View? = null

    class Entry(val label: String, val glyph: String? = null, val icon: Drawable? = null,
                val red: Boolean = false, val action: () -> Unit)

    fun blurHome(on: Boolean) {
        l.homeContent.setRenderEffect(if (on) RenderEffect.createBlurEffect(22f.dp, 22f.dp, Shader.TileMode.CLAMP) else null)
        if (on && dim == null) {
            dim = View(l).apply { setBackgroundColor(0x33000000) }
            l.root.addView(dim, 1, Ui.flp(-1, -1))
        } else if (!on) { dim?.let { l.root.removeView(it) }; dim = null }
    }

    fun showFor(v: IconView) {
        val entries = mutableListOf<Entry>()
        val item = v.item
        if (item is AppItem) {
            Apps.shortcuts(item.key).forEach { si ->
                entries += Entry(si.shortLabel?.toString() ?: "", icon = Apps.shortcutIcon(si)) { Apps.startShortcut(si) }
            }
        }
        when {
            v.place == IconView.Place.LIBRARY && item is AppItem -> {
                if (!l.layout.onHome(item.key)) entries += Entry("Zum Home-Bildschirm", "add") { l.addToHome(item.key) }
                entries += Entry("App-Info", "info") { Apps.appInfo(item.key) }
                if (Apps[item.key]?.system == false) entries += Entry("App löschen", "trash", red = true) { Apps.uninstall(item.key) }
            }
            item is FolderItem -> {
                entries += Entry("Umbenennen", "pencil") { rename(item) }
                entries += Entry("Home-Bildschirm bearbeiten", "grid") { l.setEdit(true) }
                entries += Entry("Ordner auflösen", "remove", red = true) { l.removeItem(item, keepAppsOnHome = true) }
            }
            item is AppItem -> {
                entries += Entry("Home-Bildschirm bearbeiten", "grid") { l.setEdit(true) }
                entries += Entry("App-Info", "info") { Apps.appInfo(item.key) }
                entries += Entry("App entfernen", "remove", red = true) { askRemove(v) }
            }
        }
        show(v, entries)
    }

    fun show(anchor: IconView, entries: List<Entry>) {
        dismiss()
        blurHome(true)
        // Symbol scharf über der Unschärfe anzeigen
        val loc = IntArray(2); anchor.getLocationOnScreen(loc)
        val ix = loc[0] + anchor.iconLeft; val iy = loc[1] + anchor.iconTop
        lifted = ImageView(l).apply {
            setImageBitmap(anchor.iconBitmap()); translationX = ix; translationY = iy
            scaleX = 1.06f; scaleY = 1.06f; elevation = 8f.dp
        }
        l.root.addView(lifted, Ui.flp(anchor.iconSize, anchor.iconSize))

        val box = Ui.vbox(l).apply { background = Ui.round(16f.dp, Ui.PANEL); clipToOutline = true }
        entries.forEachIndexed { i, e ->
            if (i > 0) box.addView(View(l).apply { setBackgroundColor(0x22FFFFFF) }, Ui.llp(-1, 1))
            val row = Ui.hbox(l).apply { setPadding(16.dp, 0, 14.dp, 0); minimumHeight = 46.dp; isClickable = true
                background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, ColorDrawable(Color.WHITE)) }
            val col = if (e.red) Ui.RED else Color.WHITE
            row.addView(Ui.text(l, e.label, 16f, col).apply { maxLines = 1 }, Ui.llp(0, -2, 1f))
            when {
                e.icon != null -> row.addView(ImageView(l).apply { setImageDrawable(e.icon) }, Ui.llp(22.dp, 22.dp))
                e.glyph != null -> row.addView(GlyphView(l, e.glyph, col), Ui.llp(20.dp, 20.dp))
            }
            row.setOnClickListener { dismiss(); e.action() }
            box.addView(row, Ui.llp(-1, -2))
        }
        val w = 250.dp
        box.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val h = box.measuredHeight
        val p = PopupWindow(box, w, h, true).apply {
            setBackgroundDrawable(ColorDrawable(0)); elevation = 16f.dp; isOutsideTouchable = true
            animationStyle = android.R.style.Animation_Dialog
            setOnDismissListener { cleanup() }
        }
        val x = (ix + anchor.iconSize / 2 - w / 2).toInt().coerceIn(12.dp, l.root.width - w - 12.dp)
        val below = iy + anchor.iconSize + 12.dp
        val y = if (below + h < l.root.height - 40.dp) below.toInt() else (iy - h - 12.dp).toInt()
        p.showAtLocation(l.root, Gravity.TOP or Gravity.START, x, y)
        popup = p
    }

    private fun cleanup() {
        lifted?.let { l.root.removeView(it) }; lifted = null
        blurHome(l.folderOpen)
        popup = null
    }

    fun dismiss() { popup?.dismiss(); popup = null }

    fun askRemove(v: IconView) {
        when (val it = v.item) {
            is FolderItem -> l.removeItem(it, keepAppsOnHome = false)
            is AppItem -> {
                val a = Apps[it.key] ?: return
                val b = AlertDialog.Builder(l, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("„${a.label}“ entfernen?")
                    .setMessage("Vom Home-Bildschirm entfernen behält die App in der App-Mediathek.")
                    .setNeutralButton("Abbrechen", null)
                    .setNegativeButton("Vom Home-Bildschirm entfernen") { _, _ ->
                        val f = v.folder
                        if (f != null) { f.apps.remove(it.key); l.layout.clean(l.cap, true); l.refreshHome(true); l.save(); l.refreshFolder() }
                        else l.removeItem(it, keepAppsOnHome = false)
                    }
                if (!a.system) b.setPositiveButton("App löschen") { _, _ -> Apps.uninstall(it.key) }
                b.show()
            }
        }
    }

    fun rename(f: FolderItem) {
        val input = EditText(l).apply { setText(f.name); setSelection(f.name.length); setSingleLine() }
        val wrap = LinearLayout(l).apply { setPadding(24.dp, 8.dp, 24.dp, 0); addView(input, ViewGroup.LayoutParams(-1, -2)) }
        AlertDialog.Builder(l, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Ordner umbenennen").setView(wrap)
            .setPositiveButton("Fertig") { _, _ -> f.name = input.text.toString().trim().ifEmpty { "Ordner" }; l.save(); l.refreshHome(false); l.refreshFolder() }
            .setNegativeButton("Abbrechen", null).show()
    }
}
