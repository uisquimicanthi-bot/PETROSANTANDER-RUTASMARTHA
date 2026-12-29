package co.petrosantander.rutas.location

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ServiceRepository

/**
 * Servicio en primer plano para transmisión GPS persistente del conductor.
 * Solo publica Lat/Lng, estado y timestamp mientras el servicio esté tomado/activo.
 * Al marcar "Finalizado", se detiene de inmediato.
 */
class TrackingForegroundService : Service() {

    private var gpsTracker: GpsTracker? = null
    private var activeServicioId: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action.orEmpty()
        if (action == ACTION_STOP) {
            stopTracking()
            stopSelf()
            return START_NOT_STICKY
        }

        val servicioId = intent?.getStringExtra(EXTRA_SERVICIO_ID).orEmpty().trim()
        if (servicioId.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val svc = ServiceRepository.findServiceByIdOrPlate(applicationContext, servicioId)
        if (svc == null || !svc.isActiveRun) {
            stopTracking()
            stopSelf()
            return START_NOT_STICKY
        }
        activeServicioId = svc.servicioId

        ensureChannel()
        startForeground(NOTIFICATION_ID, buildNotification(activeServicioId))

        if (gpsTracker == null) {
            gpsTracker = GpsTracker(applicationContext) { lat, lng, acc, heading, speed ->
                if (activeServicioId.isNotEmpty()) {
                    val current = ServiceRepository.findServiceByIdOrPlate(applicationContext, activeServicioId)
                    if (current == null || !current.isActiveRun) {
                        stopTracking()
                        stopSelf()
                    } else {
                        ServiceRepository.updateLocation(
                            context = applicationContext,
                            servicioId = activeServicioId,
                            lat = lat,
                            lng = lng,
                            accuracyMeters = acc,
                            heading = heading,
                            speed = speed
                        )
                    }
                }
            }
        }
        val ok = gpsTracker?.start(minTimeMs = 5000L, minDistanceM = 15f) == true
        if (!ok) {
            stopTracking()
            stopSelf()
            return START_NOT_STICKY
        }
        ServiceRepository.setGpsActiveState(applicationContext, activeServicioId, true)
        return START_STICKY
    }

    override fun onDestroy() {
        stopTracking()
        super.onDestroy()
    }

    private fun stopTracking() {
        val stoppingId = activeServicioId
        gpsTracker?.stop()
        gpsTracker = null
        activeServicioId = ""
        if (stoppingId.isNotEmpty()) {
            ServiceRepository.setGpsActiveState(applicationContext, stoppingId, false)
        }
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

    private fun buildNotification(servicioId: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.tracking_notif_title))
            .setContentText("Servicio $servicioId · enviando ubicación en vivo")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        const val ACTION_START = "co.petrosantander.rutas.ACTION_START_GPS"
        const val ACTION_STOP = "co.petrosantander.rutas.ACTION_STOP_GPS"
        const val EXTRA_SERVICIO_ID = "extra_servicio_id"
        private const val CHANNEL_ID = "petrorutas_gps_channel"
        private const val NOTIFICATION_ID = 4101

        fun start(context: Context, servicioId: String) {
            val intent = Intent(context, TrackingForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SERVICIO_ID, servicioId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, TrackingForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
