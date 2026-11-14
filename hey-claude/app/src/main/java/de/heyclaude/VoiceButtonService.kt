package de.heyclaude

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Optionale Bedienungshilfe: Tippt nach "Hey Claude" automatisch auf den Sprachmodus-Knopf
 * in der Claude-App. Ist nur wenige Sekunden nach dem Aktivierungswort aktiv und
 * beobachtet ausschließlich die Claude-App (siehe res/xml/accessibility.xml).
 */
class VoiceButtonService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (SystemClock.elapsedRealtime() > armedUntil) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != ClaudeLauncher.CLAUDE_PACKAGE) return
        val labels = Prefs(this).voiceButtonLabels.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val node = find(root, labels) ?: return
        if (click(node)) {
            Log.i("HeyClaude", "Sprachmodus-Knopf angetippt: ${describe(node)}")
            armedUntil = 0
        }
    }

    /** Sucht nach Labels in Reihenfolge der Liste (genauere zuerst). */
    private fun find(root: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        val all = mutableListOf<AccessibilityNodeInfo>()
        collect(root, all, 0)
        for (label in labels) {
            all.firstOrNull { describe(it).lowercase().let { d -> d == label || d.startsWith("$label ") || d.contains(label) } }
                ?.let { return it }
        }
        return null
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (depth > 40) return
        if (n.isVisibleToUser && describe(n).isNotBlank()) out += n
        for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, out, depth + 1) }
    }

    private fun describe(n: AccessibilityNodeInfo) = (n.contentDescription ?: n.text ?: "").toString()

    private fun click(start: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = start
        while (n != null) {
            if (n.isClickable) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            n = n.parent
        }
        return false
    }

    override fun onInterrupt() {}

    companion object {
        @Volatile private var armedUntil = 0L

        fun arm() {
            armedUntil = SystemClock.elapsedRealtime() + 8000
        }
    }
}
