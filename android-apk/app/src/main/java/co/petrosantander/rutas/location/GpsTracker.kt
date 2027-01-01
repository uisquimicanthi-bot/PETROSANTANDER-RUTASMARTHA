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
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Rastreador GPS nativo con LocationManager (sin dependencia obligatoria de Google Play Services).
 * Incluye reintento automático de proveedores (GPS, Red y Pasivo) para operación continua en segundo plano.
 */
class GpsTracker(
    private val context: Context,
    private val onLocationUpdate: (lat: Double, lng: Double, accuracy: Float, heading: Float?, speed: Float?) -> Unit
) {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private var lastMinTimeMs: Long = 5000L
    private var lastMinDistanceM: Float = 12f
    private var lastFixAtMs: Long = 0L

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            lastFixAtMs = System.currentTimeMillis()
            val bearing = if (location.hasBearing()) location.bearing else null
            val spd = if (location.hasSpeed()) location.speed else null
            onLocationUpdate(location.latitude, location.longitude, location.accuracy, bearing, spd)
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {
            // Reanuda automáticamente cuando el usuario o el sistema reactiva el GPS/red
            if (isRunning) {
                registerProvider(provider, lastMinTimeMs, lastMinDistanceM, emitLastKnown = true)
            }
        }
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
    private fun registerProvider(
        provider: String,
        minTimeMs: Long,
        minDistanceM: Float,
        emitLastKnown: Boolean
    ): Boolean {
        return try {
            if (!locationManager.isProviderEnabled(provider)) return false
            if (emitLastKnown) {
                locationManager.getLastKnownLocation(provider)?.let { loc ->
                    val ageMs = System.currentTimeMillis() - loc.time
                    if (ageMs in 0L..120_000L) {
                        lastFixAtMs = System.currentTimeMillis()
                        onLocationUpdate(
                            loc.latitude,
                            loc.longitude,
                            loc.accuracy,
                            if (loc.hasBearing()) loc.bearing else null,
                            if (loc.hasSpeed()) loc.speed else null
                        )
                    }
                }
            }
            locationManager.requestLocationUpdates(
                provider,
                minTimeMs,
                minDistanceM,
                listener
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun start(minTimeMs: Long = 5000L, minDistanceM: Float = 12f): Boolean {
        if (!hasLocationPermission()) return false
        lastMinTimeMs = minTimeMs
        lastMinDistanceM = minDistanceM
        if (isRunning) return true

        val gpsOk = registerProvider(LocationManager.GPS_PROVIDER, minTimeMs, minDistanceM, emitLastKnown = true)
        val netOk = registerProvider(LocationManager.NETWORK_PROVIDER, minTimeMs, minDistanceM, emitLastKnown = true)
        val passiveOk = if (!gpsOk && !netOk) {
            registerProvider(LocationManager.PASSIVE_PROVIDER, minTimeMs, minDistanceM, emitLastKnown = true)
        } else {
            registerProvider(LocationManager.PASSIVE_PROVIDER, minTimeMs * 2, minDistanceM, emitLastKnown = false)
        }

        isRunning = gpsOk || netOk || passiveOk
        return isRunning
    }

    /**
     * Reintenta suscribir proveedores si la señal se perdió o pasaron más de 45s sin fix.
     */
    fun retryIfStale(staleMs: Long = 45_000L): Boolean {
        if (!hasLocationPermission()) return false
        val isStale = !isRunning || (lastFixAtMs == 0L || (System.currentTimeMillis() - lastFixAtMs) >= staleMs)
        if (!isStale) return true
        stop()
        return start(minTimeMs = lastMinTimeMs, minDistanceM = lastMinDistanceM)
    }

    fun stop() {
        try {
            locationManager.removeUpdates(listener)
        } catch (_: Exception) {
        }
        isRunning = false
    }

    companion object {
        fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLng = Math.toRadians(lng2 - lng1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLng / 2) * sin(dLng / 2)
            val c = 2 * asin(sqrt(a))
            return r * c
        }
    }
}
