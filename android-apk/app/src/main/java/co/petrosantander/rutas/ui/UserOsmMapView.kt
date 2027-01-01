package co.petrosantander.rutas.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.BuildConfig
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.RoutePhase
import co.petrosantander.rutas.data.RoutePoint
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.ui.UiHelpers.dp
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.util.Locale

/**
 * Mapa gratuito OpenStreetMap nativo (OSMDroid) para seguimiento en vivo del usuario.
 * - No requiere clave API ni Google Play Services.
 * - Muestra vehículo (rotado según heading), punto de recogida/usuario, línea punteada,
 *   indicador de señal en vivo, ETA y botones para centrar vehículo, usuario o ruta completa.
 */
class UserOsmMapView(
    context: Context,
    private val mapHeightDp: Int = 228
) : LinearLayout(context) {

    private val mapView: MapView
    private val signalDot: View
    private val signalText: TextView
    private val signalPill: LinearLayout
    private val etaBadge: TextView
    private val metaLine: TextView
    private val btnCenterVehicle: TextView
    private val btnCenterUser: TextView
    private val btnFitRoute: TextView

    data class MapStopPin(
        val number: Int,
        val label: String,
        val lat: Double,
        val lng: Double,
        val arrived: Boolean,
        val arrivedTimeLabel: String = "",
        val source: String = ""
    )

    private var vehicleMarker: Marker? = null
    private var userMarker: Marker? = null
    private var routeLine: Polyline? = null
    private var geofenceCircle: Polygon? = null
    private var pickupPolyline: Polyline? = null
    private var transferPolyline: Polyline? = null
    private var transferPreviewLine: Polyline? = null
    private var destinationMarker: Marker? = null
    private val stopMarkers = mutableListOf<Marker>()
    private val segmentLegendPill: LinearLayout

    private var currentVehiclePoint: GeoPoint? = null
    private var currentUserPoint: GeoPoint? = null
    private var currentHeading: Float? = null
    private var hasAutoFitted: Boolean = false
    private var isDetached: Boolean = false

    init {
        orientation = VERTICAL
        configureOsmdroid(context.applicationContext)

        val mapFrame = FrameLayout(context).apply {
            background = UiHelpers.roundedBg(
                Color.parseColor("#E2E8F0"),
                14f,
                context,
                ContextCompat.getColor(context, R.color.ps_border),
                1f
            )
            clipToOutline = true
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(context, mapHeightDp))
        }

        mapView = MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            controller.setZoom(14.0)
            controller.setCenter(GeoPoint(7.0950, -73.1160)) // Área metropolitana Bucaramanga/Floridablanca
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        mapFrame.addView(mapView)

        // Franja superior con indicador de señal y ETA
        val topOverlay = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 4))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        signalDot = View(context).apply {
            background = UiHelpers.roundedBg(Color.parseColor("#64748B"), 5f, context)
            layoutParams = LayoutParams(dp(context, 8), dp(context, 8)).apply {
                marginEnd = dp(context, 6)
            }
        }
        signalText = TextView(context).apply {
            text = "SIN SEÑAL"
            setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.05f
        }
        signalPill = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiHelpers.roundedBg(
                Color.parseColor("#F2FFFFFF"),
                12f,
                context,
                ContextCompat.getColor(context, R.color.ps_border_light),
                1f
            )
            elevation = dp(context, 2).toFloat()
            setPadding(dp(context, 10), dp(context, 5), dp(context, 10), dp(context, 5))
            addView(signalDot)
            addView(signalText)
        }
        topOverlay.addView(signalPill)

        topOverlay.addView(
            View(context).apply {
                layoutParams = LayoutParams(0, 1, 1f)
            }
        )

        etaBadge = TextView(context).apply {
            text = "ETA —"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = UiHelpers.roundedBg(
                Color.parseColor("#E60B192C"),
                12f,
                context
            )
            elevation = dp(context, 2).toFloat()
            setPadding(dp(context, 10), dp(context, 5), dp(context, 10), dp(context, 5))
        }
        topOverlay.addView(etaBadge)
        mapFrame.addView(topOverlay)

        // Atribución discreta requerida por OpenStreetMap
        mapFrame.addView(
            TextView(context).apply {
                text = "© OpenStreetMap"
                setTextColor(Color.parseColor("#CC334155"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                background = UiHelpers.roundedBg(Color.parseColor("#CCFFFFFF"), 4f, context)
                setPadding(dp(context, 5), dp(context, 2), dp(context, 5), dp(context, 2))
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.START
                ).apply {
                    marginStart = dp(context, 6)
                    bottomMargin = dp(context, 6)
                }
            }
        )

        // Leyenda compacta de tramos (visible solo cuando el conductor activa rutas por tramos)
        segmentLegendPill = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = UiHelpers.roundedBg(
                Color.parseColor("#E60B192C"),
                10f,
                context
            )
            setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                marginEnd = dp(context, 6)
                bottomMargin = dp(context, 6)
            }

            fun addSwatch(colorHex: Int, label: String, addGap: Boolean) {
                addView(View(context).apply {
                    background = UiHelpers.roundedBg(colorHex, 4f, context)
                    layoutParams = LayoutParams(dp(context, 8), dp(context, 8)).apply {
                        marginEnd = dp(context, 4)
                    }
                })
                addView(TextView(context).apply {
                    text = label
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    if (addGap) setPadding(0, 0, dp(context, 8), 0)
                })
            }

            addSwatch(ContextCompat.getColor(context, R.color.ps_route_pickup), "Recogidas", true)
            addSwatch(ContextCompat.getColor(context, R.color.ps_route_transfer), "Traslado final", false)
        }
        mapFrame.addView(segmentLegendPill)

        addView(mapFrame)

        // Línea compacta de lectura y última actualización
        metaLine = TextView(context).apply {
            text = "Esperando señal GPS del vehículo…"
            setTextColor(ContextCompat.getColor(context, R.color.ps_text_muted))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(context, 2), dp(context, 7), dp(context, 2), dp(context, 7))
        }
        addView(metaLine)

        // Botones para centrar vehículo, usuario/punto y ruta completa
        val btnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        btnCenterVehicle = UiHelpers.createActionButton(
            context = context,
            label = "Centrar vehículo",
            bgColor = ContextCompat.getColor(context, R.color.ps_navy),
            textColor = Color.WHITE,
            minHeightDp = 40
        ) {
            centerOnVehicle()
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f).apply {
                marginEnd = dp(context, 6)
            }
        }

        btnCenterUser = UiHelpers.createActionButton(
            context = context,
            label = "Mi punto",
            bgColor = ContextCompat.getColor(context, R.color.ps_teal_soft),
            textColor = ContextCompat.getColor(context, R.color.ps_teal_text),
            strokeColor = ContextCompat.getColor(context, R.color.ps_teal_border),
            minHeightDp = 40
        ) {
            centerOnUser()
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.9f).apply {
                marginEnd = dp(context, 6)
            }
        }

        btnFitRoute = UiHelpers.createActionButton(
            context = context,
            label = "Ver ambos",
            bgColor = Color.WHITE,
            textColor = ContextCompat.getColor(context, R.color.ps_navy),
            strokeColor = ContextCompat.getColor(context, R.color.ps_border),
            minHeightDp = 40
        ) {
            fitRouteBounds()
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.85f)
        }

        btnRow.addView(btnCenterVehicle)
        btnRow.addView(btnCenterUser)
        btnRow.addView(btnFitRoute)
        addView(btnRow)
    }

    private var hasAutoFittedToVehicle: Boolean = false

    fun updateState(
        vehicleLat: Double?,
        vehicleLng: Double?,
        heading: Float?,
        vehiclePlate: String,
        vehicleType: String,
        gpsUpdatedAtMs: Long,
        userLat: Double?,
        userLng: Double?,
        userLabel: String,
        isActiveRun: Boolean,
        distanceKm: Double?,
        etaMinutes: Int?,
        gpsActive: Boolean? = null,
        speed: Float? = null
    ) {
        if (isDetached) return

        val vPoint = if (vehicleLat != null && vehicleLng != null) GeoPoint(vehicleLat, vehicleLng) else null
        val uPoint = if (userLat != null && userLng != null) GeoPoint(userLat, userLng) else null
        currentVehiclePoint = vPoint
        currentUserPoint = uPoint
        currentHeading = heading

        // Actualizar indicador de señal (EN VIVO < 45s y gpsActive != false)
        val ageMs = if (gpsUpdatedAtMs > 0L) (System.currentTimeMillis() - gpsUpdatedAtMs).coerceAtLeast(0L) else Long.MAX_VALUE
        val (sigLabel, dotHex, textColRes) = when {
            !isActiveRun -> Triple("PAUSADO", "#64748B", R.color.ps_text_muted)
            vPoint == null -> Triple("SIN SEÑAL", "#DC2626", R.color.ps_danger)
            gpsActive == false -> Triple("SIN SEÑAL RECIENTE", "#DC2626", R.color.ps_danger)
            ageMs <= 45_000L -> Triple("EN VIVO", "#059669", R.color.ps_emerald_text)
            else -> Triple("SIN SEÑAL RECIENTE", "#DC2626", R.color.ps_danger)
        }
        signalDot.background = UiHelpers.roundedBg(Color.parseColor(dotHex), 5f, context)
        signalText.text = sigLabel
        signalText.setTextColor(ContextCompat.getColor(context, textColRes))

        // Actualizar ETA
        etaBadge.text = when {
            !isActiveRun -> "Seguimiento pausado"
            gpsActive == false -> "Transmisión detenida"
            distanceKm != null && etaMinutes != null -> UiHelpers.formatDistanceEta(distanceKm, etaMinutes)
            vPoint != null && ageMs <= 45_000L -> "Señal GPS activa"
            vPoint != null -> "Última posición"
            else -> "Esperando GPS"
        }

        // Línea descriptiva inferior (sin exponer direcciones privadas)
        metaLine.text = when {
            !isActiveRun -> "Actualizaciones en vivo en pausa porque el servicio no está activo."
            vPoint != null -> {
                val ageTxt = when {
                    gpsActive == false -> "transmisión detenida"
                    gpsUpdatedAtMs <= 0L -> "sin hora"
                    ageMs < 60_000L -> "hace ${(ageMs / 1000L).coerceAtLeast(1L)} s"
                    else -> "act. ${UiHelpers.formatTime(gpsUpdatedAtMs)}"
                }
                val hdgTxt = heading?.let { " · Rumbo ${(((it.toInt() % 360) + 360) % 360)}°" }.orEmpty()
                val spdTxt = speed?.takeIf { it >= 0.3f }?.let { " · ${(it * 3.6f).toInt()} km/h" }.orEmpty()
                "Móvil ${vehiclePlate.uppercase(Locale.US)} · $ageTxt$spdTxt$hdgTxt"
            }
            else -> "Esperando transmisión GPS del móvil ${vehiclePlate.uppercase(Locale.US)}…"
        }

        // Marcador usuario / punto de referencia público
        if (uPoint != null) {
            if (userMarker == null) {
                userMarker = Marker(mapView).apply {
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = BitmapDrawable(resources, buildUserPinBitmap())
                    mapView.overlays.add(this)
                }
            }
            userMarker?.position = uPoint
            userMarker?.title = userLabel.ifBlank { "Punto de recogida" }
            userMarker?.snippet = "Referencia pública"
        } else {
            userMarker?.let { mapView.overlays.remove(it) }
            userMarker = null
        }

        // Marcador vehículo rotado según rumbo (heading)
        if (vPoint != null) {
            if (vehicleMarker == null) {
                vehicleMarker = Marker(mapView).apply {
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    isFlat = true
                    mapView.overlays.add(this)
                }
            }
            vehicleMarker?.position = vPoint
            vehicleMarker?.title = "${if (vehicleType.equals("camioneta", true)) "Camioneta" else "Taxi"} · ${vehiclePlate.uppercase(Locale.US)}"
            vehicleMarker?.snippet = when {
                !isActiveRun -> "Última posición conocida"
                gpsActive == false -> "Transmisión detenida"
                ageMs <= 45_000L -> "En vivo"
                else -> "Sin señal reciente"
            }
            vehicleMarker?.icon = BitmapDrawable(resources, buildVehicleArrowBitmap(vehicleType))
            // OSMDroid rota en sentido antihorario para valores positivos; invertimos para rumbo horario.
            heading?.let { vehicleMarker?.rotation = -it }
        } else {
            vehicleMarker?.let { mapView.overlays.remove(it) }
            vehicleMarker = null
        }

        // Línea punteada entre vehículo y punto de referencia
        if (vPoint != null && uPoint != null) {
            if (routeLine == null) {
                routeLine = Polyline(mapView).apply {
                    outlinePaint.color = ContextCompat.getColor(context, R.color.ps_teal)
                    outlinePaint.strokeWidth = dp(context, 3).toFloat()
                    outlinePaint.pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
                    mapView.overlays.add(0, this)
                }
            }
            routeLine?.setPoints(listOf(vPoint, uPoint))
        } else {
            routeLine?.let { mapView.overlays.remove(it) }
            routeLine = null
        }

        btnCenterVehicle.alpha = if (vPoint != null) 1f else 0.55f
        btnCenterUser.alpha = if (uPoint != null) 1f else 0.55f
        btnFitRoute.alpha = if (vPoint != null && uPoint != null) 1f else 0.55f

        if (vPoint != null && !hasAutoFittedToVehicle) {
            hasAutoFitted = true
            hasAutoFittedToVehicle = true
            post { fitRouteBounds() }
        } else if (!hasAutoFitted && uPoint != null) {
            hasAutoFitted = true
            post { fitRouteBounds() }
        }

        mapView.invalidate()
    }

    /**
     * Modo exclusivo del conductor: dibuja geocerca, tramo de recogidas (ámbar),
     * tramo de traslado final (verde esmeralda), pines numerados de parada y destino.
     * No afecta updateState(...) usado por UserTrackingActivity (privacidad preservada).
     */
    fun updateSegmentedRoute(
        pickupPoints: List<RoutePoint>,
        transferPoints: List<RoutePoint>,
        stops: List<MapStopPin>,
        destinationPoint: Pair<Double, Double>?,
        destinationLabel: String,
        geofenceCenter: Pair<Double, Double>?,
        geofenceRadiusM: Int,
        currentPhase: RoutePhase
    ) {
        if (isDetached) return

        // Oculta la línea punteada simple para evitar solapamiento visual con los tramos reales
        routeLine?.let { mapView.overlays.remove(it) }
        routeLine = null
        userMarker?.let { mapView.overlays.remove(it) }
        userMarker = null

        segmentLegendPill.visibility = View.VISIBLE

        // 1) Anillo de geocerca alrededor de la parada vigilada (radio configurable)
        geofenceCircle?.let { mapView.overlays.remove(it) }
        geofenceCircle = null
        if (geofenceCenter != null && geofenceRadiusM > 0) {
            val circlePts = Polygon.pointsAsCircle(
                GeoPoint(geofenceCenter.first, geofenceCenter.second),
                geofenceRadiusM.toDouble()
            )
            geofenceCircle = Polygon(mapView).apply {
                points = circlePts
                fillPaint.color = if (currentPhase == RoutePhase.PICKUP) {
                    Color.parseColor("#28F59E0B")
                } else {
                    Color.parseColor("#22059669")
                }
                outlinePaint.color = if (currentPhase == RoutePhase.PICKUP) {
                    ContextCompat.getColor(context, R.color.ps_route_pickup)
                } else {
                    ContextCompat.getColor(context, R.color.ps_route_transfer)
                }
                outlinePaint.strokeWidth = dp(context, 2).toFloat()
                mapView.overlays.add(0, this)
            }
        }

        // 2) Polilínea de RECOGIDAS (color ámbar/naranja #F59E0B)
        pickupPolyline?.let { mapView.overlays.remove(it) }
        pickupPolyline = null
        val pickupGeo = if (pickupPoints.size >= 2) {
            pickupPoints.map { GeoPoint(it.lat, it.lng) }
        } else if (pickupPoints.size == 1 && stops.isNotEmpty()) {
            listOf(GeoPoint(pickupPoints[0].lat, pickupPoints[0].lng)) +
                stops.filter { it.arrived }.map { GeoPoint(it.lat, it.lng) }
        } else {
            stops.filter { it.arrived }.map { GeoPoint(it.lat, it.lng) }
        }
        if (pickupGeo.size >= 2) {
            pickupPolyline = Polyline(mapView).apply {
                outlinePaint.color = ContextCompat.getColor(context, R.color.ps_route_pickup)
                outlinePaint.strokeWidth = dp(context, 4).toFloat()
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
                setPoints(pickupGeo)
                mapView.overlays.add(1.coerceAtMost(mapView.overlays.size), this)
            }
        }

        // 3) Polilínea de TRASLADO FINAL (color verde esmeralda #059669)
        transferPolyline?.let { mapView.overlays.remove(it) }
        transferPolyline = null
        val transferGeo = transferPoints.map { GeoPoint(it.lat, it.lng) }
        if (transferGeo.size >= 2) {
            transferPolyline = Polyline(mapView).apply {
                outlinePaint.color = ContextCompat.getColor(context, R.color.ps_route_transfer)
                outlinePaint.strokeWidth = dp(context, 5).toFloat()
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
                setPoints(transferGeo)
                mapView.overlays.add(1.coerceAtMost(mapView.overlays.size), this)
            }
        }

        // 4) Línea punteada guía hacia destino final cuando estamos en traslado o tras recogidas
        transferPreviewLine?.let { mapView.overlays.remove(it) }
        transferPreviewLine = null
        val anchorForDest = transferGeo.lastOrNull()
            ?: currentVehiclePoint
            ?: pickupGeo.lastOrNull()
            ?: stops.lastOrNull()?.let { GeoPoint(it.lat, it.lng) }
        if (anchorForDest != null && destinationPoint != null) {
            val destGeo = GeoPoint(destinationPoint.first, destinationPoint.second)
            transferPreviewLine = Polyline(mapView).apply {
                outlinePaint.color = if (currentPhase == RoutePhase.TRANSFER) {
                    ContextCompat.getColor(context, R.color.ps_route_transfer)
                } else {
                    ContextCompat.getColor(context, R.color.ps_route_transfer_alt)
                }
                outlinePaint.strokeWidth = dp(context, 3).toFloat()
                outlinePaint.pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
                setPoints(listOf(anchorForDest, destGeo))
                mapView.overlays.add(0, this)
            }
        }

        // 5) Pines numerados por parada (1, 2, 3...)
        stopMarkers.forEach { mapView.overlays.remove(it) }
        stopMarkers.clear()
        stops.forEach { stop ->
            val pinColor = if (stop.arrived) {
                ContextCompat.getColor(context, R.color.ps_route_transfer)
            } else {
                ContextCompat.getColor(context, R.color.ps_route_pickup)
            }
            val marker = Marker(mapView).apply {
                position = GeoPoint(stop.lat, stop.lng)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = BitmapDrawable(resources, buildNumberedPinBitmap(stop.number.toString(), pinColor))
                title = "Parada #${stop.number} · ${stop.label}"
                snippet = if (stop.arrived) {
                    val srcTxt = if (stop.source == "AUTO_GEOFENCE") "AUTO" else "MANUAL"
                    "Recogido ${stop.arrivedTimeLabel} ($srcTxt)"
                } else {
                    "Pendiente de recogida"
                }
            }
            mapView.overlays.add(marker)
            stopMarkers.add(marker)
        }

        // 6) Pin de destino final (índigo #4F46E5)
        destinationMarker?.let { mapView.overlays.remove(it) }
        destinationMarker = null
        if (destinationPoint != null) {
            destinationMarker = Marker(mapView).apply {
                position = GeoPoint(destinationPoint.first, destinationPoint.second)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = BitmapDrawable(
                    resources,
                    buildNumberedPinBitmap("D", ContextCompat.getColor(context, R.color.ps_route_transfer_alt))
                )
                title = destinationLabel.ifBlank { "Destino final" }
                snippet = if (currentPhase == RoutePhase.TRANSFER) "Tramo final activo" else "Destino programado"
            }
            mapView.overlays.add(destinationMarker)
        }

        // Asegura que el marcador del vehículo quede arriba
        vehicleMarker?.let { vm ->
            mapView.overlays.remove(vm)
            mapView.overlays.add(vm)
        }

        mapView.invalidate()
    }

    fun centerOnVehicle() {
        val target = currentVehiclePoint ?: return
        runCatching {
            mapView.controller.setZoom(15.6)
            mapView.controller.animateTo(target)
        }
    }

    fun centerOnUser() {
        val target = currentUserPoint ?: currentVehiclePoint ?: return
        runCatching {
            mapView.controller.setZoom(15.6)
            mapView.controller.animateTo(target)
        }
    }

    fun fitRouteBounds() {
        val v = currentVehiclePoint
        val u = currentUserPoint
        when {
            v != null && u != null -> {
                val distKm = ServiceRepository.haversineKm(v.latitude, v.longitude, u.latitude, u.longitude)
                if (distKm < 0.08) {
                    mapView.controller.setZoom(16.0)
                    mapView.controller.animateTo(v)
                } else {
                    runCatching {
                        val box = BoundingBox.fromGeoPoints(listOf(v, u))
                        mapView.zoomToBoundingBox(box, true, dp(context, 48))
                    }.onFailure {
                        mapView.controller.setZoom(14.2)
                        mapView.controller.animateTo(v)
                    }
                }
            }
            v != null -> centerOnVehicle()
            u != null -> centerOnUser()
        }
    }

    fun onResume() {
        if (!isDetached) runCatching { mapView.onResume() }
    }

    fun onPause() {
        runCatching { mapView.onPause() }
    }

    fun onDetach() {
        isDetached = true
        runCatching { mapView.onPause() }
        runCatching { mapView.onDetach() }
    }

    private fun buildVehicleArrowBitmap(vehicleType: String): Bitmap {
        val size = dp(context, 40)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f
        val r = size * 0.44f

        val isVan = vehicleType.equals("camioneta", ignoreCase = true)
        val ringColor = if (isVan) Color.WHITE else Color.parseColor("#FACC15")
        val bodyColor = Color.parseColor("#0B192C")

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#440B192C")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy + dp(context, 1), r, shadowPaint)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ringColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, r * 0.94f, ringPaint)

        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bodyColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, r * 0.76f, bodyPaint)

        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isVan) Color.parseColor("#38BDF8") else Color.parseColor("#FACC15")
            style = Paint.Style.FILL
        }
        val arrow = Path().apply {
            moveTo(cx, cy - r * 0.50f)
            lineTo(cx + r * 0.34f, cy + r * 0.34f)
            lineTo(cx, cy + r * 0.14f)
            lineTo(cx - r * 0.34f, cy + r * 0.34f)
            close()
        }
        canvas.drawPath(arrow, arrowPaint)
        return bmp
    }

    private fun buildUserPinBitmap(): Bitmap {
        val w = dp(context, 28)
        val h = dp(context, 34)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = w / 2f
        val topR = w * 0.42f

        val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.ps_teal)
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 2).toFloat()
        }
        canvas.drawCircle(cx, topR + dp(context, 1), topR, pinPaint)
        val tail = Path().apply {
            moveTo(cx - topR * 0.65f, topR + dp(context, 4))
            lineTo(cx + topR * 0.65f, topR + dp(context, 4))
            lineTo(cx, h - dp(context, 2).toFloat())
            close()
        }
        canvas.drawPath(tail, pinPaint)
        canvas.drawCircle(cx, topR + dp(context, 1), topR - dp(context, 1), strokePaint)
        canvas.drawCircle(cx, topR + dp(context, 1), topR * 0.36f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        })
        return bmp
    }

    private fun buildNumberedPinBitmap(badgeText: String, fillColor: Int): Bitmap {
        val w = dp(context, 28)
        val h = dp(context, 36)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = w / 2f
        val r = w * 0.42f

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 2).toFloat()
        }
        val tail = Path().apply {
            moveTo(cx - r * 0.62f, r + dp(context, 4))
            lineTo(cx + r * 0.62f, r + dp(context, 4))
            lineTo(cx, h - dp(context, 2).toFloat())
            close()
        }
        canvas.drawPath(tail, fill)
        canvas.drawCircle(cx, r + dp(context, 1), r, fill)
        canvas.drawCircle(cx, r + dp(context, 1), r - dp(context, 1), stroke)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = dp(context, 11).toFloat()
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val baseline = r + dp(context, 1) - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(badgeText, cx, baseline, textPaint)
        return bmp
    }

    companion object {
        @Volatile
        private var configured = false

        private fun configureOsmdroid(appCtx: Context) {
            if (configured) return
            synchronized(this) {
                if (configured) return
                runCatching {
                    val cfg = Configuration.getInstance()
                    cfg.userAgentValue = "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME}"
                    val baseDir = File(appCtx.cacheDir, "osmdroid").apply { mkdirs() }
                    val tileDir = File(baseDir, "tiles").apply { mkdirs() }
                    cfg.osmdroidBasePath = baseDir
                    cfg.osmdroidTileCache = tileDir
                }
                configured = true
            }
        }
    }
}
