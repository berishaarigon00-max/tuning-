package de.glas.launcher

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Zählt Benachrichtigungen (rote Kennzeichen), liefert sie ans Mitteilungsfeld und erlaubt die Musiksteuerung. */
open class BadgeService : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())

    override fun onListenerConnected() { connected = true; instance = this; update() }
    override fun onListenerDisconnected() { connected = false; instance = null; Apps.setBadges(emptyMap()); notifyChanged() }
    override fun onNotificationPosted(sbn: StatusBarNotification?) = update()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = update()
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    private fun update() {
        val counts = HashMap<String, Int>()
        val list = try { activeNotifications } catch (e: Exception) { null } ?: return
        for (sbn in list) {
            val n = sbn.notification
            if (!sbn.isClearable || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            counts[sbn.packageName] = (counts[sbn.packageName] ?: 0) + maxOf(1, minOf(n.number, 99))
        }
        Apps.setBadges(counts)
        notifyChanged()
    }

    private fun notifyChanged() = main.post { listeners.toList().forEach { it() } }

    /** Mitteilungen, wie sie im Mitteilungsfeld erscheinen (ohne Daueranzeigen und Gruppen-Zusammenfassungen). */
    fun visible(): List<StatusBarNotification> {
        val list = try { activeNotifications } catch (e: Exception) { null } ?: return emptyList()
        return list.filter { s ->
            val n = s.notification
            n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                n.flags and Notification.FLAG_FOREGROUND_SERVICE == 0 &&
                (s.isClearable || n.category == Notification.CATEGORY_CALL || n.category == Notification.CATEGORY_MISSED_CALL) &&
                (n.extras.getCharSequence(Notification.EXTRA_TITLE) != null || n.extras.getCharSequence(Notification.EXTRA_TEXT) != null)
        }.sortedByDescending { it.postTime }
    }

    fun dismiss(keys: List<String>) = try { cancelNotifications(keys.toTypedArray()) } catch (_: Exception) {}
    fun dismissAll() = try { cancelAllNotifications() } catch (_: Exception) {}

    companion object {
        var connected = false
        var instance: BadgeService? = null
        val listeners = mutableListOf<() -> Unit>()
    }
}
