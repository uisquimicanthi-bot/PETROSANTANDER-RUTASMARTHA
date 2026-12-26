package co.petrosantander.rutas.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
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
     * Placa rectangular compacta horizontal en Arial/sans-serif negrilla SIN ciudad.
     */
    fun createCompactPlateBadge(context: Context, plate: String, type: String): TextView {
        val isTaxi = !type.equals("camioneta", ignoreCase = true)
        return TextView(context).apply {
            text = plate.uppercase().trim().ifEmpty { "SIN-PLACA" }
            setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
            setBackgroundResource(if (isTaxi) R.drawable.bg_plate_taxi else R.drawable.bg_plate_van)
            setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6))
        }
    }

    fun createStatusPill(context: Context, status: ServiceStatus): TextView {
        val (bgRes, borderRes, textRes) = when (status) {
            ServiceStatus.EN_CAMINO -> Triple(R.color.ps_sky_bg, R.color.ps_sky_border, R.color.ps_sky_text)
            ServiceStatus.EN_EL_PUNTO -> Triple(R.color.ps_indigo_bg, R.color.ps_indigo_border, R.color.ps_indigo_text)
            ServiceStatus.EN_RUTA -> Triple(R.color.ps_amber_soft, R.color.ps_amber, R.color.ps_amber_text)
            ServiceStatus.LIBRE -> Triple(R.color.ps_teal_soft, R.color.ps_teal_border, R.color.ps_teal_text)
            ServiceStatus.FINALIZADO -> Triple(R.color.ps_border_light, R.color.ps_border, R.color.ps_navy)
        }
        return TextView(context).apply {
            text = status.label
            setTextColor(ContextCompat.getColor(context, textRes))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = roundedBg(
                fillColor = ContextCompat.getColor(context, bgRes),
                radiusDp = 8f,
                context = context,
                strokeColor = ContextCompat.getColor(context, borderRes),
                strokeWidthDp = 1f
            )
            setPadding(dp(context, 10), dp(context, 5), dp(context, 10), dp(context, 5))
        }
    }

    fun createHeaderBar(
        context: Context,
        kicker: String,
        title: String,
        rightView: View? = null
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.ps_dark_header))
            setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 16))

            val left = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(
                    TextView(context).apply {
                        text = kicker
                        setTextColor(ContextCompat.getColor(context, R.color.ps_amber))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        letterSpacing = 0.1f
                    }
                )
                addView(
                    TextView(context).apply {
                        text = title
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    }
                )
            }
            addView(left)
            if (rightView != null) {
                addView(rightView)
            }
        }
    }

    fun createPhoneLinkChip(context: Context, phoneLocal: String): TextView {
        val clean = phoneLocal.filter { it.isDigit() }
        val telNumber = if (clean.length == 10) "+57$clean" else "+$clean"
        return TextView(context).apply {
            text = if (clean.isNotEmpty()) clean else "Sin teléfono"
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (clean.isNotEmpty()) R.color.ps_phone_blue else R.color.ps_text_muted
                )
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = roundedBg(
                fillColor = ContextCompat.getColor(context, R.color.ps_phone_bg),
                radiusDp = 10f,
                context = context,
                strokeColor = ContextCompat.getColor(context, R.color.ps_phone_border),
                strokeWidthDp = 1f
            )
            setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
            if (clean.isNotEmpty()) {
                setOnClickListener {
                    val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$telNumber"))
                    context.startActivity(intent)
                }
            }
        }
    }

    fun createActionButton(
        context: Context,
        label: String,
        bgColor: Int,
        textColor: Int,
        strokeColor: Int? = null,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        background = roundedBg(bgColor, 12f, context, strokeColor, 1.5f)
        minHeight = dp(context, 46)
        setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
        setOnClickListener { onClick() }
    }

    fun formatTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return "—"
        return SimpleDateFormat("hh:mm a", Locale("es", "CO")).format(Date(timestampMs))
    }

    fun openMapsCoords(context: Context, lat: Double, lng: Double, label: String) {
        val uri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lng")
        val intent = Intent(Intent.ACTION_VIEW, uri)
        context.startActivity(intent)
    }

    fun openMapsQuery(context: Context, address: String) {
        val encoded = Uri.encode("$address, Santander, Colombia")
        val uri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$encoded")
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    }
}
