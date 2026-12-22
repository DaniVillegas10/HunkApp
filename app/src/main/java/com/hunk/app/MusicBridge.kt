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
    val pkg: String
)

/**
 * Lee la sesión multimedia activa (Spotify, YouTube Music, etc.), manda título/artista al tablero
 * y ofrece controles (anterior, play/pausa, siguiente, volumen). Requiere el acceso a notificaciones.
 */
class MusicBridge(
    private val ctx: Context,
    private val ble: BleController,
    private val store: Store,
    scope: CoroutineScope,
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
        // El tablero puede perder el dato: reenviar cada 5 s mientras suena algo.
        scope.launch { while (true) { kotlinx.coroutines.delay(5000); if (ble.conn.value == Conn.READY) push() } }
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
        val next = MusicInfo(title, artist, album, playing, appLabel(c.packageName), c.packageName)
        if (next != info.value) { info.value = next; push() }
        readVolume()
    }

    /** Envía al tablero lo que suena (si hay moto conectada, no hay llamada y está activado). */
    fun push() {
        if (!store.forwardMusic || callActive()) return
        val i = info.value ?: return
        if (i.title.isBlank()) return
        ble.send(Cluster.music(i.title, i.artist.ifBlank { i.album }, i.playing, volChar()), "music")
    }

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

    fun next() { controller?.transportControls?.skipToNext() ?: key(KeyEvent.KEYCODE_MEDIA_NEXT) }
    fun previous() { controller?.transportControls?.skipToPrevious() ?: key(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }

    fun volumeUp() { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0); afterVolume() }
    fun volumeDown() { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0); afterVolume() }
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
