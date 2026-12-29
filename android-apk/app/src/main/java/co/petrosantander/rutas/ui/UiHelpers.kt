package co.petrosantander.rutas.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ServiceMode
import co.petrosantander.rutas.data.ServiceStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object UiHelpers {

    fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    fun roundedBg(
        fillColor: Int,
        radiusDp: Float,
        context: Context,
        strokeColor: Int? = null,
        strokeWidthDp: Float = 1f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fillColor)
        cornerRadius = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            radiusDp,
            context.resources.displayMetrics
        )
        if (strokeColor != null) {
            setStroke(
                TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    strokeWidthDp,
                    context.resources.displayMetrics
                ).toInt(),
                strokeColor
            )
        }
    }

    /**
     * Header corporativo con el escudo oficial PETROSANTANDER-RUTAS / ARRIVESAFE,
     * gradiente azul oscuro y franja inferior ámbar.
     */
    fun createCorporateHeader(
        context: Context,
        kicker: String,
        title: String,
        subtitle: String? = null,
        rightView: View? = null,
        showBackArrow: Boolean = false,
        onBackClick: (() -> Unit)? = null
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL

            val bar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_header_gradient)
                setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14))

                if (showBackArrow && onBackClick != null) {
                    addView(
                        ImageView(context).apply {
                            setImageResource(R.drawable.ic_back)
                            background = roundedBg(
                                Color.parseColor("#1AFFFFFF"), 10f, context,
                                Color.parseColor("#33FFFFFF"), 1f
                            )
                            setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
                            layoutParams = LinearLayout.LayoutParams(dp(context, 38), dp(context, 38)).apply {
                                marginEnd = dp(context, 12)
                            }
                            setOnClickListener { onBackClick() }
                        }
                    )
                }

                // Escudo oficial en el encabezado superior
                addView(
                    ImageView(context).apply {
                        setImageResource(R.drawable.img_petrosantander_shield)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        contentDescription = "Escudo PETROSANTANDER-RUTAS ARRIVESAFE"
                        layoutParams = LinearLayout.LayoutParams(dp(context, 42), dp(context, 42)).apply {
                            marginEnd = dp(context, 12)
                        }
                    }
                )

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(
                        TextView(context).apply {
                            text = kicker.uppercase(Locale.getDefault())
                            setTextColor(ContextCompat.getColor(context, R.color.ps_amber))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            letterSpacing = 0.08f
                            maxLines = 1
                        }
                    )
                    addView(
                        TextView(context).apply {
                            text = title
                            setTextColor(Color.WHITE)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            maxLines = 1
                        }
                    )
                    if (!subtitle.isNullOrBlank()) {
                        addView(
                            TextView(context).apply {
                                text = subtitle
                                setTextColor(Color.parseColor("#CBD5E1"))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                maxLines = 1
                            }
                        )
                    }
                }
                addView(textCol)

                if (rightView != null) {
                    addView(rightView)
                }
            }
            addView(bar)

            // Franja corporativa ámbar sutil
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

    /**
     * Placa rectangular compacta horizontal en Arial/sans-serif negrilla SIN ciudad.
     */
    fun createCompactPlateBadge(context: Context, plate: String, type: String): TextView {
        val isTaxi = !type.equals("camioneta", ignoreCase = true)
        return TextView(context).apply {
            text = plate.uppercase().trim().ifEmpty { "SIN-PLACA" }
            setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.07f
            gravity = Gravity.CENTER
            setBackgroundResource(if (isTaxi) R.drawable.bg_plate_taxi else R.drawable.bg_plate_van)
            setPadding(dp(context, 11), dp(context, 5), dp(context, 11), dp(context, 5))
        }
    }

    fun createStatusPill(context: Context, status: ServiceStatus): TextView {
        val (bgRes, borderRes, textRes) = when (status) {
            ServiceStatus.PROGRAMADO -> Triple(R.color.ps_indigo_bg, R.color.ps_indigo_border, R.color.ps_indigo_text)
            ServiceStatus.EN_CAMINO -> Triple(R.color.ps_sky_bg, R.color.ps_sky_border, R.color.ps_sky_text)
            ServiceStatus.EN_EL_PUNTO -> Triple(R.color.ps_indigo_bg, R.color.ps_indigo_border, R.color.ps_indigo_text)
            ServiceStatus.EN_RUTA -> Triple(R.color.ps_amber_soft, R.color.ps_amber, R.color.ps_amber_text)
            ServiceStatus.LIBRE -> Triple(R.color.ps_teal_soft, R.color.ps_teal_border, R.color.ps_teal_text)
            ServiceStatus.FINALIZADO -> Triple(R.color.ps_border_light, R.color.ps_border, R.color.ps_navy)
            ServiceStatus.CANCELADO -> Triple(R.color.ps_danger_soft, R.color.ps_danger_border, R.color.ps_danger)
        }
        return TextView(context).apply {
            text = status.label
            setTextColor(ContextCompat.getColor(context, textRes))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = roundedBg(
                fillColor = ContextCompat.getColor(context, bgRes),
                radiusDp = 7f,
                context = context,
                strokeColor = ContextCompat.getColor(context, borderRes),
                strokeWidthDp = 1f
            )
            setPadding(dp(context, 9), dp(context, 4), dp(context, 9), dp(context, 4))
        }
    }

    fun createModePill(context: Context, mode: ServiceMode, passengerCount: Int = 1): TextView {
        val isColectivo = mode == ServiceMode.COLECTIVO
        val bg = if (isColectivo) R.color.ps_indigo_bg else R.color.ps_navy_soft
        val border = if (isColectivo) R.color.ps_indigo_border else R.color.ps_border
        val textCol = if (isColectivo) R.color.ps_indigo_text else R.color.ps_navy
        val txt = if (isColectivo) "COLECTIVO · ${minOf(passengerCount, 3)} PAX" else "INDIVIDUAL"
        return TextView(context).apply {
            text = txt
            setTextColor(ContextCompat.getColor(context, textCol))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.04f
            background = roundedBg(
                ContextCompat.getColor(context, bg), 6f, context,
                ContextCompat.getColor(context, border), 1f
            )
            setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
        }
    }

    fun createAnchorChip(context: Context, label: String): TextView = TextView(context).apply {
        text = label
        setTextColor(ContextCompat.getColor(context, R.color.ps_teal_text))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        background = roundedBg(
            ContextCompat.getColor(context, R.color.ps_teal_soft), 6f, context,
            ContextCompat.getColor(context, R.color.ps_teal_border), 1f
        )
        setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
    }

    /**
     * Bloque visual de línea de tiempo que separa claramente Recoger (Origen) y Destino (Arribo).
     */
    fun createRouteTimeline(context: Context, origin: String, destination: String): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(
                ContextCompat.getColor(context, R.color.ps_surface_alt), 12f, context,
                ContextCompat.getColor(context, R.color.ps_border_light), 1f
            )
            setPadding(dp(context, 12), dp(context, 11), dp(context, 12), dp(context, 11))

            // Indicador vertical: punto teal -> línea -> punto ámbar
            val rail = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(dp(context, 16), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                    marginEnd = dp(context, 10)
                    topMargin = dp(context, 6)
                    bottomMargin = dp(context, 6)
                }
                addView(
                    View(context).apply {
                        background = roundedBg(ContextCompat.getColor(context, R.color.ps_teal), 6f, context)
                        layoutParams = LinearLayout.LayoutParams(dp(context, 10), dp(context, 10))
                    }
                )
                addView(
                    View(context).apply {
                        setBackgroundColor(ContextCompat.getColor(context, R.color.ps_border))
                        layoutParams = LinearLayout.LayoutParams(dp(context, 2), 0, 1f).apply {
                            topMargin = dp(context, 3)
                            bottomMargin = dp(context, 3)
                        }
                    }
                )
                addView(
                    View(context).apply {
                        background = roundedBg(ContextCompat.getColor(context, R.color.ps_amber_dark), 3f, context)
                        layoutParams = LinearLayout.LayoutParams(dp(context, 10), dp(context, 10))
                    }
                )
            }
            addView(rail)

            val texts = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(
                    TextView(context).apply {
                        text = "RECOGER (ORIGEN)"
                        setTextColor(ContextCompat.getColor(context, R.color.ps_teal_text))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        letterSpacing = 0.06f
                    }
                )
                addView(
                    TextView(context).apply {
                        text = origin.ifBlank { "Por confirmar" }
                        setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(0, dp(context, 1), 0, dp(context, 8))
                    }
                )
                addView(
                    TextView(context).apply {
                        text = "DESTINO (ARRIBO)"
                        setTextColor(ContextCompat.getColor(context, R.color.ps_amber_text))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        letterSpacing = 0.06f
                    }
                )
                addView(
                    TextView(context).apply {
                        text = destination.ifBlank { "Por confirmar" }
                        setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(0, dp(context, 1), 0, 0)
                    }
                )
            }
            addView(texts)
        }
    }

    /**
     * Tarjeta ejecutiva de acceso en el banner inicial de 3 roles.
     */
    fun createRoleBannerCard(
        context: Context,
        title: String,
        badgeLabel: String,
        subtitle: String,
        iconRes: Int,
        accentColor: Int,
        iconBgColor: Int,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(
                Color.WHITE, 16f, context,
                ContextCompat.getColor(context, R.color.ps_border_light), 1.2f
            )
            elevation = dp(context, 2).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
            setOnClickListener { onClick() }

            // Franja lateral de color de rol
            addView(
                View(context).apply {
                    background = roundedBg(accentColor, 4f, context)
                    layoutParams = LinearLayout.LayoutParams(dp(context, 6), dp(context, 68)).apply {
                        marginStart = dp(context, 10)
                        topMargin = dp(context, 12)
                        bottomMargin = dp(context, 12)
                    }
                }
            )

            // Icono en cuadro redondeado
            addView(
                ImageView(context).apply {
                    setImageResource(iconRes)
                    background = roundedBg(iconBgColor, 12f, context)
                    setPadding(dp(context, 11), dp(context, 11), dp(context, 11), dp(context, 11))
                    layoutParams = LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)).apply {
                        marginStart = dp(context, 12)
                        marginEnd = dp(context, 12)
                    }
                }
            )

            val texts = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    topMargin = dp(context, 12)
                    bottomMargin = dp(context, 12)
                }
                addView(
                    TextView(context).apply {
                        text = title
                        setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        letterSpacing = 0.02f
                    }
                )
                addView(
                    TextView(context).apply {
                        text = badgeLabel
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(0, dp(context, 1), 0, dp(context, 2))
                    }
                )
                addView(
                    TextView(context).apply {
                        text = subtitle
                        setTextColor(ContextCompat.getColor(context, R.color.ps_text_muted))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    }
                )
            }
            addView(texts)

            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_chevron_right)
                    layoutParams = LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)).apply {
                        marginEnd = dp(context, 14)
                    }
                }
            )
        }
    }

    fun createPhoneLinkChip(context: Context, phoneLocal: String): LinearLayout {
        val clean = phoneLocal.filter { it.isDigit() }.let {
            if (it.length > 10 && it.startsWith("57")) it.substring(2) else it
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(
                fillColor = ContextCompat.getColor(context, R.color.ps_phone_bg),
                radiusDp = 10f,
                context = context,
                strokeColor = ContextCompat.getColor(context, R.color.ps_phone_border),
                strokeWidthDp = 1f
            )
            setPadding(dp(context, 10), dp(context, 7), dp(context, 11), dp(context, 7))
            if (clean.isNotEmpty()) {
                addView(
                    ImageView(context).apply {
                        setImageResource(R.drawable.ic_phone)
                        setColorFilter(ContextCompat.getColor(context, R.color.ps_phone_blue))
                        layoutParams = LinearLayout.LayoutParams(dp(context, 15), dp(context, 15)).apply {
                            marginEnd = dp(context, 6)
                        }
                    }
                )
                setOnClickListener { dialPhone(context, clean) }
            }
            addView(
                TextView(context).apply {
                    text = if (clean.isNotEmpty()) clean else "Sin tel."
                    setTextColor(
                        ContextCompat.getColor(
                            context,
                            if (clean.isNotEmpty()) R.color.ps_phone_blue else R.color.ps_text_muted
                        )
                    )
                    paintFlags = paintFlags and android.graphics.Paint.UNDERLINE_TEXT_FLAG.inv()
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                }
            )
        }
    }

    fun createActionButton(
        context: Context,
        label: String,
        bgColor: Int,
        textColor: Int,
        strokeColor: Int? = null,
        minHeightDp: Int = 44,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        background = roundedBg(bgColor, 11f, context, strokeColor, 1.3f)
        minHeight = dp(context, minHeightDp)
        setPadding(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9))
        setOnClickListener { onClick() }
    }

    fun createHeaderPillButton(
        context: Context,
        label: String,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        background = roundedBg(
            Color.parseColor("#22FFFFFF"), 9f, context,
            Color.parseColor("#44FFFFFF"), 1f
        )
        setPadding(dp(context, 11), dp(context, 7), dp(context, 11), dp(context, 7))
        setOnClickListener { onClick() }
    }

    fun createMetricTile(
        context: Context,
        value: String,
        label: String,
        accentColor: Int
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = roundedBg(
            Color.WHITE, 12f, context,
            ContextCompat.getColor(context, R.color.ps_border_light), 1f
        )
        setPadding(dp(context, 8), dp(context, 12), dp(context, 8), dp(context, 12))
        addView(
            TextView(context).apply {
                text = value
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
            }
        )
        addView(
            TextView(context).apply {
                text = label.uppercase(Locale.getDefault())
                setTextColor(ContextCompat.getColor(context, R.color.ps_text_subtle))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                letterSpacing = 0.04f
                gravity = Gravity.CENTER
            }
        )
    }

    fun createInputLabel(context: Context, label: String): TextView = TextView(context).apply {
        text = label.uppercase(Locale.getDefault())
        setTextColor(ContextCompat.getColor(context, R.color.ps_text_muted))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        letterSpacing = 0.06f
        setPadding(dp(context, 2), dp(context, 6), 0, dp(context, 4))
    }

    fun createStyledInput(context: Context, hintText: String, inputTypeFlag: Int): EditText =
        EditText(context).apply {
            hint = hintText
            inputType = inputTypeFlag
            setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
            setHintTextColor(ContextCompat.getColor(context, R.color.ps_text_subtle))
            textSize = 14.5f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            background = roundedBg(
                ContextCompat.getColor(context, R.color.ps_surface_alt), 11f, context,
                ContextCompat.getColor(context, R.color.ps_border), 1.2f
            )
            minHeight = dp(context, 48)
            setPadding(dp(context, 14), dp(context, 11), dp(context, 14), dp(context, 11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 8) }
        }

    fun createSectionTitle(context: Context, text: String): TextView = TextView(context).apply {
        this.text = text.uppercase(Locale.getDefault())
        setTextColor(ContextCompat.getColor(context, R.color.ps_text_muted))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        letterSpacing = 0.08f
        setPadding(dp(context, 2), dp(context, 10), 0, dp(context, 6))
    }

    fun formatTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return "—"
        return SimpleDateFormat("hh:mm a", Locale("es", "CO")).format(Date(timestampMs))
    }

    fun dialPhone(context: Context, rawPhone: String) {
        val clean = rawPhone.filter { it.isDigit() }.let {
            if (it.length > 10 && it.startsWith("57")) it.substring(2) else it
        }
        if (clean.isEmpty()) {
            Toast.makeText(context, "Teléfono no registrado", Toast.LENGTH_SHORT).show()
            return
        }
        val telNumber = if (clean.length == 10) "+57$clean" else "+$clean"
        runCatching {
            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$telNumber")))
        }.onFailure {
            Toast.makeText(context, "No se pudo abrir el marcador", Toast.LENGTH_SHORT).show()
        }
    }

    fun openWhatsApp(context: Context, rawPhone: String, message: String): Boolean {
        val clean = rawPhone.filter { it.isDigit() }.let {
            if (it.length == 10) "57$it" else it
        }
        if (clean.length < 10) {
            Toast.makeText(context, "Número de WhatsApp inválido", Toast.LENGTH_SHORT).show()
            return false
        }
        val uri = if (message.isBlank()) {
            Uri.parse("https://wa.me/$clean")
        } else {
            Uri.parse("https://wa.me/$clean?text=${Uri.encode(message)}")
        }
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        }.getOrElse {
            Toast.makeText(context, "No se pudo abrir WhatsApp", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun createDelayAlertBanner(
        context: Context,
        title: String,
        detail: String,
        onClick: (() -> Unit)? = null
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(
            ContextCompat.getColor(context, R.color.ps_danger_soft), 10f, context,
            ContextCompat.getColor(context, R.color.ps_danger_border), 1.2f
        )
        setPadding(dp(context, 11), dp(context, 8), dp(context, 11), dp(context, 8))
        addView(
            TextView(context).apply {
                text = title
                setTextColor(ContextCompat.getColor(context, R.color.ps_danger))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                letterSpacing = 0.04f
            }
        )
        if (detail.isNotBlank()) {
            addView(
                TextView(context).apply {
                    text = detail
                    setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, dp(context, 2), 0, 0)
                }
            )
        }
        if (onClick != null) {
            setOnClickListener { onClick() }
        }
    }

    fun formatDistanceEta(distanceKm: Double?, etaMinutes: Int?): String {
        if (distanceKm == null || etaMinutes == null) return "Sin distancia calculada"
        val distText = if (distanceKm < 1.0) {
            "${(distanceKm * 1000.0).toInt()} m"
        } else {
            String.format(Locale.US, "%.1f km", distanceKm)
        }
        return "$distText · ETA ~${etaMinutes} min"
    }

    fun openMapsCoords(context: Context, lat: Double, lng: Double) {
        val uri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lng")
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    fun openMapsQuery(context: Context, address: String) {
        val encoded = Uri.encode("$address, Santander, Colombia")
        val uri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$encoded")
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    fun openMapsNavigation(context: Context, address: String) {
        val clean = address.trim()
        if (clean.isEmpty()) {
            Toast.makeText(context, "Dirección no disponible", Toast.LENGTH_SHORT).show()
            return
        }
        val query = "$clean, Santander, Colombia"
        val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(query)}&mode=d")).apply {
            setPackage("com.google.android.apps.maps")
        }
        val opened = runCatching {
            context.startActivity(navIntent)
            true
        }.getOrDefault(false)
        if (!opened) {
            val fallback = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${Uri.encode(query)}&travelmode=driving")
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, fallback))
            }.onFailure {
                Toast.makeText(context, "No se pudo abrir Google Maps", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openMapsFullRoute(
        context: Context,
        origin: String,
        waypoints: List<String>,
        destination: String
    ) {
        val stops = waypoints.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val destClean = destination.trim().ifEmpty { stops.lastOrNull().orEmpty() }
        if (destClean.isEmpty()) {
            Toast.makeText(context, "No hay puntos para trazar la ruta", Toast.LENGTH_SHORT).show()
            return
        }
        val originParam = origin.trim().takeIf { it.isNotEmpty() }
            ?.let { "&origin=${Uri.encode("$it, Santander, Colombia")}" }
            .orEmpty()
        val midStops = stops.filterNot {
            it.equals(origin.trim(), ignoreCase = true) || it.equals(destClean, ignoreCase = true)
        }
        val waypointsParam = if (midStops.isNotEmpty()) {
            "&waypoints=${Uri.encode(midStops.joinToString("|") { "$it, Santander, Colombia" })}"
        } else ""
        val url = "https://www.google.com/maps/dir/?api=1$originParam" +
            "&destination=${Uri.encode("$destClean, Santander, Colombia")}" +
            "$waypointsParam&travelmode=driving"
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(context, "No se pudo abrir la ruta completa en Maps", Toast.LENGTH_SHORT).show()
        }
    }

    fun copyToClipboard(context: Context, label: String, text: String, toastMessage: String) {
        val mgr = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        mgr.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
    }

    fun shareText(context: Context, title: String, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, title))
        }
    }
}
