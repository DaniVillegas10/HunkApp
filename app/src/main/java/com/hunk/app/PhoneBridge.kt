package com.hunk.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Puente teléfono <-> tablero: llamadas entrantes/activas/perdidas y mensajes sin leer hacia la moto,
 * y los botones del manubrio (contestar, colgar, música, volumen) hacia el teléfono.
 */
class PhoneBridge(
    private val app: Context,
    private val ble: BleController,
    private val store: Store,
    private val music: MusicBridge,
    private val scope: CoroutineScope
) {
    val callActive = MutableStateFlow(false)
    val missed = MutableStateFlow(store.missedCalls)
    val unread = MutableStateFlow(0)
    /** Último botón del manubrio recibido (para descubrir qué botón hace qué). */
    val lastBikeEvent = MutableStateFlow<String?>(null)

    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var who = "Unknown"
    private var wasRinging = false
    private var answered = false
    private var ringJob: Job? = null
    private var activeJob: Job? = null
    private var lastUnreadSent = -1
    private var lastMissedSent = -1

    private fun has(p: String) = ContextCompat.checkSelfPermission(app, p) == PackageManager.PERMISSION_GRANTED

    private val receiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, i: Intent) {
            val state = i.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
            handle(state, i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER))
        }
    }

    init {
        ContextCompat.registerReceiver(
            app, receiver, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED
        )
        scope.launch { ble.incoming.collect { onBike(it) } }
        // Al conectar: solo se manda lo que de verdad hay (mensajes o perdidas > 0). Mandar "0" hace que
        // algunos tableros muestren el icono aunque no haya nada.
        scope.launch {
            ble.conn.collect { c ->
                lastUnreadSent = -1; lastMissedSent = -1
                if (c == Conn.READY) {
                    pushUnread(); syncMissed()
                    launch { delay(2000); lastUnreadSent = -1; lastMissedSent = -1; pushUnread(); syncMissed() }
                }
            }
        }
        // Llamadas perdidas = las del registro del teléfono (se actualiza solo al revisarlas).
        try {
            app.contentResolver.registerContentObserver(
                CallLog.Calls.CONTENT_URI, true,
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) { syncMissed() }
                }
            )
        } catch (e: SecurityException) { }
    }

    // ---------- Llamadas ----------
    private fun contactName(number: String): String? {
        if (!has(Manifest.permission.READ_CONTACTS)) return null
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            app.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: Exception) { null }
    }

    private fun ringPacket(name: String = who) = if (store.clusterMusic) Cluster.incomingMusic(name) else Cluster.incoming(name)

    private fun handle(state: String, number: String?) {
        if (!store.forwardCalls) return
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                wasRinging = true
                if (!number.isNullOrBlank()) who = contactName(number) ?: number
                if (ringJob?.isActive != true) {
                    ringJob = scope.launch {
                        while (isActive) { ble.send(ringPacket(), "call"); delay(1000) }
                    }
                }
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                ringJob?.cancel()
                answered = wasRinging
                callActive.value = true
                val outgoing = !wasRinging
                activeJob?.cancel()
                activeJob = scope.launch {
                    var sec = 0
                    while (isActive) {
                        ble.send(Cluster.callActive(who, outgoing, sec, volChar()), "call")
                        delay(1000); sec++
                    }
                }
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                ringJob?.cancel(); activeJob?.cancel()
                val wasCall = wasRinging || callActive.value
                val wasMissed = wasRinging && !answered
                wasRinging = false; answered = false; callActive.value = false; who = "Unknown"
                if (wasCall) ble.send(Cluster.noCall(), "call")
                if (wasMissed) {
                    if (!has(Manifest.permission.READ_CALL_LOG)) {
                        // Sin acceso al registro: contamos nosotros
                        store.missedCalls = (store.missedCalls + 1).coerceAtMost(99)
                        syncMissed(force = true)
                    } else scope.launch { delay(1500); syncMissed(force = true) }
                }
                // Reanudar música en el tablero tras la llamada
                restoreScreen()
            }
        }
    }

    // ---------- Llamadas por aplicación (WhatsApp, Telegram, etc.) ----------
    private var voip = false
    /** Estado de la llamada por app: 0 = terminó, 1 = timbrando, 2 = en curso. */
    fun voipCall(state: Int, name: String) {
        if (!store.forwardCalls) return
        val telephonyBusy = !voip && (wasRinging || callActive.value)
        if (telephonyBusy) return                         // ya hay una llamada normal en el tablero
        when (state) {
            1 -> {
                voip = true; wasRinging = true; answered = false
                who = name.ifBlank { "WhatsApp" }
                activeJob?.cancel()
                if (ringJob?.isActive != true) {
                    ringJob = scope.launch { while (isActive) { ble.send(ringPacket(), "call"); delay(1000) } }
                }
            }
            2 -> {
                if (!voip) { voip = true; who = name.ifBlank { "WhatsApp" } }
                ringJob?.cancel()
                answered = true; callActive.value = true
                if (activeJob?.isActive != true) {
                    activeJob = scope.launch {
                        var sec = 0
                        while (isActive) {
                            ble.send(Cluster.callActive(who, false, sec, volChar()), "call")
                            delay(1000); sec++
                        }
                    }
                }
            }
            else -> {
                if (!voip) return
                ringJob?.cancel(); activeJob?.cancel()
                voip = false; wasRinging = false; answered = false; callActive.value = false; who = "Unknown"
                ble.send(Cluster.noCall(), "call")
                restoreScreen()
            }
        }
    }

    private fun volChar(): Char {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
        return Cluster.volChar(audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL) * 100 / max)
    }

    // ---------- Llamadas perdidas ----------
    /** Perdidas sin revisar desde la última limpieza (registro del teléfono si hay permiso). */
    private fun currentMissed(): Int {
        if (!has(Manifest.permission.READ_CALL_LOG)) return store.missedCalls
        return try {
            app.contentResolver.query(
                CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls._ID),
                "${CallLog.Calls.TYPE}=? AND ${CallLog.Calls.NEW}=1 AND ${CallLog.Calls.DATE}>?",
                arrayOf(CallLog.Calls.MISSED_TYPE.toString(), store.missedClearedAt.toString()), null
            )?.use { it.count } ?: store.missedCalls
        } catch (e: Exception) { store.missedCalls }
    }

    fun syncMissed(force: Boolean = false) {
        val n = currentMissed().coerceIn(0, 99)
        missed.value = n
        if (n == lastMissedSent) return
        // Con 0 solo se manda si antes se había mostrado un número (para borrar el icono).
        if (n == 0 && lastMissedSent <= 0) return
        if (ble.send(Cluster.missed(n), "missed")) lastMissedSent = n
    }

    /** Pone en cero el contador y limpia el icono en el tablero. */
    fun resetMissed() {
        store.missedCalls = 0
        store.missedClearedAt = System.currentTimeMillis()
        syncMissed()
    }

    /** Limpia llamada, perdidas y mensajes en el tablero (no toca la navegación). */
    fun clearCluster() {
        resetMissed()
        ble.send(Cluster.noCall(), "call")
        if (lastUnreadSent > 0) { ble.send(Cluster.unread(0), "unread"); lastUnreadSent = 0 }
        restoreScreen()
    }

    // ---------- Avisos temporales y regreso de pantalla ----------
    private var alertUntil = 0L
    private var restoreJob: Job? = null
    fun alertActive() = android.os.SystemClock.elapsedRealtime() < alertUntil

    /** Vuelve a mostrar en el tablero la pantalla que había (navegación o música). */
    fun restoreScreen() {
        scope.launch {
            delay(600)
            HunkApp.instance.nav.resend()
            music.push(true)
        }
    }

    private var lastAlertSig = ""
    private var lastAlertAt = 0L

    /** Llegó un mensaje (WhatsApp, SMS…): lo muestra en el tablero unos segundos y luego regresa la pantalla. */
    fun messageAlert(from: String, text: String) {
        if (!store.forwardMessages || callActive.value) return
        val sig = "$from|$text"
        val now = android.os.SystemClock.elapsedRealtime()
        if (sig == lastAlertSig && now - lastAlertAt < 3000) return
        lastAlertSig = sig; lastAlertAt = now
        startAlert()
        val label = from.ifBlank { "Mensaje" }
        when (store.messageMode) {
            1 -> music.showAlert(label, text, store.alertSeconds)
            2 -> screenAlert(label, text)
        }
    }

    private var alertJob: Job? = null

    /** Aviso con la pantalla de llamada (sale sobre cualquier pantalla); al terminar se restaura la anterior. */
    private fun screenAlert(from: String, text: String) {
        alertJob?.cancel()
        val full = if (text.isBlank()) from else "$from: $text"
        alertJob = scope.launch {
            val end = android.os.SystemClock.elapsedRealtime() + store.alertSeconds * 1000L
            var t = 0
            while (android.os.SystemClock.elapsedRealtime() < end) {
                if (wasRinging || callActive.value) return@launch      // una llamada real manda
                ble.send(ringPacket(music.window(full, t, 17)), "call")
                t++; delay(500)
            }
            ble.send(Cluster.noCall(), "call")
            restoreScreen()
        }
    }

    private fun startAlert() {
        val ms = store.alertSeconds * 1000L
        alertUntil = android.os.SystemClock.elapsedRealtime() + ms
        restoreJob?.cancel()
        restoreJob = scope.launch { delay(ms + 200); restoreScreen() }
    }

    // ---------- Mensajes ----------
    fun setUnread(n: Int) {
        val more = n > unread.value
        unread.value = n
        if (more && store.forwardMessages && !callActive.value) startAlert()
        pushUnread()
    }

    private fun pushUnread() {
        val n = unread.value
        if (!store.forwardMessages || n == lastUnreadSent) return
        if (n == 0 && lastUnreadSent == -1) return   // no mandar "0 mensajes" al conectar
        if (ble.send(Cluster.unread(n), "unread")) lastUnreadSent = n
    }

    // ---------- Botones del manubrio ----------
    private var lastCircle = 0L
    private fun report(text: String) { lastBikeEvent.value = text }

    /** Contesta con varios métodos porque algunos teléfonos ignoran acceptRingingCall. */
    private fun answerCall(tm: TelecomManager, canTelecom: Boolean) {
        if (voip) { NotifListener.pressCallAction(true); return }
        if (canTelecom) try { tm.acceptRingingCall() } catch (e: Exception) { }
        scope.launch {
            delay(600)
            if (wasRinging && !callActive.value) NotifListener.pressCallAction(true)   // botón "Contestar" de la notificación
            delay(600)
            if (wasRinging && !callActive.value) {                                      // como el botón de unos audífonos
                audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_HEADSETHOOK))
                audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_HEADSETHOOK))
            }
        }
    }

    private fun onBike(data: ByteArray) {
        if (data.size < 3) return
        val code = data[2].toInt() and 0xFF
        val tm = app.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val canTelecom = has(Manifest.permission.ANSWER_PHONE_CALLS)
        if (!store.handlebar) { report("Botón recibido (código $code), control desactivado"); return }
        try {
            when (code) {
                10 -> {
                    // Doble toque sin llamada = modo volumen temporal
                    val now = android.os.SystemClock.elapsedRealtime()
                    val dbl = now - lastCircle < 700
                    lastCircle = now
                    if (dbl && !wasRinging && !callActive.value) {
                        lastCircle = 0
                        if (music.volumeMode.value) { report("Modo volumen terminado"); music.exitVolumeMode() }
                        else { report("Modo volumen: siguiente = subir, anterior = bajar"); music.touchVolumeMode() }
                    } else { report("Contestar llamada (código 10)"); answerCall(tm, canTelecom) }
                }
                15 -> {
                    report("Colgar llamada (código 15)")
                    if (voip) NotifListener.pressCallAction(false) else if (canTelecom) tm.endCall()
                }
                35 -> { report("Reproducir / pausar"); music.playPause() }
                '('.code -> {
                    if (music.volumeMode.value) { report("Subir volumen"); music.volumeUp(); music.touchVolumeMode() }
                    else { report("Siguiente canción"); music.next() }
                }
                '-'.code -> {
                    if (music.volumeMode.value) { report("Bajar volumen"); music.volumeDown(); music.touchVolumeMode() }
                    else { report("Canción anterior"); music.previous() }
                }
                '7'.code -> { report("Subir volumen de llamada"); audio.adjustStreamVolume(AudioManager.STREAM_VOICE_CALL, AudioManager.ADJUST_RAISE, 0) }
                '<'.code -> { report("Bajar volumen de llamada"); audio.adjustStreamVolume(AudioManager.STREAM_VOICE_CALL, AudioManager.ADJUST_LOWER, 0) }
                'A'.code -> { report("Subir volumen"); music.volumeUp() }
                'F'.code -> { report("Bajar volumen"); music.volumeDown() }
                '2'.code -> { report("Silenciar / activar sonido"); music.toggleMute() }
                else -> report("Botón desconocido (código $code)")
            }
        } catch (e: SecurityException) { }
    }
}
