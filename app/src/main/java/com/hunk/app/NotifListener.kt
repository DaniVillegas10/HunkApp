package com.hunk.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Lee las notificaciones: cuenta los mensajes sin leer (SMS, WhatsApp, etc.) y detecta las llamadas
 * de WhatsApp y apps parecidas para mostrarlas en el tablero.
 */
class NotifListener : NotificationListenerService() {

    companion object {
        /** Apps de llamadas por internet que se reflejan en el tablero. */
        private val VOIP = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms",
            "com.facebook.orca", "com.google.android.apps.tachyon", "com.skype.raider", "us.zoom.videomeetings"
        )
        private val MISSED = Regex("perdid|missed|no contest", RegexOption.IGNORE_CASE)
        private val ANSWER = Regex("answer|accept|contest|acept|respond|atender", RegexOption.IGNORE_CASE)
        private val DECLINE = Regex("decline|reject|hang|end|rechaz|colg|termin|cancel", RegexOption.IGNORE_CASE)

        private val MSG_APPS = setOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms", "com.facebook.orca")
        private fun isMsg(n: Notification, pkg: String) =
            n.category == Notification.CATEGORY_MESSAGE || (n.category == null && pkg in MSG_APPS)

        @Volatile private var callNotif: StatusBarNotification? = null
        @Volatile private var dialerNotif: StatusBarNotification? = null

        /**
         * Pulsa "Contestar" o "Colgar" en la notificación de la llamada (botones del manubrio).
         * Devuelve qué método usó, o null si no encontró nada que pulsar.
         */
        fun pressCallAction(answer: Boolean): String? {
            val n = (callNotif ?: dialerNotif)?.notification ?: return null
            val actions = n.actions.orEmpty()
            val re = if (answer) ANSWER else DECLINE
            val other = if (answer) DECLINE else ANSWER
            // 1) botón cuyo texto dice contestar / rechazar
            var pi = actions.firstOrNull { re.containsMatchIn(it.title ?: "") }?.actionIntent
            var how = "botón de la notificación"
            // 2) estilo "llamada" de Android 12+: trae los intents en los extras
            if (pi == null) {
                pi = try {
                    @Suppress("DEPRECATION")
                    n.extras.getParcelable<android.app.PendingIntent>(if (answer) "android.answerIntent" else "android.declineIntent")
                } catch (e: Exception) { null }
                how = "intent de llamada de la notificación"
            }
            // 3) si hay dos botones y no sé cuál es cuál: el que no es "el otro"
            if (pi == null && actions.size >= 2) {
                val cand = actions.filter { !other.containsMatchIn(it.title ?: "") }
                pi = (if (answer) cand.lastOrNull() else cand.firstOrNull())?.actionIntent
                how = if (answer) "último botón de la notificación" else "primer botón de la notificación"
            }
            if (pi == null) return null
            return try { pi.send(); how } catch (e: Exception) { null }
        }
    }

    override fun onListenerConnected() {
        recount()
        HunkApp.instance.music.start()   // ya hay acceso: empezar a leer Spotify, etc.
        try { activeNotifications.forEach { checkCall(it) } } catch (e: Exception) { }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        checkCall(sbn); checkMessage(sbn); recount()
    }

    private fun checkMessage(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (sbn.packageName == packageName || sbn.isOngoing) return
        if (!isMsg(n, sbn.packageName)) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras
        val from = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        HunkApp.instance.phone.messageAlert(from, text)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.key == dialerNotif?.key) dialerNotif = null
        if (sbn.packageName in VOIP && sbn.key == callNotif?.key) {
            callNotif = null
            HunkApp.instance.phone.voipCall(0, "")
        }
        recount()
    }

    private fun checkCall(sbn: StatusBarNotification) {
        if (sbn.packageName !in VOIP) {
            // Llamada normal: guardar su notificación para poder pulsar "Contestar" desde el manubrio
            val dn = sbn.notification
            if (dn.category == Notification.CATEGORY_CALL && dn.actions?.any { ANSWER.containsMatchIn(it.title ?: "") } == true) dialerNotif = sbn
            return
        }
        val n = sbn.notification
        if (n.category != Notification.CATEGORY_CALL) return
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val name = if (title.contains("whatsapp", true) || title.isBlank()) text else title
        val hasAnswer = n.actions?.any { ANSWER.containsMatchIn(it.title ?: "") } == true
        val chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        when {
            hasAnswer || n.fullScreenIntent != null -> { callNotif = sbn; HunkApp.instance.phone.voipCall(1, name) }
            chrono -> { callNotif = sbn; HunkApp.instance.phone.voipCall(2, name) }
        }
    }

    private fun recount() {
        val n = try {
            activeNotifications.count {
                val n = it.notification
                isMsg(n, it.packageName) &&
                        n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                        !it.isOngoing
            }
        } catch (e: Exception) { 0 }
        HunkApp.instance.phone.setUnread(n)
        HunkApp.instance.phone.setVoipMissed(countVoipMissed())
    }

    /** Llamadas perdidas de WhatsApp y similares: las muestra su notificación ("Llamada perdida"). */
    private fun countVoipMissed(): Int = try {
        val since = HunkApp.instance.store.missedClearedAt
        val countRe = Regex("(\\d+)\\s+\\S*\\s*(llamada|call)", RegexOption.IGNORE_CASE)
        activeNotifications.filter { it.packageName in VOIP && it.postTime > since && !it.isOngoing }.sumOf { sbn ->
            val ex = sbn.notification.extras
            val t = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty() + " " +
                    ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            if (!MISSED.containsMatchIn(t)) 0 else countRe.find(t)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        }
    } catch (e: Exception) { 0 }
}
