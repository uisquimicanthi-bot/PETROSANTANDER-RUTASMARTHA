package co.petrosantander.rutas.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.DelayAssessment
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceRouteAudit
import co.petrosantander.rutas.data.ServiceStatus
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Mapa táctico offline-ready para Central / Despacho:
 * - Dibuja todos los móviles activos (placa compacta sin ciudad), líneas hacia su punto de recogida
 *   y anillos rojos de alerta automática en móviles con demora.
 * - Soporta toque directo sobre un marcador para seleccionar/inspeccionar ese servicio.
 */
class LiveFleetMapView(context: Context) : View(context) {

    data class MapItem(
        val service: ServiceRecord,
        val vehicleLat: Double?,
        val vehicleLng: Double?,
        val pickupLat: Double?,
        val pickupLng: Double?,
        val destLat: Double?,
        val destLng: Double?,
        val audit: ServiceRouteAudit?,
        val assessment: DelayAssessment
    )

    private var items: List<MapItem> = emptyList()
    private val hitTargets = mutableListOf<Triple<Float, Float, String>>()
    var onServiceSelected: ((ServiceRecord) -> Unit)? = null

    private fun dpF(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0C1929") }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1D334D")
        strokeWidth = dpF(1f)
    }
    private val corridorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2A4A6B")
        strokeWidth = dpF(2f)
        pathEffect = DashPathEffect(floatArrayOf(dpF(6f), dpF(5f)), 0f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#47698C")
        strokeWidth = dpF(1.5f)
        pathEffect = DashPathEffect(floatArrayOf(dpF(4f), dpF(4f)), 0f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val plateTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.ps_navy)
        textSize = dpF(9.5f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = dpF(9.5f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = dpF(12f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val pickupSegPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.ps_route_pickup)
        strokeWidth = dpF(2.8f)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val transferSegPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.ps_route_transfer)
        strokeWidth = dpF(3f)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pinTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dpF(8f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    fun submitServices(services: List<ServiceRecord>) {
        items = services.filter {
            !it.archived && it.status != ServiceStatus.FINALIZADO && it.status != ServiceStatus.CANCELADO
        }.map { svc ->
            val pickup = ServiceRepository.resolvePickupCoords(svc)
            val dest = ServiceRepository.resolveDestinationCoords(svc)
            val audit = ServiceRepository.getServiceRouteAudit(context, svc.servicioId)
            val assessment = ServiceRepository.assessDelayAndEta(svc)
            MapItem(
                service = svc,
                vehicleLat = svc.lat,
                vehicleLng = svc.lng,
                pickupLat = pickup?.first,
                pickupLng = pickup?.second,
                destLat = dest.first,
                destLng = dest.second,
                audit = audit,
                assessment = assessment
            )
        }
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val hit = hitTargets.minByOrNull { (x, y, _) -> hypot(event.x - x, event.y - y) }
            if (hit != null && hypot(event.x - hit.first, event.y - hit.second) <= dpF(28f)) {
                val selected = items.firstOrNull { it.service.servicioId == hit.third }?.service
                if (selected != null) {
                    onServiceSelected?.invoke(selected)
                    performClick()
                    return true
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        hitTargets.clear()
        val w = width.toFloat()
        val h = height.toFloat()
        val rad = dpF(14f)

        // Fondo azul oscuro táctico con borde sutil
        canvas.drawRoundRect(RectF(0f, 0f, w, h), rad, rad, bgPaint)

        // Grilla táctica
        val cols = 6
        val rows = 4
        for (i in 1 until cols) {
            val x = (w / cols) * i
            canvas.drawLine(x, dpF(10f), x, h - dpF(28f), gridPaint)
        }
        for (j in 1 until rows) {
            val y = ((h - dpF(28f)) / rows) * j
            canvas.drawLine(dpF(10f), y, w - dpF(10f), y, gridPaint)
        }

        // Corredor referencial diagonal Área Metropolitana <-> Payol
        canvas.drawLine(w * 0.14f, h * 0.18f, w * 0.84f, h * 0.72f, corridorPaint)

        // Título superior discreto
        canvas.drawText("MAPA EN VIVO · FLOTA ACTIVA", dpF(12f), dpF(18f), labelPaint)

        val coords = mutableListOf<Pair<Double, Double>>()
        items.forEach { it ->
            if (it.vehicleLat != null && it.vehicleLng != null) coords.add(it.vehicleLat to it.vehicleLng)
            if (it.pickupLat != null && it.pickupLng != null) coords.add(it.pickupLat to it.pickupLng)
            if (it.destLat != null && it.destLng != null) coords.add(it.destLat to it.destLng)
            it.audit?.pickupPoints?.forEach { pt -> coords.add(pt.lat to pt.lng) }
            it.audit?.transferPoints?.forEach { pt -> coords.add(pt.lat to pt.lng) }
            it.audit?.stopArrivals?.forEach { st ->
                if (st.lat != null && st.lng != null) coords.add(st.lat to st.lng)
            }
        }

        if (coords.isEmpty()) {
            canvas.drawText("Sin coordenadas GPS activas por ahora", w / 2f, h / 2f, emptyPaint)
            drawLegend(canvas, w, h)
            return
        }

        var minLat = coords.minOf { it.first }
        var maxLat = coords.maxOf { it.first }
        var minLng = coords.minOf { it.second }
        var maxLng = coords.maxOf { it.second }

        val latPad = max(0.015, abs(maxLat - minLat) * 0.28)
        val lngPad = max(0.018, abs(maxLng - minLng) * 0.28)
        minLat -= latPad
        maxLat += latPad
        minLng -= lngPad
        maxLng += lngPad

        val plotLeft = dpF(28f)
        val plotTop = dpF(34f)
        val plotRight = w - dpF(28f)
        val plotBottom = h - dpF(42f)

        fun project(lat: Double, lng: Double): Pair<Float, Float> {
            val nx = ((lng - minLng) / max(0.0001, maxLng - minLng)).toFloat()
            val ny = 1f - ((lat - minLat) / max(0.0001, maxLat - minLat)).toFloat()
            val px = plotLeft + nx * (plotRight - plotLeft)
            val py = plotTop + ny * (plotBottom - plotTop)
            return min(plotRight, max(plotLeft, px)) to min(plotBottom, max(plotTop, py))
        }

        // 1) Tramos coloreados (Recogidas ámbar / Traslado final esmeralda) + pines numerados
        items.forEach { item ->
            val audit = item.audit
            if (audit != null) {
                val pPts = audit.pickupPoints
                if (pPts.size >= 2) {
                    for (i in 0 until pPts.size - 1) {
                        val (x1, y1) = project(pPts[i].lat, pPts[i].lng)
                        val (x2, y2) = project(pPts[i + 1].lat, pPts[i + 1].lng)
                        canvas.drawLine(x1, y1, x2, y2, pickupSegPaint)
                    }
                }
                val tPts = audit.transferPoints
                if (tPts.size >= 2) {
                    for (i in 0 until tPts.size - 1) {
                        val (x1, y1) = project(tPts[i].lat, tPts[i].lng)
                        val (x2, y2) = project(tPts[i + 1].lat, tPts[i + 1].lng)
                        canvas.drawLine(x1, y1, x2, y2, transferSegPaint)
                    }
                }
                audit.stopArrivals.forEach { st ->
                    val sLat = st.lat ?: return@forEach
                    val sLng = st.lng ?: return@forEach
                    val (sx, sy) = project(sLat, sLng)
                    fillPaint.color = ContextCompat.getColor(context, R.color.ps_route_pickup)
                    canvas.drawCircle(sx, sy, dpF(7f), fillPaint)
                    strokePaint.color = Color.WHITE
                    strokePaint.strokeWidth = dpF(1.1f)
                    canvas.drawCircle(sx, sy, dpF(7f), strokePaint)
                    val baseline = sy - (pinTextPaint.descent() + pinTextPaint.ascent()) / 2f
                    canvas.drawText((st.stopIndex + 1).toString(), sx, baseline, pinTextPaint)
                }
            }
            val pLat = item.pickupLat
            val pLng = item.pickupLng
            if (pLat != null && pLng != null) {
                val (px, py) = project(pLat, pLng)
                if (item.vehicleLat != null && item.vehicleLng != null && (audit == null || (audit.pickupPoints.size < 2 && audit.transferPoints.size < 2))) {
                    val (vx, vy) = project(item.vehicleLat, item.vehicleLng)
                    canvas.drawLine(vx, vy, px, py, linePaint)
                }
                fillPaint.color = Color.parseColor("#94A3B8")
                canvas.drawCircle(px, py, dpF(3.5f), fillPaint)
            }
            if (item.destLat != null && item.destLng != null) {
                val (dx, dy) = project(item.destLat, item.destLng)
                fillPaint.color = ContextCompat.getColor(context, R.color.ps_route_transfer_alt)
                canvas.drawCircle(dx, dy, dpF(4.8f), fillPaint)
                strokePaint.color = Color.WHITE
                strokePaint.strokeWidth = dpF(1f)
                canvas.drawCircle(dx, dy, dpF(4.8f), strokePaint)
            }
        }

        // 2) Marcadores de móviles activos + placa compacta sin ciudad
        items.forEach { item ->
            val lat = item.vehicleLat ?: item.pickupLat ?: return@forEach
            val lng = item.vehicleLng ?: item.pickupLng ?: return@forEach
            val (x, y) = project(lat, lng)
            val svc = item.service

            val markerColor = when {
                item.assessment.isDelayed -> ContextCompat.getColor(context, R.color.ps_danger)
                svc.status == ServiceStatus.EN_RUTA -> ContextCompat.getColor(context, R.color.ps_amber)
                svc.status == ServiceStatus.EN_EL_PUNTO -> Color.parseColor("#6366F1")
                svc.status == ServiceStatus.EN_CAMINO -> Color.parseColor("#0EA5E9")
                else -> ContextCompat.getColor(context, R.color.ps_teal)
            }

            if (item.assessment.isDelayed) {
                fillPaint.color = Color.parseColor("#44DC2626")
                canvas.drawCircle(x, y, dpF(16f), fillPaint)
                strokePaint.color = ContextCompat.getColor(context, R.color.ps_danger)
                strokePaint.strokeWidth = dpF(1.8f)
                canvas.drawCircle(x, y, dpF(16f), strokePaint)
            }

            fillPaint.color = markerColor
            canvas.drawCircle(x, y, dpF(8f), fillPaint)
            strokePaint.color = Color.WHITE
            strokePaint.strokeWidth = dpF(2f)
            canvas.drawCircle(x, y, dpF(8f), strokePaint)

            // Mini placa sin ciudad encima del marcador
            val plate = svc.plate.uppercase().ifBlank { svc.servicioId }
            val chipW = max(dpF(48f), plateTextPaint.measureText(plate) + dpF(10f))
            val chipH = dpF(15f)
            val chipLeft = min(w - chipW - dpF(6f), max(dpF(6f), x - chipW / 2f))
            val chipTop = max(dpF(22f), y - dpF(27f))
            val chipRect = RectF(chipLeft, chipTop, chipLeft + chipW, chipTop + chipH)

            fillPaint.color = if (svc.type.equals("camioneta", ignoreCase = true)) {
                Color.WHITE
            } else {
                ContextCompat.getColor(context, R.color.ps_plate_taxi)
            }
            canvas.drawRoundRect(chipRect, dpF(3f), dpF(3f), fillPaint)
            strokePaint.color = if (item.assessment.isDelayed) {
                ContextCompat.getColor(context, R.color.ps_danger)
            } else {
                ContextCompat.getColor(context, R.color.ps_navy)
            }
            strokePaint.strokeWidth = dpF(1.2f)
            canvas.drawRoundRect(chipRect, dpF(3f), dpF(3f), strokePaint)
            canvas.drawText(
                plate,
                chipRect.centerX(),
                chipRect.centerY() + dpF(3.3f),
                plateTextPaint
            )

            hitTargets.add(Triple(x, y, svc.servicioId))
        }

        drawLegend(canvas, w, h)
    }

    private fun drawLegend(canvas: Canvas, w: Float, h: Float) {
        val barRect = RectF(0f, h - dpF(26f), w, h)
        fillPaint.color = Color.parseColor("#08121E")
        canvas.drawRoundRect(barRect, dpF(10f), dpF(10f), fillPaint)

        val entries = listOf(
            Color.parseColor("#F59E0B") to "Recogidas",
            Color.parseColor("#059669") to "Traslado",
            Color.parseColor("#4F46E5") to "Destino",
            Color.parseColor("#DC2626") to "Demora",
            Color.parseColor("#0EA5E9") to "Camino"
        )
        var cursorX = dpF(10f)
        val midY = h - dpF(13f)
        entries.forEach { (col, txt) ->
            fillPaint.color = col
            canvas.drawCircle(cursorX + dpF(3.5f), midY, dpF(3.5f), fillPaint)
            cursorX += dpF(9.5f)
            canvas.drawText(txt, cursorX, midY + dpF(3.2f), labelPaint)
            cursorX += labelPaint.measureText(txt) + dpF(10f)
        }
    }
}
