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
    lateinit var phone: PhoneBridge
    lateinit var nav: NavEngine
    lateinit var trips: TripRecorder

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = Store(this)
        gps = Gps(this)
        ble = BleController(this, store)
        phone = PhoneBridge(this, ble, store, scope)
        nav = NavEngine(ble, gps, scope)
        nav.callActive = { phone.callActive.value }
        trips = TripRecorder(store, ble, gps, scope)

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
