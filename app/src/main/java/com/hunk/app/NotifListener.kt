package com.hunk.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Cuenta los mensajes sin leer (SMS, WhatsApp, etc.) para mostrarlos en el tablero. */
class NotifListener : NotificationListenerService() {

    override fun onListenerConnected() {
        recount()
        HunkApp.instance.music.start()   // ya hay acceso: empezar a leer Spotify, etc.
    }
    override fun onNotificationPosted(sbn: StatusBarNotification) { recount() }
    override fun onNotificationRemoved(sbn: StatusBarNotification) { recount() }

    private fun recount() {
        val n = try {
            activeNotifications.count {
                val n = it.notification
                n.category == Notification.CATEGORY_MESSAGE &&
                        n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                        !it.isOngoing
            }
        } catch (e: Exception) { 0 }
        HunkApp.instance.phone.setUnread(n)
    }
}
