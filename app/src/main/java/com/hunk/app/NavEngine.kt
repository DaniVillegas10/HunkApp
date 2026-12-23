package com.hunk.app

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.hypot

data class NavState(
    val active: Boolean = false,
    val dest: Place? = null,
    val route: Route? = null,
    val step: Step? = null,
    val toNext: Double = 0.0,
    val remaining: Double = 0.0,
    val etaMs: Long = 0L,
    val rerouting: Boolean = false,
    val arrived: Boolean = false,
    val gpsLost: Boolean = false,
    val kmh: Double = 0.0,
    /** Tramo recorrido y punto más cercano de la ruta (para recortar la línea del mapa). */
    val idx: Int = 0,
    val snap: Pt? = null,
    val offRoute: Boolean = false,
    /** Fuera de ruta y sin poder recalcular (sin internet): se guía de vuelta a la ruta. */
    val offline: Boolean = false
)

data class Preview(
    val dest: Place,
    val route: Route? = null,
    val loading: Boolean = true,
    val error: String? = null
)

/**
 * Navegación giro a giro: sigue la posición sobre la ruta, calcula la siguiente maniobra,
 * ETA y re-rutea si te sales. Envía el estado al tablero de la moto.
 */
class NavEngine(
    private val ble: BleController,
    private val gps: Gps,
    private val scope: CoroutineScope
) {
    val state = MutableStateFlow(NavState())
    val preview = MutableStateFlow<Preview?>(null)
    /** Destino pedido desde otra pantalla (p. ej. "cómo llegar a mi moto"). */
    val requested = MutableStateFlow<Place?>(null)

    /** Se consulta para pausar la navegación en el tablero durante una llamada. */
    var callActive: () -> Boolean = { false }
    /** Nombre personalizado (se usa en el campo de calle del tablero si la maniobra no tiene calle). */
    var owner: () -> String = { "" }

    /** Tipo de tablero (cambia el formato del paquete de navegación). */
    var musicCluster: () -> Boolean = { true }

    private var job: Job? = null
    private var lastIdx = 0
    private var offCount = 0
    private var lastReroute = 0L
    private var lastPacket: ByteArray? = null
    private var lastSentAt = 0L
    private var arrivedAt = 0L

    fun planTo(dest: Place) {
        preview.value = Preview(dest)
        scope.launch {
            try {
                gps.acquire("plan")
                var from: Fix? = gps.lastKnown()
                var waited = 0
                while (from == null && waited < 8000) { delay(500); waited += 500; from = gps.fix.value }
                if (from == null) {
                    finishPreview(dest, null, "Sin ubicación GPS. Activa la ubicación e inténtalo de nuevo.")
                    return@launch
                }
                val r = Routing.route(from.pt, dest.pt, if (from.speed > 2f) from.bearing else null)
                finishPreview(dest, r, null)
            } catch (e: Exception) {
                finishPreview(dest, null, "No se pudo calcular la ruta (${e.message ?: "sin conexión"}).")
            } finally { gps.release("plan") }
        }
    }

    /** Cierra la vista previa con el resultado, salvo que el usuario ya la cancelara o eligiera otro punto. */
    private fun finishPreview(dest: Place, route: Route?, error: String?) {
        preview.update { cur ->
            if (cur == null || cur.dest.lat != dest.lat || cur.dest.lon != dest.lon) cur
            else Preview(cur.dest, route, loading = false, error = error)
        }
    }

    /** Pone el nombre real al punto elegido en el mapa (cuando llega la geocodificación inversa). */
    fun renamePreview(lat: Double, lon: Double, name: String) {
        preview.update { cur ->
            if (cur != null && cur.dest.lat == lat && cur.dest.lon == lon) cur.copy(dest = cur.dest.copy(name = name)) else cur
        }
    }

    fun cancelPreview() { preview.value = null }

    fun start() {
        val p = preview.value ?: return
        val r = p.route ?: return
        preview.value = null
        lastIdx = 0; lastS = 0.0; offCount = 0; rerouteFailed = false; lastPacket = null; lastSentAt = 0L; arrivedAt = 0L
        state.value = NavState(active = true, dest = p.dest, route = r, remaining = r.distance)
        gps.acquire("nav")
        job?.cancel()
        job = scope.launch {
            while (isActive) {
                tick()
                delay(1000)
            }
        }
    }

    /** Fuerza que el próximo ciclo vuelva a mandar la maniobra al tablero. */
    fun resend() { lastPacket = null; lastSentAt = 0L }

    fun stop() {
        job?.cancel(); job = null
        gps.release("nav")
        if (state.value.active) ble.send(Cluster.navDone(musicCluster()), "nav")
        state.value = NavState()
        lastPacket = null
    }

    private var lastS = 0.0
    private var rerouteFailed = false

    private fun tick() {
        val st = state.value
        val r = st.route ?: return
        val now = System.currentTimeMillis()
        val f = gps.fix.value
        val lost = f == null || now - f.time > 6000

        if (st.arrived) {
            if (arrivedAt != 0L && now - arrivedAt > 8000) stop()
            return
        }
        if (f == null) { state.value = st.copy(gpsLost = true); return }

        // --- progreso sobre la ruta ---
        val pj = project(r, f, lastIdx)
        val tolerance = maxOf(40.0, f.accuracy * 1.5)
        val offRoute = !lost && pj.off > tolerance
        if (offRoute) offCount++ else offCount = 0
        // Fuera de ruta no avanzamos el progreso (evita saltos a otro tramo parecido)
        if (!offRoute) { lastIdx = pj.idx; lastS = pj.s }
        val s = lastS
        val remaining = (r.distance - s).coerceAtLeast(0.0) + (if (offRoute) pj.off else 0.0)

        // --- ¿fuera de ruta? recalcular (con internet) o guiar de vuelta a la ruta (sin internet) ---
        val offConfirmed = offRoute && offCount >= 2
        if (offConfirmed && !st.rerouting && now - lastReroute > (if (rerouteFailed) 5000 else 7000)) {
            lastReroute = now
            reroute(f)
        }

        // --- siguiente maniobra ---
        val next = r.steps.withIndex().firstOrNull { (i, stp) -> i > 0 && stp.atDist > s + 3.0 }?.value
            ?: r.steps.lastOrNull()
        val etaMs = now + (r.duration * (remaining / r.distance.coerceAtLeast(1.0)) * 1000).toLong()

        if (!offConfirmed && remaining < 25.0) {
            state.value = st.copy(step = next, toNext = 0.0, remaining = 0.0, etaMs = now, arrived = true, kmh = f.kmh.toDouble(), offRoute = false)
            arrivedAt = now
            ble.send(Cluster.nav(Maneuver.ARRIVE, 0.0, hour(now), minute(now), music = musicCluster()), "nav")
            return
        }

        // Fuera de ruta: la "maniobra" es volver al punto más cercano de la ruta
        val back: Step? = if (offConfirmed) {
            val m = rejoinManeuver(f, pj.pt)
            Step(m, "", if (rerouteFailed) "Sin conexión: vuelve a la ruta" else "Fuera de ruta: vuelve a la ruta", s, 1, pj.pt)
        } else null
        val shown = back ?: next
        val toShown = if (back != null) pj.off else if (next != null) (next.atDist - s).coerceAtLeast(0.0) else remaining

        state.value = st.copy(
            step = shown, toNext = toShown, remaining = remaining, etaMs = etaMs,
            gpsLost = lost, kmh = f.kmh.toDouble(),
            idx = lastIdx, snap = if (offRoute) null else pj.pt, offRoute = offConfirmed, offline = offConfirmed && rerouteFailed
        )

        // --- enviar al tablero (no durante una llamada, aviso o modo volumen) ---
        if (callActive() || shown == null) return
        if (st.rerouting && !offConfirmed) return
        val pkt = Cluster.nav(shown.m, toShown, hour(etaMs), minute(etaMs), shown.exit, lost, musicCluster(), shown.street.ifBlank { owner() })
        val changed = lastPacket == null || !lastPacket.contentEquals(pkt)
        if (changed && now - lastSentAt >= 1000 || now - lastSentAt >= 5000) {
            if (ble.send(pkt, "nav")) { lastPacket = pkt; lastSentAt = now }
        }
    }

    /** Qué giro hay que hacer para ir hacia el punto de la ruta, según el rumbo actual. */
    private fun rejoinManeuver(f: Fix, target: Pt): Maneuver {
        if (f.speed < 1.5f) return Maneuver.STRAIGHT
        val dLon = Math.toRadians(target.lon - f.lon)
        val la1 = Math.toRadians(f.lat); val la2 = Math.toRadians(target.lat)
        val y = Math.sin(dLon) * Math.cos(la2)
        val x = Math.cos(la1) * Math.sin(la2) - Math.sin(la1) * Math.cos(la2) * Math.cos(dLon)
        val brg = (Math.toDegrees(Math.atan2(y, x)) + 360) % 360
        var rel = brg - f.bearing
        while (rel > 180) rel -= 360
        while (rel < -180) rel += 360
        return when {
            Math.abs(rel) < 25 -> Maneuver.STRAIGHT
            rel in 25.0..120.0 -> Maneuver.TURN_RIGHT
            rel in -120.0..-25.0 -> Maneuver.TURN_LEFT
            rel > 0 -> Maneuver.UTURN_RIGHT
            else -> Maneuver.UTURN_LEFT
        }
    }

    private fun reroute(f: Fix) {
        val dest = state.value.dest ?: return
        state.value = state.value.copy(rerouting = true)
        scope.launch {
            try {
                val r = Routing.route(f.pt, dest.pt, if (f.speed > 2f) f.bearing else null, timeoutMs = 8000)
                lastIdx = 0; lastS = 0.0; offCount = 0; lastPacket = null; rerouteFailed = false
                state.value = state.value.copy(
                    route = r, rerouting = false, offline = false, offRoute = false, remaining = r.distance, idx = 0, snap = null
                )
            } catch (e: Exception) {
                // Sin internet / sin servidor: seguimos guiando de vuelta a la ruta y reintentamos
                rerouteFailed = true
                state.value = state.value.copy(rerouting = false, offline = true)
            }
        }
    }

    private fun hour(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.HOUR_OF_DAY)
    private fun minute(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.MINUTE)

    private class Proj(val idx: Int, val s: Double, val off: Double, val pt: Pt)

    /** Proyecta la posición sobre la ruta: segmento, distancia recorrida, distancia a la ruta y punto más cercano. */
    private fun project(r: Route, f: Fix, from: Int): Proj {
        fun scan(lo: Int, hi: Int): Proj {
            val kx = 111320.0 * cos(Math.toRadians(f.lat))
            val ky = 110540.0
            var bestI = lo; var bestS = r.cum[lo]; var bestD = Double.MAX_VALUE; var bestPt = r.pts[lo]
            for (i in lo until hi) {
                val ax = (r.pts[i].lon - f.lon) * kx; val ay = (r.pts[i].lat - f.lat) * ky
                val bx = (r.pts[i + 1].lon - f.lon) * kx; val by = (r.pts[i + 1].lat - f.lat) * ky
                val dx = bx - ax; val dy = by - ay
                val len2 = dx * dx + dy * dy
                val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
                val d = hypot(ax + t * dx, ay + t * dy)
                if (d < bestD) {
                    bestD = d; bestI = i; bestS = r.cum[i] + t * (r.cum[i + 1] - r.cum[i])
                    bestPt = Pt(r.pts[i].lat + t * (r.pts[i + 1].lat - r.pts[i].lat), r.pts[i].lon + t * (r.pts[i + 1].lon - r.pts[i].lon))
                }
            }
            return Proj(bestI, bestS, bestD, bestPt)
        }
        val n = r.pts.size - 1
        if (n < 1) return Proj(0, 0.0, 0.0, r.pts.first())
        val lo = (from - 3).coerceIn(0, n - 1)
        val hi = (from + 400).coerceIn(lo + 1, n)
        val win = scan(lo, hi)
        return if (win.off > 60.0) scan(0, n) else win
    }
}
