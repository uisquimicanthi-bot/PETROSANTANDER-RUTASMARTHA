package co.petrosantander.rutas.location

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.RoutePhase
import co.petrosantander.rutas.data.ServiceRepository

/**
 * Servicio en primer plano para transmisión GPS persistente del conductor y vigilancia de geocerca.
 * - Modo vigilancia (GEOFENCE_WATCH): monitorea Usuario #1 (radio configurable, 2 lecturas seguidas)
 *   para activar automáticamente el servicio con origen "AUTO_GEOFENCE".
 * - Modo activo (ACTIVE): mantiene GPS continuo en primer/segundo plano con WakeLock parcial,
 *   reintentos automáticos, cola offline y marcación automática de paradas por tramo.
 * - Blindado para Android 12/13/14+: verifica permisos, declara FOREGROUND_SERVICE_TYPE_LOCATION
 *   y captura cualquier excepción reportándola a la UI sin cerrar la pantalla del conductor.
 */
class TrackingForegroundService : Service() {

    private var gpsTracker: GpsTracker? = null
    private var activeServicioId: String = ""
    private var isGeofenceWatchMode: Boolean = false
    private var watchDriverCode: String = ""
    private var watchDriverName: String = ""
    private var watchDriverPlate: String = ""
    private var geofenceRadiusM: Int = ServiceRepository.DEFAULT_GEOFENCE_RADIUS_M

    // Contadores de lecturas consecutivas dentro del radio para evitar falsos positivos
    private var activationInsideHits: Int = 0
    private val stopInsideHits = mutableMapOf<Int, Int>()

    private var wakeLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private val maintenanceRunnable = object : Runnable {
        override fun run() {
            if (activeServicioId.isEmpty()) return
            try {
                acquireOrRenewWakeLock()
                gpsTracker?.retryIfStale(45_000L)
                ServiceRepository.flushOfflineGpsQueue(applicationContext) { _, _ ->
                    if (activeServicioId.isNotEmpty()) {
                        refreshNotification()
                    }
                }
                refreshNotification()
            } catch (t: Throwable) {
                Log.e(TAG, "Error en ciclo de mantenimiento GPS: ${t.message}", t)
            }
            handler.postDelayed(this, RETRY_INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            applicationContext, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            applicationContext, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun emitServiceError(message: String) {
        Log.e(TAG, message)
        runCatching {
            sendBroadcast(Intent(ACTION_SERVICE_ERROR).apply {
                setPackage(packageName)
                putExtra(EXTRA_ERROR_MESSAGE, message)
                putExtra(EXTRA_SERVICIO_ID, activeServicioId)
            })
        }
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (t: Throwable) {
            emitServiceError(
                "No se pudo iniciar el servicio GPS en primer plano: ${t.javaClass.simpleName}: ${t.message ?: "permiso o restricción del sistema"}"
            )
            false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return try {
            val action = intent?.action.orEmpty()
            if (action == ACTION_STOP) {
                stopTracking()
                stopSelf()
                return START_NOT_STICKY
            }

            if (action == ACTION_FLUSH_QUEUE) {
                ServiceRepository.flushOfflineGpsQueue(applicationContext) { _, _ ->
                    if (activeServicioId.isNotEmpty()) refreshNotification()
                }
                return if (activeServicioId.isNotEmpty()) START_STICKY else START_NOT_STICKY
            }

            val servicioId = intent?.getStringExtra(EXTRA_SERVICIO_ID).orEmpty().trim()
            if (servicioId.isEmpty()) {
                stopSelf()
                return START_NOT_STICKY
            }

            val svc = ServiceRepository.findServiceByIdOrPlate(applicationContext, servicioId)
            if (svc == null) {
                stopTracking()
                stopSelf()
                return START_NOT_STICKY
            }

            if (!hasLocationPermission()) {
                activeServicioId = svc.servicioId
                emitServiceError("Sin permiso de ubicación activo para el servicio GPS (modo degradado).")
                stopTracking()
                stopSelf()
                return START_NOT_STICKY
            }

            val requestedWatch = action == ACTION_START_GEOFENCE_WATCH
            val extraRadius = intent?.getIntExtra(EXTRA_GEOFENCE_RADIUS_M, 0) ?: 0
            geofenceRadiusM = if (extraRadius > 0) {
                ServiceRepository.setGeofenceRadiusMeters(applicationContext, extraRadius)
            } else {
                ServiceRepository.getGeofenceRadiusMeters(applicationContext)
            }

            watchDriverCode = intent?.getStringExtra(EXTRA_DRIVER_CODE).orEmpty().ifBlank { svc.driverId }
            watchDriverName = intent?.getStringExtra(EXTRA_DRIVER_NAME).orEmpty().ifBlank { svc.driverName }
            watchDriverPlate = intent?.getStringExtra(EXTRA_DRIVER_PLATE).orEmpty().ifBlank { svc.plate }

            if (!requestedWatch && !svc.isActiveRun) {
                stopTracking()
                stopSelf()
                return START_NOT_STICKY
            }

            activeServicioId = svc.servicioId
            isGeofenceWatchMode = requestedWatch && !svc.isActiveRun
            activationInsideHits = 0
            stopInsideHits.clear()

            runCatching { ensureChannel() }
                .onFailure { Log.e(TAG, "Error creando canal de notificación: ${it.message}", it) }
            acquireOrRenewWakeLock()

            if (!startForegroundCompat(buildNotification())) {
                stopTracking()
                stopSelf()
                return START_NOT_STICKY
            }

            ensureTrackerRunning()
            handler.removeCallbacks(maintenanceRunnable)
            handler.postDelayed(maintenanceRunnable, RETRY_INTERVAL_MS)

            if (!isGeofenceWatchMode) {
                ServiceRepository.setGpsActiveState(applicationContext, activeServicioId, true)
            }
            START_STICKY
        } catch (t: Throwable) {
            emitServiceError("Fallo al arrancar TrackingForegroundService: ${t.javaClass.simpleName}: ${t.message ?: "error desconocido"}")
            runCatching { stopTracking() }
            runCatching { stopSelf() }
            START_NOT_STICKY
        }
    }

    private fun ensureTrackerRunning() {
        try {
            if (gpsTracker == null) {
                gpsTracker = GpsTracker(applicationContext) { lat, lng, acc, heading, speed ->
                    try {
                        handleLocationReading(lat, lng, acc, heading, speed)
                    } catch (t: Throwable) {
                        Log.e(TAG, "Error procesando lectura GPS: ${t.message}", t)
                    }
                }
            }
            val ok = gpsTracker?.start(minTimeMs = 5000L, minDistanceM = 12f) == true
            if (!ok && isGeofenceWatchMode) {
                // Reintenta en el ciclo periódico si el proveedor estaba temporalmente deshabilitado
                refreshNotification("Esperando señal GPS · geocerca ${geofenceRadiusM} m")
            } else if (!ok) {
                emitServiceError("El proveedor GPS del equipo está desactivado o no responde; reintentando en segundo plano.")
                refreshNotification("Esperando señal GPS del equipo...")
            }
        } catch (t: Throwable) {
            emitServiceError("No se pudo iniciar GpsTracker: ${t.javaClass.simpleName}: ${t.message ?: "error"}")
        }
    }

    private fun handleLocationReading(
        lat: Double,
        lng: Double,
        acc: Float,
        heading: Float?,
        speed: Float?
    ) {
        val currentId = activeServicioId
        if (currentId.isEmpty()) return
        val current = ServiceRepository.findServiceByIdOrPlate(applicationContext, currentId)
        if (current == null || current.archived) {
            stopTracking()
            stopSelf()
            return
        }

        geofenceRadiusM = ServiceRepository.getGeofenceRadiusMeters(applicationContext)
        val maxUsableAccuracy = maxOf(geofenceRadiusM.toFloat(), 120f)
        val accuracyAcceptable = acc <= 0f || acc <= maxUsableAccuracy

        // MODO 1: Vigilancia de geocerca del Usuario #1 para activación automática (2 lecturas seguidas)
        if (isGeofenceWatchMode && !current.isActiveRun) {
            val stop1 = ServiceRepository.resolveStopCoords(current, 0)
            val distM = GpsTracker.distanceMeters(lat, lng, stop1.first, stop1.second)
            if (accuracyAcceptable && distM <= geofenceRadiusM) {
                activationInsideHits++
                if (activationInsideHits >= REQUIRED_CONSECUTIVE_READINGS) {
                    val activated = ServiceRepository.activateServiceByGeofence(
                        context = applicationContext,
                        serviceId = current.servicioId,
                        driverId = watchDriverCode,
                        driverName = watchDriverName,
                        driverPlate = watchDriverPlate,
                        lat = lat,
                        lng = lng,
                        accuracyMeters = acc,
                        source = "AUTO_GEOFENCE"
                    )
                    if (activated != null) {
                        isGeofenceWatchMode = false
                        activationInsideHits = 0
                        ServiceRepository.setGpsActiveState(applicationContext, activated.servicioId, true)
                        sendBroadcast(Intent(ACTION_GEOFENCE_ACTIVATED).apply {
                            setPackage(packageName)
                            putExtra(EXTRA_SERVICIO_ID, activated.servicioId)
                            putExtra(EXTRA_TRIGGER_TYPE, "ACTIVATION")
                        })
                        refreshNotification()
                        return
                    }
                } else {
                    refreshNotification("Confirmando geocerca Usuario #1 (${activationInsideHits}/${REQUIRED_CONSECUTIVE_READINGS})")
                }
            } else {
                activationInsideHits = 0
            }
            return
        }

        // MODO 2: Servicio activo -> guardar punto por tramo y evaluar geocercas de paradas pendientes
        if (!current.isActiveRun) {
            stopTracking()
            stopSelf()
            return
        }

        ServiceRepository.updateLocation(
            context = applicationContext,
            servicioId = current.servicioId,
            lat = lat,
            lng = lng,
            accuracyMeters = acc,
            heading = heading,
            speed = speed
        )

        val audit = ServiceRepository.getServiceRouteAudit(applicationContext, current.servicioId)
        val currentPhase = audit?.currentPhase ?: RoutePhase.PICKUP
        if (currentPhase == RoutePhase.PICKUP && accuracyAcceptable) {
            val stops = current.effectivePassengers
            stops.forEachIndexed { idx, pax ->
                val alreadyArrived = audit?.hasArrivalFor(idx) == true
                if (!alreadyArrived) {
                    val coords = ServiceRepository.resolveStopCoords(current, idx)
                    val distM = GpsTracker.distanceMeters(lat, lng, coords.first, coords.second)
                    if (distM <= geofenceRadiusM) {
                        val hits = (stopInsideHits[idx] ?: 0) + 1
                        stopInsideHits[idx] = hits
                        if (hits >= REQUIRED_CONSECUTIVE_READINGS) {
                            stopInsideHits.remove(idx)
                            ServiceRepository.markStopArrival(
                                context = applicationContext,
                                serviceId = current.servicioId,
                                stopIndex = idx,
                                passengerName = pax.name,
                                lat = lat,
                                lng = lng,
                                source = "AUTO_GEOFENCE"
                            )
                            sendBroadcast(Intent(ACTION_GEOFENCE_ACTIVATED).apply {
                                setPackage(packageName)
                                putExtra(EXTRA_SERVICIO_ID, current.servicioId)
                                putExtra(EXTRA_TRIGGER_TYPE, "STOP_ARRIVAL")
                                putExtra(EXTRA_STOP_INDEX, idx)
                            })
                        }
                    } else {
                        stopInsideHits.remove(idx)
                    }
                }
            }
        }
        refreshNotification()
    }

    override fun onDestroy() {
        stopTracking()
        super.onDestroy()
    }

    private fun stopTracking() {
        handler.removeCallbacks(maintenanceRunnable)
        val stoppingId = activeServicioId
        val wasWatchOnly = isGeofenceWatchMode
        gpsTracker?.stop()
        gpsTracker = null
        activeServicioId = ""
        isGeofenceWatchMode = false
        activationInsideHits = 0
        stopInsideHits.clear()
        releaseWakeLock()
        if (stoppingId.isNotEmpty() && !wasWatchOnly) {
            ServiceRepository.setGpsActiveState(applicationContext, stoppingId, false)
        }
    }

    private fun acquireOrRenewWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PetroRutas:GpsTrackingLock").apply {
                    setReferenceCounted(false)
                }
            }
            wakeLock?.let { wl ->
                if (!wl.isHeld) {
                    wl.acquire(WAKE_LOCK_TIMEOUT_MS)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { wl ->
                if (wl.isHeld) wl.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.tracking_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
                mgr.createNotificationChannel(channel)
            }
        }
    }

    private fun refreshNotification(customText: String? = null) {
        try {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.notify(NOTIFICATION_ID, buildNotification(customText))
        } catch (t: Throwable) {
            Log.w(TAG, "No se pudo actualizar notificación GPS (¿permiso POST_NOTIFICATIONS?): ${t.message}")
        }
    }

    private fun buildNotification(customText: String? = null): Notification {
        val svc = if (activeServicioId.isNotEmpty()) {
            ServiceRepository.findServiceByIdOrPlate(applicationContext, activeServicioId)
        } else null
        val audit = if (activeServicioId.isNotEmpty()) {
            ServiceRepository.getServiceRouteAudit(applicationContext, activeServicioId)
        } else null
        val pendingOffline = ServiceRepository.getPendingOfflineGpsCount(applicationContext)
        val offlineSuffix = if (pendingOffline > 0) " · Cola offline: $pendingOffline" else ""

        val text = customText ?: if (isGeofenceWatchMode) {
            val plate = svc?.plate ?: watchDriverPlate
            "Vigilando geocerca Usuario #1 (${geofenceRadiusM} m) · $plate$offlineSuffix"
        } else {
            val plate = svc?.plate ?: activeServicioId
            val phaseLabel = audit?.currentPhase?.label ?: RoutePhase.PICKUP.label
            val doneStops = audit?.stopArrivals?.size ?: 0
            val totalStops = svc?.effectivePassengers?.size ?: 0
            "$plate · $phaseLabel ($doneStops/$totalStops)$offlineSuffix"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.tracking_notif_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val TAG = "TrackingFgService"
        const val ACTION_START = "co.petrosantander.rutas.ACTION_START_GPS"
        const val ACTION_START_GEOFENCE_WATCH = "co.petrosantander.rutas.ACTION_START_GEOFENCE_WATCH"
        const val ACTION_FLUSH_QUEUE = "co.petrosantander.rutas.ACTION_FLUSH_QUEUE"
        const val ACTION_STOP = "co.petrosantander.rutas.ACTION_STOP_GPS"
        const val ACTION_GEOFENCE_ACTIVATED = "co.petrosantander.rutas.ACTION_GEOFENCE_ACTIVATED"
        const val ACTION_SERVICE_ERROR = "co.petrosantander.rutas.ACTION_SERVICE_ERROR"

        const val EXTRA_SERVICIO_ID = "extra_servicio_id"
        const val EXTRA_DRIVER_CODE = "extra_driver_code"
        const val EXTRA_DRIVER_NAME = "extra_driver_name"
        const val EXTRA_DRIVER_PLATE = "extra_driver_plate"
        const val EXTRA_GEOFENCE_RADIUS_M = "extra_geofence_radius_m"
        const val EXTRA_TRIGGER_TYPE = "extra_trigger_type"
        const val EXTRA_STOP_INDEX = "extra_stop_index"
        const val EXTRA_ERROR_MESSAGE = "extra_error_message"

        private const val CHANNEL_ID = "petrorutas_gps_channel"
        private const val NOTIFICATION_ID = 4101
        private const val REQUIRED_CONSECUTIVE_READINGS = 2
        private const val RETRY_INTERVAL_MS = 25_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60_000L

        fun tryStart(context: Context, servicioId: String): Pair<Boolean, String?> {
            return try {
                val intent = Intent(context, TrackingForegroundService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_SERVICIO_ID, servicioId)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true to null
            } catch (t: Throwable) {
                val msg = "No se pudo iniciar GPS en primer plano: ${t.javaClass.simpleName}: ${t.message ?: "restricción del sistema"}"
                Log.e(TAG, msg, t)
                false to msg
            }
        }

        fun start(context: Context, servicioId: String) {
            tryStart(context, servicioId)
        }

        fun tryStartGeofenceWatch(
            context: Context,
            servicioId: String,
            driverCode: String,
            driverName: String,
            driverPlate: String,
            radiusMeters: Int = 0
        ): Pair<Boolean, String?> {
            return try {
                val intent = Intent(context, TrackingForegroundService::class.java).apply {
                    action = ACTION_START_GEOFENCE_WATCH
                    putExtra(EXTRA_SERVICIO_ID, servicioId)
                    putExtra(EXTRA_DRIVER_CODE, driverCode)
                    putExtra(EXTRA_DRIVER_NAME, driverName)
                    putExtra(EXTRA_DRIVER_PLATE, driverPlate)
                    if (radiusMeters > 0) putExtra(EXTRA_GEOFENCE_RADIUS_M, radiusMeters)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true to null
            } catch (t: Throwable) {
                val msg = "No se pudo iniciar geocerca en segundo plano: ${t.javaClass.simpleName}: ${t.message ?: "restricción del sistema"}"
                Log.e(TAG, msg, t)
                false to msg
            }
        }

        fun startGeofenceWatch(
            context: Context,
            servicioId: String,
            driverCode: String,
            driverName: String,
            driverPlate: String,
            radiusMeters: Int = 0
        ) {
            tryStartGeofenceWatch(context, servicioId, driverCode, driverName, driverPlate, radiusMeters)
        }

        fun flushQueue(context: Context) {
            val intent = Intent(context, TrackingForegroundService::class.java).apply {
                action = ACTION_FLUSH_QUEUE
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, TrackingForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
