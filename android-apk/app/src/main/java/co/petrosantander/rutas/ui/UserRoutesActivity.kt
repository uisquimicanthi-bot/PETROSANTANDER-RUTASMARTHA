package co.petrosantander.rutas.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.FirebaseBackend
import co.petrosantander.rutas.data.ServiceMode
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * Pantalla "MIS SERVICIOS" (Usuario):
 * - Conectada en tiempo real a Firebase Auth + Firestore (default) usando active_sheet compartido.
 * - Lista todas las reservas activas y programadas del usuario con estado, modalidad, placa y
 *   hora militar junto a la etiqueta de recogida (ej. "RECOGIDA 1 · 07:00").
 * - Privacidad estricta: nunca muestra direcciones exactas ni teléfonos de otros pasajeros.
 * - Pausa listeners de Firestore y GPS cuando la app pasa a segundo plano o no hay viaje activo.
 */
class UserRoutesActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var userQuery: String = ""
    private var userName: String = "Usuario"
    private var userArea: String = ""

    private lateinit var syncPillDot: View
    private lateinit var syncPillText: TextView
    private lateinit var contentContainer: LinearLayout

    private var sheetHandle: FirebaseBackend.SubscriptionHandle? = null
    private var assignedHandle: FirebaseBackend.SubscriptionHandle? = null
    private var activeGpsHandle: FirebaseBackend.SubscriptionHandle? = null
    private var subscribedGpsServiceId: String = ""
    private var isResumedState: Boolean = false

    private val refreshAgeTask = object : Runnable {
        override fun run() {
            if (!isFinishing && isResumedState) {
                renderServicesList()
                handler.postDelayed(this, 15_000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        userQuery = intent?.getStringExtra(EXTRA_USER_QUERY).orEmpty()
            .ifBlank { ServiceRepository.getLastUserQuery(this) }
        userName = intent?.getStringExtra(EXTRA_USER_NAME).orEmpty()
            .ifBlank { ServiceRepository.getLastUserName(this).ifBlank { "Usuario" } }
        userArea = intent?.getStringExtra(EXTRA_USER_AREA).orEmpty()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_bg))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val exitBtn = UiHelpers.createHeaderPillButton(this, "Salir") { finish() }
        root.addView(
            UiHelpers.createCorporateHeader(
                context = this,
                kicker = "MIS SERVICIOS",
                title = userName,
                subtitle = userArea.ifBlank { "Solo lectura · ${ServiceRepository.normalizePhoneLocal(userQuery)}" },
                rightView = exitBtn,
                showBackArrow = true,
                onBackClick = { finish() }
            )
        )

        // Barra compacta de estado Firestore + botón manual de actualización
        val statusBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 12), dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 2))
        }

        val syncPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 16f, this@UserRoutesActivity,
                ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_border_light), 1f
            )
            setPadding(dp(this@UserRoutesActivity, 10), dp(this@UserRoutesActivity, 5), dp(this@UserRoutesActivity, 10), dp(this@UserRoutesActivity, 5))
        }
        syncPillDot = View(this).apply {
            background = UiHelpers.roundedBg(Color.parseColor("#F59E0B"), 5f, this@UserRoutesActivity)
            layoutParams = LinearLayout.LayoutParams(dp(this@UserRoutesActivity, 7), dp(this@UserRoutesActivity, 7)).apply {
                marginEnd = dp(this@UserRoutesActivity, 6)
            }
        }
        syncPillText = TextView(this).apply {
            text = "Conectando…"
            setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        syncPill.addView(syncPillDot)
        syncPill.addView(syncPillText)
        statusBar.addView(syncPill)

        statusBar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

        val refreshBtn = TextView(this).apply {
            text = "Actualizar"
            setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal_text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal_soft), 10f,
                this@UserRoutesActivity,
                ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal_border), 1f
            )
            setPadding(dp(this@UserRoutesActivity, 11), dp(this@UserRoutesActivity, 6), dp(this@UserRoutesActivity, 11), dp(this@UserRoutesActivity, 6))
            setOnClickListener { triggerManualRefresh() }
        }
        statusBar.addView(refreshBtn)
        root.addView(statusBar)

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 10), dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 28))
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)

        // Respaldo SYNC_BASE_URL opcional (sin bloquear Firestore)
        ServiceRepository.syncFromRemoteIfConfigured(this) { updated ->
            if (updated && !isFinishing) renderServicesList()
        }
    }

    override fun onResume() {
        super.onResume()
        isResumedState = true
        renderServicesList()
        attachFirestoreListeners()
        handler.removeCallbacks(refreshAgeTask)
        handler.postDelayed(refreshAgeTask, 15_000L)
    }

    override fun onPause() {
        isResumedState = false
        handler.removeCallbacks(refreshAgeTask)
        detachFirestoreListeners()
        super.onPause()
    }

    override fun onDestroy() {
        detachFirestoreListeners()
        super.onDestroy()
    }

    private fun attachFirestoreListeners() {
        detachFirestoreListeners()
        val tokens = ServiceRepository.buildUserLookupTokens(userQuery, userName)
        if (tokens.isNotEmpty()) {
            assignedHandle = FirebaseBackend.listenUserAssignedServices(
                context = this,
                passengerTokens = tokens,
                onUpdated = {
                    if (!isFinishing && isResumedState) {
                        renderServicesList()
                    }
                },
                onStatus = { label, isLive ->
                    if (!isFinishing) updateSyncBadge(label, isLive)
                }
            )
        }
        sheetHandle = FirebaseBackend.listenUserSheet(
            context = this,
            onUpdated = {
                if (!isFinishing && isResumedState) {
                    renderServicesList()
                }
            },
            onStatus = { label, isLive ->
                if (!isFinishing && assignedHandle == null) updateSyncBadge(label, isLive)
            }
        )
    }

    private fun detachFirestoreListeners() {
        assignedHandle?.remove()
        assignedHandle = null
        sheetHandle?.remove()
        sheetHandle = null
        detachActiveGpsListener()
    }

    private fun detachActiveGpsListener() {
        activeGpsHandle?.remove()
        activeGpsHandle = null
        subscribedGpsServiceId = ""
    }

    private fun syncActiveGpsSubscription(services: List<ServiceRecord>) {
        if (!isResumedState) {
            detachActiveGpsListener()
            return
        }
        val activeTop = services.firstOrNull { it.isActiveRun || it.gpsActive == true }
        if (activeTop == null) {
            // Sin viaje activo: pausamos lecturas GPS
            detachActiveGpsListener()
            return
        }
        if (subscribedGpsServiceId.equals(activeTop.servicioId, ignoreCase = true) && activeGpsHandle != null) {
            return
        }
        detachActiveGpsListener()
        subscribedGpsServiceId = activeTop.servicioId
        activeGpsHandle = FirebaseBackend.listenLiveGps(
            context = this,
            servicioId = activeTop.servicioId,
            onFix = {
                if (!isFinishing && isResumedState) {
                    renderServicesList()
                }
            }
        )
    }

    private fun updateSyncBadge(label: String, isLive: Boolean) {
        syncPillText.text = label
        val dotColor = when {
            isLive -> Color.parseColor("#059669")
            label.contains("Sincronizando", ignoreCase = true) -> Color.parseColor("#F59E0B")
            else -> Color.parseColor("#64748B")
        }
        syncPillDot.background = UiHelpers.roundedBg(dotColor, 5f, this)
    }

    private fun triggerManualRefresh() {
        updateSyncBadge("Sincronizando…", false)
        FirebaseBackend.fetchSheetOnce(this) { count, err ->
            if (isFinishing) return@fetchSheetOnce
            if (err == null) {
                updateSyncBadge("En vivo · Firestore", true)
                Toast.makeText(
                    this,
                    if (count > 0) "Servicios actualizados ($count)" else "Tus servicios están al día",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                updateSyncBadge("Caché local", false)
                Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
            }
            renderServicesList()
        }
    }

    private fun renderServicesList() {
        contentContainer.removeAllViews()
        val services = ServiceRepository.findUserServices(this, userQuery)
        syncActiveGpsSubscription(services)

        if (services.isEmpty()) {
            renderEmptyState()
            return
        }

        val activeCount = services.count { it.isActiveRun }
        val scheduledCount = services.size - activeCount

        // Resumen compacto
        val summaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@UserRoutesActivity, 10) }

            addView(
                TextView(this@UserRoutesActivity).apply {
                    text = buildString {
                        append(if (services.size == 1) "1 servicio" else "${services.size} servicios")
                        if (activeCount > 0) append(" · $activeCount en curso")
                        if (scheduledCount > 0) append(" · $scheduledCount programado${if (scheduledCount == 1) "" else "s"}")
                    }
                    setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                }
            )
        }
        contentContainer.addView(summaryRow)

        val activeList = services.filter { it.isActiveRun }
        val scheduledList = services.filter { !it.isActiveRun }

        if (activeList.isNotEmpty()) {
            contentContainer.addView(UiHelpers.createSectionTitle(this, "Activos ahora"))
            activeList.forEach { svc -> contentContainer.addView(buildServiceCard(svc)) }
        }

        if (scheduledList.isNotEmpty()) {
            contentContainer.addView(UiHelpers.createSectionTitle(this, "Programados"))
            scheduledList.forEach { svc -> contentContainer.addView(buildServiceCard(svc)) }
        }

        contentContainer.addView(
            TextView(this).apply {
                text = "Por privacidad, no se muestran direcciones exactas ni teléfonos de otros pasajeros."
                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_subtle))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                gravity = Gravity.CENTER
                setPadding(dp(this@UserRoutesActivity, 10), dp(this@UserRoutesActivity, 10), dp(this@UserRoutesActivity, 10), 0)
            }
        )
    }

    private fun buildServiceCard(svc: ServiceRecord): LinearLayout {
        val assessment = ServiceRepository.assessDelayAndEta(svc)
        val esLocale = Locale("es", "CO")
        val myStopIndex = findMyStopIndex(svc)
        val myStop = svc.effectivePassengers.getOrNull(myStopIndex)
        val pickupLabel = ServiceRepository.formatPickupTag(
            index = myStopIndex,
            rawTime = myStop?.pickupTime.orEmpty(),
            baseTime = svc.pickupTime,
            singleTimeForAll = svc.singleTimeForAll
        )
        val safeDest = ServiceRepository.sanitizeDestinationForUser(svc)
        val safeOrigin = ServiceRepository.sanitizePublicPlaceForUser(svc.origin, "Punto de recogida")

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 16f, this@UserRoutesActivity,
                ContextCompat.getColor(
                    this@UserRoutesActivity,
                    if (svc.isActiveRun) R.color.ps_teal_border else R.color.ps_border_light
                ),
                if (svc.isActiveRun) 1.5f else 1f
            )
            elevation = dp(this@UserRoutesActivity, if (svc.isActiveRun) 3 else 1).toFloat()
            setPadding(dp(this@UserRoutesActivity, 15), dp(this@UserRoutesActivity, 14), dp(this@UserRoutesActivity, 15), dp(this@UserRoutesActivity, 14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@UserRoutesActivity, 12) }
            setOnClickListener { openTracking(svc) }

            // Fila superior: estado + modalidad + placa compacta
            val top = LinearLayout(this@UserRoutesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    LinearLayout(this@UserRoutesActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            LinearLayout(this@UserRoutesActivity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                addView(UiHelpers.createStatusPill(this@UserRoutesActivity, svc.status))
                                addView(
                                    UiHelpers.createModePill(
                                        this@UserRoutesActivity,
                                        svc.serviceMode,
                                        svc.effectivePassengers.size
                                    ).apply {
                                        layoutParams = LinearLayout.LayoutParams(
                                            LinearLayout.LayoutParams.WRAP_CONTENT,
                                            LinearLayout.LayoutParams.WRAP_CONTENT
                                        ).apply { marginStart = dp(this@UserRoutesActivity, 6) }
                                    }
                                )
                            }
                        )
                        // Hora militar junto a la recogida ("RECOGIDA 1 · 07:00")
                        addView(
                            TextView(this@UserRoutesActivity).apply {
                                text = pickupLabel
                                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_amber_text))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                letterSpacing = 0.04f
                                setPadding(0, dp(this@UserRoutesActivity, 6), 0, 0)
                            }
                        )
                    }
                )
                addView(
                    LinearLayout(this@UserRoutesActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.END
                        addView(UiHelpers.createCompactPlateBadge(this@UserRoutesActivity, svc.plate, svc.type))
                        addView(
                            TextView(this@UserRoutesActivity).apply {
                                text = if (svc.type.equals("camioneta", ignoreCase = true)) "Camioneta" else "Taxi"
                                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_subtle))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                setPadding(0, dp(this@UserRoutesActivity, 2), dp(this@UserRoutesActivity, 2), 0)
                            }
                        )
                    }
                )
            }
            addView(top)

            // Emblema transparente "arrive safe" + anticipación del vehículo asignado
            val emblemRow = LinearLayout(this@UserRoutesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@UserRoutesActivity, 6) }
                addView(
                    ArriveSafeEmblemView(this@UserRoutesActivity, svc.type).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            dp(this@UserRoutesActivity, 92),
                            dp(this@UserRoutesActivity, 32)
                        )
                    }
                )
                addView(View(this@UserRoutesActivity).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                addView(
                    TextView(this@UserRoutesActivity).apply {
                        val milTime = ServiceRepository.formatMilitaryTime(svc.scheduledAt.ifBlank { svc.pickupTime }).ifBlank { "--:--" }
                        text = "Hora $milTime"
                        setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    }
                )
            }
            addView(emblemRow)

            // Indicador en vivo / ETA cuando el viaje está activo
            if (svc.isActiveRun) {
                val ageMs = if (svc.gpsUpdatedAt > 0L) (System.currentTimeMillis() - svc.gpsUpdatedAt).coerceAtLeast(0L) else Long.MAX_VALUE
                val (sigTxt, sigDotHex) = when {
                    !svc.hasGps -> "Esperando GPS" to "#DC2626"
                    svc.gpsActive == false -> "Sin señal reciente" to "#DC2626"
                    ageMs <= 45_000L -> "En vivo" to "#059669"
                    else -> "Sin señal reciente" to "#DC2626"
                }
                val liveRow = LinearLayout(this@UserRoutesActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiHelpers.roundedBg(
                        ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_sky_bg), 10f,
                        this@UserRoutesActivity,
                        ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_sky_border), 1f
                    )
                    setPadding(dp(this@UserRoutesActivity, 10), dp(this@UserRoutesActivity, 7), dp(this@UserRoutesActivity, 10), dp(this@UserRoutesActivity, 7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@UserRoutesActivity, 10) }

                    addView(
                        View(this@UserRoutesActivity).apply {
                            background = UiHelpers.roundedBg(Color.parseColor(sigDotHex), 5f, this@UserRoutesActivity)
                            layoutParams = LinearLayout.LayoutParams(dp(this@UserRoutesActivity, 8), dp(this@UserRoutesActivity, 8)).apply {
                                marginEnd = dp(this@UserRoutesActivity, 7)
                            }
                        }
                    )
                    addView(
                        TextView(this@UserRoutesActivity).apply {
                            text = if (svc.hasGps && assessment.etaMinutes != null) {
                                "$sigTxt · ${UiHelpers.formatDistanceEta(assessment.distanceKm, assessment.etaMinutes)}"
                            } else sigTxt
                            setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_sky_text))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }
                    )
                    addView(
                        TextView(this@UserRoutesActivity).apply {
                            text = "VER MAPA ›"
                            setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                }
                addView(liveRow)
            }

            // Alerta de demora si aplica
            if (assessment.isDelayed && svc.isActiveRun) {
                addView(
                    UiHelpers.createDelayAlertBanner(
                        context = this@UserRoutesActivity,
                        title = "NOVEDAD EN RUTA",
                        detail = assessment.reasonLabel
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@UserRoutesActivity, 8) }
                    }
                )
            }

            // Conductor PRIMERO + llamada directa (tel:)
            val driverRow = LinearLayout(this@UserRoutesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_surface_alt), 10f,
                    this@UserRoutesActivity,
                    ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_border_light), 1f
                )
                setPadding(dp(this@UserRoutesActivity, 11), dp(this@UserRoutesActivity, 8), dp(this@UserRoutesActivity, 11), dp(this@UserRoutesActivity, 8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@UserRoutesActivity, 10) }

                addView(
                    LinearLayout(this@UserRoutesActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            TextView(this@UserRoutesActivity).apply {
                                text = "CONDUCTOR"
                                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_subtle))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                        addView(
                            TextView(this@UserRoutesActivity).apply {
                                text = svc.driverName.ifBlank { "Por asignar" }.uppercase(esLocale)
                                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                maxLines = 1
                            }
                        )
                    }
                )
                if (svc.driverPhone.isNotBlank()) {
                    addView(UiHelpers.createPhoneLinkChip(this@UserRoutesActivity, svc.driverPhone))
                }
            }
            addView(driverRow)

            // Destino público (sin dirección privada del pasajero)
            val routeRow = LinearLayout(this@UserRoutesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(this@UserRoutesActivity, 2), dp(this@UserRoutesActivity, 9), dp(this@UserRoutesActivity, 2), dp(this@UserRoutesActivity, 2))
                addView(
                    TextView(this@UserRoutesActivity).apply {
                        text = "DESTINO: "
                        setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_amber_text))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    }
                )
                addView(
                    TextView(this@UserRoutesActivity).apply {
                        text = if (svc.serviceMode == ServiceMode.COLECTIVO && safeOrigin != "Punto de recogida") {
                            "$safeDest · ${svc.effectivePassengers.size} pax"
                        } else safeDest
                        setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        maxLines = 1
                    }
                )
            }
            addView(routeRow)

            // Botón claro de acción
            addView(
                UiHelpers.createActionButton(
                    context = this@UserRoutesActivity,
                    label = if (svc.isActiveRun) "Abrir seguimiento en vivo" else "Ver detalle del servicio",
                    bgColor = if (svc.isActiveRun) {
                        ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal)
                    } else {
                        ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy_soft)
                    },
                    textColor = if (svc.isActiveRun) Color.WHITE else ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy),
                    strokeColor = if (svc.isActiveRun) null else ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_border),
                    minHeightDp = 42
                ) {
                    openTracking(svc)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@UserRoutesActivity, 9) }
                }
            )
        }
    }

    private fun findMyStopIndex(svc: ServiceRecord): Int {
        val normPhone = ServiceRepository.normalizePhoneLocal(userQuery)
        val firstName = userName.trim().substringBefore(" ").lowercase(Locale("es", "CO"))
        val idx = svc.effectivePassengers.indexOfFirst { p ->
            (normPhone.length >= 7 && ServiceRepository.normalizePhoneLocal(p.phone) == normPhone) ||
                (firstName.length >= 3 && p.name.lowercase(Locale("es", "CO")).contains(firstName))
        }
        return if (idx >= 0) idx else 0
    }

    private fun openTracking(svc: ServiceRecord) {
        startActivity(
            Intent(this, UserTrackingActivity::class.java)
                .putExtra(UserTrackingActivity.EXTRA_SERVICIO_ID, svc.servicioId)
        )
    }

    private fun renderEmptyState() {
        val emptyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 18f, this@UserRoutesActivity,
                ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_border_light), 1.2f
            )
            elevation = dp(this@UserRoutesActivity, 2).toFloat()
            setPadding(dp(this@UserRoutesActivity, 22), dp(this@UserRoutesActivity, 34), dp(this@UserRoutesActivity, 22), dp(this@UserRoutesActivity, 30))

            addView(
                TextView(this@UserRoutesActivity).apply {
                    text = "Sin servicios asignados"
                    setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    gravity = Gravity.CENTER
                }
            )
            addView(
                TextView(this@UserRoutesActivity).apply {
                    text = "Cuando tengas una ruta programada o en curso, aparecerá aquí con su placa, conductor, hora militar y seguimiento en vivo."
                    setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(this@UserRoutesActivity, 8), 0, dp(this@UserRoutesActivity, 18))
                }
            )
            addView(
                UiHelpers.createActionButton(
                    context = this@UserRoutesActivity,
                    label = "Actualizar servicios",
                    bgColor = ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal),
                    textColor = Color.WHITE,
                    minHeightDp = 44
                ) {
                    triggerManualRefresh()
                }
            )
        }
        contentContainer.addView(emptyCard)
    }

    companion object {
        const val EXTRA_USER_QUERY = "extra_user_query"
        const val EXTRA_USER_NAME = "extra_user_name"
        const val EXTRA_USER_AREA = "extra_user_area"
    }
}
