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
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * ROL USUARIO: Vista aislada de solo lectura para su servicioId.
 * Muestra estado, GPS del móvil, Recoger (Origen) y Destino (Arribo) separados,
 * placa rectangular compacta en Arial/sans-serif negrilla sin ciudad y teléfono azul tel:.
 */
class UserTrackingActivity : AppCompatActivity() {

    private val refreshHandler = Handler(Looper.getMainLooper())
    private var servicioId: String = ""
    private lateinit var contentContainer: LinearLayout

    private val refreshTask = object : Runnable {
        override fun run() {
            renderService()
            refreshHandler.postDelayed(this, 5000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        servicioId = intent?.getStringExtra(EXTRA_SERVICIO_ID).orEmpty().trim()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_bg))
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val exitBtn = TextView(this).apply {
            text = "Salir"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = UiHelpers.roundedBg(
                Color.parseColor("#1FFFFFFF"), 8f, this@UserTrackingActivity, Color.parseColor("#40FFFFFF"), 1f
            )
            setPadding(dp(this@UserTrackingActivity, 12), dp(this@UserTrackingActivity, 7), dp(this@UserTrackingActivity, 12), dp(this@UserTrackingActivity, 7))
            setOnClickListener { finish() }
        }
        root.addView(
            UiHelpers.createHeaderBar(
                context = this,
                kicker = "SOLO LECTURA · $servicioId",
                title = "Seguimiento de servicio",
                rightView = exitBtn
            )
        )

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 28))
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refreshHandler.post(refreshTask)
    }

    override fun onPause() {
        super.onPause()
        refreshHandler.removeCallbacks(refreshTask)
    }

    private fun renderService() {
        contentContainer.removeAllViews()
        val rec = ServiceRepository.findServiceByIdOrPlate(this, servicioId)
        if (rec == null) {
            contentContainer.addView(
                TextView(this).apply {
                    text = "Servicio '$servicioId' no encontrado."
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                }
            )
            return
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 16f, this@UserTrackingActivity,
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_border_light), 1f
            )
            setPadding(dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 16), dp(this@UserTrackingActivity, 16))
        }

        // Fila superior: tipo + placa compacta sin ciudad
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                LinearLayout(this@UserTrackingActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(
                        TextView(this@UserTrackingActivity).apply {
                            text = if (rec.type == "camioneta") "Camioneta Blanca" else "Taxi asignado"
                            setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                    addView(
                        TextView(this@UserTrackingActivity).apply {
                            text = "Hora: ${rec.pickupTime} · Act. ${UiHelpers.formatTime(rec.updatedAt)}"
                            setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        }
                    )
                }
            )
            addView(UiHelpers.createCompactPlateBadge(this@UserTrackingActivity, rec.plate, rec.type))
        }
        card.addView(topRow)

        // Estado + barra de progreso
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@UserTrackingActivity, 14) }
            addView(UiHelpers.createStatusPill(this@UserTrackingActivity, rec.status))
        }
        card.addView(statusRow)

        val stepsOrder = listOf(
            ServiceStatus.EN_CAMINO,
            ServiceStatus.EN_EL_PUNTO,
            ServiceStatus.EN_RUTA,
            ServiceStatus.FINALIZADO
        )
        val activeIdx = stepsOrder.indexOf(rec.status)
        val progressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@UserTrackingActivity, 10) }
        }
        stepsOrder.forEachIndexed { idx, step ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (idx < stepsOrder.lastIndex) dp(this@UserTrackingActivity, 6) else 0
                }
                addView(
                    TextView(this@UserTrackingActivity).apply {
                        height = dp(this@UserTrackingActivity, 7)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(this@UserTrackingActivity, 7)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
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
            progressRow.addView(col)
        }
        card.addView(progressRow)

        // GPS en vivo del móvil
        val gpsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_sky_bg), 12f,
                this@UserTrackingActivity,
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_sky_border), 1f
            )
            setPadding(dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 12), dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@UserTrackingActivity, 14) }
            addView(
                TextView(this@UserTrackingActivity).apply {
                    text = "GPS DEL MÓVIL"
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_sky_text))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = 0.08f
                }
            )
            addView(
                TextView(this@UserTrackingActivity).apply {
                    text = if (rec.hasGps) {
                        val latS = String.format(Locale.US, "%.5f", rec.lat)
                        val lngS = String.format(Locale.US, "%.5f", rec.lng)
                        "Lat: $latS · Lng: $lngS (act. ${UiHelpers.formatTime(rec.gpsUpdatedAt)})"
                    } else {
                        "Esperando primera transmisión GPS del conductor…"
                    }
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(0, dp(this@UserTrackingActivity, 4), 0, dp(this@UserTrackingActivity, if (rec.hasGps) 8 else 0))
                }
            )
            if (rec.hasGps) {
                addView(
                    UiHelpers.createActionButton(
                        context = this@UserTrackingActivity,
                        label = "Ver ubicación del móvil en Maps",
                        bgColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy),
                        textColor = Color.WHITE
                    ) {
                        UiHelpers.openMapsCoords(this@UserTrackingActivity, rec.lat!!, rec.lng!!, rec.plate)
                    }
                )
            }
        }
        card.addView(gpsCard)

        // Recoger (Origen)
        val pickupCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_teal_soft), 12f,
                this@UserTrackingActivity,
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_teal_border), 1f
            )
            setPadding(dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 12), dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@UserTrackingActivity, 12) }
            addView(
                TextView(this@UserTrackingActivity).apply {
                    text = "RECOGER (ORIGEN)"
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_teal_text))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = 0.08f
                }
            )
            addView(
                TextView(this@UserTrackingActivity).apply {
                    text = rec.origin.ifBlank { "Por confirmar" }
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(0, dp(this@UserTrackingActivity, 3), 0, dp(this@UserTrackingActivity, 8))
                }
            )
            if (rec.origin.isNotBlank()) {
                addView(
                    UiHelpers.createActionButton(
                        context = this@UserTrackingActivity,
                        label = "Abrir punto de recogida en Maps",
                        bgColor = Color.WHITE,
                        textColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_teal_text),
                        strokeColor = ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_teal_border)
                    ) {
                        UiHelpers.openMapsQuery(this@UserTrackingActivity, rec.origin)
                    }
                )
            }
        }
        card.addView(pickupCard)

        // Destino (Arribo)
        val destCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_bg), 12f,
                this@UserTrackingActivity,
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_border_light), 1f
            )
            setPadding(dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 12), dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@UserTrackingActivity, 10) }
            addView(
                TextView(this@UserTrackingActivity).apply {
                    text = "DESTINO (ARRIBO)"
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = 0.08f
                }
            )
            addView(
                TextView(this@UserTrackingActivity).apply {
                    text = rec.destination.ifBlank { "Por confirmar" }
                    setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(0, dp(this@UserTrackingActivity, 3), 0, 0)
                }
            )
        }
        card.addView(destCard)

        // Conductor y teléfono en azul tel:
        val driverRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 12f, this@UserTrackingActivity,
                ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_border_light), 1f
            )
            setPadding(dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 12), dp(this@UserTrackingActivity, 14), dp(this@UserTrackingActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@UserTrackingActivity, 12) }
            addView(
                LinearLayout(this@UserTrackingActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(
                        TextView(this@UserTrackingActivity).apply {
                            text = "CONDUCTOR"
                            setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                    addView(
                        TextView(this@UserTrackingActivity).apply {
                            text = rec.driverName.ifBlank { "Por asignar" }
                            setTextColor(ContextCompat.getColor(this@UserTrackingActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                }
            )
            addView(UiHelpers.createPhoneLinkChip(this@UserTrackingActivity, rec.driverPhone))
        }
        card.addView(driverRow)

        contentContainer.addView(card)
    }

    companion object {
        const val EXTRA_SERVICIO_ID = "extra_servicio_id"
    }
}
