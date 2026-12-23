package com.hunk.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

data class MusicInfo(
    val title: String,
    val artist: String,
    val album: String,
    val playing: Boolean,
    val app: String,
    val pkg: String,
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val stamp: Long = 0,
    val speed: Float = 1f
)

/**
 * Lee la sesión multimedia activa (Spotify, YouTube Music, etc.), manda título/artista al tablero
 * y ofrece controles (anterior, play/pausa, siguiente, volumen). Requiere el acceso a notificaciones.
 */
class MusicBridge(
    private val ctx: Context,
    private val ble: BleController,
    private val store: Store,
    private val scope: CoroutineScope,
    private val callActive: () -> Boolean
) {
    val info = MutableStateFlow<MusicInfo?>(null)
    /** Volumen multimedia 0-100. */
    val volume = MutableStateFlow(0)

    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val comp = ComponentName(ctx, NotifListener::class.java)
    private var msm: MediaSessionManager? = null
    private var controller: MediaController? = null
    private var listening = false

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list) }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) { refresh() }
        override fun onPlaybackStateChanged(state: PlaybackState?) { refresh() }
        override fun onSessionDestroyed() { controller = null; info.value = null }
    }

    init {
        readVolume()
        scope.launch { ble.conn.collect { if (it == Conn.READY) push() } }
        // Cada 0,5 s: mueve el título largo y actualiza la barra de progreso y reenvía cada 5 s para que el tablero no lo pierda.
        scope.launch { while (true) { kotlinx.coroutines.delay(500); tick++
                if (volumeMode.value && android.os.SystemClock.elapsedRealtime() >= volumeUntil) exitVolumeMode()
                if (ble.conn.value == Conn.READY) push() } }
    }

    /** Se puede llamar varias veces; requiere acceso a notificaciones concedido. */
    fun start() {
        try {
            val m = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            msm = m
            if (!listening) { m.addOnActiveSessionsChangedListener(sessionsListener, comp); listening = true }
            pick(m.getActiveSessions(comp))
        } catch (e: SecurityException) {
            listening = false
        }
    }

    private fun pick(list: List<MediaController>?) {
        val best = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list?.firstOrNull()
        if (best?.sessionToken == controller?.sessionToken) { refresh(); return }
        try { controller?.unregisterCallback(callback) } catch (e: Exception) { }
        controller = best
        try { best?.registerCallback(callback) } catch (e: Exception) { }
        refresh()
    }

    private fun appLabel(pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) { pkg }

    private fun refresh() {
        val c = controller
        if (c == null) { info.value = null; return }
        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        val ps = c.playbackState
        val dur = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val next = MusicInfo(
            title, artist, album, playing, appLabel(c.packageName), c.packageName,
            dur.coerceAtLeast(0), ps?.position?.coerceAtLeast(0) ?: 0L,
            ps?.lastPositionUpdateTime ?: 0L, ps?.playbackSpeed ?: 1f
        )
        if (next != info.value) { info.value = next; push() }
        readVolume()
    }

    private var tick = 0

    // ---- Modo volumen temporal (doble toque en el botón del manubrio) ----
    val volumeMode = MutableStateFlow(false)
    private var volumeUntil = 0L

    /** Entra al modo volumen, o renueva su tiempo: siguiente = subir, anterior = bajar. Sale solo tras unos segundos. */
    fun touchVolumeMode(seconds: Int = 5) {
        volumeUntil = android.os.SystemClock.elapsedRealtime() + seconds * 1000L
        volumeMode.value = true
        push(true)
    }

    fun exitVolumeMode() {
        if (!volumeMode.value) return
        volumeMode.value = false; volumeUntil = 0L
        HunkApp.instance.phone.restoreScreen()
    }

    private fun volumeBar(pct: Int): String { val n = (pct.coerceIn(0, 100) * 20 + 50) / 100; return "#".repeat(n) + ".".repeat(20 - n) }
    private var lastPkt: ByteArray? = null
    private var sentAt = 0L
    /** Hay un aviso (mensaje) en pantalla: no pisarlo. */
    var alertActive: () -> Boolean = { false }
    /** Hay una ruta en curso: la navegación tiene prioridad en el tablero. */
    var navActive: () -> Boolean = { false }

    // Aviso de mensaje mostrado con la pantalla de música (título = quién, artista = texto)
    private var alertTitle = ""
    private var alertText = ""
    private var alertEnd = 0L
    private var alertTick0 = 0

    /** Muestra un mensaje en el tablero durante [seconds] segundos (luego se restaura la pantalla anterior). */
    fun showAlert(title: String, text: String, seconds: Int) {
        alertTitle = title; alertText = text; alertTick0 = tick
        alertEnd = android.os.SystemClock.elapsedRealtime() + seconds * 1000L
        push(true)
    }

    /** Ventana de 20 caracteres que va y viene sobre un texto largo (efecto marquesina). */
    fun window(s: String, t: Int, w: Int = 20): String {
        val a = Cluster.ascii(s, 150)
        if (a.length <= w) return a
        val steps = (a.length - w + 1) / 2          // 2 caracteres por paso, 2 pasos por segundo
        val hold = 3                                   // pausa corta al inicio y al final
        val cycle = 2 * (hold + steps)
        val ph = t % cycle
        val off = when {
            ph < hold -> 0
            ph < hold + steps -> ph - hold + 1
            ph < 2 * hold + steps -> steps
            else -> steps - (ph - 2 * hold - steps + 1)
        }
        val start = (off * 2).coerceIn(0, a.length - w)
        return a.substring(start, start + w)
    }

    /** Envía al tablero lo que suena (o tu nombre si no suena nada y lo activaste). */
    fun push(force: Boolean = false) {
        if (callActive()) return
        val now = android.os.SystemClock.elapsedRealtime()
        val pkt: ByteArray
        if (now < alertEnd) {
            val t = tick - alertTick0
            // El título lleva "quién: texto" (es lo que se ve dentro de la pantalla de música) y el artista el texto
            val full = if (alertText.isBlank()) alertTitle else "$alertTitle: $alertText"
            pkt = Cluster.music(window(full, t), window(alertText.ifBlank { alertTitle }, t), true, volChar())
        } else if (volumeMode.value && now < volumeUntil) {
            val v = volume.value
            pkt = Cluster.music("VOLUMEN $v%", volumeBar(v), true, volChar())
        } else {
            if (alertActive() || navActive()) return
            val i = info.value
            pkt = when {
                store.forwardMusic && i != null && i.title.isNotBlank() ->
                    Cluster.music(window(i.title, tick), window(i.artist.ifBlank { i.album }, tick), i.playing, volChar())
                store.nameOnCluster && store.ownerName.isNotBlank() ->
                    Cluster.music(store.ownerName, "HUNK 250R", false, volChar(), session = false)
                else -> return
            }
        }
        if (force || lastPkt?.contentEquals(pkt) != true || now - sentAt >= 5000) {
            if (ble.send(pkt, "music")) { lastPkt = pkt; sentAt = now }
        }
    }

    fun seekTo(ms: Long) { controller?.transportControls?.seekTo(ms) }
    fun volChar(): Char = Cluster.volChar(volume.value)

    fun readVolume() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volume.value = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    private fun key(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    // ---------- Controles ----------
    fun playPause() {
        val c = controller
        if (c != null) { if (info.value?.playing == true) c.transportControls.pause() else c.transportControls.play() }
        else key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    }

    /** Manda la tecla multimedia directo a la app que suena (Spotify la trata mejor que skipToNext). */
    private fun mediaKey(code: Int): Boolean {
        val c = controller ?: return false
        return try {
            c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            true
        } catch (e: Exception) { false }
    }

    private var lastSkip = 0L
    private fun skipGuard(): Boolean {
        val n = android.os.SystemClock.elapsedRealtime()
        if (n - lastSkip < 900) return false   // ignora pulsaciones repetidas del manubrio
        lastSkip = n; return true
    }

    fun next() {
        if (!skipGuard()) return
        if (!mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)) controller?.transportControls?.skipToNext() ?: key(KeyEvent.KEYCODE_MEDIA_NEXT)
    }
    fun previous() {
        if (!skipGuard()) return
        if (!mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)) controller?.transportControls?.skipToPrevious() ?: key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun volumeUp() { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); afterVolume() }
    fun volumeDown() { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); afterVolume() }
    fun toggleMute() { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0); afterVolume() }

    fun setVolumePct(pct: Int) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (pct.coerceIn(0, 100) * max / 100.0).toInt(), 0)
        afterVolume()
    }

    private fun afterVolume() { readVolume(); push() }

    /** Abre la app de música activa (p. ej. Spotify). */
    fun open() {
        val pkg = info.value?.pkg ?: return
        ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(it)
        }
    }
}
