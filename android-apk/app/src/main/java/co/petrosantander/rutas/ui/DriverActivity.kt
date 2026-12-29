package co.petrosantander.rutas.ui

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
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
            setPadding(dp(this@DriverActivity, 16), dp(this@DriverActivity, 14), dp(this@DriverActivity, 16), dp(this@DriverActivity, 28))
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
        uiHandler.post(refreshTask)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(refreshTask)
    }

    override fun onDestroy() {
        if (gpsStreaming || activeServicioId.isNotEmpty()) {
            stopGps(activeServicioId)
        }
        super.onDestroy()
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
                subtitle = if (gpsStreaming) {
                    "GPS en vivo transmitiendo · ${activeSvc.plate}"
                } else {
                    "GPS en pausa · ${activeSvc.plate}"
                }
            )
            renderActiveServiceCard(activeSvc)
        } else {
            // Sin servicio tomado: garantizar GPS detenido y bandera gpsActive=false
            if (gpsStreaming || activeServicioId.isNotEmpty()) {
                stopGps(activeServicioId)
                activeServicioId = ""
            }
            userManuallyPausedGps = false
            updateHeader(
                kicker = "BANDEJA CONDUCTOR · ${driverCode.ifBlank { driverPlate }}",
                subtitle = "GPS en espera · toma un servicio para transmitir"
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
            UiHelpers.createSectionTitle(this, "Servicios asignados y disponibles (${inbox.size})")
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
                                "Servicio ${taken.servicioId} tomado · GPS en vivo activo",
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

        // Tarjeta con interruptor "Transmitir GPS" ligado al viaje activo
        val isTxActive = gpsStreaming
        val gpsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(
                    this@DriverActivity,
                    if (isTxActive) R.color.ps_emerald_soft else R.color.ps_navy_soft
                ),
                14f,
                this@DriverActivity,
                ContextCompat.getColor(
                    this@DriverActivity,
                    if (isTxActive) R.color.ps_emerald_border else R.color.ps_border
                ),
                1.3f
            )
            setPadding(dp(this@DriverActivity, 14), dp(this@DriverActivity, 11), dp(this@DriverActivity, 14), dp(this@DriverActivity, 11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@DriverActivity, 10) }

            val switchRow = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    LinearLayout(this@DriverActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            TextView(this@DriverActivity).apply {
                                text = if (isTxActive) {
                                    "TRANSMITIR GPS · EN VIVO (${rec.servicioId})"
                                } else {
                                    "TRANSMITIR GPS · DETENIDO (${rec.servicioId})"
                                }
                                setTextColor(
                                    ContextCompat.getColor(
                                        this@DriverActivity,
                                        if (isTxActive) R.color.ps_emerald_text else R.color.ps_navy
                                    )
                                )
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                letterSpacing = 0.05f
                            }
                        )
                        addView(
                            TextView(this@DriverActivity).apply {
                                text = if (isTxActive) {
                                    "Enviando ubicación real cada 5s o >15m a Firestore"
                                } else {
                                    "Activa para publicar lat, lng, rumbo y velocidad en vivo"
                                }
                                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            }
                        )
                    }
                )
                addView(
                    Switch(this@DriverActivity).apply {
                        text = "Transmitir GPS"
                        isChecked = isTxActive
                        setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        showText = false
                        contentDescription = "Transmitir GPS"
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) {
                                userManuallyPausedGps = false
                                startGpsFor(rec.servicioId)
                                Toast.makeText(
                                    this@DriverActivity,
                                    "Transmitiendo GPS real para ${rec.servicioId}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                userManuallyPausedGps = true
                                stopGps(rec.servicioId)
                                Toast.makeText(
                                    this@DriverActivity,
                                    "Transmisión GPS detenida (gpsActive: false)",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            renderDriverView()
                        }
                    }
                )
            }
            addView(switchRow)

            addView(
                TextView(this@DriverActivity).apply {
                    text = if (rec.hasGps) {
                        val spdTxt = rec.speed?.let { " · ${(it * 3.6f).toInt()} km/h" }.orEmpty()
                        val hdgTxt = rec.heading?.let { " · Rumbo ${(((it.toInt() % 360) + 360) % 360)}°" }.orEmpty()
                        "Lat ${String.format(Locale.US, "%.5f", rec.lat)} · Lng ${String.format(Locale.US, "%.5f", rec.lng)}$spdTxt$hdgTxt"
                    } else if (isTxActive) {
                        "Fijando señal satelital real del dispositivo…"
                    } else {
                        "Sin transmisión activa en este momento."
                    }
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(0, dp(this@DriverActivity, 6), 0, 0)
                }
            )
            addView(
                TextView(this@DriverActivity).apply {
                    text = UiHelpers.formatDistanceEta(assessment.distanceKm, assessment.etaMinutes) +
                        " · Act. ${UiHelpers.formatTime(rec.gpsUpdatedAt)}"
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                }
            )
        }
        contentContainer.addView(gpsCard)

        // Alerta de demora si aplica
        if (assessment.isDelayed) {
            contentContainer.addView(
                UiHelpers.createDelayAlertBanner(
                    context = this,
                    title = "ALERTA DE DEMORA: ${assessment.reasonLabel.uppercase(Locale.getDefault())}",
                    detail = "Toca «Reportar demora» si cambió el motivo."
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@DriverActivity, 10) }
                }
            )
        }

        // Tarjeta principal del servicio tomado
        val routeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 16f, this@DriverActivity,
                ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light), 1f
            )
            elevation = dp(this@DriverActivity, 2).toFloat()
            setPadding(dp(this@DriverActivity, 16), dp(this@DriverActivity, 14), dp(this@DriverActivity, 16), dp(this@DriverActivity, 16))

            val headerRow = LinearLayout(this@DriverActivity).apply {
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
                                addView(UiHelpers.createStatusPill(this@DriverActivity, rec.status))
                                addView(
                                    UiHelpers.createModePill(
                                        this@DriverActivity, rec.serviceMode, rec.effectivePassengers.size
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
                                text = "Recogida ${rec.pickupTime} · Móvil ${rec.vehicleCode.ifBlank { rec.servicioId }}"
                                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                setPadding(0, dp(this@DriverActivity, 4), 0, 0)
                            }
                        )
                    }
                )
                addView(UiHelpers.createCompactPlateBadge(this@DriverActivity, rec.plate, rec.type))
            }
            addView(headerRow)

            // Cómo llegar: paradas numeradas (1 a 3 en colectivo) con Maps individual + tel:
            addView(
                UiHelpers.createSectionTitle(
                    this@DriverActivity,
                    "Cómo llegar · Direcciones (${rec.effectivePassengers.size})"
                )
            )
            val resolvedDest = ServiceRepository.resolveReadableDestination(
                rec.destination,
                rec.origin,
                rec.serviceMode,
                rec.anchorTag,
                rec.note
            )
            val isResidenciaDest = resolvedDest == "Residencia"
            rec.effectivePassengers.forEachIndexed { idx, pax ->
                val address = pax.pickupAddress.ifBlank { rec.origin }
                val (sector, exactAddress) = ServiceRepository.resolveDriverStopDisplay(
                    address,
                    pax.barrio.ifBlank { pax.zona }
                )
                val pCard = LinearLayout(this@DriverActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiHelpers.roundedBg(
                        ContextCompat.getColor(this@DriverActivity, R.color.ps_surface_alt), 11f,
                        this@DriverActivity,
                        ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light), 1f
                    )
                    setPadding(dp(this@DriverActivity, 11), dp(this@DriverActivity, 10), dp(this@DriverActivity, 11), dp(this@DriverActivity, 10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@DriverActivity, 8) }

                    addView(
                        TextView(this@DriverActivity).apply {
                            text = "PARADA ${idx + 1}: ${pax.name.trim().uppercase(java.util.Locale("es", "CO"))}"
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                    if (rec.serviceMode == ServiceMode.COLECTIVO) {
                        val stopTime = ServiceRepository.resolveColectivoStopPickupTime(pax.pickupTime, idx, rec.pickupTime)
                        addView(
                            TextView(this@DriverActivity).apply {
                                text = "Hora: $stopTime"
                                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_teal))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                setPadding(0, dp(this@DriverActivity, 2), 0, 0)
                            }
                        )
                    }
                    addView(
                        TextView(this@DriverActivity).apply {
                            text = "Entrega: $sector"
                            isSingleLine = false
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_teal))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            setPadding(0, dp(this@DriverActivity, 2), 0, dp(this@DriverActivity, 1))
                        }
                    )
                    addView(
                        TextView(this@DriverActivity).apply {
                            text = exactAddress
                            isSingleLine = false
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setPadding(0, 0, 0, dp(this@DriverActivity, 6))
                        }
                    )
                    addView(
                        UiHelpers.createPhoneLinkChip(this@DriverActivity, pax.phone).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(this@DriverActivity, 8) }
                        }
                    )
                    addView(
                        UiHelpers.createActionButton(
                            context = this@DriverActivity,
                            label = "Ir con Google Maps",
                            bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy),
                            textColor = Color.WHITE,
                            minHeightDp = 38
                        ) {
                            UiHelpers.openMapsNavigation(this@DriverActivity, address)
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                            )
                        }
                    )
                }
                addView(pCard)
            }

            // Botón de ruta completa multi-parada -> Destino
            addView(
                UiHelpers.createActionButton(
                    context = this@DriverActivity,
                    label = "Abrir ruta completa en Google Maps",
                    bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_soft),
                    textColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_text),
                    strokeColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_border),
                    minHeightDp = 42
                ) {
                    val stops = rec.effectivePassengers.map { it.pickupAddress.ifBlank { rec.origin } }
                    UiHelpers.openMapsFullRoute(
                        context = this@DriverActivity,
                        origin = stops.firstOrNull().orEmpty().ifBlank { rec.origin },
                        waypoints = stops,
                        destination = rec.destination
                    )
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@DriverActivity, 6) }
                }
            )

            addView(
                UiHelpers.createRouteTimeline(
                    this@DriverActivity,
                    ServiceRepository.normalizeAddressForMaps(rec.origin),
                    ServiceRepository.resolveReadableDestination(rec.destination, rec.origin, rec.serviceMode, rec.anchorTag, rec.note)
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@DriverActivity, 6) }
                }
            )

            // Anclas rápidas oficiales
            addView(UiHelpers.createSectionTitle(this@DriverActivity, "Referencia rápida"))
            val anchorsRow = LinearLayout(this@DriverActivity).apply { orientation = LinearLayout.VERTICAL }
            ServiceRepository.OFFICIAL_ANCHORS.forEach { anchor ->
                val selected = rec.anchorTag.equals(anchor, ignoreCase = true)
                anchorsRow.addView(
                    UiHelpers.createActionButton(
                        context = this@DriverActivity,
                        label = if (selected) "✓ $anchor" else anchor,
                        bgColor = if (selected) ContextCompat.getColor(this@DriverActivity, R.color.ps_teal) else Color.WHITE,
                        textColor = if (selected) Color.WHITE else ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_text),
                        strokeColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_border),
                        minHeightDp = 38
                    ) {
                        ServiceRepository.updateServiceAnchor(this@DriverActivity, rec.servicioId, anchor)
                        Toast.makeText(this@DriverActivity, "Referencia: $anchor", Toast.LENGTH_SHORT).show()
                        renderDriverView()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(this@DriverActivity, 5) }
                    }
                )
            }
            addView(anchorsRow)

            // Reportar motivo de demora
            addView(
                UiHelpers.createActionButton(
                    context = this@DriverActivity,
                    label = if (rec.delayReason.isNotBlank()) "Demora: ${rec.delayReason} (cambiar)" else "Reportar motivo de demora",
                    bgColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_danger_soft),
                    textColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_danger),
                    strokeColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_danger_border),
                    minHeightDp = 40
                ) {
                    showDelayReasonDialog(rec)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@DriverActivity, 6) }
                }
            )

            // Estados del servicio (Finalizado cierra/archiva, apaga GPS y vuelve a bandeja)
            addView(UiHelpers.createSectionTitle(this@DriverActivity, "Actualizar estado del servicio"))
            val row1 = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@DriverActivity, 8) }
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
                    minHeightDp = 48
                ) {
                    if (status == ServiceStatus.FINALIZADO) {
                        ServiceRepository.updateStatus(this@DriverActivity, rec.servicioId, ServiceStatus.FINALIZADO)
                        stopGps(rec.servicioId)
                        activeServicioId = ""
                        userManuallyPausedGps = false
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
                        if (addEndMargin) marginEnd = dp(this@DriverActivity, 8)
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
