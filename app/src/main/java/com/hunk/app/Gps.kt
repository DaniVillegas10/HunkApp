package com.hunk.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow

data class Fix(
    val lat: Double, val lon: Double, val speed: Float,
    val bearing: Float, val accuracy: Float, val time: Long
) {
    val pt get() = Pt(lat, lon)
    val kmh get() = speed * 3.6f
}

/** Ubicación GPS compartida. Se activa mientras haya algún "dueño" que la necesite. */
@SuppressLint("MissingPermission")
class Gps(private val app: Context) {
    private val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val fix = MutableStateFlow<Fix?>(null)

    private val owners = mutableSetOf<String>()
    private var running = false

    private fun has() = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun Location.toFix() = Fix(latitude, longitude, if (hasSpeed()) speed else 0f,
        if (hasBearing()) bearing else 0f, if (hasAccuracy()) accuracy else 50f, System.currentTimeMillis())

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) { fix.value = location.toFix() }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("API < 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    /** Última posición conocida (sin iniciar actualizaciones continuas). */
    fun lastKnown(): Fix? {
        fix.value?.let { return it }
        if (!has()) return null
        return try {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }?.toFix()
        } catch (e: SecurityException) { null }
    }

    fun acquire(owner: String) {
        val start = synchronized(owners) { owners.add(owner); owners.size == 1 && !running }
        if (start) startUpdates()
    }

    fun release(owner: String) {
        val stop = synchronized(owners) { owners.remove(owner) && owners.isEmpty() && running }
        if (stop) {
            try { lm.removeUpdates(listener) } catch (e: Exception) { }
            running = false
        }
    }

    /** Reintenta si el permiso se concedió después de pedir la ubicación. */
    fun retryIfNeeded() {
        val need = synchronized(owners) { owners.isNotEmpty() && !running }
        if (need) startUpdates()
    }

    private fun startUpdates() {
        if (!has()) return
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
                running = true
            }
            if (fix.value == null) lastKnown()?.let { fix.value = it }
        } catch (e: SecurityException) { }
    }
}
