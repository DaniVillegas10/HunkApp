package com.hunk.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.view.KeyEvent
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
    private val scope: CoroutineScope
) {
    val callActive = MutableStateFlow(false)
    val missed = MutableStateFlow(store.missedCalls)
    val unread = MutableStateFlow(0)

    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var who = "Unknown"
    private var wasRinging = false
    private var answered = false
    private var ringJob: Job? = null
    private var activeJob: Job? = null
    private var lastUnreadSent = -1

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
        // Al conectar, enviar el estado actual de mensajes
        scope.launch {
            ble.conn.collect { c ->
                if (c == Conn.READY) { lastUnreadSent = -1; pushUnread() } else lastUnreadSent = -1
            }
        }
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

    private fun handle(state: String, number: String?) {
        if (!store.forwardCalls) return
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                wasRinging = true
                if (!number.isNullOrBlank()) who = contactName(number) ?: number
                if (ringJob?.isActive != true) {
                    ringJob = scope.launch {
                        while (isActive) { ble.send(Cluster.incoming(who), "call"); delay(1000) }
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
                if (wasRinging && !answered) {
                    store.missedCalls = (store.missedCalls + 1).coerceAtMost(99)
                    missed.value = store.missedCalls
                    ble.send(Cluster.noCall(), "call")
                    ble.send(Cluster.missed(missed.value), "missed")
                } else if (wasCall) ble.send(Cluster.noCall(), "call")
                wasRinging = false; answered = false; callActive.value = false; who = "Unknown"
            }
        }
    }

    private fun volChar(): Char {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
        return Cluster.volChar(audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL) * 100 / max)
    }

    fun resetMissed() {
        store.missedCalls = 0
        missed.value = 0
        ble.send(Cluster.missed(0), "missed")
    }

    // ---------- Mensajes ----------
    fun setUnread(n: Int) {
        unread.value = n
        pushUnread()
    }

    private fun pushUnread() {
        val n = unread.value
        if (!store.forwardMessages || n == lastUnreadSent) return
        if (n == 0 && lastUnreadSent == -1) return   // no mandar "0 mensajes" al conectar
        if (ble.send(Cluster.unread(n), "unread")) lastUnreadSent = n
    }

    // ---------- Botones del manubrio ----------
    private fun key(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun onBike(data: ByteArray) {
        if (!store.handlebar || data.size < 3) return
        val tm = app.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val canTelecom = has(Manifest.permission.ANSWER_PHONE_CALLS)
        try {
            when (data[2].toInt() and 0xFF) {
                10 -> if (canTelecom) tm.acceptRingingCall()
                15 -> if (canTelecom && callActive.value) tm.endCall()
                35 -> key(if (audio.isMusicActive) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY)
                '('.code -> key(KeyEvent.KEYCODE_MEDIA_NEXT)
                '-'.code -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                '7'.code -> audio.adjustStreamVolume(AudioManager.STREAM_VOICE_CALL, AudioManager.ADJUST_RAISE, 0)
                '<'.code -> audio.adjustStreamVolume(AudioManager.STREAM_VOICE_CALL, AudioManager.ADJUST_LOWER, 0)
                'A'.code -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                'F'.code -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                '2'.code -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
            }
        } catch (e: SecurityException) { }
    }
}
