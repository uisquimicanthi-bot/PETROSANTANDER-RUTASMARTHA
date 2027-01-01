package co.petrosantander.rutas.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
 * (Conductor y Usuario, normal y VIP):
 *  - Encabezado superior con emblema PetroSantander en recuadro dorado metálico a escala completa
 *    (arriba izquierda, fallback visible si falla) y fecha completa sin abreviar (arriba derecha,
 *    sin badge "COLECTIVO · PARADAS").
 *  - Piel Black Card VIP sincronizada con distintivo ★ VIP claro cuando el servicio es VIP.
 *  - Emblema "arrive safe" centrado con fondo transparente real, placa dinámica y hora militar.
 *  - Misma base visual para bandeja (activación) y tarjeta activa.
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
     * Crea el contenedor raíz unificado (estándar o Black Card VIP con borde dorado).
     */
    fun createCardShell(
        context: Context,
        isActive: Boolean,
        isVip: Boolean = false
    ): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val fillCol = if (isVip) Color.parseColor("#12161E") else Color.WHITE
            val strokeCol = when {
                isVip -> Color.parseColor("#C5A059")
                isActive -> ContextCompat.getColor(context, R.color.ps_teal_border)
                else -> ContextCompat.getColor(context, R.color.ps_border)
            }
            background = UiHelpers.roundedBg(
                fillColor = fillCol,
                radiusDp = 18f,
                context = context,
                strokeColor = strokeCol,
                strokeWidthDp = if (isVip) 1.6f else if (isActive) 1.4f else 1f
            )
            elevation = dp(context, if (isVip || isActive) 4 else 2).toFloat()
            clipToOutline = true
        }

    /**
     * Recuadro dorado metálico con el emblema PetroSantander azul marino a escala completa
     * (sin padding excesivo ni miniatura centrada) y respaldo textual visible si falla la carga.
     */
    private fun createGoldEmblemBox(context: Context, compact: Boolean): LinearLayout {
        val boxW = dp(context, if (compact) 138 else 154)
        val boxH = dp(context, if (compact) 36 else 40)
        val goldGrad = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#C99635"),
                Color.parseColor("#F7E4A8"),
                Color.parseColor("#E2BD64"),
                Color.parseColor("#B98628")
            )
        ).apply {
            cornerRadius = dp(context, 8).toFloat()
            setStroke(dp(context, 1), Color.parseColor("#D9FFF3CC"))
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = goldGrad
            setPadding(dp(context, 3), dp(context, 2), dp(context, 3), dp(context, 2))
            layoutParams = LinearLayout.LayoutParams(boxW, boxH)
            clipToOutline = true

            val loaded = runCatching {
                val resId = context.resources.getIdentifier(
                    "img_petrosantander_logo_navy",
                    "drawable",
                    context.packageName
                )
                if (resId != 0) {
                    ImageView(context).apply {
                        setImageResource(resId)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        adjustViewBounds = false
                        contentDescription = "PetroSantander Colombia"
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.MATCH_PARENT
                        )
                    }
                } else null
            }.getOrNull()

            if (loaded != null) {
                addView(loaded)
            } else {
                addView(
                    TextView(context).apply {
                        text = "PETROSANTANDER"
                        setTextColor(Color.parseColor("#0B192C"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        letterSpacing = 0.04f
                        maxLines = 1
                        gravity = Gravity.CENTER
                    }
                )
            }
        }
    }

    /**
     * Franja superior unificada (Conductor y Usuario, normal y VIP):
     *  - Arriba izquierda: Emblema PetroSantander en recuadro dorado a escala completa.
     *  - Arriba derecha: Fecha completa en español (ej. "Lunes, 4 de enero de 2027").
     *  - Centro: Título corporativo / "Servicio Ejecutivo VIP" + distintivo ★ VIP si aplica.
     *  - Fila de servicio: Hora militar, ID, placa dinámica y emblema "arrive safe" centrado.
     *  - Barra inferior: Chip de estado + señal GPS en vivo + telemetría derecha.
     */
    fun createBrandedHeroHeader(
        context: Context,
        rec: ServiceRecord,
        compact: Boolean = false,
        forceSignalPaused: Boolean = false,
        extraStatusRight: String? = null
    ): LinearLayout {
        val isVip = rec.isVip
        val isVan = rec.type.equals("camioneta", ignoreCase = true)
        val milTime = ServiceRepository.formatMilitaryTime(
            rec.scheduledAt.ifBlank { rec.pickupTime }
        ).ifBlank { "Ahora" }
        val fullDateLong = ServiceRepository.formatFullDateLongEs(rec)
        val signal = resolveSignalState(rec, forcePaused = forceSignalPaused)
        val headerTitle = if (isVip) "Servicio Ejecutivo VIP" else "Control de Flota & Rutas"

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL

            val hero = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                if (isVip) {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(
                            Color.parseColor("#161C26"),
                            Color.parseColor("#0F131A"),
                            Color.parseColor("#1A1F29")
                        )
                    )
                } else {
                    setBackgroundResource(R.drawable.bg_header_gradient)
                }
                setPadding(
                    dp(context, 13),
                    dp(context, if (compact) 10 else 12),
                    dp(context, 13),
                    dp(context, if (compact) 10 else 11)
                )

                // Fila 1: Emblema en recuadro dorado (izquierda) <-> Fecha completa (derecha, SIN badge "COLECTIVO · PARADAS")
                val brandRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(context, 7) }

                    addView(createGoldEmblemBox(context, compact = compact))

                    addView(
                        TextView(context).apply {
                            text = fullDateLong
                            gravity = Gravity.END
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setTextColor(
                                if (isVip) Color.parseColor("#F4DDA8") else Color.parseColor("#FDE68A")
                            )
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 10f else 11f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            layoutParams = LinearLayout.LayoutParams(
                                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                            ).apply { marginStart = dp(context, 8) }
                        }
                    )
                }
                addView(brandRow)

                // Fila 2: Título centrado (+ distintivo ★ VIP claro cuando aplica)
                val titleRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(context, 8) }

                    if (isVip) {
                        val vipPillBg = GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(
                                Color.parseColor("#A8823A"),
                                Color.parseColor("#F1D99C"),
                                Color.parseColor("#B89146")
                            )
                        ).apply {
                            cornerRadius = dp(context, 10).toFloat()
                            setStroke(dp(context, 1), Color.parseColor("#A6FFF4D6"))
                        }
                        addView(
                            TextView(context).apply {
                                text = "★ VIP"
                                setTextColor(Color.parseColor("#12151A"))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                letterSpacing = 0.05f
                                background = vipPillBg
                                setPadding(dp(context, 7), dp(context, 2), dp(context, 7), dp(context, 2))
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { marginEnd = dp(context, 6) }
                            }
                        )
                    }

                    addView(
                        TextView(context).apply {
                            text = headerTitle
                            setTextColor(if (isVip) Color.parseColor("#F6E2B0") else Color.WHITE)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 11.5f else 12.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            letterSpacing = 0.02f
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                    )
                }
                addView(titleRow)

                // Fila 3: Modalidad/hora militar + ID <-> placa dinámica
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL

                    val leftMeta = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                        ).apply { marginEnd = dp(context, 10) }

                        val paxCount = rec.effectivePassengers.size
                        val modeLabel = if (rec.serviceMode == ServiceMode.COLECTIVO) {
                            "COLECTIVO · ${minOf(paxCount, 8)} PAX"
                        } else {
                            if (paxCount > 1) "INDIVIDUAL · $paxCount PAX" else "INDIVIDUAL"
                        }
                        addView(
                            TextView(context).apply {
                                text = "$modeLabel · ${if (isVan) "CAMIONETA" else "TAXI"}"
                                setTextColor(
                                    if (isVip) Color.parseColor("#E8CA87")
                                    else ContextCompat.getColor(context, R.color.ps_amber)
                                )
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 9.5f else 10f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                letterSpacing = 0.05f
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
                                            if (isVip) Color.parseColor("#2EC5A059") else Color.parseColor("#24FFFFFF"),
                                            7f,
                                            context,
                                            if (isVip) Color.parseColor("#88C5A059") else Color.parseColor("#3DFFFFFF"),
                                            1f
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
                                dp(context, if (compact) 114 else 142),
                                dp(context, if (compact) 36 else 44)
                            )
                        }
                    )
                }
                addView(emblemWrap)

                // Fila inferior: pill de estado + señal GPS en vivo + dato extra (ej. distancia/ETA)
                val statusRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL

                    addView(createDarkStatusChip(context, rec.status))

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

            // Filete inferior: oro metálico para VIP / ámbar corporativo para estándar
            addView(
                View(context).apply {
                    if (isVip) {
                        background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                Color.parseColor("#8B6A2E"),
                                Color.parseColor("#F5E2B3"),
                                Color.parseColor("#C5A059"),
                                Color.parseColor("#8B6A2E")
                            )
                        )
                    } else {
                        setBackgroundColor(ContextCompat.getColor(context, R.color.ps_amber))
                    }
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
     * Pie de tarjeta con lema diario automático por fecha (YYYY-MM-DD) y fase del ciclo.
     * Alto contraste (obsidian/oro en VIP, gris claro/marino en Estándar), máximo 2 líneas sin desbordes.
     */
    fun createDailyMottoFooter(
        context: Context,
        rec: ServiceRecord,
        isVip: Boolean = rec.isVip,
        isUserCard: Boolean = false,
        manualOffset: Int = 0,
        onCycleMotto: (() -> Unit)? = null
    ): LinearLayout {
        val motto = ServiceRepository.resolveDailyMotto(rec, manualOffset)
        val isTaxi = !rec.type.equals("camioneta", ignoreCase = true)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            if (isVip) {
                setBackgroundColor(Color.parseColor("#151B25"))
                addView(
                    View(context).apply {
                        setBackgroundColor(Color.parseColor("#8CC5A059"))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)
                        )
                    }
                )
            } else {
                setBackgroundColor(Color.parseColor("#F8FAFC"))
                addView(
                    View(context).apply {
                        setBackgroundColor(Color.parseColor("#CBD5E1"))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)
                        )
                    }
                )
            }

            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))

                    addView(
                        TextView(context).apply {
                            text = motto
                            gravity = Gravity.CENTER
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setTextColor(if (isVip) Color.parseColor("#E5C887") else Color.parseColor("#0B192C"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            letterSpacing = 0.03f
                            setLineSpacing(dp(context, 2).toFloat(), 1f)
                        }
                    )

                    if (isVip || onCycleMotto != null) {
                        addView(
                            LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER
                                setPadding(0, dp(context, 4), 0, 0)
                                if (isVip) {
                                    addView(
                                        TextView(context).apply {
                                            text = if (isUserCard) "ARRIVE SAFE · PRIVACIDAD PROTEGIDA" else "ARRIVE SAFE"
                                            setTextColor(Color.parseColor("#D9C9AE74"))
                                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                            letterSpacing = 0.14f
                                        }
                                    )
                                }
                                if (onCycleMotto != null) {
                                    addView(
                                        TextView(context).apply {
                                            text = "Cambiar lema"
                                            setTextColor(if (isVip) Color.parseColor("#F6E2B0") else Color.parseColor("#334155"))
                                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                            background = UiHelpers.roundedBg(
                                                fillColor = if (isVip) Color.parseColor("#26C5A059") else Color.WHITE,
                                                radiusDp = 6f,
                                                context = context,
                                                strokeColor = if (isVip) Color.parseColor("#99C5A059") else Color.parseColor("#CBD5E1"),
                                                strokeWidthDp = 1f
                                            )
                                            setPadding(dp(context, 8), dp(context, 3), dp(context, 8), dp(context, 3))
                                            layoutParams = LinearLayout.LayoutParams(
                                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                                LinearLayout.LayoutParams.WRAP_CONTENT
                                            ).apply {
                                                if (isVip) marginStart = dp(context, 8)
                                            }
                                            setOnClickListener { onCycleMotto() }
                                        }
                                    )
                                }
                            }
                        )
                    }
                }
            )

            // Franja inferior corporativa (dorado cepillado en VIP, ámbar/teal en Estándar)
            addView(
                View(context).apply {
                    if (isVip) {
                        background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                Color.parseColor("#8B6A2E"),
                                Color.parseColor("#E5C887"),
                                Color.parseColor("#C5A059"),
                                Color.parseColor("#8B6A2E")
                            )
                        )
                    } else {
                        setBackgroundColor(
                            ContextCompat.getColor(context, if (isTaxi) R.color.ps_amber else R.color.ps_teal)
                        )
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 3)
                    )
                }
            )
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
