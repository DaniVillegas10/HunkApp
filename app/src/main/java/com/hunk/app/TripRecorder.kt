package com.hunk.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

data class LiveTrip(val start: Long, val distanceM: Double, val maxKmh: Double, val kmh: Double)

/**
 * Registra viajes automáticamente mientras la moto está conectada y guarda la posición
 * de estacionamiento cuando se pierde la conexión (al apagar la moto).
 */
class TripRecorder(
    private val store: Store,
    private val ble: BleController,
    private val gps: Gps,
    scope: CoroutineScope
) {
    val live = MutableStateFlow<LiveTrip?>(null)
    /** Para refrescar la UI cuando cambian los viajes o el estacionamiento. */
    val version = MutableStateFlow(0)

    private val scope2 = scope
    private var fixJob: Job? = null
    private var start = 0L
    private var dist = 0.0
    private var maxKmh = 0.0
    private val pts = mutableListOf<Pt>()
    private var lastPt: Pt? = null

    init {
        scope.launch {
            var prev = Conn.OFF
            ble.conn.collect { c ->
                if (c == Conn.READY && prev != Conn.READY) onReady()
                else if (c != Conn.READY && prev == Conn.READY) onLost()
                prev = c
            }
        }
    }

    private fun reset() { start = 0L; dist = 0.0; maxKmh = 0.0; pts.clear(); lastPt = null; live.value = null }

    private fun onReady() {
        if (!store.autoTrips) return
        reset()
        gps.acquire("trip")
        fixJob = scope2.launch {
            gps.fix.collect { f ->
                if (f == null) return@collect
                if (f.speed >= 1.5f) {
                    if (start == 0L) { start = System.currentTimeMillis() }
                    val lp = lastPt
                    if (lp == null) { pts += f.pt; lastPt = f.pt }
                    else {
                        val d = haversine(lp, f.pt)
                        if (d >= 15.0) { dist += d; pts += f.pt; lastPt = f.pt }
                    }
                    if (f.kmh > maxKmh) maxKmh = f.kmh.toDouble()
                }
                if (start != 0L) live.value = LiveTrip(start, dist, maxKmh, f.kmh.toDouble())
            }
        }
    }

    private fun onLost() {
        // Estacionamiento: última posición conocida
        gps.fix.value?.let { store.parking = Parking(it.lat, it.lon, System.currentTimeMillis()) }
        fixJob?.cancel(); fixJob = null
        gps.release("trip")
        if (start != 0L && dist >= 300.0) {
            val keep = if (pts.size > 1500) pts.filterIndexed { i, _ -> i % (pts.size / 1500 + 1) == 0 } else pts.toList()
            store.addTrip(Trip(start, start, System.currentTimeMillis(), dist, maxKmh, keep))
            store.odometerM += dist
        }
        reset()
        version.value++
    }
}
