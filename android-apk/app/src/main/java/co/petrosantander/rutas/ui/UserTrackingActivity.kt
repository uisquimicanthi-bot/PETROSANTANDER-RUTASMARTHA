package co.petrosantander.rutas.ui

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
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.FirebaseBackend
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * Vista de seguimiento en vivo de Usuario con la Tarjeta Unificada Expandida:
 * - Hereda exactamente el lenguaje visual de la tarjeta web y de Conductor:
 *   cabecera oscura corporativa, placa dinámica, emblema "arrive safe" centrado y transparente,
 *   hora militar, modalidad Individual/Colectivo y estado EN VIVO / SIN SEÑAL RECIENTE.
 * - Integra mapa gratuito OpenStreetMap (OSMDroid) conectado a live_gps/{servicioId}.
 * - Acciones directas: Llamar al conductor y Chat en tiempo real (`trips/{tripId}/messages`)
 *   con respuestas rápidas ("Ya salgo", "En portería", etc.).
 * - Privacidad estricta: NO muestra direcciones exactas ni teléfonos de otros pasajeros.
 */
class UserTrackingActivity : AppCompatActivity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    private var servicioId: String = ""

    private lateinit var cardContainer: LinearLayout
    private lateinit var emptyText: TextView

    private var osmMapView: UserOsmMapView? = null
    private var activeHeroHolder: LinearLayout? = null
    private var activeChatBtnLabel: TextView? = null
    private var renderedServiceId: String = ""
    private var renderedShowMap: Boolean = false

    private var sheetHandle: FirebaseBackend.SubscriptionHandle? = null
    private var assignedHandle: FirebaseBackend.SubscriptionHandle? = null
    private var gpsHandle: FirebaseBackend.SubscriptionHandle? = null
    private var chatCountHandle: FirebaseBackend.SubscriptionHandle? = null
    private var gpsSubscribedForActiveRun: Boolean = false
    private var chatSubscribedTripId: String = ""
    private var chatMessageCount: Int = 0
    private var isResumedState: Boolean = false

    private val signalTick = object : Runnable {
        override fun run() {
            if (!isFinishing && isResumedState) {
                refreshTelemetryAndMapOnly()
                uiHandler.postDelayed(this, 10_000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        servicioId = intent?.getStringExtra(EXTRA_SERVICIO_ID).orEmpty().trim()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_bg))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        root.addView(
            UiHelpers.createCorporateHeader(
                context = this,
                kicker = "SEGUIMIENTO EN VIVO · ARRIVE SAFE",
                title = "Mi servicio",
                subtitle = "ID $servicioId",
                showBackArrow = true,
                onBackClick = { finish() }
            )
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(this@UserTrackingActivity, 12),
                dp(this@UserTrackingActivity, 12),
                dp(this@UserTrackingActivity, 12),
                dp(this@UserTrackingActivity, 28)
            )
        }

        emptyText = TextView(this).apply {
            text = "Servicio '$servicioId' no encontrado."
            setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            visibility = View.GONE
            setPadding(dp(this@UserTrackingActivity, 4), dp(this@UserTrackingActivity, 12), 0, 0)
        }
        body.addView(emptyText)

        cardContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(cardContainer)

        // Instancia persistente del mapa OSM para evitar parpadeo de tiles y conservar zoom/paneo
        osmMapView = UserOsmMapView(this, mapHeightDp = 232)

        root.addView(body)
        scroll.addView(root)
        setContentView(scroll)

        ServiceRepository.syncFromRemoteIfConfigured(this) { updated ->
            if (updated && !isFinishing) renderService()
        }
    }

    override fun onResume() {
        super.onResume()
        isResumedState = true
        osmMapView?.onResume()
        renderService()
        attachSheetListener()
        uiHandler.removeCallbacks(signalTick)
        uiHandler.postDelayed(signalTick, 10_000L)
    }

    override fun onPause() {
        isResumedState = false
        uiHandler.removeCallbacks(signalTick)
        detachAllListeners()
        osmMapView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        detachAllListeners()
        osmMapView?.onDetach()
        osmMapView = null
        super.onDestroy()
    }

    private fun attachSheetListener() {
        sheetHandle?.remove()
        assignedHandle?.remove()
        val lastQuery = ServiceRepository.getLastUserQuery(this)
        val lastName = ServiceRepository.getLastUserName(this)
        val tokens = ServiceRepository.buildUserLookupTokens(lastQuery, lastName)
        if (tokens.isNotEmpty()) {
            assignedHandle = FirebaseBackend.listenUserAssignedServices(
                context = this,
                passengerTokens = tokens,
                onUpdated = {
                    if (!isFinishing && isResumedState) renderService()
                }
            )
        }
        sheetHandle = FirebaseBackend.listenUserSheet(
            context = this,
            onUpdated = {
                if (!isFinishing && isResumedState) renderService()
            }
        )
    }

    private fun syncGpsListener(rec: ServiceRecord?) {
        val shouldSubscribe = isResumedState && rec != null && (rec.isActiveRun || rec.gpsActive == true)
        if (!shouldSubscribe) {
            gpsHandle?.remove()
            gpsHandle = null
            gpsSubscribedForActiveRun = false
            return
        }
        if (gpsSubscribedForActiveRun && gpsHandle != null) return
        gpsHandle?.remove()
        gpsSubscribedForActiveRun = true
        gpsHandle = FirebaseBackend.listenLiveGps(
            context = this,
            servicioId = rec!!.servicioId,
            onFix = { fix ->
                if (!isFinishing && isResumedState) {
                    val showNow = fix.gpsActive == true || rec.isActiveRun || rec.hasGps
                    if (fix.statusKey.isNotBlank() && !fix.statusKey.equals(rec.status.key, ignoreCase = true)) {
                        renderService()
                    } else if (showNow && !renderedShowMap) {
                        renderService()
                    } else {
                        refreshTelemetryAndMapOnly()
                    }
                }
            }
        )
    }

    private fun syncChatCountListener(tripId: String?) {
        val clean = tripId.orEmpty().trim()
        if (!isResumedState || clean.isEmpty()) {
            chatCountHandle?.remove()
            chatCountHandle = null
            chatSubscribedTripId = ""
            return
        }
        if (chatSubscribedTripId.equals(clean, ignoreCase = true) && chatCountHandle != null) return
        chatCountHandle?.remove()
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

    private fun detachAllListeners() {
        assignedHandle?.remove()
        assignedHandle = null
        sheetHandle?.remove()
        sheetHandle = null
        gpsHandle?.remove()
        gpsHandle = null
        gpsSubscribedForActiveRun = false
        chatCountHandle?.remove()
        chatCountHandle = null
        chatSubscribedTripId = ""
    }

    private fun refreshTelemetryAndMapOnly() {
        val rec = ServiceRepository.findServiceByIdOrPlate(this, servicioId) ?: return
        syncGpsListener(rec)
        val showLiveMap = rec.isActiveRun || rec.gpsActive == true || rec.hasGps
        if (renderedServiceId != rec.servicioId || renderedShowMap != showLiveMap) {
            renderService()
            return
        }
        val assessment = ServiceRepository.assessDelayAndEta(rec)
        val extraRight = formatEtaShort(rec, assessment.distanceKm, assessment.etaMinutes)
        activeHeroHolder?.let { holder ->
            holder.removeAllViews()
            holder.addView(
                UnifiedServiceCard.createBrandedHeroHeader(
                    context = this,
                    rec = rec,
                    compact = false,
                    forceSignalPaused = !rec.isActiveRun && rec.gpsActive != true,
                    extraStatusRight = extraRight
                )
            )
        }
        activeChatBtnLabel?.text = if (chatMessageCount > 0) "Chat ($chatMessageCount)" else "Chat del viaje"
        if (showLiveMap) updateMap(rec)
    }

    private fun formatEtaShort(rec: ServiceRecord, distanceKm: Double?, etaMinutes: Int?): String {
        if (distanceKm != null && etaMinutes != null && rec.isActiveRun) {
            val d = if (distanceKm < 1.0) "${(distanceKm * 1000.0).toInt()} m"
            else String.format(Locale.US, "%.1f km", distanceKm)
            return "$d · ~${etaMinutes}m"
        }
        return if (rec.gpsUpdatedAt > 0L && (rec.isActiveRun || rec.gpsActive == true)) {
            UiHelpers.formatTime(rec.gpsUpdatedAt)
        } else ""
    }

    private fun updateMap(rec: ServiceRecord) {
        val assessment = ServiceRepository.assessDelayAndEta(rec)
        val pickupCoords = when {
            rec.hasPickupCoords -> rec.pickupLat!! to rec.pickupLng!!
            !rec.hasGps -> ServiceRepository.resolvePickupCoords(rec)
            else -> null
        }
        val safePickupLabel = ServiceRepository.sanitizePublicPlaceForUser(rec.origin, "Punto de recogida")
        osmMapView?.updateState(
            vehicleLat = rec.lat,
            vehicleLng = rec.lng,
            heading = rec.heading,
            vehiclePlate = rec.plate,
            vehicleType = rec.type,
            gpsUpdatedAtMs = rec.gpsUpdatedAt,
            userLat = pickupCoords?.first,
            userLng = pickupCoords?.second,
            userLabel = safePickupLabel,
            isActiveRun = rec.isActiveRun || rec.gpsActive == true,
            distanceKm = if (pickupCoords != null) assessment.distanceKm else null,
            etaMinutes = if (pickupCoords != null) assessment.etaMinutes else null,
            gpsActive = rec.gpsActive,
            speed = rec.speed
        )
    }

    private fun renderService() {
        val rec = ServiceRepository.findServiceByIdOrPlate(this, servicioId)
        cardContainer.removeAllViews()
        if (rec == null) {
            emptyText.visibility = View.VISIBLE
            renderedServiceId = ""
            renderedShowMap = false
            activeHeroHolder = null
            activeChatBtnLabel = null
            syncGpsListener(null)
            syncChatCountListener(null)
            return
        }

        val showLiveMap = rec.isActiveRun || rec.gpsActive == true || rec.hasGps
        renderedServiceId = rec.servicioId
        renderedShowMap = showLiveMap
        emptyText.visibility = View.GONE

        syncGpsListener(rec)
        syncChatCountListener(rec.servicioId)

        val esLocale = Locale("es", "CO")
        val assessment = ServiceRepository.assessDelayAndEta(rec)
        val safeDest = ServiceRepository.sanitizeDestinationForUser(rec)
        val safeOrigin = ServiceRepository.sanitizePublicPlaceForUser(rec.origin, "")
        val driverHasPhone = rec.driverPhone.any { it.isDigit() }
        val userNameDisplay = ServiceRepository.getLastUserName(this).ifBlank { "Pasajero" }

        // Única tarjeta expandida unificada (herencia visual web)
        val card = UnifiedServiceCard.createCardShell(this, isActive = rec.isActiveRun, isVip = rec.isVip).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // 1) Cabecera oscura corporativa con placa dinámica, emblema "arrive safe" centrado y estado GPS
        val heroHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroHolder.addView(
            UnifiedServiceCard.createBrandedHeroHeader(
                context = this,
                rec = rec,
                compact = false,
                forceSignalPaused = !rec.isActiveRun && rec.gpsActive != true,
                extraStatusRight = formatEtaShort(rec, assessment.distanceKm, assessment.etaMinutes)
            )
        )
        activeHeroHolder = heroHolder
        card.addView(heroHolder)

        val whiteBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        // 2) Barra didáctica de progreso (4 etapas) dentro de la misma tarjeta
        val progressSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(this@UserTrackingActivity, 14),
                dp(this@UserTrackingActivity, 11),
                dp(this@UserTrackingActivity, 14),
                dp(this@UserTrackingActivity, 10)
            )
            val stepsOrder = listOf(
                ServiceStatus.EN_CAMINO,
                ServiceStatus.EN_EL_PUNTO,
                ServiceStatus.EN_RUTA,
                ServiceStatus.FINALIZADO
            )
            val activeIdx = stepsOrder.indexOf(rec.status)
            val progressRow = LinearLayout(this@UserTrackingActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            stepsOrder.forEachIndexed { idx, step ->
                progressRow.addView(
                    LinearLayout(this@UserTrackingActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = if (idx < stepsOrder.lastIndex) dp(this@UserTrackingActivity, 5) else 0
                        }
                        addView(
                            View(this@UserTrackingActivity).apply {
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT, dp(this@UserTrackingActivity, 6)
                                )
                                val color = when {
                                    idx == activeIdx -> ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_teal)
                                    idx < activeIdx -> ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy)
                                    else -> ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_border_light)
                                }
                                background = UiHelpers.roundedBg(color, 4f, this@UserTrackingActivity)
                            }
                        )
                        addView(
                            TextView(this@UserTrackingActivity).apply {
                                text = step.label
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                typeface = Typeface.create(
                                    "sans-serif",
                                    if (idx == activeIdx) Typeface.BOLD else Typeface.NORMAL
                                )
                                setTextColor(
                                    ContextCompat.getColor(
                                        this@UserTrackingActivity,
                                        if (idx == activeIdx) R.color.ps_teal_text else R.color.ps_text_muted
                                    )
                                )
                                setPadding(0, dp(this@UserTrackingActivity, 4), 0, 0)
                            }
                        )
                    }
                )
            }
            addView(progressRow)

            if (rec.anchorTag.isNotBlank()) {
                addView(
                    UiHelpers.createAnchorChip(this@UserTrackingActivity, rec.anchorTag).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@UserTrackingActivity, 8) }
                    }
                )
            }

            if (assessment.isDelayed && rec.isActiveRun) {
                addView(
                    UiHelpers.createDelayAlertBanner(
                        context = this@UserTrackingActivity,
                        title = "NOVEDAD / DEMORA EN RUTA",
                        detail = assessment.reasonLabel
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@UserTrackingActivity, 8) }
                    }
                )
            }
        }
        whiteBody.addView(progressSection)
        whiteBody.addView(UnifiedServiceCard.createHairlineDivider(this))

        // 3) Mapa gratuito OpenStreetMap integrado o anticipación limpia si aún está programado
        val mapSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(this@UserTrackingActivity, 12),
                dp(this@UserTrackingActivity, 12),
                dp(this@UserTrackingActivity, 12),
                dp(this@UserTrackingActivity, 10)
            )
        }
        if (showLiveMap) {
            val mapSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            UnifiedServiceCard.attachReusableMap(mapSlot, osmMapView)
            mapSection.addView(mapSlot)
            updateMap(rec)
        } else {
            mapSection.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = UiHelpers.roundedBg(
                        ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_indigo_bg),
                        12f,
                        this@UserTrackingActivity,
                        ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_indigo_border),
                        1f
                    )
                    setPadding(dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 14))
                    addView(
                        TextView(this@UserTrackingActivity).apply {
                            text = "VEHÍCULO ASIGNADO CON ANTELACIÓN"
                            setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_indigo_text))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            letterSpacing = 0.06f
                        }
                    )
                    addView(
                        TextView(this@UserTrackingActivity).apply {
                            text = "El mapa OpenStreetMap en vivo se activará automáticamente cuando el conductor inicie el GPS."
                            gravity = Gravity.CENTER
                            setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(0, dp(this@UserTrackingActivity, 4), 0, 0)
                        }
                    )
                }
            )
        }
        whiteBody.addView(mapSection)
        whiteBody.addView(UnifiedServiceCard.createHairlineDivider(this))

        // 4) Conductor asignado + acciones directas del Usuario (Llamada + Chat del viaje)
        val driverAndActions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(this@UserTrackingActivity, 14),
                dp(this@UserTrackingActivity, 12),
                dp(this@UserTrackingActivity, 14),
                dp(this@UserTrackingActivity, 12)
            )

            addView(
                TextView(this@UserTrackingActivity).apply {
                    text = "CONDUCTOR ASIGNADO"
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_text_subtle))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            addView(
                TextView(this@UserTrackingActivity).apply {
                    text = rec.driverName.ifBlank { "Por asignar" }.uppercase(esLocale)
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(0, dp(this@UserTrackingActivity, 1), 0, dp(this@UserTrackingActivity, 10))
                }
            )

            val btnsRow = LinearLayout(this@UserTrackingActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            btnsRow.addView(
                UnifiedServiceCard.createInteractivePillButton(
                    context = this@UserTrackingActivity,
                    label = if (driverHasPhone) "Llamar conductor" else "Sin teléfono",
                    bgColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_phone_bg),
                    textColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_phone_blue),
                    strokeColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_phone_border),
                    showPhoneIcon = driverHasPhone,
                    enabled = driverHasPhone
                ) {
                    UiHelpers.dialPhone(this@UserTrackingActivity, rec.driverPhone)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { marginEnd = dp(this@UserTrackingActivity, 8) }
                }
            )

            val chatBtn = LinearLayout(this@UserTrackingActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_teal),
                    11f,
                    this@UserTrackingActivity
                )
                minimumHeight = dp(this@UserTrackingActivity, 42)
                setPadding(dp(this@UserTrackingActivity, 10), dp(this@UserTrackingActivity, 8), dp(this@UserTrackingActivity, 10), dp(this@UserTrackingActivity, 8))
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
                val chatLabel = TextView(this@UserTrackingActivity).apply {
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
                        context = this@UserTrackingActivity,
                        tripId = rec.servicioId,
                        plate = rec.plate,
                        vehicleType = rec.type,
                        senderRole = "usuario",
                        senderName = userNameDisplay,
                        onMessagesCountChanged = { count ->
                            chatMessageCount = count
                            chatLabel.text = if (count > 0) "Chat ($count)" else "Chat del viaje"
                        }
                    )
                }
            }
            btnsRow.addView(chatBtn)
            addView(btnsRow)
        }
        whiteBody.addView(driverAndActions)
        whiteBody.addView(UnifiedServiceCard.createHairlineDivider(this))

        // 5) Ruta pública + lista de pasajeros con privacidad estricta (sin direcciones ni teléfonos)
        val detailsSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(this@UserTrackingActivity, 14),
                dp(this@UserTrackingActivity, 12),
                dp(this@UserTrackingActivity, 14),
                dp(this@UserTrackingActivity, 14)
            )

            addView(
                UiHelpers.createRouteTimeline(
                    this@UserTrackingActivity,
                    if (safeOrigin.isNotBlank()) safeOrigin else "Punto de recogida",
                    safeDest
                )
            )

            addView(
                UiHelpers.createSectionTitle(
                    this@UserTrackingActivity,
                    if (rec.effectivePassengers.size > 1) "Pasajeros (${rec.effectivePassengers.size})" else "Pasajero"
                )
            )
            rec.effectivePassengers.forEachIndexed { idx, pax ->
                val pickupTag = ServiceRepository.formatPickupTag(
                    index = idx,
                    rawTime = pax.pickupTime,
                    baseTime = rec.pickupTime,
                    singleTimeForAll = rec.singleTimeForAll
                )
                val pRow = LinearLayout(this@UserTrackingActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiHelpers.roundedBg(
                        ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_indigo_bg), 10f,
                        this@UserTrackingActivity,
                        ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_indigo_border), 1f
                    )
                    setPadding(dp(this@UserTrackingActivity, 11), dp(this@UserTrackingActivity, 8), dp(this@UserTrackingActivity, 11), dp(this@UserTrackingActivity, 8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@UserTrackingActivity, 6) }

                    addView(
                        TextView(this@UserTrackingActivity).apply {
                            text = "${idx + 1}"
                            setTextColor(Color.WHITE)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            gravity = Gravity.CENTER
                            background = UiHelpers.roundedBg(
                                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy), 12f,
                                this@UserTrackingActivity
                            )
                            layoutParams = LinearLayout.LayoutParams(dp(this@UserTrackingActivity, 24), dp(this@UserTrackingActivity, 24)).apply {
                                marginEnd = dp(this@UserTrackingActivity, 10)
                            }
                        }
                    )
                    addView(
                        LinearLayout(this@UserTrackingActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            addView(
                                TextView(this@UserTrackingActivity).apply {
                                    text = pickupTag
                                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_amber_text))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                    letterSpacing = 0.04f
                                }
                            )
                            addView(
                                TextView(this@UserTrackingActivity).apply {
                                    text = pax.name.ifBlank { "Pasajero asignado" }.trim().uppercase(esLocale)
                                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                }
                            )
                        }
                    )
                }
                addView(pRow)
            }

            addView(
                UiHelpers.createActionButton(
                    context = this@UserTrackingActivity,
                    label = if (rec.hasGps) "Abrir ubicación en mapa externo" else "Abrir destino en mapa externo",
                    bgColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy_soft),
                    textColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy),
                    strokeColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_border),
                    minHeightDp = 40
                ) {
                    if (rec.hasGps) {
                        UiHelpers.openMapsCoords(this@UserTrackingActivity, rec.lat!!, rec.lng!!)
                    } else {
                        UiHelpers.openMapsQuery(this@UserTrackingActivity, safeDest)
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@UserTrackingActivity, 6) }
                }
            )

            addView(
                TextView(this@UserTrackingActivity).apply {
                    text = "Por privacidad, no se muestran direcciones exactas ni teléfonos de otros pasajeros."
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_text_subtle))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    gravity = Gravity.CENTER
                    setPadding(dp(this@UserTrackingActivity, 6), dp(this@UserTrackingActivity, 10), dp(this@UserTrackingActivity, 6), 0)
                }
            )
        }
        whiteBody.addView(detailsSection)
        card.addView(whiteBody)
        card.addView(
            UnifiedServiceCard.createDailyMottoFooter(
                context = this,
                rec = rec,
                isVip = rec.isVip,
                isUserCard = true
            )
        )

        cardContainer.addView(card)
    }

    companion object {
        const val EXTRA_SERVICIO_ID = "extra_servicio_id"
    }
}
