package de.glas.launcher

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Zählt Benachrichtigungen pro App (rote Kennzeichen) und erlaubt die Musiksteuerung im Kontrollzentrum. */
class BadgeService : NotificationListenerService() {
    override fun onListenerConnected() { connected = true; update() }
    override fun onListenerDisconnected() { connected = false; Apps.setBadges(emptyMap()) }
    override fun onNotificationPosted(sbn: StatusBarNotification?) = update()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = update()

    private fun update() {
        val counts = HashMap<String, Int>()
        val list = try { activeNotifications } catch (e: Exception) { null } ?: return
        for (sbn in list) {
            val n = sbn.notification
            if (!sbn.isClearable || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            counts[sbn.packageName] = (counts[sbn.packageName] ?: 0) + maxOf(1, minOf(n.number, 99))
        }
        Apps.setBadges(counts)
    }

    companion object { var connected = false }
}
