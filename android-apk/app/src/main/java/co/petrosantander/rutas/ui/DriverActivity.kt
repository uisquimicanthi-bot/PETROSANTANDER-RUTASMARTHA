package co.petrosantander.rutas.ui

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.FirebaseBackend
import co.petrosantander.rutas.data.RoutePhase
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceRouteAudit
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.location.TrackingForegroundService
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * Modo CONDUCTOR (Ciclo cerrado + Tarjeta expandida unificada):
 *  - Bandeja estrictamente filtrada por la placa del conductor (onSnapshot en active_services).
 *  - Al tomar servicio: abre UNA sola tarjeta unificada heredada del lenguaje web:
 *    cabecera oscura con placa dinámica, emblema "arrive safe" centrado transparente,
 *    hora militar, modalidad, mapa OpenStreetMap en vivo, transmisión GPS,
 *    llamada al pasajero activo, chat en tiempo real (`trips/{tripId}/messages`),
 *    paradas compactas colapsables con navegación directa a Google Maps externo,
 *    referencia rápida, reporte de demora y 4 botones de estado.
 *  - Al oprimir "Finalizado": archiva la tarjeta, detiene el GPS y regresa a la bandeja.
 */
class DriverActivity : AppCompatActivity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    private var driverCode: String = ""
    private var driverPlate: String = ""
    private var driverNameExtra: String = ""
    private var activeServicioId: String = ""
    private var gpsStreaming: Boolean = false
    private var userManuallyPausedGps: Boolean = false
    private var pendingStartGpsServiceId: String = ""
    private var watchingGeofenceServiceId: String = ""
    private var showRawGpsDetails: Boolean = false
    private val expandedStopKeys: MutableSet<String> = mutableSetOf()
    private var initializedStopsForServiceId: String = ""
    private var geofenceReceiverRegistered: Boolean = false
    private var permissionPromptAttempted: Boolean = false
    private var degradedNoticeMessage: String = ""
    private var lastStartupError: String = ""
    private var dismissedPermissionBanner: Boolean = false

    private val geofenceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                TrackingForegroundService.ACTION_GEOFENCE_ACTIVATED -> {
                    val triggerType = intent.getStringExtra(TrackingForegroundService.EXTRA_TRIGGER_TYPE).orEmpty()
                    val sid = intent.getStringExtra(TrackingForegroundService.EXTRA_SERVICIO_ID).orEmpty()
                    if (triggerType == "ACTIVATION") {
                        watchingGeofenceServiceId = ""
                        activeServicioId = sid
                        gpsStreaming = true
                        Toast.makeText(
                            this@DriverActivity,
                            "Servicio activado automáticamente por geocerca (AUTO_GEOFENCE)",
                            Toast.LENGTH_LONG
                        ).show()
                    } else if (triggerType == "STOP_ARRIVAL") {
                        val stopIdx = intent.getIntExtra(TrackingForegroundService.EXTRA_STOP_INDEX, -1)
                        if (stopIdx >= 0) {
                            Toast.makeText(
                                this@DriverActivity,
                                "Parada #${stopIdx + 1} marcada por geocerca",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    if (!isFinishing && !isDestroyed) renderDriverView()
                }
                TrackingForegroundService.ACTION_SERVICE_ERROR -> {
                    val err = intent.getStringExtra(TrackingForegroundService.EXTRA_ERROR_MESSAGE).orEmpty()
                    if (err.isNotBlank()) {
                        lastStartupError = err
                        gpsStreaming = false
                        watchingGeofenceServiceId = ""
                        Log.e(TAG, "TrackingForegroundService reportó fallo: $err")
                        if (!isFinishing && !isDestroyed) renderDriverView()
                    }
                }
            }
        }
    }

    private var plateServicesHandle: FirebaseBackend.SubscriptionHandle? = null
    private var chatCountHandle: FirebaseBackend.SubscriptionHandle? = null
    private var chatSubscribedTripId: String = ""
    private var chatMessageCount: Int = 0
    private var isResumedState: Boolean = false

    private var driverMapView: UserOsmMapView? = null
    private var renderedActiveServiceId: String = ""
    private var activeHeaderHolder: LinearLayout? = null
    private var activeChatBtnLabel: TextView? = null
    private var activeRawCoordsText: TextView? = null
    private val manualMottoOffsetMap = mutableMapOf<String, Int>()

    private lateinit var headerHolder: LinearLayout
    private lateinit var contentContainer: LinearLayout

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val targetId = pendingStartGpsServiceId
        pendingStartGpsServiceId = ""
        permissionPromptAttempted = true
        if (fine || coarse) {
            ServiceRepository.setDriverGpsAuthorized(this, true)
            userManuallyPausedGps = false
            lastStartupError = ""
            if (!hasBackgroundLocationPermission()) {
                degradedNoticeMessage = "Falta 'Permitir todo el tiempo' para rastreo con pantalla apagada. Puedes abrir Ajustes o continuar en modo degradado."
            } else {
                degradedNoticeMessage = ""
            }
            if (targetId.isNotBlank()) {
                window?.decorView?.post {
                    if (!isFinishing && !isDestroyed) {
                        val started = startGpsFor(targetId, fromUserAction = false)
                        if (started) {
                            Toast.makeText(this, "Transmisión GPS iniciada", Toast.LENGTH_SHORT).show()
                        }
                        renderDriverView()
                    }
                }
                return@registerForActivityResult
            }
        } else {
            userManuallyPausedGps = true
            degradedNoticeMessage = "Permiso de ubicación denegado. La tarjeta sigue activa en modo degradado; puedes habilitarlo en Ajustes."
            Toast.makeText(this, degradedNoticeMessage, Toast.LENGTH_LONG).show()
        }
        if (!isFinishing && !isDestroyed) renderDriverView()
    }

    private val refreshTask = object : Runnable {
        override fun run() {
            if (!isFinishing && isResumedState) {
                val activeSvc = ServiceRepository.getDriverActiveService(
                    this@DriverActivity, driverCode, driverPlate
                )
                if (activeSvc != null && activeSvc.isActiveRun &&
                    renderedActiveServiceId == activeSvc.servicioId &&
                    driverMapView != null
                ) {
                    // Actualización ligera sin destruir el mapa ni interrumpir el zoom/paneo
                    updateActiveTelemetryOnly(activeSvc)
                } else {
                    renderDriverView()
                }
                uiHandler.postDelayed(this, 4500L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        driverCode = intent?.getStringExtra(EXTRA_DRIVER_CODE).orEmpty().trim()
            .ifBlank { ServiceRepository.getLastDriverId(this) }
        driverPlate = intent?.getStringExtra(EXTRA_DRIVER_PLATE).orEmpty().trim().uppercase(Locale.US)
        driverNameExtra = intent?.getStringExtra(EXTRA_DRIVER_NAME).orEmpty().trim()
        degradedNoticeMessage = intent?.getStringExtra(EXTRA_DEGRADED_NOTE).orEmpty()
        permissionPromptAttempted = savedInstanceState?.getBoolean(STATE_PERMISSION_PROMPTED, false)
            ?: (intent?.getBooleanExtra(EXTRA_SKIP_AUTO_PERMISSION_PROMPT, false) ?: false)
        lastStartupError = savedInstanceState?.getString(STATE_LAST_ERROR).orEmpty()

        val passedService = intent?.getStringExtra(EXTRA_SERVICIO_ID).orEmpty().trim()
        if (driverPlate.isEmpty() && passedService.isNotEmpty()) {
            try {
                val found = ServiceRepository.findServiceByIdOrPlate(this, passedService)
                if (found != null) {
                    driverPlate = found.plate
                    if (driverCode.isEmpty()) driverCode = found.driverId.ifBlank { found.vehicleCode }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Error resolviendo servicio inicial ($passedService): ${t.message}", t)
                lastStartupError = "No se pudo precargar el servicio inicial: ${t.javaClass.simpleName}"
            }
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_bg))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        headerHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(headerHolder)

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 10),
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 24)
            )
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)

        driverMapView = try {
            UserOsmMapView(this, mapHeightDp = 198)
        } catch (t: Throwable) {
            Log.e(TAG, "Error inicializando mapa OSM en Conductor: ${t.message}", t)
            lastStartupError = "Mapa en modo ligero: ${t.javaClass.simpleName}: ${t.message ?: "error gráfico"}"
            null
        }

        try {
            ServiceRepository.syncFromRemoteIfConfigured(this) { updated ->
                if (updated && !isFinishing && !isDestroyed) renderDriverView()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Sincronización remota diferida en Conductor: ${t.message}")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PERMISSION_PROMPTED, permissionPromptAttempted)
        outState.putString(STATE_LAST_ERROR, lastStartupError)
    }

    override fun onResume() {
        super.onResume()
        isResumedState = true
        runCatching { driverMapView?.onResume() }
            .onFailure { Log.w(TAG, "driverMapView.onResume falló: ${it.message}") }
        if (!geofenceReceiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(TrackingForegroundService.ACTION_GEOFENCE_ACTIVATED)
                    addAction(TrackingForegroundService.ACTION_SERVICE_ERROR)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(geofenceReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    registerReceiver(geofenceReceiver, filter)
                }
                geofenceReceiverRegistered = true
            } catch (t: Throwable) {
                Log.e(TAG, "No se pudo registrar geofenceReceiver: ${t.message}", t)
            }
        }
        runCatching { attachPlateServicesListener() }
            .onFailure {
                Log.e(TAG, "Error suscribiendo servicios por placa: ${it.message}", it)
                lastStartupError = "Error conectando bandeja en vivo: ${it.javaClass.simpleName}"
            }
        renderDriverView()
        uiHandler.removeCallbacks(refreshTask)
        uiHandler.postDelayed(refreshTask, 4500L)
    }

    override fun onPause() {
        isResumedState = false
        uiHandler.removeCallbacks(refreshTask)
        if (geofenceReceiverRegistered) {
            runCatching { unregisterReceiver(geofenceReceiver) }
            geofenceReceiverRegistered = false
        }
        detachPlateServicesListener()
        detachChatCountListener()
        runCatching { driverMapView?.onPause() }
        super.onPause()
    }

    override fun onDestroy() {
        detachPlateServicesListener()
        detachChatCountListener()
        runCatching { driverMapView?.onDetach() }
        driverMapView = null
        // Mantiene el rastreo GPS en segundo plano activo mientras exista un servicio en curso
        val activeSvc = runCatching { ServiceRepository.getDriverActiveService(this, driverCode, driverPlate) }.getOrNull()
        if (activeSvc == null || !activeSvc.isActiveRun) {
            if (watchingGeofenceServiceId.isEmpty() && (gpsStreaming || activeServicioId.isNotEmpty())) {
                stopGps(activeServicioId)
            }
        }
        super.onDestroy()
    }

    private fun attachPlateServicesListener() {
        detachPlateServicesListener()
        if (driverPlate.isBlank()) {
            val acc = ServiceRepository.getDriverAccounts().firstOrNull {
                it.code.equals(driverCode, ignoreCase = true) ||
                    it.idNumber.equals(driverCode, ignoreCase = true)
            }
            if (acc != null) driverPlate = acc.assignedPlate.uppercase(Locale.US)
        }
        if (driverPlate.isBlank()) return
        plateServicesHandle = FirebaseBackend.listenDriverServicesByPlate(
            context = this,
            driverPlate = driverPlate,
            onUpdated = {
                if (!isFinishing && isResumedState) renderDriverView()
            }
        )
    }

    private fun detachPlateServicesListener() {
        plateServicesHandle?.remove()
        plateServicesHandle = null
    }

    private fun syncChatCountListener(tripId: String?) {
        val clean = tripId.orEmpty().trim()
        if (!isResumedState || clean.isEmpty()) {
            detachChatCountListener()
            return
        }
        if (chatSubscribedTripId.equals(clean, ignoreCase = true) && chatCountHandle != null) return
        detachChatCountListener()
        chatSubscribedTripId = clean
        chatCountHandle = FirebaseBackend.listenTripMessages(
            context = this,
            tripId = clean,
            onMessages = { list ->
                chatMessageCount = list.size
                if (!isFinishing) {
                    activeChatBtnLabel?.text = if (chatMessageCount > 0) "Chat ($chatMessageCount)" else "Chat del viaje"
                }
            }
        )
    }

    private fun detachChatCountListener() {
        chatCountHandle?.remove()
        chatCountHandle = null
        chatSubscribedTripId = ""
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun hasBackgroundLocationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_BACKGROUND_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun openAppSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "No se pudo abrir Ajustes: ${t.message}", t)
            Toast.makeText(this, "Abre Ajustes > Aplicaciones > PetroRutas > Permisos", Toast.LENGTH_LONG).show()
        }
    }

    private fun requestGpsPermissionAndStart(servicioId: String) {
        try {
            pendingStartGpsServiceId = servicioId
            permissionPromptAttempted = true
            val perms = mutableListOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            locationPermissionLauncher.launch(perms.toTypedArray())
        } catch (t: Throwable) {
            Log.e(TAG, "No se pudo lanzar solicitud de permisos: ${t.message}", t)
            lastStartupError = "No se pudo solicitar permiso GPS: ${t.javaClass.simpleName}. Abre Ajustes para habilitarlo."
            degradedNoticeMessage = lastStartupError
            renderDriverView()
        }
    }

    private fun startGpsFor(servicioId: String, fromUserAction: Boolean = false): Boolean {
        if (servicioId.isBlank()) return false
        if (!hasLocationPermission()) {
            if (fromUserAction) {
                requestGpsPermissionAndStart(servicioId)
            } else {
                degradedNoticeMessage = "Permiso de ubicación pendiente: modo degradado activo."
            }
            gpsStreaming = false
            return false
        }
        return try {
            userManuallyPausedGps = false
            watchingGeofenceServiceId = ""
            activeServicioId = servicioId
            ServiceRepository.setDriverGpsAuthorized(this, true)
            ServiceRepository.setGpsActiveState(this, servicioId, true)
            val (ok, err) = TrackingForegroundService.tryStart(this, servicioId)
            if (ok) {
                gpsStreaming = true
                lastStartupError = ""
                true
            } else {
                gpsStreaming = false
                lastStartupError = err ?: "No se pudo iniciar el servicio GPS en primer plano."
                Log.e(TAG, lastStartupError)
                false
            }
        } catch (t: Throwable) {
            gpsStreaming = false
            lastStartupError = "Error iniciando GPS: ${t.javaClass.simpleName}: ${t.message ?: "error"}"
            Log.e(TAG, lastStartupError, t)
            false
        }
    }

    private fun startGeofenceWatchFor(svc: ServiceRecord) {
        if (!hasLocationPermission()) return
        if (!isResumedState) return
        if (watchingGeofenceServiceId.equals(svc.servicioId, ignoreCase = true)) return
        try {
            val radius = ServiceRepository.getGeofenceRadiusMeters(this)
            val (ok, err) = TrackingForegroundService.tryStartGeofenceWatch(
                context = this,
                servicioId = svc.servicioId,
                driverCode = driverCode,
                driverName = driverNameExtra,
                driverPlate = driverPlate.ifBlank { svc.plate },
                radiusMeters = radius
            )
            if (ok) {
                watchingGeofenceServiceId = svc.servicioId
            } else {
                watchingGeofenceServiceId = ""
                lastStartupError = err ?: "Geocerca en modo espera: activa permisos o reintenta."
                Log.w(TAG, lastStartupError)
            }
        } catch (t: Throwable) {
            watchingGeofenceServiceId = ""
            lastStartupError = "Error iniciando geocerca: ${t.javaClass.simpleName}: ${t.message ?: "error"}"
            Log.e(TAG, lastStartupError, t)
        }
    }

    private fun buildPermissionOrErrorBanner(): View? {
        val missingLoc = !hasLocationPermission()
        val missingBg = hasLocationPermission() && !hasBackgroundLocationPermission()
        val hasErr = lastStartupError.isNotBlank()
        if (!missingLoc && !missingBg && !hasErr && degradedNoticeMessage.isBlank()) return null
        if (dismissedPermissionBanner && !hasErr && !missingLoc) return null

        val bg = if (hasErr || missingLoc) Color.parseColor("#FEF3C7") else Color.parseColor("#EFF6FF")
        val stroke = if (hasErr || missingLoc) ContextCompat.getColor(this, R.color.ps_amber_dark) else Color.parseColor("#60A5FA")
        val txtCol = if (hasErr || missingLoc) Color.parseColor("#92400E") else Color.parseColor("#1E3A8A")

        val title = when {
            missingLoc -> "Ubicación no concedida · Modo degradado"
            hasErr -> "Aviso de arranque GPS (tarjeta disponible)"
            missingBg -> "Falta permiso 'Permitir todo el tiempo'"
            else -> "Aviso de permisos GPS"
        }
        val detail = when {
            hasErr -> lastStartupError
            missingLoc -> degradedNoticeMessage.ifBlank { "Puedes operar tu tarjeta manualmente o habilitar Ubicación en Ajustes." }
            missingBg -> "La ruta funciona en primer plano. Para transmitir con pantalla apagada, activa 'Permitir todo el tiempo' en Ajustes."
            else -> degradedNoticeMessage
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(bg, 12f, this@DriverActivity, stroke, 1.2f)
            setPadding(dp(this@DriverActivity, 12), dp(this@DriverActivity, 10), dp(this@DriverActivity, 12), dp(this@DriverActivity, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@DriverActivity, 10) }

            addView(TextView(this@DriverActivity).apply {
                text = title
                setTextColor(txtCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
            })
            addView(TextView(this@DriverActivity).apply {
                text = detail
                setTextColor(txtCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, dp(this@DriverActivity, 3), 0, dp(this@DriverActivity, 8))
            })

            val btnRow = LinearLayout(this@DriverActivity).apply { orientation = LinearLayout.HORIZONTAL }
            btnRow.addView(
                UiHelpers.createActionButton(
                    context = this@DriverActivity,
                    label = "Abrir Ajustes",
                    bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy),
                    textColor = Color.WHITE,
                    minHeightDp = 36
                ) {
                    openAppSettings()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(this@DriverActivity, 6)
                    }
                }
            )
            btnRow.addView(
                UiHelpers.createActionButton(
                    context = this@DriverActivity,
                    label = if (missingLoc) "Permitir GPS" else if (hasErr) "Reintentar" else "Seguir así",
                    bgColor = Color.WHITE,
                    textColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy),
                    strokeColor = stroke,
                    minHeightDp = 36
                ) {
                    if (missingLoc) {
                        requestGpsPermissionAndStart(activeServicioId)
                    } else if (hasErr) {
                        lastStartupError = ""
                        watchingGeofenceServiceId = ""
                        renderDriverView()
                    } else {
                        dismissedPermissionBanner = true
                        renderDriverView()
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            addView(btnRow)
        }
    }

    private fun stopGps(servicioIdOverride: String = activeServicioId) {
        val targetId = servicioIdOverride.trim()
        watchingGeofenceServiceId = ""
        TrackingForegroundService.stop(this)
        if (targetId.isNotEmpty()) {
            ServiceRepository.setGpsActiveState(this, targetId, false)
        }
        gpsStreaming = false
    }

    private fun updateHeader(kicker: String, subtitle: String) {
        headerHolder.removeAllViews()
        val exitBtn = UiHelpers.createHeaderPillButton(this, "Salir") {
            stopGps(activeServicioId)
            finish()
        }
        headerHolder.addView(
            UiHelpers.createCorporateHeader(
                context = this,
                kicker = kicker,
                title = driverNameExtra.ifBlank { "Móvil ${driverPlate.ifBlank { driverCode }}" },
                subtitle = subtitle,
                rightView = exitBtn,
                showBackArrow = true,
                onBackClick = {
                    stopGps(activeServicioId)
                    finish()
                }
            )
        )
    }

    private fun renderDriverView() {
        if (isFinishing || isDestroyed) return
        try {
            val activeSvc = runCatching {
                ServiceRepository.getDriverActiveService(this, driverCode, driverPlate)
            }.onFailure {
                Log.e(TAG, "Error consultando servicio activo: ${it.message}", it)
                lastStartupError = "No se pudo leer el servicio activo: ${it.javaClass.simpleName}"
            }.getOrNull()

            if (activeSvc != null && activeSvc.isActiveRun) {
                activeServicioId = activeSvc.servicioId
                if (!gpsStreaming && !userManuallyPausedGps && ServiceRepository.isDriverGpsAuthorized(this) && hasLocationPermission() && lastStartupError.isBlank()) {
                    startGpsFor(activeSvc.servicioId, fromUserAction = false)
                }
                runCatching { syncChatCountListener(activeSvc.servicioId) }
                updateHeader(
                    kicker = "SERVICIO ACTIVO · ${activeSvc.servicioId}",
                    subtitle = "${activeSvc.plate} · ${activeSvc.status.label}"
                )
                contentContainer.removeAllViews()
                buildPermissionOrErrorBanner()?.let { contentContainer.addView(it) }
                renderedActiveServiceId = activeSvc.servicioId
                renderUnifiedActiveCard(activeSvc)
            } else {
                if (watchingGeofenceServiceId.isEmpty() && (gpsStreaming || activeServicioId.isNotEmpty())) {
                    stopGps(activeServicioId)
                    activeServicioId = ""
                }
                runCatching { syncChatCountListener(null) }
                chatMessageCount = 0
                renderedActiveServiceId = ""
                activeHeaderHolder = null
                activeChatBtnLabel = null
                activeRawCoordsText = null
                userManuallyPausedGps = false
                showRawGpsDetails = false
                initializedStopsForServiceId = ""
                expandedStopKeys.clear()
                updateHeader(
                    kicker = "BANDEJA CONDUCTOR · ${driverCode.ifBlank { driverPlate }}",
                    subtitle = "Bandeja · sin viaje activo"
                )
                contentContainer.removeAllViews()
                buildPermissionOrErrorBanner()?.let { contentContainer.addView(it) }
                renderInbox()
            }
        } catch (t: Throwable) {
            val errMsg = "Fallo al cargar la tarjeta del conductor: ${t.javaClass.simpleName}: ${t.message ?: "error inesperado"}"
            Log.e(TAG, errMsg, t)
            lastStartupError = errMsg
            runCatching {
                updateHeader(
                    kicker = "MODO SEGURO CONDUCTOR",
                    subtitle = driverPlate.ifBlank { driverCode }
                )
                contentContainer.removeAllViews()
                contentContainer.addView(
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = UiHelpers.roundedBg(
                            Color.parseColor("#FEF3C7"), 14f, this@DriverActivity,
                            ContextCompat.getColor(this@DriverActivity, R.color.ps_amber_dark), 1.5f
                        )
                        setPadding(dp(this@DriverActivity, 16), dp(this@DriverActivity, 16), dp(this@DriverActivity, 16), dp(this@DriverActivity, 16))
                        addView(TextView(this@DriverActivity).apply {
                            text = "La vista se recuperó en modo seguro"
                            setTextColor(Color.parseColor("#92400E"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        })
                        addView(TextView(this@DriverActivity).apply {
                            text = errMsg
                            setTextColor(Color.parseColor("#78350F"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(0, dp(this@DriverActivity, 6), 0, dp(this@DriverActivity, 12))
                        })
                        addView(
                            UiHelpers.createActionButton(
                                context = this@DriverActivity,
                                label = "Reintentar carga",
                                bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy),
                                textColor = Color.WHITE,
                                minHeightDp = 44
                            ) {
                                lastStartupError = ""
                                renderDriverView()
                            }
                        )
                    }
                )
            }
        }
    }

    private fun updateActiveTelemetryOnly(rec: ServiceRecord) {
        val assessment = ServiceRepository.assessDelayAndEta(rec)
        val extraRight = formatCompactTelemetryRight(rec, assessment.distanceKm, assessment.etaMinutes)
        activeHeaderHolder?.let { holder ->
            holder.removeAllViews()
            holder.addView(
                UnifiedServiceCard.createBrandedHeroHeader(
                    context = this,
                    rec = rec,
                    compact = false,
                    forceSignalPaused = !gpsStreaming,
                    extraStatusRight = extraRight
                )
            )
        }
        activeChatBtnLabel?.text = if (chatMessageCount > 0) "Chat ($chatMessageCount)" else "Chat del viaje"
        activeRawCoordsText?.text = buildRawCoordsString(rec)
        updateDriverMap(rec)
    }

    private fun updateDriverMap(rec: ServiceRecord) {
        if (driverMapView == null) return
        try {
        val assessment = ServiceRepository.assessDelayAndEta(rec)
        val pickupCoords = when {
            rec.hasPickupCoords -> rec.pickupLat!! to rec.pickupLng!!
            else -> ServiceRepository.resolvePickupCoords(rec)
        }
        val activeIdx = resolveActiveStopIndex(rec)
        val activePax = rec.effectivePassengers.getOrNull(activeIdx)
        val targetLabel = activePax?.name?.trim()?.takeIf { it.isNotEmpty() }?.let {
            "Parada ${activeIdx + 1} · $it"
        } ?: "Parada activa"

        driverMapView?.updateState(
            vehicleLat = rec.lat,
            vehicleLng = rec.lng,
            heading = rec.heading,
            vehiclePlate = rec.plate,
            vehicleType = rec.type,
            gpsUpdatedAtMs = rec.gpsUpdatedAt,
            userLat = pickupCoords?.first,
            userLng = pickupCoords?.second,
            userLabel = targetLabel,
            isActiveRun = rec.isActiveRun && gpsStreaming,
            distanceKm = if (pickupCoords != null) assessment.distanceKm else null,
            etaMinutes = if (pickupCoords != null) assessment.etaMinutes else null,
            gpsActive = if (gpsStreaming) rec.gpsActive else false,
            speed = rec.speed
        )

        val audit = ServiceRepository.getServiceRouteAudit(this, rec.servicioId)
        val radiusM = audit?.geofenceRadiusM ?: ServiceRepository.getGeofenceRadiusMeters(this)
        val currentPhase = audit?.currentPhase ?: if (rec.status == ServiceStatus.EN_RUTA) RoutePhase.TRANSFER else RoutePhase.PICKUP
        val stopPins = rec.effectivePassengers.mapIndexed { idx, pax ->
            val coords = ServiceRepository.resolveStopCoords(rec, idx)
            val arrival = audit?.arrivalFor(idx)
            UserOsmMapView.MapStopPin(
                number = idx + 1,
                label = pax.name.ifBlank { "Usuario #${idx + 1}" },
                lat = arrival?.lat ?: coords.first,
                lng = arrival?.lng ?: coords.second,
                arrived = arrival != null,
                arrivedTimeLabel = if (arrival != null && arrival.arrivedAtMs > 0L) UiHelpers.formatTime(arrival.arrivedAtMs) else "",
                source = arrival?.source.orEmpty()
            )
        }
        val nextPendingStopIdx = rec.effectivePassengers.indices.firstOrNull { audit?.hasArrivalFor(it) != true }
        val geofenceCenter = if (currentPhase == RoutePhase.PICKUP && nextPendingStopIdx != null) {
            ServiceRepository.resolveStopCoords(rec, nextPendingStopIdx)
        } else null
        val destCoords = ServiceRepository.resolveDestinationCoords(rec)
        val resolvedDest = ServiceRepository.resolveReadableDestination(
            rec.destination, rec.origin, rec.serviceMode, rec.anchorTag, rec.note
        )

        driverMapView?.updateSegmentedRoute(
            pickupPoints = audit?.pickupPoints.orEmpty(),
            transferPoints = audit?.transferPoints.orEmpty(),
            stops = stopPins,
            destinationPoint = destCoords,
            destinationLabel = resolvedDest,
            geofenceCenter = geofenceCenter,
            geofenceRadiusM = radiusM,
            currentPhase = currentPhase
        )
        } catch (t: Throwable) {
            Log.e(TAG, "Error actualizando mapa del conductor: ${t.message}", t)
        }
    }

    private fun formatCompactTelemetryRight(
        rec: ServiceRecord,
        distanceKm: Double?,
        etaMinutes: Int?
    ): String {
        val distEta = if (distanceKm != null && etaMinutes != null) {
            val d = if (distanceKm < 1.0) "${(distanceKm * 1000.0).toInt()} m"
            else String.format(Locale.US, "%.1f km", distanceKm)
            "$d · ~${etaMinutes}m"
        } else ""
        val timeShort = if (rec.gpsUpdatedAt > 0L) UiHelpers.formatTime(rec.gpsUpdatedAt) else ""
        return listOf(distEta, timeShort).filter { it.isNotBlank() }.joinToString(" · ")
    }

    private fun buildRawCoordsString(rec: ServiceRecord): String =
        if (rec.hasGps) {
            val spdTxt = rec.speed?.let { " · ${(it * 3.6f).toInt()} km/h" }.orEmpty()
            val hdgTxt = rec.heading?.let { " · Rumbo ${(((it.toInt() % 360) + 360) % 360)}°" }.orEmpty()
            "Lat ${String.format(Locale.US, "%.5f", rec.lat)} · Lng ${String.format(Locale.US, "%.5f", rec.lng)}$spdTxt$hdgTxt"
        } else {
            "Sin coordenadas GPS registradas todavía."
        }

    private fun isStopArrived(audit: ServiceRouteAudit?, stopIndex: Int): Boolean =
        audit?.hasArrivalFor(stopIndex) == true

    private fun resolveActiveStopIndex(rec: ServiceRecord, audit: ServiceRouteAudit? = ServiceRepository.getServiceRouteAudit(this, rec.servicioId)): Int {
        val passengers = rec.effectivePassengers
        if (passengers.isEmpty()) return 0
        val expandedFirst = passengers.indices.firstOrNull {
            "${rec.servicioId}:$it" in expandedStopKeys && !isStopArrived(audit, it)
        }
        if (expandedFirst != null) return expandedFirst
        val pendingFirst = passengers.indices.firstOrNull { !isStopArrived(audit, it) }
        return pendingFirst ?: 0
    }

    private fun showGeofenceRadiusDialog() {
        val options = intArrayOf(50, 100, 150, 250)
        val labels = options.map { "${it} m" }.toTypedArray()
        val current = ServiceRepository.getGeofenceRadiusMeters(this)
        val checkedIdx = options.indexOf(current).coerceAtLeast(1)
        AlertDialog.Builder(this)
            .setTitle("Radio de geocerca (Usuario #1 y paradas)")
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val chosen = options[which]
                ServiceRepository.setGeofenceRadiusMeters(this, chosen)
                Toast.makeText(this, "Geocerca configurada en $chosen m", Toast.LENGTH_SHORT).show()
                watchingGeofenceServiceId = ""
                dialog.dismiss()
                renderDriverView()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun renderInbox() {
        val inbox = ServiceRepository.getDriverInboxServices(this, driverCode, driverPlate)
        val archivedCount = ServiceRepository.getArchivedCountForDriver(this, driverCode, driverPlate)
        val topAssigned = inbox.firstOrNull()
        val radiusM = ServiceRepository.getGeofenceRadiusMeters(this)
        val offlinePending = ServiceRepository.getPendingOfflineGpsCount(this)

        // Inicia automáticamente la vigilancia de geocerca del Usuario #1 si hay servicio asignado y permiso
        if (topAssigned != null && hasLocationPermission()) {
            startGeofenceWatchFor(topAssigned)
        }

        val idleCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@DriverActivity, R.color.ps_navy_soft), 12f,
                this@DriverActivity,
                ContextCompat.getColor(this@DriverActivity, R.color.ps_border), 1f
            )
            setPadding(dp(this@DriverActivity, 14), dp(this@DriverActivity, 10), dp(this@DriverActivity, 14), dp(this@DriverActivity, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@DriverActivity, 10) }

            addView(
                LinearLayout(this@DriverActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(
                        TextView(this@DriverActivity).apply {
                            text = if (topAssigned != null && hasLocationPermission()) {
                                "GEOCERCA ACTIVA · ${radiusM} m · 2 lecturas"
                            } else {
                                "GEOCERCA ${radiusM} m · PENDIENTE PERMISO GPS"
                            }
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            letterSpacing = 0.05f
                        }
                    )
                    addView(
                        TextView(this@DriverActivity).apply {
                            text = if (topAssigned != null) {
                                "Al entrar a ${radiusM} m del Usuario #1 (${topAssigned.plate}) se activa automáticamente."
                            } else {
                                "Sin ruta asignada. Al recibir una se vigilará la geocerca automáticamente."
                            }
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setPadding(0, dp(this@DriverActivity, 2), 0, 0)
                        }
                    )
                }
            )
            addView(
                TextView(this@DriverActivity).apply {
                    text = "Cerrados: $archivedCount"
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_text))
                    background = UiHelpers.roundedBg(
                        ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_soft), 7f,
                        this@DriverActivity,
                        ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_border), 1f
                    )
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(dp(this@DriverActivity, 8), dp(this@DriverActivity, 4), dp(this@DriverActivity, 8), dp(this@DriverActivity, 4))
                }
            )
        }
        contentContainer.addView(idleCard)

        // Controles compactos de geocerca configurable y cola GPS offline
        val geoControlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@DriverActivity, 8) }

            addView(
                UiHelpers.createActionButton(
                    context = this@DriverActivity,
                    label = "Radio geocerca: ${radiusM} m",
                    bgColor = Color.WHITE,
                    textColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy),
                    strokeColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_border),
                    minHeightDp = 38
                ) {
                    showGeofenceRadiusDialog()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(this@DriverActivity, 6)
                    }
                }
            )

            addView(
                UiHelpers.createActionButton(
                    context = this@DriverActivity,
                    label = if (offlinePending > 0) "Cola offline ($offlinePending)" else "Cola offline: 0",
                    bgColor = if (offlinePending > 0) ContextCompat.getColor(this@DriverActivity, R.color.ps_amber_soft) else Color.WHITE,
                    textColor = if (offlinePending > 0) ContextCompat.getColor(this@DriverActivity, R.color.ps_amber_text) else ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted),
                    strokeColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_border),
                    minHeightDp = 38
                ) {
                    TrackingForegroundService.flushQueue(this@DriverActivity)
                    ServiceRepository.flushOfflineGpsQueue(this@DriverActivity) { sent, remaining ->
                        Toast.makeText(
                            this@DriverActivity,
                            "Sincronizados: $sent · Pendientes: $remaining",
                            Toast.LENGTH_SHORT
                        ).show()
                        renderDriverView()
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
        }
        contentContainer.addView(geoControlRow)

        contentContainer.addView(
            UiHelpers.createActionButton(
                context = this,
                label = "Actualizar bandeja desde Central",
                bgColor = Color.WHITE,
                textColor = ContextCompat.getColor(this, R.color.ps_navy),
                strokeColor = ContextCompat.getColor(this, R.color.ps_border),
                minHeightDp = 40
            ) {
                ServiceRepository.syncFromRemoteIfConfigured(this) { ok ->
                    Toast.makeText(
                        this,
                        if (ok) "Bandeja sincronizada" else "Mostrando cola local sin conexión",
                        Toast.LENGTH_SHORT
                    ).show()
                    renderDriverView()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@DriverActivity, 8) }
            }
        )

        contentContainer.addView(
            UiHelpers.createSectionTitle(
                this,
                "Servicios placa ${driverPlate.ifBlank { driverCode }} (${inbox.size})"
            )
        )

        if (inbox.isEmpty()) {
            contentContainer.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = UiHelpers.roundedBg(
                        Color.WHITE, 16f, this@DriverActivity,
                        ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light), 1f
                    )
                    setPadding(dp(this@DriverActivity, 20), dp(this@DriverActivity, 28), dp(this@DriverActivity, 20), dp(this@DriverActivity, 28))
                    addView(
                        TextView(this@DriverActivity).apply {
                            text = "Sin servicios pendientes por ahora"
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                    addView(
                        TextView(this@DriverActivity).apply {
                            text = "Cuando Central o la cola web asignen una ruta a tu placa aparecerá aquí."
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            gravity = Gravity.CENTER
                            setPadding(0, dp(this@DriverActivity, 4), 0, 0)
                        }
                    )
                }
            )
            return
        }

        inbox.forEach { svc ->
            val card = UnifiedServiceCard.createCardShell(this, isActive = svc.isActiveRun, isVip = svc.isVip).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@DriverActivity, 12) }
            }

            card.addView(
                UnifiedServiceCard.createBrandedHeroHeader(
                    context = this,
                    rec = svc,
                    compact = true,
                    forceSignalPaused = true,
                    extraStatusRight = if (svc.sourceQueue == "web") "Cola web" else "Central"
                )
            )

            val body = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                if (svc.isVip) setBackgroundColor(Color.WHITE)
                setPadding(dp(this@DriverActivity, 13), dp(this@DriverActivity, 11), dp(this@DriverActivity, 13), dp(this@DriverActivity, 13))

                addView(UiHelpers.createRouteTimeline(this@DriverActivity, svc.origin, svc.destination))

                val paxCount = svc.effectivePassengers.size
                val names = svc.effectivePassengers.joinToString(", ") { it.name.trim() }
                addView(
                    TextView(this@DriverActivity).apply {
                        text = if (paxCount > 1) "Pasajeros ($paxCount): $names" else "Pasajero: $names"
                        setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(this@DriverActivity, 8), 0, dp(this@DriverActivity, 10))
                    }
                )

                addView(
                    UiHelpers.createActionButton(
                        context = this@DriverActivity,
                        label = "Activar servicio manualmente",
                        bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_teal),
                        textColor = Color.WHITE,
                        minHeightDp = 46
                    ) {
                        val stop1 = ServiceRepository.resolveStopCoords(svc, 0)
                        val taken = ServiceRepository.activateServiceByGeofence(
                            context = this@DriverActivity,
                            serviceId = svc.servicioId,
                            driverId = driverCode,
                            driverName = driverNameExtra,
                            driverPlate = driverPlate.ifBlank { svc.plate },
                            lat = svc.lat ?: stop1.first,
                            lng = svc.lng ?: stop1.second,
                            accuracyMeters = svc.gpsAccuracyMeters ?: 0f,
                            source = "MANUAL"
                        )
                        if (taken != null) {
                            watchingGeofenceServiceId = ""
                            activeServicioId = taken.servicioId
                            startGpsFor(taken.servicioId, fromUserAction = true)
                            Toast.makeText(
                                this@DriverActivity,
                                "Servicio ${taken.servicioId} activado (MANUAL)",
                                Toast.LENGTH_SHORT
                            ).show()
                            renderDriverView()
                        }
                    }
                )
            }
            card.addView(body)
            card.addView(
                UnifiedServiceCard.createDailyMottoFooter(
                    context = this,
                    rec = svc,
                    isVip = svc.isVip,
                    isUserCard = false,
                    manualOffset = manualMottoOffsetMap[svc.servicioId] ?: 0
                )
            )
            contentContainer.addView(card)
        }
    }

    private fun renderUnifiedActiveCard(rec: ServiceRecord) {
        val assessment = ServiceRepository.assessDelayAndEta(rec)
        val passengers = rec.effectivePassengers
        val audit = ServiceRepository.getServiceRouteAudit(this, rec.servicioId)
        val currentPhase = audit?.currentPhase ?: if (rec.status == ServiceStatus.EN_RUTA) RoutePhase.TRANSFER else RoutePhase.PICKUP
        val offlinePending = ServiceRepository.getPendingOfflineGpsCount(this)

        if (initializedStopsForServiceId != rec.servicioId) {
            initializedStopsForServiceId = rec.servicioId
            expandedStopKeys.clear()
            if (passengers.isNotEmpty()) {
                val nextIdx = passengers.indices.firstOrNull { !isStopArrived(audit, it) } ?: 0
                expandedStopKeys.add("${rec.servicioId}:$nextIdx")
            }
        }

        val activeIdx = resolveActiveStopIndex(rec, audit)
        val activePax = passengers.getOrNull(activeIdx)
        val activePaxHasPhone = activePax?.phone?.any { it.isDigit() } == true

        // 1) Única tarjeta unificada expandida (misma base normal y VIP para activación y seguimiento)
        val card = UnifiedServiceCard.createCardShell(this, isActive = true, isVip = rec.isVip).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Cabecera oscura con placa dinámica, emblema "arrive safe" centrado y estado GPS
        val heroHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroHolder.addView(
            UnifiedServiceCard.createBrandedHeroHeader(
                context = this,
                rec = rec,
                compact = false,
                forceSignalPaused = !gpsStreaming,
                extraStatusRight = formatCompactTelemetryRight(rec, assessment.distanceKm, assessment.etaMinutes)
            )
        )
        activeHeaderHolder = heroHolder
        card.addView(heroHolder)

        val bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        // Banda compacta de tramo actual (Recogidas ámbar / Traslado final verde) + auditoría de activación
        val isPickupPhase = currentPhase == RoutePhase.PICKUP
        val phaseBg = if (isPickupPhase) Color.parseColor("#FEF3C7") else Color.parseColor("#D1FAE5")
        val phaseStroke = if (isPickupPhase) ContextCompat.getColor(this, R.color.ps_route_pickup) else ContextCompat.getColor(this, R.color.ps_route_transfer)
        val phaseTextCol = if (isPickupPhase) Color.parseColor("#92400E") else Color.parseColor("#065F46")

        val phaseBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(phaseBg, 10f, this@DriverActivity, phaseStroke, 1.2f)
            setPadding(dp(this@DriverActivity, 10), dp(this@DriverActivity, 8), dp(this@DriverActivity, 10), dp(this@DriverActivity, 8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(this@DriverActivity, 12), dp(this@DriverActivity, 10), dp(this@DriverActivity, 12), 0)
            }

            val topRow = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    TextView(this@DriverActivity).apply {
                        text = if (isPickupPhase) "TRAMO 1 · RECOGIDAS" else "TRAMO 2 · TRASLADO FINAL"
                        setTextColor(phaseTextCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
                addView(
                    TextView(this@DriverActivity).apply {
                        text = if (isPickupPhase) "Pasar a traslado →" else "← Volver a recogidas"
                        setTextColor(Color.WHITE)
                        background = UiHelpers.roundedBg(phaseStroke, 7f, this@DriverActivity)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(dp(this@DriverActivity, 8), dp(this@DriverActivity, 4), dp(this@DriverActivity, 8), dp(this@DriverActivity, 4))
                        setOnClickListener {
                            val nextPhase = if (isPickupPhase) RoutePhase.TRANSFER else RoutePhase.PICKUP
                            ServiceRepository.setRoutePhaseManual(this@DriverActivity, rec.servicioId, nextPhase)
                            renderDriverView()
                        }
                    }
                )
            }
            addView(topRow)

            val actSource = audit?.activationSource?.ifBlank { "MANUAL" } ?: "MANUAL"
            val actTime = if ((audit?.activatedAtMs ?: 0L) > 0L) UiHelpers.formatTime(audit!!.activatedAtMs) else "--:--"
            val actCoord = if (audit?.activationLat != null && audit.activationLng != null) {
                "${String.format(Locale.US, "%.4f", audit.activationLat)}, ${String.format(Locale.US, "%.4f", audit.activationLng)}"
            } else "sin coord"
            val offlineNote = if (offlinePending > 0) " · Cola offline: $offlinePending" else ""
            addView(
                TextView(this@DriverActivity).apply {
                    text = "Activación: $actSource · $actTime · $actCoord$offlineNote"
                    setTextColor(phaseTextCol)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setPadding(0, dp(this@DriverActivity, 3), 0, 0)
                    setOnClickListener {
                        if (offlinePending > 0) {
                            ServiceRepository.flushOfflineGpsQueue(this@DriverActivity) { sent, remaining ->
                                Toast.makeText(
                                    this@DriverActivity,
                                    "Reintento offline: $sent enviados, $remaining pendientes",
                                    Toast.LENGTH_SHORT
                                ).show()
                                renderDriverView()
                            }
                        }
                    }
                }
            )
        }
        bodyContainer.addView(phaseBanner)

        // Alerta de demora si está activa
        if (assessment.isDelayed) {
            bodyContainer.addView(
                UiHelpers.createDelayAlertBanner(
                    context = this,
                    title = "DEMORA ACTIVA: ${assessment.reasonLabel.uppercase(Locale.getDefault())}",
                    detail = "",
                    onClick = { showDelayReasonDialog(rec) }
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        setMargins(dp(this@DriverActivity, 12), dp(this@DriverActivity, 10), dp(this@DriverActivity, 12), 0)
                    }
                }
            )
        }

        // 2) Sección de Mapa gratuito OpenStreetMap integrado + switch compacto "Transmitir GPS"
        val mapSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 8)
            )
        }
        val mapSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        UnifiedServiceCard.attachReusableMap(mapSlot, driverMapView)
        mapSection.addView(mapSlot)
        updateDriverMap(rec)

        val gpsControlBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(this@DriverActivity, 2), dp(this@DriverActivity, 6), 0, 0)

            addView(
                TextView(this@DriverActivity).apply {
                    text = if (showRawGpsDetails) "Ocultar coords ▴" else "Ver coords ▾"
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        showRawGpsDetails = !showRawGpsDetails
                        renderDriverView()
                    }
                }
            )

            addView(
                TextView(this@DriverActivity).apply {
                    text = "Transmitir GPS"
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(this@DriverActivity, 6) }
                }
            )

            addView(
                Switch(this@DriverActivity).apply {
                    showText = false
                    contentDescription = "Transmitir GPS"
                    isChecked = gpsStreaming
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) {
                            userManuallyPausedGps = false
                            val started = startGpsFor(rec.servicioId, fromUserAction = true)
                            if (started) {
                                Toast.makeText(
                                    this@DriverActivity,
                                    "Transmitiendo GPS para ${rec.servicioId}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        } else {
                            userManuallyPausedGps = true
                            stopGps(rec.servicioId)
                            Toast.makeText(
                                this@DriverActivity,
                                "Transmisión GPS pausada",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        renderDriverView()
                    }
                }
            )
        }
        mapSection.addView(gpsControlBar)

        if (showRawGpsDetails) {
            val coordsTv = TextView(this).apply {
                text = buildRawCoordsString(rec)
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@DriverActivity, R.color.ps_surface_alt),
                    8f,
                    this@DriverActivity,
                    ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light),
                    1f
                )
                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.MONOSPACE
                setPadding(dp(this@DriverActivity, 9), dp(this@DriverActivity, 6), dp(this@DriverActivity, 9), dp(this@DriverActivity, 6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@DriverActivity, 5) }
            }
            activeRawCoordsText = coordsTv
            mapSection.addView(coordsTv)
        } else {
            activeRawCoordsText = null
        }
        bodyContainer.addView(mapSection)
        bodyContainer.addView(UnifiedServiceCard.createHairlineDivider(this))

        // 3) Barra interactiva del Conductor: Llamar pasajero activo + Chat del viaje + Ruta
        val actionsSection = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 10),
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 10)
            )

            addView(
                UnifiedServiceCard.createInteractivePillButton(
                    context = this@DriverActivity,
                    label = if (activePaxHasPhone) "Llamar P${activeIdx + 1}" else "Sin tel.",
                    bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_bg),
                    textColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_blue),
                    strokeColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_border),
                    showPhoneIcon = activePaxHasPhone,
                    enabled = activePaxHasPhone
                ) {
                    activePax?.phone?.let { UiHelpers.dialPhone(this@DriverActivity, it) }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(this@DriverActivity, 6)
                    }
                }
            )

            val chatBtn = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@DriverActivity, R.color.ps_teal), 11f, this@DriverActivity
                )
                minimumHeight = dp(this@DriverActivity, 42)
                setPadding(dp(this@DriverActivity, 10), dp(this@DriverActivity, 8), dp(this@DriverActivity, 10), dp(this@DriverActivity, 8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                    marginEnd = dp(this@DriverActivity, 6)
                }
                val chatLabel = TextView(this@DriverActivity).apply {
                    text = if (chatMessageCount > 0) "Chat ($chatMessageCount)" else "Chat del viaje"
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    maxLines = 1
                }
                activeChatBtnLabel = chatLabel
                addView(chatLabel)
                setOnClickListener {
                    TripChatDialog.show(
                        context = this@DriverActivity,
                        tripId = rec.servicioId,
                        plate = rec.plate,
                        vehicleType = rec.type,
                        senderRole = "conductor",
                        senderName = driverNameExtra.ifBlank { rec.driverName.ifBlank { "Conductor" } },
                        onMessagesCountChanged = { count ->
                            chatMessageCount = count
                            chatLabel.text = if (count > 0) "Chat ($count)" else "Chat del viaje"
                        }
                    )
                }
            }
            addView(chatBtn)

            addView(
                UnifiedServiceCard.createInteractivePillButton(
                    context = this@DriverActivity,
                    label = "Ruta",
                    bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy_soft),
                    textColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy),
                    strokeColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_border)
                ) {
                    val stops = passengers.map { it.pickupAddress.ifBlank { rec.origin } }
                    UiHelpers.openMapsFullRoute(
                        context = this@DriverActivity,
                        origin = stops.firstOrNull().orEmpty().ifBlank { rec.origin },
                        waypoints = stops,
                        destination = rec.destination
                    )
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.72f)
                }
            )
        }
        bodyContainer.addView(actionsSection)
        bodyContainer.addView(UnifiedServiceCard.createHairlineDivider(this))

        // 4) Lista compacta de paradas / direcciones dentro de la tarjeta unificada
        val stopsSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 10),
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 10)
            )

            addView(
                TextView(this@DriverActivity).apply {
                    text = "PARADAS (${passengers.size})"
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = 0.08f
                    setPadding(dp(this@DriverActivity, 2), 0, 0, dp(this@DriverActivity, 7))
                }
            )

            passengers.forEachIndexed { idx, pax ->
                val stopKey = "${rec.servicioId}:$idx"
                val arrivalMark = audit?.arrivalFor(idx)
                val isDone = arrivalMark != null
                val isExpanded = stopKey in expandedStopKeys
                val rawStopTime = if (rec.singleTimeForAll) {
                    rec.pickupTime
                } else {
                    ServiceRepository.resolveColectivoStopPickupTime(pax.pickupTime, idx, rec.pickupTime)
                }
                val milTime = ServiceRepository.formatMilitaryTime(rawStopTime).ifBlank { "--:--" }
                val address = pax.pickupAddress.ifBlank { rec.origin }
                val (sector, exactAddress) = ServiceRepository.resolveDriverStopDisplay(
                    address,
                    pax.barrio.ifBlank { pax.zona }
                )
                val shortAddress = when {
                    exactAddress.isBlank() -> sector
                    sector.isBlank() ||
                        exactAddress.contains(sector, ignoreCase = true) ||
                        sector.equals("Dirección exacta", ignoreCase = true) -> exactAddress
                    else -> "$sector · $exactAddress"
                }

                val pRowCard = LinearLayout(this@DriverActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiHelpers.roundedBg(
                        ContextCompat.getColor(
                            this@DriverActivity,
                            when {
                                isDone -> R.color.ps_emerald_soft
                                isExpanded -> R.color.ps_surface_alt
                                else -> R.color.ps_navy_soft
                            }
                        ),
                        11f,
                        this@DriverActivity,
                        ContextCompat.getColor(
                            this@DriverActivity,
                            when {
                                isDone -> R.color.ps_emerald_border
                                isExpanded -> R.color.ps_navy
                                else -> R.color.ps_border_light
                            }
                        ),
                        if (isExpanded && !isDone) 1.3f else 1f
                    )
                    setPadding(
                        dp(this@DriverActivity, 10),
                        dp(this@DriverActivity, 8),
                        dp(this@DriverActivity, 10),
                        dp(this@DriverActivity, if (isExpanded) 10 else 8)
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@DriverActivity, 6) }

                    val rowHeader = LinearLayout(this@DriverActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setOnClickListener {
                            if (stopKey in expandedStopKeys) {
                                expandedStopKeys.remove(stopKey)
                            } else {
                                expandedStopKeys.add(stopKey)
                            }
                            renderDriverView()
                        }

                        addView(
                            TextView(this@DriverActivity).apply {
                                val arrTag = if (arrivalMark != null && arrivalMark.arrivedAtMs > 0L) {
                                    val srcShort = if (arrivalMark.source == "AUTO_GEOFENCE") "AUTO" else "MAN"
                                    "✓ ${idx + 1} · ${UiHelpers.formatTime(arrivalMark.arrivedAtMs)} ($srcShort)"
                                } else "${idx + 1} · $milTime"
                                text = arrTag
                                setTextColor(
                                    if (isDone) ContextCompat.getColor(this@DriverActivity, R.color.ps_emerald_text)
                                    else Color.WHITE
                                )
                                background = UiHelpers.roundedBg(
                                    ContextCompat.getColor(
                                        this@DriverActivity,
                                        if (isDone) R.color.ps_emerald_soft else R.color.ps_navy
                                    ),
                                    7f,
                                    this@DriverActivity,
                                    if (isDone) ContextCompat.getColor(this@DriverActivity, R.color.ps_emerald_border) else null,
                                    1f
                                )
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                maxLines = 1
                                setPadding(dp(this@DriverActivity, 7), dp(this@DriverActivity, 3), dp(this@DriverActivity, 7), dp(this@DriverActivity, 3))
                            }
                        )

                        addView(
                            TextView(this@DriverActivity).apply {
                                text = pax.name.trim().uppercase(Locale("es", "CO"))
                                setTextColor(
                                    ContextCompat.getColor(
                                        this@DriverActivity,
                                        if (isDone) R.color.ps_text_muted else R.color.ps_navy
                                    )
                                )
                                if (isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                layoutParams = LinearLayout.LayoutParams(
                                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                                ).apply {
                                    marginStart = dp(this@DriverActivity, 8)
                                    marginEnd = dp(this@DriverActivity, 6)
                                }
                            }
                        )

                        addView(
                            TextView(this@DriverActivity).apply {
                                text = if (isDone) "✓" else "○"
                                gravity = Gravity.CENTER
                                contentDescription = if (isDone) "Reabrir parada" else "Marcar parada completada"
                                setTextColor(
                                    ContextCompat.getColor(
                                        this@DriverActivity,
                                        if (isDone) R.color.ps_emerald_text else R.color.ps_text_muted
                                    )
                                )
                                background = UiHelpers.roundedBg(
                                    if (isDone) Color.WHITE else Color.TRANSPARENT,
                                    14f,
                                    this@DriverActivity,
                                    ContextCompat.getColor(
                                        this@DriverActivity,
                                        if (isDone) R.color.ps_emerald_border else R.color.ps_border
                                    ),
                                    1f
                                )
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                layoutParams = LinearLayout.LayoutParams(
                                    dp(this@DriverActivity, 27), dp(this@DriverActivity, 27)
                                ).apply { marginEnd = dp(this@DriverActivity, 5) }
                                setOnClickListener {
                                    if (isDone) {
                                        ServiceRepository.reopenStopArrival(this@DriverActivity, rec.servicioId, idx)
                                        expandedStopKeys.add(stopKey)
                                    } else {
                                        val updatedAudit = ServiceRepository.markStopArrival(
                                            context = this@DriverActivity,
                                            serviceId = rec.servicioId,
                                            stopIndex = idx,
                                            passengerName = pax.name,
                                            lat = rec.lat,
                                            lng = rec.lng,
                                            source = "MANUAL"
                                        )
                                        expandedStopKeys.remove(stopKey)
                                        val nextIdx = passengers.indices.firstOrNull {
                                            it > idx && updatedAudit?.hasArrivalFor(it) != true
                                        } ?: passengers.indices.firstOrNull {
                                            updatedAudit?.hasArrivalFor(it) != true
                                        }
                                        if (nextIdx != null) {
                                            expandedStopKeys.add("${rec.servicioId}:$nextIdx")
                                        } else {
                                            Toast.makeText(
                                                this@DriverActivity,
                                                "Recogidas completas · Iniciando Traslado final",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                    renderDriverView()
                                }
                            }
                        )

                        addView(
                            TextView(this@DriverActivity).apply {
                                text = if (isExpanded) "▾" else "▸"
                                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                    }
                    addView(rowHeader)

                    if (isExpanded) {
                        addView(
                            TextView(this@DriverActivity).apply {
                                text = shortAddress.ifBlank { "Dirección por confirmar" }
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                setPadding(0, dp(this@DriverActivity, 6), 0, dp(this@DriverActivity, 8))
                            }
                        )

                        val hasPhone = pax.phone.any { it.isDigit() }
                        val rowBtns = LinearLayout(this@DriverActivity).apply {
                            orientation = LinearLayout.HORIZONTAL

                            addView(
                                UnifiedServiceCard.createInteractivePillButton(
                                    context = this@DriverActivity,
                                    label = if (hasPhone) "Llamar" else "Sin tel.",
                                    bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_bg),
                                    textColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_blue),
                                    strokeColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_border),
                                    showPhoneIcon = hasPhone,
                                    enabled = hasPhone
                                ) {
                                    UiHelpers.dialPhone(this@DriverActivity, pax.phone)
                                }.apply {
                                    layoutParams = LinearLayout.LayoutParams(
                                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                                    ).apply { marginEnd = dp(this@DriverActivity, 7) }
                                }
                            )

                            addView(
                                UiHelpers.createActionButton(
                                    context = this@DriverActivity,
                                    label = "Navegar Maps",
                                    bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy),
                                    textColor = Color.WHITE,
                                    minHeightDp = 42
                                ) {
                                    UiHelpers.openMapsNavigation(this@DriverActivity, address)
                                }.apply {
                                    layoutParams = LinearLayout.LayoutParams(
                                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f
                                    )
                                }
                            )
                        }
                        addView(rowBtns)
                    }
                }
                addView(pRowCard)
            }

            // Destino compacto dentro de la tarjeta
            val resolvedDest = ServiceRepository.resolveReadableDestination(
                rec.destination, rec.origin, rec.serviceMode, rec.anchorTag, rec.note
            )
            addView(
                TextView(this@DriverActivity).apply {
                    text = "Destino: $resolvedDest"
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(dp(this@DriverActivity, 2), dp(this@DriverActivity, 2), 0, dp(this@DriverActivity, 6))
                }
            )

            // Referencia rápida compacta en fila horizontal
            val anchorLabels = mapOf(
                "Base Payoa (Sabana de Torres)" to "Base Payoa",
                "Lunes · C.C. Cañaveral" to "Lunes · Cañaveral",
                "Viernes · Bahía Bomberos" to "Viernes · Bomberos"
            )
            addView(
                HorizontalScrollView(this@DriverActivity).apply {
                    isHorizontalScrollBarEnabled = false
                    val chipsRow = LinearLayout(this@DriverActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    ServiceRepository.OFFICIAL_ANCHORS.forEachIndexed { idx, anchor ->
                        val selected = rec.anchorTag.equals(anchor, ignoreCase = true)
                        val shortLabel = anchorLabels[anchor] ?: anchor
                        chipsRow.addView(
                            TextView(this@DriverActivity).apply {
                                text = if (selected) "✓ $shortLabel" else shortLabel
                                setTextColor(
                                    if (selected) Color.WHITE
                                    else ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_text)
                                )
                                background = UiHelpers.roundedBg(
                                    if (selected) ContextCompat.getColor(this@DriverActivity, R.color.ps_teal)
                                    else Color.WHITE,
                                    16f,
                                    this@DriverActivity,
                                    ContextCompat.getColor(
                                        this@DriverActivity,
                                        if (selected) R.color.ps_teal else R.color.ps_teal_border
                                    ),
                                    1f
                                )
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                maxLines = 1
                                setPadding(dp(this@DriverActivity, 11), dp(this@DriverActivity, 5), dp(this@DriverActivity, 11), dp(this@DriverActivity, 5))
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply {
                                    if (idx < ServiceRepository.OFFICIAL_ANCHORS.lastIndex) marginEnd = dp(this@DriverActivity, 6)
                                }
                                setOnClickListener {
                                    ServiceRepository.updateServiceAnchor(this@DriverActivity, rec.servicioId, anchor)
                                    Toast.makeText(this@DriverActivity, "Referencia: $shortLabel", Toast.LENGTH_SHORT).show()
                                    renderDriverView()
                                }
                            }
                        )
                    }
                    addView(chipsRow)
                }
            )
        }
        bodyContainer.addView(stopsSection)
        bodyContainer.addView(UnifiedServiceCard.createHairlineDivider(this))
        card.addView(bodyContainer)

        // 5) Pie de controles de estado (2x2) + Reportar demora discreto
        val controlsFooter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_surface_alt))
            setPadding(
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 10),
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 12)
            )

            val hasDelay = rec.delayReason.isNotBlank()
            val stateHeaderRow = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@DriverActivity, 7) }

                addView(
                    TextView(this@DriverActivity).apply {
                        text = "ESTADO DEL SERVICIO"
                        setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        letterSpacing = 0.08f
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )

                addView(
                    TextView(this@DriverActivity).apply {
                        text = if (hasDelay) "Demora: ${rec.delayReason}" else "Reportar demora"
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(
                            ContextCompat.getColor(
                                this@DriverActivity,
                                if (hasDelay) R.color.ps_danger else R.color.ps_text_muted
                            )
                        )
                        background = UiHelpers.roundedBg(
                            if (hasDelay) ContextCompat.getColor(this@DriverActivity, R.color.ps_danger_soft)
                            else Color.WHITE,
                            8f,
                            this@DriverActivity,
                            ContextCompat.getColor(
                                this@DriverActivity,
                                if (hasDelay) R.color.ps_danger_border else R.color.ps_border
                            ),
                            1f
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(dp(this@DriverActivity, 9), dp(this@DriverActivity, 4), dp(this@DriverActivity, 9), dp(this@DriverActivity, 4))
                        setOnClickListener { showDelayReasonDialog(rec) }
                    }
                )
            }
            addView(stateHeaderRow)

            val row1 = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@DriverActivity, 7) }
            }
            val row2 = LinearLayout(this@DriverActivity).apply { orientation = LinearLayout.HORIZONTAL }

            fun makeStateBtn(status: ServiceStatus, bgRes: Int, txtRes: Int, addEndMargin: Boolean): TextView {
                val active = rec.status == status
                return UiHelpers.createActionButton(
                    context = this@DriverActivity,
                    label = if (active) "✓ ${status.label}" else status.label,
                    bgColor = ContextCompat.getColor(this@DriverActivity, bgRes),
                    textColor = ContextCompat.getColor(this@DriverActivity, txtRes),
                    strokeColor = if (active) ContextCompat.getColor(this@DriverActivity, R.color.ps_teal) else null,
                    minHeightDp = 44
                ) {
                    if (status == ServiceStatus.FINALIZADO) {
                        ServiceRepository.updateStatus(this@DriverActivity, rec.servicioId, ServiceStatus.FINALIZADO)
                        stopGps(rec.servicioId)
                        activeServicioId = ""
                        watchingGeofenceServiceId = ""
                        userManuallyPausedGps = false
                        initializedStopsForServiceId = ""
                        expandedStopKeys.clear()
                        Toast.makeText(
                            this@DriverActivity,
                            "Servicio archivado · GPS detenido",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        ServiceRepository.updateStatus(this@DriverActivity, rec.servicioId, status)
                        if (!gpsStreaming && !userManuallyPausedGps && ServiceRepository.isDriverGpsAuthorized(this@DriverActivity)) {
                            startGpsFor(rec.servicioId)
                        }
                        Toast.makeText(this@DriverActivity, "Estado: ${status.label}", Toast.LENGTH_SHORT).show()
                    }
                    renderDriverView()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (addEndMargin) marginEnd = dp(this@DriverActivity, 7)
                    }
                }
            }

            row1.addView(makeStateBtn(ServiceStatus.EN_CAMINO, R.color.ps_sky_bg, R.color.ps_sky_text, true))
            row1.addView(makeStateBtn(ServiceStatus.EN_EL_PUNTO, R.color.ps_indigo_bg, R.color.ps_indigo_text, false))
            row2.addView(makeStateBtn(ServiceStatus.EN_RUTA, R.color.ps_amber, R.color.ps_navy, true))
            row2.addView(makeStateBtn(ServiceStatus.FINALIZADO, R.color.ps_navy, android.R.color.white, false))

            addView(row1)
            addView(row2)
        }
        card.addView(controlsFooter)
        card.addView(
            UnifiedServiceCard.createDailyMottoFooter(
                context = this,
                rec = rec,
                isVip = rec.isVip,
                isUserCard = false,
                manualOffset = manualMottoOffsetMap[rec.servicioId] ?: 0,
                onCycleMotto = {
                    val poolSize = ServiceRepository.resolveDailyMottoPoolSize(rec).coerceAtLeast(1)
                    val cur = manualMottoOffsetMap[rec.servicioId] ?: 0
                    val next = (cur + 1) % poolSize
                    if (next == 0) manualMottoOffsetMap.remove(rec.servicioId)
                    else manualMottoOffsetMap[rec.servicioId] = next
                    renderDriverView()
                }
            )
        )

        contentContainer.addView(card)
    }

    private fun showDelayReasonDialog(rec: ServiceRecord) {
        val options = (ServiceRepository.DELAY_REASONS + "Quitar alerta / sin demora").toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Motivo de demora · ${rec.plate}")
            .setItems(options) { _, which ->
                val chosen = if (which == options.lastIndex) "" else options[which]
                ServiceRepository.reportDelayReason(this, rec.servicioId, chosen)
                Toast.makeText(
                    this,
                    if (chosen.isBlank()) "Alerta despejada" else "Demora reportada: $chosen",
                    Toast.LENGTH_SHORT
                ).show()
                renderDriverView()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    companion object {
        private const val TAG = "DriverActivity"
        private const val STATE_PERMISSION_PROMPTED = "state_permission_prompted"
        private const val STATE_LAST_ERROR = "state_last_error"

        const val EXTRA_SERVICIO_ID = "extra_servicio_id"
        const val EXTRA_DRIVER_NAME = "extra_driver_name"
        const val EXTRA_DRIVER_CODE = "extra_driver_code"
        const val EXTRA_DRIVER_PLATE = "extra_driver_plate"
        const val EXTRA_DEGRADED_NOTE = "extra_degraded_note"
        const val EXTRA_SKIP_AUTO_PERMISSION_PROMPT = "extra_skip_auto_permission_prompt"
    }
}
