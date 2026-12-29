package co.petrosantander.rutas.ui

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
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
import co.petrosantander.rutas.data.ServiceMode
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.location.TrackingForegroundService
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * Modo CONDUCTOR (Ciclo cerrado):
 *  - Si NO tiene servicio tomado: muestra únicamente la Bandeja de servicios
 *    (asignados / disponibles en cola) con botón "Tomar servicio" y GPS APAGADO.
 *  - Al oprimir "Tomar servicio": abre esa única tarjeta, enciende GPS en vivo,
 *    muestra las direcciones de 1–3 pasajeros con botón individual "Ir con Maps" + tel:,
 *    botón "Ruta completa en Maps", reporte de motivo de demora y botones de estado.
 *  - Al oprimir "Finalizado": archiva la tarjeta de inmediato, detiene el GPS en vivo
 *    y regresa al conductor a la Bandeja sin tarjeta abierta.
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
    private var showRawGpsDetails: Boolean = false
    private val completedStopKeys: MutableSet<String> = mutableSetOf()
    private val expandedStopKeys: MutableSet<String> = mutableSetOf()
    private var initializedStopsForServiceId: String = ""
    private var plateServicesHandle: FirebaseBackend.SubscriptionHandle? = null
    private lateinit var headerHolder: LinearLayout
    private lateinit var contentContainer: LinearLayout

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarse = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val targetId = pendingStartGpsServiceId
        pendingStartGpsServiceId = ""
        if (fine || coarse) {
            ServiceRepository.setDriverGpsAuthorized(this, true)
            userManuallyPausedGps = false
            if (targetId.isNotBlank()) {
                startGpsFor(targetId)
                Toast.makeText(this, "Transmisión GPS iniciada", Toast.LENGTH_SHORT).show()
            }
        } else {
            userManuallyPausedGps = true
            Toast.makeText(this, "Se requiere permiso de ubicación para transmitir GPS real.", Toast.LENGTH_LONG).show()
        }
        renderDriverView()
    }

    private val refreshTask = object : Runnable {
        override fun run() {
            renderDriverView()
            uiHandler.postDelayed(this, 4500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        driverCode = intent?.getStringExtra(EXTRA_DRIVER_CODE).orEmpty().trim()
            .ifBlank { ServiceRepository.getLastDriverId(this) }
        driverPlate = intent?.getStringExtra(EXTRA_DRIVER_PLATE).orEmpty().trim().uppercase()
        driverNameExtra = intent?.getStringExtra(EXTRA_DRIVER_NAME).orEmpty().trim()

        val passedService = intent?.getStringExtra(EXTRA_SERVICIO_ID).orEmpty().trim()
        if (driverPlate.isEmpty() && passedService.isNotEmpty()) {
            val found = ServiceRepository.findServiceByIdOrPlate(this, passedService)
            if (found != null) {
                driverPlate = found.plate
                if (driverCode.isEmpty()) driverCode = found.driverId.ifBlank { found.vehicleCode }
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
                dp(this@DriverActivity, 20)
            )
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)

        // Sincronizar bandeja con la base de datos si SYNC_BASE_URL está activa
        ServiceRepository.syncFromRemoteIfConfigured(this) { updated ->
            if (updated && !isFinishing) renderDriverView()
        }
    }

    override fun onResume() {
        super.onResume()
        attachPlateServicesListener()
        uiHandler.post(refreshTask)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(refreshTask)
        detachPlateServicesListener()
    }

    override fun onDestroy() {
        detachPlateServicesListener()
        if (gpsStreaming || activeServicioId.isNotEmpty()) {
            stopGps(activeServicioId)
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
                if (!isFinishing) renderDriverView()
            }
        )
    }

    private fun detachPlateServicesListener() {
        plateServicesHandle?.remove()
        plateServicesHandle = null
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

    private fun requestGpsPermissionAndStart(servicioId: String) {
        pendingStartGpsServiceId = servicioId
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        locationPermissionLauncher.launch(perms.toTypedArray())
    }

    private fun startGpsFor(servicioId: String) {
        if (servicioId.isBlank()) return
        if (!hasLocationPermission()) {
            requestGpsPermissionAndStart(servicioId)
            return
        }
        userManuallyPausedGps = false
        activeServicioId = servicioId
        ServiceRepository.setDriverGpsAuthorized(this, true)
        ServiceRepository.setGpsActiveState(this, servicioId, true)
        TrackingForegroundService.start(this, servicioId)
        gpsStreaming = true
    }

    private fun stopGps(servicioIdOverride: String = activeServicioId) {
        val targetId = servicioIdOverride.trim()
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
        contentContainer.removeAllViews()
        val activeSvc = ServiceRepository.getDriverActiveService(this, driverCode, driverPlate)

        if (activeSvc != null && activeSvc.isActiveRun) {
            activeServicioId = activeSvc.servicioId
            if (!gpsStreaming && !userManuallyPausedGps && ServiceRepository.isDriverGpsAuthorized(this) && hasLocationPermission()) {
                startGpsFor(activeSvc.servicioId)
            }
            updateHeader(
                kicker = "SERVICIO ACTIVO · ${activeSvc.servicioId}",
                subtitle = "${activeSvc.plate} · ${activeSvc.status.label}"
            )
            renderActiveServiceCard(activeSvc)
        } else {
            // Sin servicio tomado: garantizar GPS detenido y bandera gpsActive=false
            if (gpsStreaming || activeServicioId.isNotEmpty()) {
                stopGps(activeServicioId)
                activeServicioId = ""
            }
            userManuallyPausedGps = false
            showRawGpsDetails = false
            initializedStopsForServiceId = ""
            completedStopKeys.clear()
            expandedStopKeys.clear()
            updateHeader(
                kicker = "BANDEJA CONDUCTOR · ${driverCode.ifBlank { driverPlate }}",
                subtitle = "Bandeja · sin viaje activo"
            )
            renderInbox()
        }
    }

    private fun renderInbox() {
        val inbox = ServiceRepository.getDriverInboxServices(this, driverCode, driverPlate)
        val archivedCount = ServiceRepository.getArchivedCountForDriver(this, driverCode, driverPlate)

        // Banner estado GPS en reposo
        val idleCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@DriverActivity, R.color.ps_navy_soft), 12f,
                this@DriverActivity,
                ContextCompat.getColor(this@DriverActivity, R.color.ps_border), 1f
            )
            setPadding(dp(this@DriverActivity, 14), dp(this@DriverActivity, 11), dp(this@DriverActivity, 14), dp(this@DriverActivity, 11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@DriverActivity, 12) }

            addView(
                LinearLayout(this@DriverActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(
                        TextView(this@DriverActivity).apply {
                            text = "GPS EN PAUSA · SIN SERVICIO ABIERTO"
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            letterSpacing = 0.05f
                        }
                    )
                    addView(
                        TextView(this@DriverActivity).apply {
                            text = "El GPS se activa únicamente cuando oprimas «Tomar servicio»."
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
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

        // Barra de acción Actualizar bandeja
        contentContainer.addView(
            UiHelpers.createActionButton(
                context = this,
                label = "Actualizar bandeja desde Central",
                bgColor = Color.WHITE,
                textColor = ContextCompat.getColor(this, R.color.ps_navy),
                strokeColor = ContextCompat.getColor(this, R.color.ps_border),
                minHeightDp = 42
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
                ).apply { bottomMargin = dp(this@DriverActivity, 10) }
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
                        Color.WHITE, 14f, this@DriverActivity,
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
                            text = "Cuando Central o la cola web monten una ruta aparecerá aquí."
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setPadding(0, dp(this@DriverActivity, 4), 0, 0)
                        }
                    )
                }
            )
            return
        }

        inbox.forEach { svc ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiHelpers.roundedBg(
                    Color.WHITE, 15f, this@DriverActivity,
                    ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light), 1.1f
                )
                elevation = dp(this@DriverActivity, 2).toFloat()
                setPadding(dp(this@DriverActivity, 14), dp(this@DriverActivity, 13), dp(this@DriverActivity, 14), dp(this@DriverActivity, 14))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@DriverActivity, 10) }

                val head = LinearLayout(this@DriverActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        LinearLayout(this@DriverActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            addView(
                                LinearLayout(this@DriverActivity).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    addView(UiHelpers.createStatusPill(this@DriverActivity, svc.status))
                                    addView(
                                        UiHelpers.createModePill(
                                            this@DriverActivity, svc.serviceMode, svc.effectivePassengers.size
                                        ).apply {
                                            layoutParams = LinearLayout.LayoutParams(
                                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                                LinearLayout.LayoutParams.WRAP_CONTENT
                                            ).apply { marginStart = dp(this@DriverActivity, 6) }
                                        }
                                    )
                                }
                            )
                            addView(
                                TextView(this@DriverActivity).apply {
                                    val src = if (svc.sourceQueue == "web") "Cola web" else "Central"
                                    text = "Hora ${svc.pickupTime} · $src · ID ${svc.servicioId}"
                                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                    setPadding(0, dp(this@DriverActivity, 4), 0, 0)
                                }
                            )
                        }
                    )
                    addView(UiHelpers.createCompactPlateBadge(this@DriverActivity, svc.plate, svc.type))
                }
                addView(head)

                addView(
                    UiHelpers.createRouteTimeline(this@DriverActivity, svc.origin, svc.destination).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@DriverActivity, 10) }
                    }
                )

                val paxCount = svc.effectivePassengers.size
                addView(
                    TextView(this@DriverActivity).apply {
                        val names = svc.effectivePassengers.joinToString(", ") { it.name.trim() }
                        text = if (svc.serviceMode == ServiceMode.COLECTIVO) {
                            "Paradas ($paxCount/3): $names"
                        } else {
                            "Pasajero: $names"
                        }
                        setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(0, dp(this@DriverActivity, 8), 0, dp(this@DriverActivity, 10))
                    }
                )

                addView(
                    UiHelpers.createActionButton(
                        context = this@DriverActivity,
                        label = "Tomar servicio y activar GPS",
                        bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_teal),
                        textColor = Color.WHITE,
                        minHeightDp = 46
                    ) {
                        val taken = ServiceRepository.takeService(
                            context = this@DriverActivity,
                            servicioId = svc.servicioId,
                            driverId = driverCode,
                            driverName = driverNameExtra,
                            driverPlate = driverPlate.ifBlank { svc.plate },
                            initialStatus = ServiceStatus.EN_CAMINO
                        )
                        if (taken != null) {
                            activeServicioId = taken.servicioId
                            startGpsFor(taken.servicioId)
                            Toast.makeText(
                                this@DriverActivity,
                                "Servicio ${taken.servicioId} tomado",
                                Toast.LENGTH_SHORT
                            ).show()
                            renderDriverView()
                        }
                    }
                )
            }
            contentContainer.addView(card)
        }
    }

    private fun renderActiveServiceCard(rec: ServiceRecord) {
        val assessment = ServiceRepository.assessDelayAndEta(rec)
        val isTxActive = gpsStreaming
        val ageMs = if (rec.gpsUpdatedAt > 0L) {
            (System.currentTimeMillis() - rec.gpsUpdatedAt).coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE
        }
        val isGpsOn = isTxActive && rec.gpsActive != false && (!rec.hasGps || ageMs <= 45_000L)

        // Inicializar estado de paradas una sola vez por servicio:
        // solo la parada 1 inicia expandida; las demás arrancan colapsadas.
        if (initializedStopsForServiceId != rec.servicioId) {
            initializedStopsForServiceId = rec.servicioId
            completedStopKeys.clear()
            expandedStopKeys.clear()
            if (rec.effectivePassengers.isNotEmpty()) {
                expandedStopKeys.add("${rec.servicioId}:0")
            }
        }

        // 1) Cabecera compacta y telemetría en una sola línea (coords ocultas tras toque)
        val telemetryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE,
                14f,
                this@DriverActivity,
                ContextCompat.getColor(
                    this@DriverActivity,
                    if (isGpsOn) R.color.ps_emerald_border else R.color.ps_border
                ),
                1.2f
            )
            elevation = dp(this@DriverActivity, 1).toFloat()
            setPadding(
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 10),
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 9)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@DriverActivity, 10) }

            // Línea única: chip "GPS ON" / "SIN SEÑAL" · placa · distancia/ETA · hora
            val topLine = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener {
                    showRawGpsDetails = !showRawGpsDetails
                    renderDriverView()
                }

                addView(
                    TextView(this@DriverActivity).apply {
                        text = if (isGpsOn) "GPS ON" else "SIN SEÑAL"
                        setTextColor(
                            ContextCompat.getColor(
                                this@DriverActivity,
                                if (isGpsOn) R.color.ps_emerald_text else R.color.ps_danger
                            )
                        )
                        background = UiHelpers.roundedBg(
                            ContextCompat.getColor(
                                this@DriverActivity,
                                if (isGpsOn) R.color.ps_emerald_soft else R.color.ps_danger_soft
                            ),
                            8f,
                            this@DriverActivity,
                            ContextCompat.getColor(
                                this@DriverActivity,
                                if (isGpsOn) R.color.ps_emerald_border else R.color.ps_danger_border
                            ),
                            1f
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        letterSpacing = 0.04f
                        maxLines = 1
                        setPadding(
                            dp(this@DriverActivity, 8),
                            dp(this@DriverActivity, 4),
                            dp(this@DriverActivity, 8),
                            dp(this@DriverActivity, 4)
                        )
                    }
                )

                addView(
                    UiHelpers.createCompactPlateBadge(this@DriverActivity, rec.plate, rec.type).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(
                            dp(this@DriverActivity, 8),
                            dp(this@DriverActivity, 3),
                            dp(this@DriverActivity, 8),
                            dp(this@DriverActivity, 3)
                        )
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginStart = dp(this@DriverActivity, 7) }
                    }
                )

                val distEtaShort = if (assessment.distanceKm != null && assessment.etaMinutes != null) {
                    val dist = if (assessment.distanceKm < 1.0) {
                        "${(assessment.distanceKm * 1000.0).toInt()} m"
                    } else {
                        String.format(Locale.US, "%.1f km", assessment.distanceKm)
                    }
                    "$dist · ${assessment.etaMinutes}m"
                } else if (isTxActive) {
                    "Fijando…"
                } else {
                    "En pausa"
                }
                val timeShort = if (rec.gpsUpdatedAt > 0L) {
                    UiHelpers.formatTime(rec.gpsUpdatedAt)
                } else {
                    "--:--"
                }
                addView(
                    TextView(this@DriverActivity).apply {
                        text = "$distEtaShort · $timeShort"
                        gravity = Gravity.END
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                        ).apply { marginStart = dp(this@DriverActivity, 7) }
                    }
                )
            }
            addView(topLine)

            // Divisor fino + fila compacta de control ("Transmitir GPS" + toggle coords)
            addView(
                View(this@DriverActivity).apply {
                    setBackgroundColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(this@DriverActivity, 1)
                    ).apply {
                        topMargin = dp(this@DriverActivity, 8)
                        bottomMargin = dp(this@DriverActivity, 6)
                    }
                }
            )

            val controlRow = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL

                addView(
                    TextView(this@DriverActivity).apply {
                        text = if (showRawGpsDetails) "Ocultar coordenadas ▴" else "Ver coordenadas ▾"
                        setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(0, dp(this@DriverActivity, 2), dp(this@DriverActivity, 8), dp(this@DriverActivity, 2))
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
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
                        isChecked = isTxActive
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) {
                                userManuallyPausedGps = false
                                startGpsFor(rec.servicioId)
                                Toast.makeText(
                                    this@DriverActivity,
                                    "Transmitiendo GPS para ${rec.servicioId}",
                                    Toast.LENGTH_SHORT
                                ).show()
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
            addView(controlRow)

            // Detalle secundario oculto por defecto (Lat / Lng / velocidad / rumbo)
            if (showRawGpsDetails) {
                addView(
                    TextView(this@DriverActivity).apply {
                        text = if (rec.hasGps) {
                            val spdTxt = rec.speed?.let { " · ${(it * 3.6f).toInt()} km/h" }.orEmpty()
                            val hdgTxt = rec.heading?.let { " · Rumbo ${(((it.toInt() % 360) + 360) % 360)}°" }.orEmpty()
                            "Lat ${String.format(Locale.US, "%.5f", rec.lat)} · Lng ${String.format(Locale.US, "%.5f", rec.lng)}$spdTxt$hdgTxt"
                        } else {
                            "Sin coordenadas GPS registradas todavía."
                        }
                        background = UiHelpers.roundedBg(
                            ContextCompat.getColor(this@DriverActivity, R.color.ps_surface_alt),
                            8f,
                            this@DriverActivity,
                            ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light),
                            1f
                        )
                        setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.MONOSPACE
                        setPadding(
                            dp(this@DriverActivity, 9),
                            dp(this@DriverActivity, 6),
                            dp(this@DriverActivity, 9),
                            dp(this@DriverActivity, 6)
                        )
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@DriverActivity, 4) }
                    }
                )
            }
        }
        contentContainer.addView(telemetryCard)

        // Alerta de demora solo cuando está activa
        if (assessment.isDelayed) {
            contentContainer.addView(
                UiHelpers.createDelayAlertBanner(
                    context = this,
                    title = "DEMORA ACTIVA: ${assessment.reasonLabel.uppercase(Locale.getDefault())}",
                    detail = "",
                    onClick = { showDelayReasonDialog(rec) }
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@DriverActivity, 10) }
                }
            )
        }

        // 2) Tarjeta principal compacta: paradas colapsables + destino + controles
        val routeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 14f, this@DriverActivity,
                ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light), 1f
            )
            elevation = dp(this@DriverActivity, 2).toFloat()
            setPadding(
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 10),
                dp(this@DriverActivity, 12),
                dp(this@DriverActivity, 12)
            )

            // Encabezado de sección Paradas + acceso compacto a Ruta completa
            val stopsHeader = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@DriverActivity, 8) }

                addView(
                    LinearLayout(this@DriverActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            TextView(this@DriverActivity).apply {
                                text = "PARADAS (${rec.effectivePassengers.size})"
                                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                letterSpacing = 0.08f
                            }
                        )
                        addView(
                            UiHelpers.createModePill(
                                this@DriverActivity, rec.serviceMode, rec.effectivePassengers.size
                            ).apply {
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                setPadding(
                                    dp(this@DriverActivity, 6),
                                    dp(this@DriverActivity, 2),
                                    dp(this@DriverActivity, 6),
                                    dp(this@DriverActivity, 2)
                                )
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { marginStart = dp(this@DriverActivity, 6) }
                            }
                        )
                    }
                )

                addView(
                    TextView(this@DriverActivity).apply {
                        text = "Ruta completa"
                        setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_text))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        background = UiHelpers.roundedBg(
                            ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_soft),
                            8f,
                            this@DriverActivity,
                            ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_border),
                            1f
                        )
                        setPadding(
                            dp(this@DriverActivity, 10),
                            dp(this@DriverActivity, 5),
                            dp(this@DriverActivity, 10),
                            dp(this@DriverActivity, 5)
                        )
                        setOnClickListener {
                            val stops = rec.effectivePassengers.map { it.pickupAddress.ifBlank { rec.origin } }
                            UiHelpers.openMapsFullRoute(
                                context = this@DriverActivity,
                                origin = stops.firstOrNull().orEmpty().ifBlank { rec.origin },
                                waypoints = stops,
                                destination = rec.destination
                            )
                        }
                    }
                )
            }
            addView(stopsHeader)

            // Tarjetas compactas y colapsables de paradas
            val passengers = rec.effectivePassengers
            passengers.forEachIndexed { idx, pax ->
                val stopKey = "${rec.servicioId}:$idx"
                val isDone = stopKey in completedStopKeys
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

                val pCard = LinearLayout(this@DriverActivity).apply {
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
                                else -> R.color.ps_border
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
                    ).apply { bottomMargin = dp(this@DriverActivity, 7) }

                    // Fila superior siempre visible: "1 · 05:45" + nombre + check + flecha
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
                                text = if (isDone) "✓ ${idx + 1} · $milTime" else "${idx + 1} · $milTime"
                                setTextColor(
                                    if (isDone) {
                                        ContextCompat.getColor(this@DriverActivity, R.color.ps_emerald_text)
                                    } else {
                                        Color.WHITE
                                    }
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
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                maxLines = 1
                                setPadding(
                                    dp(this@DriverActivity, 8),
                                    dp(this@DriverActivity, 4),
                                    dp(this@DriverActivity, 8),
                                    dp(this@DriverActivity, 4)
                                )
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
                                if (isDone) {
                                    paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                                }
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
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

                        // Botón compacto para marcar parada lista y auto-colapsar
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
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                layoutParams = LinearLayout.LayoutParams(
                                    dp(this@DriverActivity, 28),
                                    dp(this@DriverActivity, 28)
                                ).apply { marginEnd = dp(this@DriverActivity, 6) }
                                setOnClickListener {
                                    if (isDone) {
                                        completedStopKeys.remove(stopKey)
                                        expandedStopKeys.add(stopKey)
                                    } else {
                                        completedStopKeys.add(stopKey)
                                        expandedStopKeys.remove(stopKey)
                                        // Expandir automáticamente la siguiente parada pendiente
                                        val nextIdx = passengers.indices.firstOrNull {
                                            it > idx && "${rec.servicioId}:$it" !in completedStopKeys
                                        } ?: passengers.indices.firstOrNull {
                                            "${rec.servicioId}:$it" !in completedStopKeys
                                        }
                                        if (nextIdx != null) {
                                            expandedStopKeys.add("${rec.servicioId}:$nextIdx")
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
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                    }
                    addView(rowHeader)

                    // Detalle expandido: dirección corta + Llamar y Mapa en una sola fila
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
                        val actionsRow = LinearLayout(this@DriverActivity).apply {
                            orientation = LinearLayout.HORIZONTAL

                            val callBtn = LinearLayout(this@DriverActivity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER
                                alpha = if (hasPhone) 1f else 0.5f
                                background = UiHelpers.roundedBg(
                                    ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_bg),
                                    10f,
                                    this@DriverActivity,
                                    ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_border),
                                    1.2f
                                )
                                minimumHeight = dp(this@DriverActivity, 38)
                                setPadding(dp(this@DriverActivity, 10), dp(this@DriverActivity, 7), dp(this@DriverActivity, 10), dp(this@DriverActivity, 7))
                                layoutParams = LinearLayout.LayoutParams(
                                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                                ).apply { marginEnd = dp(this@DriverActivity, 8) }
                                addView(
                                    ImageView(this@DriverActivity).apply {
                                        setImageResource(R.drawable.ic_phone)
                                        setColorFilter(ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_blue))
                                        layoutParams = LinearLayout.LayoutParams(
                                            dp(this@DriverActivity, 14),
                                            dp(this@DriverActivity, 14)
                                        ).apply { marginEnd = dp(this@DriverActivity, 6) }
                                    }
                                )
                                addView(
                                    TextView(this@DriverActivity).apply {
                                        text = if (hasPhone) "Llamar" else "Sin tel."
                                        setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_phone_blue))
                                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                    }
                                )
                                setOnClickListener { UiHelpers.dialPhone(this@DriverActivity, pax.phone) }
                            }
                            addView(callBtn)

                            addView(
                                UiHelpers.createActionButton(
                                    context = this@DriverActivity,
                                    label = "Mapa",
                                    bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy),
                                    textColor = Color.WHITE,
                                    minHeightDp = 38
                                ) {
                                    UiHelpers.openMapsNavigation(this@DriverActivity, address)
                                }.apply {
                                    layoutParams = LinearLayout.LayoutParams(
                                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                                    )
                                }
                            )
                        }
                        addView(actionsRow)
                    }
                }
                addView(pCard)
            }

            // Línea compacta de destino
            val resolvedDest = ServiceRepository.resolveReadableDestination(
                rec.destination,
                rec.origin,
                rec.serviceMode,
                rec.anchorTag,
                rec.note
            )
            addView(
                TextView(this@DriverActivity).apply {
                    text = "Destino: $resolvedDest"
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(dp(this@DriverActivity, 2), dp(this@DriverActivity, 1), 0, dp(this@DriverActivity, 6))
                }
            )

            // 3) Referencia rápida en fila horizontal de chips compactos
            addView(
                TextView(this@DriverActivity).apply {
                    text = "REFERENCIA RÁPIDA"
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = 0.08f
                    setPadding(dp(this@DriverActivity, 2), dp(this@DriverActivity, 4), 0, dp(this@DriverActivity, 5))
                }
            )
            val anchorLabels = mapOf(
                "Base Payoa (Sabana de Torres)" to "Base Payoa",
                "Lunes · C.C. Cañaveral" to "Lunes · Cañaveral",
                "Viernes · Bahía Bomberos" to "Viernes · Bomberos"
            )
            val anchorScroll = HorizontalScrollView(this@DriverActivity).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@DriverActivity, 10) }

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
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            maxLines = 1
                            setPadding(
                                dp(this@DriverActivity, 12),
                                dp(this@DriverActivity, 6),
                                dp(this@DriverActivity, 12),
                                dp(this@DriverActivity, 6)
                            )
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                if (idx < ServiceRepository.OFFICIAL_ANCHORS.lastIndex) {
                                    marginEnd = dp(this@DriverActivity, 6)
                                }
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
            addView(anchorScroll)

            // Encabezado Estado + botón discreto "Reportar demora"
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(
                            dp(this@DriverActivity, 10),
                            dp(this@DriverActivity, 5),
                            dp(this@DriverActivity, 10),
                            dp(this@DriverActivity, 5)
                        )
                        setOnClickListener { showDelayReasonDialog(rec) }
                    }
                )
            }
            addView(stateHeaderRow)

            // 4 estados del servicio diferenciados en cuadrícula 2×2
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
                        userManuallyPausedGps = false
                        initializedStopsForServiceId = ""
                        completedStopKeys.clear()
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
        contentContainer.addView(routeCard)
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
        const val EXTRA_SERVICIO_ID = "extra_servicio_id"
        const val EXTRA_DRIVER_NAME = "extra_driver_name"
        const val EXTRA_DRIVER_CODE = "extra_driver_code"
        const val EXTRA_DRIVER_PLATE = "extra_driver_plate"
    }
}
