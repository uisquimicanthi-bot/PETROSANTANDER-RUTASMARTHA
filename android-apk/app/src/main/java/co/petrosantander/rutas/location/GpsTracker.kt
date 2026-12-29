package co.petrosantander.rutas.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.core.content.ContextCompat

/**
 * Rastreador GPS nativo con LocationManager (sin dependencia obligatoria de Google Play Services).
 */
class GpsTracker(
    private val context: Context,
    private val onLocationUpdate: (lat: Double, lng: Double, accuracy: Float, heading: Float?, speed: Float?) -> Unit
) {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val bearing = if (location.hasBearing()) location.bearing else null
            val spd = if (location.hasSpeed()) location.speed else null
            onLocationUpdate(location.latitude, location.longitude, location.accuracy, bearing, spd)
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    var isRunning: Boolean = false
        private set

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    fun start(minTimeMs: Long = 5000L, minDistanceM: Float = 15f): Boolean {
        if (!hasLocationPermission()) return false
        if (isRunning) return true

        var startedAny = false
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { loc ->
                    val ageMs = System.currentTimeMillis() - loc.time
                    if (ageMs in 0L..120_000L) {
                        onLocationUpdate(
                            loc.latitude,
                            loc.longitude,
                            loc.accuracy,
                            if (loc.hasBearing()) loc.bearing else null,
                            if (loc.hasSpeed()) loc.speed else null
                        )
                    }
                }
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    minTimeMs,
                    minDistanceM,
                    listener
                )
                startedAny = true
            }
        } catch (_: Exception) {
        }

        try {
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.let { loc ->
                    val ageMs = System.currentTimeMillis() - loc.time
                    if (ageMs in 0L..120_000L) {
                        onLocationUpdate(
                            loc.latitude,
                            loc.longitude,
                            loc.accuracy,
                            if (loc.hasBearing()) loc.bearing else null,
                            if (loc.hasSpeed()) loc.speed else null
                        )
                    }
                }
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    minTimeMs,
                    minDistanceM,
                    listener
                )
                startedAny = true
            }
        } catch (_: Exception) {
        }

        isRunning = startedAny
        return startedAny
    }

    fun stop() {
        try {
            locationManager.removeUpdates(listener)
        } catch (_: Exception) {
        }
        isRunning = false
    }
}
