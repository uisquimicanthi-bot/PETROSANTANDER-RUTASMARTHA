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
 * Vista de seguimiento en vivo de solo lectura para un servicioId:
 * - Integra mapa gratuito OpenStreetMap (OSMDroid) suscrito a live_gps/{servicioId} en tiempo real.
 * - Pausa/desconecta el listener GPS cuando el viaje NO está activo o la pantalla pasa a segundo plano.
 * - Orden coherente con la tarjeta de usuario web: primero CONDUCTOR, CELULAR DEL CONDUCTOR, placa y DESTINO;
 *   después pasajeros en orden con hora militar pegada ("RECOGIDA 1 · 07:00").
 * - Privacidad estricta: prohibido mostrar direcciones exactas o teléfonos de pasajeros.
 */
class UserTrackingActivity : AppCompatActivity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    private var servicioId: String = ""

    private lateinit var summaryHeaderContainer: LinearLayout
    private lateinit var mapContainer: LinearLayout
    private lateinit var preTripNoticeCard: LinearLayout
    private lateinit var detailsContainer: LinearLayout
    private lateinit var emptyText: TextView

    private var osmMapView: UserOsmMapView? = null
    private var sheetHandle: FirebaseBackend.SubscriptionHandle? = null
    private var assignedHandle: FirebaseBackend.SubscriptionHandle? = null
    private var gpsHandle: FirebaseBackend.SubscriptionHandle? = null
    private var gpsSubscribedForActiveRun: Boolean = false
    private var isResumedState: Boolean = false

    private val signalTick = object : Runnable {
        override fun run() {
            if (!isFinishing && isResumedState) {
                refreshMapStateOnly()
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
                kicker = "SEGUIMIENTO EN VIVO · SOLO LECTURA",
                title = "Detalle de ruta",
                subtitle = "ID $servicioId",
                showBackArrow = true,
                onBackClick = { finish() }
            )
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(this@UserTrackingActivity, 16),
                dp(this@UserTrackingActivity, 14),
                dp(this@UserTrackingActivity, 16),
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

        summaryHeaderContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mapContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(this@UserTrackingActivity, 10)
                bottomMargin = dp(this@UserTrackingActivity, 10)
            }
        }
        detailsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Aviso limpio de anticipación cuando el viaje está programado y el GPS aún no está encendido
        preTripNoticeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_indigo_bg),
                14f,
                this@UserTrackingActivity,
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_indigo_border),
                1f
            )
            setPadding(dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 14))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(this@UserTrackingActivity, 8)
                bottomMargin = dp(this@UserTrackingActivity, 8)
            }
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

        // Se crea una sola instancia del mapa OSM para no perder zoom/paneo ni parpadear tiles
        osmMapView = UserOsmMapView(this)
        mapContainer.addView(osmMapView)

        body.addView(summaryHeaderContainer)
        body.addView(preTripNoticeCard)
        body.addView(mapContainer)
        body.addView(detailsContainer)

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
                    if (fix.statusKey.isNotBlank() && !fix.statusKey.equals(rec.status.key, ignoreCase = true)) {
                        renderService()
                    } else if (fix.gpsActive == true && mapContainer.visibility != View.VISIBLE) {
                        renderService()
                    } else {
                        refreshMapStateOnly()
                    }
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
    }

    private fun refreshMapStateOnly() {
        val rec = ServiceRepository.findServiceByIdOrPlate(this, servicioId) ?: return
        syncGpsListener(rec)
        updateMap(rec)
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
            isActiveRun = rec.isActiveRun,
            distanceKm = if (pickupCoords != null) assessment.distanceKm else null,
            etaMinutes = if (pickupCoords != null) assessment.etaMinutes else null,
            gpsActive = rec.gpsActive,
            speed = rec.speed
        )
    }

    private fun renderService() {
        val rec = ServiceRepository.findServiceByIdOrPlate(this, servicioId)
        if (rec == null) {
            emptyText.visibility = View.VISIBLE
            summaryHeaderContainer.visibility = View.GONE
            preTripNoticeCard.visibility = View.GONE
            mapContainer.visibility = View.GONE
            detailsContainer.visibility = View.GONE
            syncGpsListener(null)
            return
        }

        val showLiveMap = rec.isActiveRun || rec.gpsActive == true || rec.hasGps
        emptyText.visibility = View.GONE
        summaryHeaderContainer.visibility = View.VISIBLE
        preTripNoticeCard.visibility = if (showLiveMap) View.GONE else View.VISIBLE
        mapContainer.visibility = if (showLiveMap) View.VISIBLE else View.GONE
        detailsContainer.visibility = View.VISIBLE

        syncGpsListener(rec)
        if (showLiveMap) updateMap(rec)

        val esLocale = Locale("es", "CO")
        val assessment = ServiceRepository.assessDelayAndEta(rec)
        val safeDest = ServiceRepository.sanitizeDestinationForUser(rec)
        val safeOrigin = ServiceRepository.sanitizePublicPlaceForUser(rec.origin, "")

        // 1. Cabecera superior (estado, modalidad, placa compacta y progreso)
        summaryHeaderContainer.removeAllViews()
        val headerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 16f, this@UserTrackingActivity,
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_border_light), 1f
            )
            elevation = dp(this@UserTrackingActivity, 2).toFloat()
            setPadding(dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 14))

            val topRow = LinearLayout(this@UserTrackingActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    LinearLayout(this@UserTrackingActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            TextView(this@UserTrackingActivity).apply {
                                text = if (rec.type.equals("camioneta", ignoreCase = true)) "Camioneta Blanca" else "Taxi asignado"
                                setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                        addView(
                            TextView(this@UserTrackingActivity).apply {
                                val milPickup = ServiceRepository.formatMilitaryTime(rec.scheduledAt.ifBlank { rec.pickupTime }).ifBlank { "Ahora" }
                                text = "Hora $milPickup · Act. ${UiHelpers.formatTime(rec.updatedAt)}"
                                setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            }
                        )
                    }
                )
                addView(UiHelpers.createCompactPlateBadge(this@UserTrackingActivity, rec.plate, rec.type))
            }
            addView(topRow)

            // Emblema transparente "arrive safe" integrado con el vehículo asignado
            val brandRow = LinearLayout(this@UserTrackingActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@UserTrackingActivity, 8) }
                addView(UiHelpers.createStatusPill(this@UserTrackingActivity, rec.status))
                addView(
                    UiHelpers.createModePill(
                        this@UserTrackingActivity, rec.serviceMode, rec.effectivePassengers.size
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginStart = dp(this@UserTrackingActivity, 6) }
                    }
                )
                addView(View(this@UserTrackingActivity).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                addView(
                    ArriveSafeEmblemView(this@UserTrackingActivity, rec.type).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            dp(this@UserTrackingActivity, 96),
                            dp(this@UserTrackingActivity, 32)
                        )
                    }
                )
            }
            addView(brandRow)

            if (rec.anchorTag.isNotBlank()) {
                addView(
                    UiHelpers.createAnchorChip(this@UserTrackingActivity, rec.anchorTag).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@UserTrackingActivity, 8) }
                    }
                )
            }

            // Progreso 4 etapas
            val stepsOrder = listOf(
                ServiceStatus.EN_CAMINO,
                ServiceStatus.EN_EL_PUNTO,
                ServiceStatus.EN_RUTA,
                ServiceStatus.FINALIZADO
            )
            val activeIdx = stepsOrder.indexOf(rec.status)
            val progressRow = LinearLayout(this@UserTrackingActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@UserTrackingActivity, 12) }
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

            if (assessment.isDelayed && rec.isActiveRun) {
                addView(
                    UiHelpers.createDelayAlertBanner(
                        context = this@UserTrackingActivity,
                        title = "NOVEDAD / DEMORA EN RUTA",
                        detail = assessment.reasonLabel
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@UserTrackingActivity, 10) }
                    }
                )
            }
        }
        summaryHeaderContainer.addView(headerCard)

        // 2. Detalle inferior (privacidad estricta + orden web: CONDUCTOR primero, luego pasajeros)
        detailsContainer.removeAllViews()
        val infoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 16f, this@UserTrackingActivity,
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_border_light), 1f
            )
            elevation = dp(this@UserTrackingActivity, 2).toFloat()
            setPadding(dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 16))

            // PRIMERO: CONDUCTOR + CELULAR DEL CONDUCTOR
            val driverRow = LinearLayout(this@UserTrackingActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_surface_alt), 12f,
                    this@UserTrackingActivity,
                    ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_border), 1f
                )
                setPadding(dp(this@UserTrackingActivity, 12), dp(this@UserTrackingActivity, 10), dp(this@UserTrackingActivity, 12), dp(this@UserTrackingActivity, 10))

                addView(
                    LinearLayout(this@UserTrackingActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            TextView(this@UserTrackingActivity).apply {
                                text = "CONDUCTOR"
                                setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                letterSpacing = 0.06f
                            }
                        )
                        addView(
                            TextView(this@UserTrackingActivity).apply {
                                text = rec.driverName.ifBlank { "Por asignar" }.uppercase(esLocale)
                                setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                    }
                )
                addView(UiHelpers.createPhoneLinkChip(this@UserTrackingActivity, rec.driverPhone))
            }
            addView(driverRow)

            // Destino (y origen solo si es referencia pública, nunca dirección exacta)
            addView(
                UiHelpers.createRouteTimeline(
                    this@UserTrackingActivity,
                    if (safeOrigin.isNotBlank()) safeOrigin else "Punto de recogida",
                    safeDest
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@UserTrackingActivity, 12) }
                }
            )

            // DESPUÉS: PASAJEROS en orden (solo nombre + RECOGIDA N · HH:MM; cero direcciones ni teléfonos)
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
                    setPadding(dp(this@UserTrackingActivity, 11), dp(this@UserTrackingActivity, 9), dp(this@UserTrackingActivity, 11), dp(this@UserTrackingActivity, 9))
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
                            background = UiHelpers.roundedBg(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy), 12f, this@UserTrackingActivity)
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

            // Botón externo seguro (solo coordenadas del vehículo o destino público)
            addView(
                UiHelpers.createActionButton(
                    context = this@UserTrackingActivity,
                    label = if (rec.hasGps) "Abrir ubicación en mapa externo" else "Abrir destino en mapa externo",
                    bgColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy_soft),
                    textColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy),
                    strokeColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_border),
                    minHeightDp = 42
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
                    ).apply { topMargin = dp(this@UserTrackingActivity, 8) }
                }
            )
        }
        detailsContainer.addView(infoCard)

        detailsContainer.addView(
            TextView(this).apply {
                text = "Por privacidad, esta vista no muestra direcciones exactas ni teléfonos de otros pasajeros."
                setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_text_subtle))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                gravity = Gravity.CENTER
                setPadding(dp(this@UserTrackingActivity, 10), dp(this@UserTrackingActivity, 10), dp(this@UserTrackingActivity, 10), 0)
            }
        )
    }

    companion object {
        const val EXTRA_SERVICIO_ID = "extra_servicio_id"
    }
}
