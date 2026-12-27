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
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * Pantalla de USUARIO (REGLA ESTRICTA: 1 SOLA TARJETA ACTIVA):
 * - Muestra únicamente el servicio en curso priorizando: En ruta > En el punto > En camino.
 * - Nunca apila varias tarjetas ni controles de despacho.
 * - Si no hay servicio corriendo, muestra "Sin servicio activo por ahora".
 */
class UserRoutesActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var userQuery: String = ""
    private var userName: String = "Usuario"
    private var userArea: String = ""

    private lateinit var contentContainer: LinearLayout

    private val pollTask = object : Runnable {
        override fun run() {
            renderSingleActiveCard()
            handler.postDelayed(this, 5000L)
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
                kicker = "MI CONDUCTOR EN VIVO",
                title = userName,
                subtitle = userArea.ifBlank { "Solo lectura · ${ServiceRepository.normalizePhoneLocal(userQuery)}" },
                rightView = exitBtn,
                showBackArrow = true,
                onBackClick = { finish() }
            )
        )

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 28))
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)

        ServiceRepository.syncFromRemoteIfConfigured(this) { updated ->
            if (updated && !isFinishing) renderSingleActiveCard()
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(pollTask)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(pollTask)
    }

    private fun renderSingleActiveCard() {
        contentContainer.removeAllViews()
        val activeSvc = ServiceRepository.findSingleActiveServiceForUser(this, userQuery)

        if (activeSvc == null) {
            renderEmptyActiveState()
            return
        }

        val assessment = ServiceRepository.assessDelayAndEta(activeSvc)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 18f, this@UserRoutesActivity,
                ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_border_light), 1.2f
            )
            elevation = dp(this@UserRoutesActivity, 3).toFloat()
            setPadding(dp(this@UserRoutesActivity, 18), dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 18), dp(this@UserRoutesActivity, 18))

            // Estado + placa compacta sin ciudad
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
                                addView(UiHelpers.createStatusPill(this@UserRoutesActivity, activeSvc.status))
                                addView(
                                    UiHelpers.createModePill(
                                        this@UserRoutesActivity,
                                        activeSvc.serviceMode,
                                        activeSvc.effectivePassengers.size
                                    ).apply {
                                        layoutParams = LinearLayout.LayoutParams(
                                            LinearLayout.LayoutParams.WRAP_CONTENT,
                                            LinearLayout.LayoutParams.WRAP_CONTENT
                                        ).apply { marginStart = dp(this@UserRoutesActivity, 6) }
                                    }
                                )
                            }
                        )
                        addView(
                            TextView(this@UserRoutesActivity).apply {
                                text = if (activeSvc.type == "camioneta") "Camioneta Blanca" else "Taxi asignado"
                                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                setPadding(0, dp(this@UserRoutesActivity, 6), 0, 0)
                            }
                        )
                        addView(
                            TextView(this@UserRoutesActivity).apply {
                                text = "Hora ${activeSvc.pickupTime} · Actualizado ${UiHelpers.formatTime(activeSvc.updatedAt)}"
                                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            }
                        )
                    }
                )
                addView(UiHelpers.createCompactPlateBadge(this@UserRoutesActivity, activeSvc.plate, activeSvc.type))
            }
            addView(top)

            // Barra de progreso 3 pasos activos
            val steps = listOf(ServiceStatus.EN_CAMINO, ServiceStatus.EN_EL_PUNTO, ServiceStatus.EN_RUTA)
            val activeIdx = steps.indexOf(activeSvc.status).coerceAtLeast(0)
            val rail = LinearLayout(this@UserRoutesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@UserRoutesActivity, 14) }
            }
            steps.forEachIndexed { idx, step ->
                rail.addView(
                    LinearLayout(this@UserRoutesActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < steps.lastIndex) marginEnd = dp(this@UserRoutesActivity, 6)
                        }
                        addView(
                            View(this@UserRoutesActivity).apply {
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT, dp(this@UserRoutesActivity, 7)
                                )
                                background = UiHelpers.roundedBg(
                                    when {
                                        idx == activeIdx -> ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal)
                                        idx < activeIdx -> ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy)
                                        else -> ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_border_light)
                                    },
                                    4f, this@UserRoutesActivity
                                )
                            }
                        )
                        addView(
                            TextView(this@UserRoutesActivity).apply {
                                text = step.label
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                                typeface = Typeface.create(
                                    "sans-serif",
                                    if (idx == activeIdx) Typeface.BOLD else Typeface.NORMAL
                                )
                                setTextColor(
                                    ContextCompat.getColor(
                                        this@UserRoutesActivity,
                                        if (idx == activeIdx) R.color.ps_teal_text else R.color.ps_text_muted
                                    )
                                )
                                setPadding(0, dp(this@UserRoutesActivity, 4), 0, 0)
                            }
                        )
                    }
                )
            }
            addView(rail)

            // Alerta de demora si el vehículo está detenido o reportó novedad
            if (assessment.isDelayed) {
                addView(
                    UiHelpers.createDelayAlertBanner(
                        context = this@UserRoutesActivity,
                        title = "NOVEDAD DE TIEMPO EN RUTA",
                        detail = assessment.reasonLabel
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@UserRoutesActivity, 12) }
                    }
                )
            }

            // Tarjeta de movimiento / GPS / ETA
            val gpsCard = LinearLayout(this@UserRoutesActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_sky_bg), 12f,
                    this@UserRoutesActivity,
                    ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_sky_border), 1f
                )
                setPadding(dp(this@UserRoutesActivity, 14), dp(this@UserRoutesActivity, 12), dp(this@UserRoutesActivity, 14), dp(this@UserRoutesActivity, 12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@UserRoutesActivity, 12) }

                addView(
                    TextView(this@UserRoutesActivity).apply {
                        text = "UBICACIÓN DEL CONDUCTOR EN VIVO"
                        setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_sky_text))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        letterSpacing = 0.07f
                    }
                )
                addView(
                    TextView(this@UserRoutesActivity).apply {
                        text = if (activeSvc.hasGps) {
                            UiHelpers.formatDistanceEta(assessment.distanceKm, assessment.etaMinutes)
                        } else {
                            "Esperando señal GPS del móvil…"
                        }
                        setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(0, dp(this@UserRoutesActivity, 3), 0, dp(this@UserRoutesActivity, 2))
                    }
                )
                addView(
                    TextView(this@UserRoutesActivity).apply {
                        text = if (activeSvc.hasGps) {
                            "Lat ${String.format(Locale.US, "%.5f", activeSvc.lat)} · Lng ${String.format(Locale.US, "%.5f", activeSvc.lng)} · ${UiHelpers.formatTime(activeSvc.gpsUpdatedAt)}"
                        } else {
                            "El mapa se abrirá en el punto de recogida mientras llega la señal."
                        }
                        setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_muted))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, 0, 0, dp(this@UserRoutesActivity, 10))
                    }
                )
                addView(
                    UiHelpers.createActionButton(
                        context = this@UserRoutesActivity,
                        label = if (activeSvc.hasGps) "Ver vehículo en Google Maps" else "Ver punto de recogida en Maps",
                        bgColor = ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy),
                        textColor = Color.WHITE,
                        minHeightDp = 44
                    ) {
                        if (activeSvc.hasGps) {
                            UiHelpers.openMapsCoords(this@UserRoutesActivity, activeSvc.lat!!, activeSvc.lng!!)
                        } else {
                            UiHelpers.openMapsQuery(this@UserRoutesActivity, activeSvc.origin)
                        }
                    }
                )
            }
            addView(gpsCard)

            if (activeSvc.anchorTag.isNotBlank()) {
                addView(
                    UiHelpers.createAnchorChip(this@UserRoutesActivity, activeSvc.anchorTag).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@UserRoutesActivity, 12) }
                    }
                )
            }

            addView(
                UiHelpers.createRouteTimeline(
                    this@UserRoutesActivity,
                    ServiceRepository.normalizeBasePayol(activeSvc.origin),
                    ServiceRepository.resolveReadableDestination(activeSvc.destination, activeSvc.origin, activeSvc.serviceMode, activeSvc.anchorTag, activeSvc.note)
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@UserRoutesActivity, 10) }
                }
            )

            // Contacto directo del conductor (tel: azul)
            val driverRow = LinearLayout(this@UserRoutesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_surface_alt), 12f,
                    this@UserRoutesActivity,
                    ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_border_light), 1f
                )
                setPadding(dp(this@UserRoutesActivity, 12), dp(this@UserRoutesActivity, 11), dp(this@UserRoutesActivity, 12), dp(this@UserRoutesActivity, 11))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@UserRoutesActivity, 12) }

                addView(
                    LinearLayout(this@UserRoutesActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            TextView(this@UserRoutesActivity).apply {
                                text = "CONDUCTOR"
                                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                        addView(
                            TextView(this@UserRoutesActivity).apply {
                                text = activeSvc.driverName.ifBlank { "Por asignar" }.uppercase(java.util.Locale("es", "CO"))
                                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                    }
                )
                addView(UiHelpers.createPhoneLinkChip(this@UserRoutesActivity, activeSvc.driverPhone))
            }
            addView(driverRow)
        }
        contentContainer.addView(card)

        // Nota breve inferior
        contentContainer.addView(
            TextView(this).apply {
                text = "Se muestra únicamente tu servicio activo en curso (prioridad: En ruta > En el punto > En camino)."
                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_subtle))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                gravity = Gravity.CENTER
                setPadding(dp(this@UserRoutesActivity, 10), dp(this@UserRoutesActivity, 12), dp(this@UserRoutesActivity, 10), 0)
            }
        )
    }

    private fun renderEmptyActiveState() {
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
                    text = "Sin servicio activo por ahora"
                    setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    gravity = Gravity.CENTER
                }
            )
            addView(
                TextView(this@UserRoutesActivity).apply {
                    text = "Cuando un conductor tome tu ruta y active el recorrido (En camino, En el punto o En ruta), aparecerá aquí su ubicación y contacto en vivo."
                    setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(this@UserRoutesActivity, 8), 0, dp(this@UserRoutesActivity, 18))
                }
            )
            addView(
                UiHelpers.createActionButton(
                    context = this@UserRoutesActivity,
                    label = "Actualizar estado",
                    bgColor = ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal),
                    textColor = Color.WHITE,
                    minHeightDp = 44
                ) {
                    ServiceRepository.syncFromRemoteIfConfigured(this@UserRoutesActivity) { ok ->
                        Toast.makeText(
                            this@UserRoutesActivity,
                            if (ok) "Estado actualizado" else "Sin novedades en cola local",
                            Toast.LENGTH_SHORT
                        ).show()
                        renderSingleActiveCard()
                    }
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
