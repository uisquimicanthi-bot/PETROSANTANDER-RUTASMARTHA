package co.petrosantander.rutas.ui

import android.graphics.Color
import android.graphics.Typeface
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
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.location.TrackingForegroundService
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * Pantalla 3 (Conductor):
 * - Ruta activa con placa compacta sin ciudad y línea de tiempo Recoger / Destino.
 * - Anclas rápidas oficiales:
 *   "Base Payol (Sabana de Torres)", "Lunes · C.C. Cañaveral", "Viernes · Bahía Bomberos".
 * - Botones táctiles de estado: En camino / En el punto / En ruta / Finalizado.
 * - Toggle de GPS persistente en segundo plano.
 */
class DriverActivity : AppCompatActivity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    private var servicioId: String = ""
    private var driverNameExtra: String = ""
    private var gpsStreaming: Boolean = false
    private lateinit var contentContainer: LinearLayout

    private val refreshTask = object : Runnable {
        override fun run() {
            renderDriverView()
            uiHandler.postDelayed(this, 4500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        servicioId = intent?.getStringExtra(EXTRA_SERVICIO_ID).orEmpty().trim()
        driverNameExtra = intent?.getStringExtra(EXTRA_DRIVER_NAME).orEmpty().trim()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_bg))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val exitBtn = UiHelpers.createHeaderPillButton(this, "Cerrar turno") {
            stopGps()
            finish()
        }

        root.addView(
            UiHelpers.createCorporateHeader(
                context = this,
                kicker = "MODO CONDUCTOR · $servicioId",
                title = driverNameExtra.ifBlank { "Servicio activo" },
                subtitle = "GPS persistente y reporte de estados",
                rightView = exitBtn,
                showBackArrow = true,
                onBackClick = {
                    stopGps()
                    finish()
                }
            )
        )

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@DriverActivity, 16), dp(this@DriverActivity, 14), dp(this@DriverActivity, 16), dp(this@DriverActivity, 28))
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)

        if (ServiceRepository.isDriverGpsAuthorized(this) && servicioId.isNotEmpty()) {
            startGps()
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

    private fun startGps() {
        TrackingForegroundService.start(this, servicioId)
        gpsStreaming = true
    }

    private fun stopGps() {
        TrackingForegroundService.stop(this)
        gpsStreaming = false
    }

    private fun renderDriverView() {
        contentContainer.removeAllViews()
        val rec = ServiceRepository.findServiceByIdOrPlate(this, servicioId) ?: return

        // Tarjeta de GPS persistente con toggle nativo
        val gpsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@DriverActivity, if (gpsStreaming) R.color.ps_emerald_soft else R.color.ps_amber_soft),
                14f, this@DriverActivity,
                ContextCompat.getColor(this@DriverActivity, if (gpsStreaming) R.color.ps_emerald_border else R.color.ps_amber),
                1.3f
            )
            setPadding(dp(this@DriverActivity, 14), dp(this@DriverActivity, 12), dp(this@DriverActivity, 14), dp(this@DriverActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@DriverActivity, 12) }

            val gpsTop = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    LinearLayout(this@DriverActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            TextView(this@DriverActivity).apply {
                                text = if (gpsStreaming) "GPS PERSISTENTE ACTIVO" else "GPS EN PAUSA"
                                setTextColor(
                                    ContextCompat.getColor(
                                        this@DriverActivity,
                                        if (gpsStreaming) R.color.ps_emerald_text else R.color.ps_amber_text
                                    )
                                )
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                letterSpacing = 0.05f
                            }
                        )
                        addView(
                            TextView(this@DriverActivity).apply {
                                text = if (rec.hasGps) {
                                    "Lat ${String.format(Locale.US, "%.5f", rec.lat)} · Lng ${String.format(Locale.US, "%.5f", rec.lng)}"
                                } else {
                                    "Esperando señal satelital del dispositivo…"
                                }
                                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                    }
                )
                addView(
                    Switch(this@DriverActivity).apply {
                        isChecked = gpsStreaming
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) {
                                startGps()
                                Toast.makeText(this@DriverActivity, "GPS persistente activado", Toast.LENGTH_SHORT).show()
                            } else {
                                stopGps()
                                Toast.makeText(this@DriverActivity, "GPS en pausa", Toast.LENGTH_SHORT).show()
                            }
                            renderDriverView()
                        }
                    }
                )
            }
            addView(gpsTop)
        }
        contentContainer.addView(gpsCard)

        // Tarjeta de ruta activa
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
                                text = "Hora ${rec.pickupTime} · Móvil ${rec.vehicleCode.ifBlank { rec.servicioId }}"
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

            addView(
                UiHelpers.createRouteTimeline(this@DriverActivity, rec.origin, rec.destination).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@DriverActivity, 12) }
                }
            )

            // Anclas rápidas requeridas
            addView(UiHelpers.createSectionTitle(this@DriverActivity, "Anclas rápidas de operación"))
            ServiceRepository.OFFICIAL_ANCHORS.forEach { anchor ->
                val selected = rec.anchorTag.equals(anchor, ignoreCase = true)
                addView(
                    UiHelpers.createActionButton(
                        context = this@DriverActivity,
                        label = if (selected) "✓ $anchor" else anchor,
                        bgColor = if (selected) ContextCompat.getColor(this@DriverActivity, R.color.ps_teal) else ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_soft),
                        textColor = if (selected) Color.WHITE else ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_text),
                        strokeColor = if (selected) ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_dark) else ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_border),
                        minHeightDp = 40
                    ) {
                        ServiceRepository.updateServiceAnchor(this@DriverActivity, servicioId, anchor)
                        Toast.makeText(this@DriverActivity, "Ancla fijada: $anchor", Toast.LENGTH_SHORT).show()
                        renderDriverView()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(this@DriverActivity, 6) }
                    }
                )
            }

            // Pasajeros con enlace directo tel:
            addView(UiHelpers.createSectionTitle(this@DriverActivity, "Pasajeros (${rec.effectivePassengers.size})"))
            rec.effectivePassengers.forEachIndexed { idx, pax ->
                val pRow = LinearLayout(this@DriverActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiHelpers.roundedBg(
                        ContextCompat.getColor(this@DriverActivity, R.color.ps_surface_alt), 10f,
                        this@DriverActivity,
                        ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light), 1f
                    )
                    setPadding(dp(this@DriverActivity, 10), dp(this@DriverActivity, 8), dp(this@DriverActivity, 10), dp(this@DriverActivity, 8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@DriverActivity, 6) }
                    addView(
                        LinearLayout(this@DriverActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            addView(
                                TextView(this@DriverActivity).apply {
                                    text = "${idx + 1}. ${pax.name}"
                                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                }
                            )
                            addView(
                                TextView(this@DriverActivity).apply {
                                    text = pax.pickupAddress.ifBlank { rec.origin }
                                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                }
                            )
                        }
                    )
                    addView(UiHelpers.createPhoneLinkChip(this@DriverActivity, pax.phone))
                }
                addView(pRow)
            }

            // Botones de estado de ruta en cuadrícula 2x2
            addView(UiHelpers.createSectionTitle(this@DriverActivity, "Actualizar estado de ruta"))
            val stateGrid = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            val row1 = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@DriverActivity, 8) }
            }
            val row2 = LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }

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
                    ServiceRepository.updateStatus(this@DriverActivity, servicioId, status)
                    if (status == ServiceStatus.FINALIZADO) {
                        stopGps()
                    } else if (!gpsStreaming && ServiceRepository.isDriverGpsAuthorized(this@DriverActivity)) {
                        startGps()
                    }
                    Toast.makeText(this@DriverActivity, "Estado: ${status.label}", Toast.LENGTH_SHORT).show()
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

            stateGrid.addView(row1)
            stateGrid.addView(row2)
            addView(stateGrid)

            addView(
                UiHelpers.createActionButton(
                    context = this@DriverActivity,
                    label = "Abrir ruta en Google Maps",
                    bgColor = Color.WHITE,
                    textColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_navy),
                    strokeColor = ContextCompat.getColor(this@DriverActivity, R.color.ps_border),
                    minHeightDp = 42
                ) {
                    UiHelpers.openMapsQuery(this@DriverActivity, rec.destination.ifBlank { rec.origin })
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@DriverActivity, 10) }
                }
            )
        }
        contentContainer.addView(routeCard)
    }

    companion object {
        const val EXTRA_SERVICIO_ID = "extra_servicio_id"
        const val EXTRA_DRIVER_NAME = "extra_driver_name"
    }
}
