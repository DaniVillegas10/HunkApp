package com.hunk.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.osmdroid.config.Configuration
import java.io.File

class HunkApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var store: Store
    lateinit var gps: Gps
    lateinit var ble: BleController
    lateinit var music: MusicBridge
    lateinit var phone: PhoneBridge
    lateinit var nav: NavEngine
    lateinit var trips: TripRecorder

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = Store(this)
        gps = Gps(this)
        ble = BleController(this, store)
        music = MusicBridge(this, ble, store, scope) { phone.busy() }
        phone = PhoneBridge(this, ble, store, music, scope)
        nav = NavEngine(ble, gps, scope)
        nav.callActive = { phone.busy() || phone.alertActive() || music.volumeMode.value }
        music.alertActive = { phone.alertActive() }
        music.navActive = { nav.state.value.active }
        nav.musicCluster = { store.clusterMusic }
        nav.owner = { if (store.nameOnCluster) store.ownerName else "" }
        trips = TripRecorder(store, ble, gps, scope)

        // Si ya tiene acceso a notificaciones, empezar a leer la música y volver a enlazar el servicio
        // (tras reinstalar la app Android a veces lo deja desconectado).
        if (Perms.notifAccess(this)) {
            music.start()
            try { android.service.notification.NotificationListenerService.requestRebind(android.content.ComponentName(this, NotifListener::class.java)) } catch (e: Exception) { }
        }

        Configuration.getInstance().apply {
            userAgentValue = "HunkApp/1.0"
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
        }
    }

    companion object {
        lateinit var instance: HunkApp
            private set
    }
}
