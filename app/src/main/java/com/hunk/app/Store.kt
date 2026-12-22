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
