package com.hunk.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.*

data class Place(val name: String, val lat: Double, val lon: Double) {
    val pt get() = Pt(lat, lon)
    /** Primera parte del nombre largo de Nominatim. */
    val title get() = name.substringBefore(",").trim().ifBlank { name }
    val subtitle get() = name.substringAfter(",", "").trim()
}

class Step(
    val m: Maneuver,
    val street: String,
    val text: String,
    val atDist: Double,
    val exit: Int,
    val loc: Pt
)

class Route(
    val pts: List<Pt>,
    val cum: DoubleArray,
    val steps: List<Step>,
    val distance: Double,
    val duration: Double
)

fun haversine(a: Pt, b: Pt): Double {
    val r = 6371000.0
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val s = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
    return 2 * r * asin(sqrt(s))
}

/** Búsqueda de lugares (Nominatim/OpenStreetMap) y rutas (OSRM). Sin claves de API. */
object Routing {
    private const val UA = "HunkApp/1.0 (uso personal)"

    private fun http(url: String, timeoutMs: Int = 0): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", UA)
        c.connectTimeout = if (timeoutMs > 0) timeoutMs else 10000
        c.readTimeout = if (timeoutMs > 0) timeoutMs else 20000
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    suspend fun search(q: String, near: Pt?): List<Place> = withContext(Dispatchers.IO) {
        var url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=7&accept-language=es" +
                "&q=" + URLEncoder.encode(q, "UTF-8")
        if (near != null) {
            val d = 1.0
            url += "&viewbox=${near.lon - d},${near.lat + d},${near.lon + d},${near.lat - d}"
        }
        val arr = JSONArray(http(url))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Place(o.getString("display_name"), o.getString("lat").toDouble(), o.getString("lon").toDouble())
        }
    }

    /** Nombre de un punto del mapa (geocodificación inversa). */
    suspend fun reverse(p: Pt): String = withContext(Dispatchers.IO) {
        val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&accept-language=es&zoom=18" +
                "&lat=${p.lat}&lon=${p.lon}"
        JSONObject(http(url)).optString("display_name", "")
    }

    /** [heading]: rumbo actual en grados (si te estás moviendo); evita que la ruta arranque en sentido contrario. */
    suspend fun route(from: Pt, to: Pt, heading: Float? = null, timeoutMs: Int = 0): Route = withContext(Dispatchers.IO) {
        val base = "https://router.project-osrm.org/route/v1/driving/" +
                "${from.lon},${from.lat};${to.lon},${to.lat}?overview=full&geometries=geojson&steps=true"
        val root = try {
            JSONObject(http(if (heading != null) base + "&bearings=${heading.toInt()},50;" else base, timeoutMs))
        } catch (e: Exception) { JSONObject(http(base, timeoutMs)) }          // si falla con rumbo, sin rumbo
        if (heading != null && root.optString("code") != "Ok") return@withContext route(from, to, null, timeoutMs)
        if (root.optString("code") != "Ok") throw IllegalStateException("Sin ruta")
        val r = root.getJSONArray("routes").getJSONObject(0)
        val coords = r.getJSONObject("geometry").getJSONArray("coordinates")
        val pts = (0 until coords.length()).map { val c = coords.getJSONArray(it); Pt(c.getDouble(1), c.getDouble(0)) }
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + haversine(pts[i - 1], pts[i])

        val steps = mutableListOf<Step>()
        var from0 = 0
        val legs = r.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val st = legs.getJSONObject(l).getJSONArray("steps")
            for (i in 0 until st.length()) {
                val s = st.getJSONObject(i)
                val mn = s.getJSONObject("maneuver")
                val loc = mn.getJSONArray("location")
                val p = Pt(loc.getDouble(1), loc.getDouble(0))
                // índice de la geometría más cercano al punto de la maniobra (monótono)
                var best = from0; var bd = Double.MAX_VALUE
                for (k in from0 until pts.size) {
                    val d = haversine(p, pts[k])
                    if (d < bd) { bd = d; best = k }
                    if (bd < 1.0) break
                }
                from0 = best
                val type = mn.optString("type")
                val mod = mn.optString("modifier", "")
                val street = s.optString("name", "")
                val exit = mn.optInt("exit", 1)
                steps += Step(mapManeuver(type, mod), street, describe(type, mod, street, exit), cum[best], exit, p)
            }
        }
        Route(pts, cum, steps, r.getDouble("distance"), r.getDouble("duration"))
    }

    private fun mapManeuver(type: String, mod: String): Maneuver {
        val left = mod.contains("left")
        return when (type) {
            "arrive" -> Maneuver.ARRIVE
            "roundabout", "rotary" -> Maneuver.ROUNDABOUT_RIGHT
            "merge" -> Maneuver.MERGE
            "on ramp", "off ramp" -> if (left) Maneuver.RAMP_LEFT else Maneuver.RAMP_RIGHT
            "fork" -> if (left) Maneuver.FORK_LEFT else Maneuver.FORK_RIGHT
            "depart" -> Maneuver.STRAIGHT
            else -> when (mod) {
                "left" -> Maneuver.TURN_LEFT
                "right" -> Maneuver.TURN_RIGHT
                "slight left" -> Maneuver.SLIGHT_LEFT
                "slight right" -> Maneuver.SLIGHT_RIGHT
                "sharp left" -> Maneuver.SHARP_LEFT
                "sharp right" -> Maneuver.SHARP_RIGHT
                "uturn" -> Maneuver.UTURN_LEFT
                else -> Maneuver.STRAIGHT
            }
        }
    }

    private fun describe(type: String, mod: String, street: String, exit: Int): String {
        val on = if (street.isNotBlank()) " hacia $street" else ""
        val dir = when (mod) {
            "left" -> "a la izquierda"; "right" -> "a la derecha"
            "slight left" -> "ligeramente a la izquierda"; "slight right" -> "ligeramente a la derecha"
            "sharp left" -> "pronunciado a la izquierda"; "sharp right" -> "pronunciado a la derecha"
            "uturn" -> "para dar la vuelta"; else -> "de frente"
        }
        return when (type) {
            "arrive" -> "Has llegado a tu destino"
            "depart" -> "Sal${if (street.isNotBlank()) " por $street" else ""}"
            "roundabout", "rotary" -> "En la glorieta toma la salida $exit$on"
            "merge" -> "Incorpórate$on"
            "fork" -> "Mantente $dir$on"
            "on ramp", "off ramp" -> "Toma la rampa $dir$on"
            "end of road" -> "Al final del camino gira $dir$on"
            else -> if (mod == "straight" || mod.isEmpty()) "Continúa$on" else "Gira $dir$on"
        }
    }
}
