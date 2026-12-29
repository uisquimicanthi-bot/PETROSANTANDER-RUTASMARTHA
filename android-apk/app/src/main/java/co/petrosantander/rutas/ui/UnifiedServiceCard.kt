package co.petrosantander.rutas.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ServiceMode
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * Lenguaje visual unificado de tarjeta PETROSANTANDER-RUTAS / ARRIVE SAFE para APK
 * (Conductor y Usuario), heredado de la tarjeta web en formato expandido e interactivo:
 *  - Cabecera oscura corporativa con placa dinámica, modalidad (Individual/Colectivo), hora militar
 *    y emblema "arrive safe" centrado con fondo transparente real (sin caja blanca/crema).
 *  - Mapa OpenStreetMap integrado sin parpadeos (reutiliza la instancia persistente del Activity).
 *  - Barra de acciones interactivas (Llamada directa, Chat en tiempo real, Ruta).
 *  - Contenido y controles por rol respetando privacidad estricta en Usuario.
 */
object UnifiedServiceCard {

    data class SignalState(
        val label: String,
        val dotHex: String,
        val textColorHex: String
    )

    fun resolveSignalState(rec: ServiceRecord, forcePaused: Boolean = false): SignalState {
        val ageMs = if (rec.gpsUpdatedAt > 0L) {
            (System.currentTimeMillis() - rec.gpsUpdatedAt).coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE
        }
        return when {
            forcePaused || (!rec.isActiveRun && rec.gpsActive != true) ->
                SignalState("EN PAUSA", "#94A3B8", "#E2E8F0")
            !rec.hasGps ->
                SignalState("SIN SEÑAL", "#F87171", "#FECACA")
            rec.gpsActive == false ->
                SignalState("SIN SEÑAL RECIENTE", "#F87171", "#FECACA")
            ageMs <= 45_000L ->
                SignalState("EN VIVO", "#34D399", "#A7F3D0")
            else ->
                SignalState("SIN SEÑAL RECIENTE", "#F87171", "#FECACA")
        }
    }

    /**
     * Crea el contenedor raíz unificado (1 sola tarjeta elevada con esquinas de 18dp y borde limpio).
     */
    fun createCardShell(context: Context, isActive: Boolean): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                fillColor = Color.WHITE,
                radiusDp = 18f,
                context = context,
                strokeColor = ContextCompat.getColor(
                    context,
                    if (isActive) R.color.ps_teal_border else R.color.ps_border
                ),
                strokeWidthDp = if (isActive) 1.4f else 1f
            )
            elevation = dp(context, if (isActive) 3 else 2).toFloat()
            clipToOutline = true
        }

    /**
     * Franja superior oscura corporativa heredada de la web:
     *  - Modalidad (Individual / Colectivo) + tipo de vehículo + hora militar.
     *  - Placa dinámica oficial (amarilla taxi / blanca camioneta) a la derecha.
     *  - Emblema "arrive safe" centrado y completamente transparente sobre el fondo oscuro.
     *  - Barra inferior con estado del servicio + indicador GPS en vivo.
     */
    fun createBrandedHeroHeader(
        context: Context,
        rec: ServiceRecord,
        compact: Boolean = false,
        forceSignalPaused: Boolean = false,
        extraStatusRight: String? = null
    ): LinearLayout {
        val isVan = rec.type.equals("camioneta", ignoreCase = true)
        val milTime = ServiceRepository.formatMilitaryTime(
            rec.scheduledAt.ifBlank { rec.pickupTime }
        ).ifBlank { "Ahora" }
        val signal = resolveSignalState(rec, forcePaused = forceSignalPaused)
        val paxCount = rec.effectivePassengers.size
        val modeLabel = if (rec.serviceMode == ServiceMode.COLECTIVO) {
            "COLECTIVO · ${minOf(paxCount, 8)} PAX"
        } else {
            if (paxCount > 1) "INDIVIDUAL · $paxCount PAX" else "INDIVIDUAL"
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL

            val hero = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_header_gradient)
                setPadding(
                    dp(context, 14),
                    dp(context, if (compact) 11 else 13),
                    dp(context, 14),
                    dp(context, if (compact) 10 else 11)
                )

                // Fila superior: modalidad + hora militar <-> placa dinámica
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL

                    val leftMeta = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                        ).apply { marginEnd = dp(context, 10) }

                        addView(
                            TextView(context).apply {
                                text = "$modeLabel · ${if (isVan) "CAMIONETA" else "TAXI"}"
                                setTextColor(ContextCompat.getColor(context, R.color.ps_amber))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 9.5f else 10f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                letterSpacing = 0.06f
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            }
                        )

                        addView(
                            LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(0, dp(context, 4), 0, 0)

                                addView(
                                    TextView(context).apply {
                                        text = milTime
                                        setTextColor(Color.WHITE)
                                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 14f else 16f)
                                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                        background = UiHelpers.roundedBg(
                                            Color.parseColor("#24FFFFFF"), 7f, context,
                                            Color.parseColor("#3DFFFFFF"), 1f
                                        )
                                        setPadding(dp(context, 8), dp(context, 2), dp(context, 8), dp(context, 2))
                                    }
                                )

                                addView(
                                    TextView(context).apply {
                                        text = "ID ${rec.servicioId}"
                                        setTextColor(Color.parseColor("#CBD5E1"))
                                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                        maxLines = 1
                                        ellipsize = TextUtils.TruncateAt.END
                                        setPadding(dp(context, 8), 0, 0, 0)
                                    }
                                )
                            }
                        )
                    }
                    addView(leftMeta)

                    addView(
                        UiHelpers.createCompactPlateBadge(context, rec.plate, rec.type).apply {
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 13.5f else 15f)
                            setPadding(
                                dp(context, if (compact) 10 else 12),
                                dp(context, if (compact) 4 else 6),
                                dp(context, if (compact) 10 else 12),
                                dp(context, if (compact) 4 else 6)
                            )
                        }
                    )
                }
                addView(topRow)

                // Emblema "arrive safe" CENTRADO y completamente transparente (sin caja blanca/crema)
                val emblemWrap = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setBackgroundColor(Color.TRANSPARENT)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(context, if (compact) 4 else 6)
                        bottomMargin = dp(context, if (compact) 4 else 6)
                    }
                    addView(
                        ArriveSafeEmblemView(
                            context = context,
                            vehicleType = rec.type,
                            darkSurface = true
                        ).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                dp(context, if (compact) 118 else 148),
                                dp(context, if (compact) 38 else 48)
                            )
                        }
                    )
                }
                addView(emblemWrap)

                // Fila inferior: pill de estado + señal GPS en vivo + dato extra (ej. distancia/ETA)
                val statusRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL

                    addView(
                        createDarkStatusChip(context, rec.status)
                    )

                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = UiHelpers.roundedBg(
                                Color.parseColor("#1FFFFFFF"), 10f, context,
                                Color.parseColor("#33FFFFFF"), 1f
                            )
                            setPadding(dp(context, 8), dp(context, 3), dp(context, 8), dp(context, 3))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { marginStart = dp(context, 6) }

                            addView(
                                View(context).apply {
                                    background = UiHelpers.roundedBg(
                                        Color.parseColor(signal.dotHex), 5f, context
                                    )
                                    layoutParams = LinearLayout.LayoutParams(
                                        dp(context, 7), dp(context, 7)
                                    ).apply { marginEnd = dp(context, 5) }
                                }
                            )
                            addView(
                                TextView(context).apply {
                                    text = signal.label
                                    setTextColor(Color.parseColor(signal.textColorHex))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                    letterSpacing = 0.04f
                                    maxLines = 1
                                }
                            )
                        }
                    )

                    if (!extraStatusRight.isNullOrBlank()) {
                        addView(
                            TextView(context).apply {
                                text = extraStatusRight
                                gravity = Gravity.END
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setTextColor(Color.parseColor("#E2E8F0"))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                layoutParams = LinearLayout.LayoutParams(
                                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                                ).apply { marginStart = dp(context, 6) }
                            }
                        )
                    }
                }
                addView(statusRow)
            }
            addView(hero)

            // Franja inferior ámbar corporativa
            addView(
                View(context).apply {
                    setBackgroundColor(ContextCompat.getColor(context, R.color.ps_amber))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(context, 3)
                    )
                }
            )
        }
    }

    private fun createDarkStatusChip(context: Context, status: ServiceStatus): TextView {
        val (bgHex, borderHex, txtHex) = when (status) {
            ServiceStatus.PROGRAMADO -> Triple("#312E81", "#818CF8", "#E0E7FF")
            ServiceStatus.EN_CAMINO -> Triple("#0C4A6E", "#38BDF8", "#E0F2FE")
            ServiceStatus.EN_EL_PUNTO -> Triple("#3730A3", "#A5B4FC", "#EEF2FF")
            ServiceStatus.EN_RUTA -> Triple("#B45309", "#FBBF24", "#FEF3C7")
            ServiceStatus.FINALIZADO -> Triple("#065F46", "#34D399", "#D1FAE5")
            ServiceStatus.CANCELADO -> Triple("#991B1B", "#F87171", "#FEE2E2")
            ServiceStatus.LIBRE -> Triple("#115E59", "#2DD4BF", "#CCFBF1")
        }
        return TextView(context).apply {
            text = status.label.uppercase(Locale("es", "CO"))
            setTextColor(Color.parseColor(txtHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.04f
            background = UiHelpers.roundedBg(
                Color.parseColor(bgHex), 7f, context, Color.parseColor(borderHex), 1f
            )
            setPadding(dp(context, 8), dp(context, 3), dp(context, 8), dp(context, 3))
        }
    }

    /**
     * Divisor fino interno para mantener todo dentro de una sola tarjeta continua.
     */
    fun createHairlineDivider(context: Context): View = View(context).apply {
        setBackgroundColor(ContextCompat.getColor(context, R.color.ps_border_light))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)
        )
    }

    /**
     * Botón compacto reutilizable con icono opcional de teléfono o estilo sólido/delineado.
     */
    fun createInteractivePillButton(
        context: Context,
        label: String,
        bgColor: Int,
        textColor: Int,
        strokeColor: Int? = null,
        showPhoneIcon: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        alpha = if (enabled) 1f else 0.5f
        background = UiHelpers.roundedBg(bgColor, 11f, context, strokeColor, 1.2f)
        minimumHeight = dp(context, 42)
        setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
        if (showPhoneIcon) {
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_phone)
                    setColorFilter(textColor)
                    layoutParams = LinearLayout.LayoutParams(dp(context, 15), dp(context, 15)).apply {
                        marginEnd = dp(context, 6)
                    }
                }
            )
        }
        addView(
            TextView(context).apply {
                text = label
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        if (enabled) {
            setOnClickListener { onClick() }
        }
    }

    /**
     * Reacopla de forma segura la instancia persistente del mapa OSM dentro de la tarjeta unificada.
     */
    fun attachReusableMap(container: LinearLayout, mapView: UserOsmMapView?) {
        container.removeAllViews()
        if (mapView == null) return
        val parent = mapView.parent
        if (parent is ViewGroup) {
            parent.removeView(mapView)
        }
        container.addView(
            mapView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
    }
}
