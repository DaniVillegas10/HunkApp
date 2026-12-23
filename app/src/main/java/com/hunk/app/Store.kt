package com.hunk.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Parking(val lat: Double, val lon: Double, val time: Long)

data class Trip(
    val id: Long,
    val start: Long,
    val end: Long,
    val distanceM: Double,
    val maxKmh: Double,
    val points: List<Pt>
) {
    val durationMs get() = end - start
    val avgKmh get() = if (durationMs > 0) distanceM / 1000.0 / (durationMs / 3_600_000.0) else 0.0
}

/** Preferencias y datos guardados (moto elegida, estacionamiento, viajes, ajustes). */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("hunk", Context.MODE_PRIVATE)

    var deviceAddress: String?
        get() = p.getString("addr", null)
        set(v) { p.edit().putString("addr", v).apply() }

    var deviceName: String?
        get() = p.getString("name", null)
        set(v) { p.edit().putString("name", v).apply() }

    var forwardCalls: Boolean
        get() = p.getBoolean("fwdCalls", true)
        set(v) { p.edit().putBoolean("fwdCalls", v).apply() }

    var forwardMessages: Boolean
        get() = p.getBoolean("fwdMsgs", true)
        set(v) { p.edit().putBoolean("fwdMsgs", v).apply() }

    var handlebar: Boolean
        get() = p.getBoolean("handlebar", true)
        set(v) { p.edit().putBoolean("handlebar", v).apply() }

    var autoTrips: Boolean
        get() = p.getBoolean("autoTrips", true)
        set(v) { p.edit().putBoolean("autoTrips", v).apply() }

    var autoConnect: Boolean
        get() = p.getBoolean("autoConnect", true)
        set(v) { p.edit().putBoolean("autoConnect", v).apply() }

    var missedCalls: Int
        get() = p.getInt("missed", 0)
        set(v) { p.edit().putInt("missed", v).apply() }

    /** Momento desde el cual se cuentan las llamadas perdidas (al "limpiar" se actualiza). */
    var missedClearedAt: Long
        get() = p.getLong("missedClearedAt", 0L)
        set(v) { p.edit().putLong("missedClearedAt", v).apply() }

    /** Tipo de tablero: con música (true) o estándar (false). Cambia el formato de varios mensajes. */
    var clusterMusic: Boolean
        get() = p.getBoolean("clusterMusic", true)
        set(v) { p.edit().putBoolean("clusterMusic", v).apply() }

    var forwardMusic: Boolean
        get() = p.getBoolean("fwdMusic", true)
        set(v) { p.edit().putBoolean("fwdMusic", v).apply() }

    // ---- Personalización y avisos ----
    var ownerName: String
        get() = p.getString("owner", "") ?: ""
        set(v) { p.edit().putString("owner", v.take(18)).apply() }

    var nameOnCluster: Boolean
        get() = p.getBoolean("nameOnCluster", true)
        set(v) { p.edit().putBoolean("nameOnCluster", v).apply() }

    /** Cómo se avisa un mensaje en el tablero: 0 = solo el conteo, 1 = pantalla de música, 2 = pantalla de llamada (sale sobre cualquier pantalla). */
    var messageMode: Int
        get() = p.getInt("msgMode2", 1)
        set(v) { p.edit().putInt("msgMode2", v).apply() }

    /** Segundos que se muestra un aviso (mensaje) en el tablero antes de volver a la pantalla anterior. */
    /** Botón que activa el modo volumen: 0 = automático (círculo o play/pausa), otro = código aprendido. */
    var volTrigger: Int
        get() = p.getInt("volTrigger2", 0)
        set(v) { p.edit().putInt("volTrigger2", v).apply() }

    var volSeconds: Int
        get() = p.getInt("volSec", 5)
        set(v) { p.edit().putInt("volSec", v).apply() }

    var alertSeconds: Int
        get() = p.getInt("alertSec", 8)
        set(v) { p.edit().putInt("alertSec", v).apply() }

    // ---- Kilometraje y servicio ----
    var odometerM: Double
        get() = Double.fromBits(p.getLong("odo", 0.0.toBits()))
        set(v) { p.edit().putLong("odo", v.toBits()).apply() }

    var lastServiceM: Double
        get() = Double.fromBits(p.getLong("svcAt", 0.0.toBits()))
        set(v) { p.edit().putLong("svcAt", v.toBits()).apply() }

    var serviceIntervalKm: Int
        get() = p.getInt("svcInt", 3000)
        set(v) { p.edit().putInt("svcInt", v).apply() }

    // ---- Lugares favoritos ----
    fun favorites(): List<Place> {
        val raw = p.getString("favs", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { val o = a.getJSONObject(it); Place(o.getString("n"), o.getDouble("a"), o.getDouble("o")) }
        } catch (e: Exception) { emptyList() }
    }

    private fun saveFavs(l: List<Place>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("n", it.name).put("a", it.lat).put("o", it.lon)) }
        p.edit().putString("favs", a.toString()).apply()
    }

    fun isFavorite(pl: Place) = favorites().any { haversine(it.pt, pl.pt) < 30.0 }

    fun toggleFavorite(pl: Place) {
        val cur = favorites()
        val hit = cur.firstOrNull { haversine(it.pt, pl.pt) < 30.0 }
        saveFavs(if (hit != null) cur - hit else (cur + pl).takeLast(30))
    }

    var parking: Parking?
        get() = if (p.contains("pLat")) Parking(
            Double.fromBits(p.getLong("pLat", 0)), Double.fromBits(p.getLong("pLon", 0)), p.getLong("pTime", 0)
        ) else null
        set(v) {
            val e = p.edit()
            if (v == null) e.remove("pLat").remove("pLon").remove("pTime")
            else e.putLong("pLat", v.lat.toBits()).putLong("pLon", v.lon.toBits()).putLong("pTime", v.time)
            e.apply()
        }

    fun trips(): List<Trip> {
        val raw = p.getString("trips", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val pts = o.getJSONArray("pts")
                Trip(
                    o.getLong("id"), o.getLong("s"), o.getLong("e"), o.getDouble("d"), o.getDouble("m"),
                    (0 until pts.length()).map { j ->
                        val a = pts.getJSONArray(j); Pt(a.getDouble(0), a.getDouble(1))
                    }
                )
            }.sortedByDescending { it.start }
        } catch (e: Exception) { emptyList() }
    }

    private fun saveTrips(list: List<Trip>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(JSONObject().apply {
                put("id", t.id); put("s", t.start); put("e", t.end); put("d", t.distanceM); put("m", t.maxKmh)
                put("pts", JSONArray().apply { t.points.forEach { put(JSONArray().put(it.lat).put(it.lon)) } })
            })
        }
        p.edit().putString("trips", arr.toString()).apply()
    }

    fun addTrip(t: Trip) = saveTrips((trips() + t).takeLast(100))
    fun deleteTrip(id: Long) = saveTrips(trips().filter { it.id != id })
}
