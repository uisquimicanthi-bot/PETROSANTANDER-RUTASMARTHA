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
 * ROL CONDUCTOR:
 * - Muestra servicio activo asignado.
 * - Transmisión GPS persistente de lat/lng tras la autorización inicial.
 * - Botones rápidos de estado: En camino, Llegó al punto, Finalizado.
 */
class DriverActivity : AppCompatActivity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    private var servicioId: String = ""
    private var gpsStreaming: Boolean = false
    private lateinit var contentContainer: LinearLayout

    private val refreshTask = object : Runnable {
        override fun run() {
            renderDriverView()
            uiHandler.postDelayed(this, 4000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        servicioId = intent?.getStringExtra(EXTRA_SERVICIO_ID).orEmpty().trim()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_bg))
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val exitBtn = TextView(this).apply {
            text = "Cerrar"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = UiHelpers.roundedBg(
                Color.parseColor("#1FFFFFFF"), 8f, this@DriverActivity, Color.parseColor("#40FFFFFF"), 1f
            )
            setPadding(dp(this@DriverActivity, 12), dp(this@DriverActivity, 7), dp(this@DriverActivity, 12), dp(this@DriverActivity, 7))
            setOnClickListener {
                TrackingForegroundService.stop(this@DriverActivity)
                finish()
            }
        }

        root.addView(
            UiHelpers.createHeaderBar(
                context = this,
                kicker = "CONDUCTOR · $servicioId",
                title = "Servicio activo",
                rightView = exitBtn
            )
        )

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@DriverActivity, 16), dp(this@DriverActivity, 16), dp(this@DriverActivity, 16), dp(this@DriverActivity, 28))
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)

        // Arrancar transmisión GPS automáticamente si ya estaba autorizada tras el primer ingreso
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

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 16f, this@DriverActivity,
                ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light), 1f
            )
            setPadding(dp(this@DriverActivity, 16), dp(this@DriverActivity, 16), dp(this@DriverActivity, 16), dp(this@DriverActivity, 16))
        }

        // Cabecera servicio
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                LinearLayout(this@DriverActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(UiHelpers.createStatusPill(this@DriverActivity, rec.status))
                    addView(
                        TextView(this@DriverActivity).apply {
                            text = "${rec.driverName} · Hora ${rec.pickupTime}"
                            setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setPadding(0, dp(this@DriverActivity, 4), 0, 0)
                        }
                    )
                }
            )
            addView(UiHelpers.createCompactPlateBadge(this@DriverActivity, rec.plate, rec.type))
        }
        card.addView(top)

        // Estado GPS persistente + toggle
        val gpsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@DriverActivity, if (gpsStreaming) R.color.ps_teal_soft else R.color.ps_amber_soft),
                12f,
                this@DriverActivity,
                ContextCompat.getColor(this@DriverActivity, if (gpsStreaming) R.color.ps_teal_border else R.color.ps_amber),
                1f
            )
            setPadding(dp(this@DriverActivity, 14), dp(this@DriverActivity, 12), dp(this@DriverActivity, 14), dp(this@DriverActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@DriverActivity, 14) }
            addView(
                TextView(this@DriverActivity).apply {
                    text = if (gpsStreaming) "GPS ACTIVO · TRANSMITIENDO LAT/LNG" else "GPS EN PAUSA"
                    setTextColor(ContextCompat.getColor(this@DriverActivity, if (gpsStreaming) R.color.ps_teal_text else R.color.ps_amber_text))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                }
            )
            addView(
                TextView(this@DriverActivity).apply {
                    text = if (rec.hasGps) {
                        "Lat ${String.format(Locale.US, "%.5f", rec.lat)} · Lng ${String.format(Locale.US, "%.5f", rec.lng)}"
                    } else {
                        "Sin coordenadas aún. Verifica que el GPS del teléfono esté encendido."
                    }
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(0, dp(this@DriverActivity, 4), 0, dp(this@DriverActivity, 8))
                }
            )
            addView(
                UiHelpers.createActionButton(
                    context = this@DriverActivity,
                    label = if (gpsStreaming) "Pausar transmisión GPS" else "Reanudar transmisión GPS",
                    bgColor = if (gpsStreaming) Color.WHITE else ContextCompat.getColor(this@DriverActivity, R.color.ps_teal),
                    textColor = if (gpsStreaming) ContextCompat.getColor(this@DriverActivity, R.color.ps_navy) else Color.WHITE,
                    strokeColor = if (gpsStreaming) ContextCompat.getColor(this@DriverActivity, R.color.ps_border) else null
                ) {
                    if (gpsStreaming) {
                        stopGps()
                        Toast.makeText(this@DriverActivity, "GPS pausado", Toast.LENGTH_SHORT).show()
                    } else {
                        startGps()
                        Toast.makeText(this@DriverActivity, "GPS activo", Toast.LENGTH_SHORT).show()
                    }
                    renderDriverView()
                }
            )
        }
        card.addView(gpsBox)

        // Recoger (Origen) y Destino (Arribo) separados
        card.addView(
            TextView(this).apply {
                text = "RECOGER (ORIGEN)\n${rec.origin.ifBlank { "Por confirmar" }}"
                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_soft), 12f,
                    this@DriverActivity,
                    ContextCompat.getColor(this@DriverActivity, R.color.ps_teal_border), 1f
                )
                setPadding(dp(this@DriverActivity, 14), dp(this@DriverActivity, 12), dp(this@DriverActivity, 14), dp(this@DriverActivity, 12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@DriverActivity, 12) }
            }
        )
        card.addView(
            TextView(this).apply {
                text = "DESTINO (ARRIBO)\n${rec.destination.ifBlank { "Por confirmar" }}"
                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@DriverActivity, R.color.ps_bg), 12f,
                    this@DriverActivity,
                    ContextCompat.getColor(this@DriverActivity, R.color.ps_border_light), 1f
                )
                setPadding(dp(this@DriverActivity, 14), dp(this@DriverActivity, 12), dp(this@DriverActivity, 14), dp(this@DriverActivity, 12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@DriverActivity, 8) }
            }
        )

        // Pasajero y botón azul tel:
        val paxRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@DriverActivity, 12) }
            addView(
                TextView(this@DriverActivity).apply {
                    text = "Pasajero: ${rec.passengerName.ifBlank { "Por confirmar" }}"
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            addView(UiHelpers.createPhoneLinkChip(this@DriverActivity, rec.passengerPhone))
        }
        card.addView(paxRow)

        // Botones de estado rápido: En camino / Llegó al punto / Finalizado
        card.addView(
            TextView(this).apply {
                text = "ACTUALIZAR ESTADO DEL SERVICIO"
                setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.ps_text_muted))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                letterSpacing = 0.08f
                setPadding(0, dp(this@DriverActivity, 16), 0, dp(this@DriverActivity, 8))
            }
        )

        val btnConfigs = listOf(
            Triple(ServiceStatus.EN_CAMINO, "En camino", R.color.ps_sky_bg to R.color.ps_sky_text),
            Triple(ServiceStatus.EN_EL_PUNTO, "Llegó al punto", R.color.ps_indigo_bg to R.color.ps_indigo_text),
            Triple(ServiceStatus.EN_RUTA, "En ruta", R.color.ps_amber to R.color.ps_navy),
            Triple(ServiceStatus.FINALIZADO, "Finalizado", R.color.ps_navy to android.R.color.white)
        )
        btnConfigs.forEach { (status, label, colors) ->
            val btn = UiHelpers.createActionButton(
                context = this,
                label = if (rec.status == status) "✓ $label" else label,
                bgColor = ContextCompat.getColor(this, colors.first),
                textColor = ContextCompat.getColor(this, colors.second),
                strokeColor = if (rec.status == status) ContextCompat.getColor(this, R.color.ps_teal) else null
            ) {
                ServiceRepository.updateStatus(this, servicioId, status)
                if (status == ServiceStatus.FINALIZADO) {
                    stopGps()
                } else if (!gpsStreaming && ServiceRepository.isDriverGpsAuthorized(this)) {
                    startGps()
                }
                Toast.makeText(this, "Estado actualizado: $label", Toast.LENGTH_SHORT).show()
                renderDriverView()
            }
            btn.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@DriverActivity, 8) }
            card.addView(btn)
        }

        contentContainer.addView(card)
    }

    companion object {
        const val EXTRA_SERVICIO_ID = "extra_servicio_id"
    }
}
