package co.petrosantander.rutas.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View

/**
 * Emblema inline transparente "arrive safe" para tarjetas de vehículo en la APK de usuario.
 * Replica fielmente el SVG embebido de la web (sin fondo crema/blanco ni recursos externos):
 *  - "arrive" en azul (cursiva serif con degradado) claramente separado de "safe".
 *  - "safe" más pequeño a la derecha, alineado sobre las franjas diagonales.
 *  - Franjas diagonales lila/violeta recortadas al triángulo inferior con desvanecido suave.
 */
class ArriveSafeEmblemView(
    context: Context,
    private val vehicleType: String = "taxi",
    private val darkSurface: Boolean = false
) : View(context) {

    private val arrivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
        textAlign = Paint.Align.LEFT
    }
    private val safePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
        textAlign = Paint.Align.LEFT
    }
    private val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val triClipPath = Path()
    private val stripePath = Path()

    init {
        setBackgroundColor(Color.TRANSPARENT)
        contentDescription = "arrive safe"
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        // Escalado proporcional al viewBox 500x220 de la web
        val sx = w / 500f
        val sy = h / 220f
        val scale = minOf(sx, sy)
        val ox = (w - 500f * scale) / 2f
        val oy = (h - 220f * scale) / 2f

        val isTaxi = !vehicleType.equals("camioneta", ignoreCase = true)
        val blueStart = when {
            darkSurface -> Color.parseColor("#7DD3FC")
            isTaxi -> Color.parseColor("#175880")
            else -> Color.parseColor("#297094")
        }
        val blueMid = when {
            darkSurface -> Color.parseColor("#A5DCFA")
            isTaxi -> Color.parseColor("#277FAD")
            else -> Color.parseColor("#3D95C0")
        }
        val blueEnd = when {
            darkSurface -> Color.parseColor("#E0F2FE")
            isTaxi -> Color.parseColor("#489CC6")
            else -> Color.parseColor("#6CB1D4")
        }
        val safeStart = when {
            darkSurface -> Color.parseColor("#BAE6FD")
            isTaxi -> Color.parseColor("#2E86B3")
            else -> Color.parseColor("#5BA3C8")
        }
        val safeEnd = when {
            darkSurface -> Color.parseColor("#E0F2FE")
            isTaxi -> Color.parseColor("#5BA5CB")
            else -> Color.parseColor("#92C1DC")
        }
        val lavStart = when {
            darkSurface -> Color.argb(235, 196, 181, 253)
            isTaxi -> Color.argb(240, 111, 83, 152)
            else -> Color.argb(235, 138, 113, 173)
        }
        val lavMid = when {
            darkSurface -> Color.argb(165, 221, 214, 254)
            isTaxi -> Color.argb(158, 138, 112, 176)
            else -> Color.argb(148, 166, 147, 196)
        }
        val lavEnd = when {
            darkSurface -> Color.argb(20, 237, 233, 254)
            isTaxi -> Color.argb(18, 176, 157, 205)
            else -> Color.argb(16, 207, 196, 224)
        }

        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(scale, scale)

        // Tipografía separada: "arrive" + espacio limpio + "safe"
        arrivePaint.textSize = 102f
        safePaint.textSize = 52f
        val arriveText = "arrive"
        val safeText = "safe"
        val gap = 28f
        val wArrive = arrivePaint.measureText(arriveText)
        val wSafe = safePaint.measureText(safeText)
        val totalW = wArrive + gap + wSafe
        val startX = (500f - totalW) / 2f
        val baseY = 100f

        arrivePaint.shader = LinearGradient(
            startX, 0f, startX + wArrive, 0f,
            intArrayOf(blueStart, blueMid, blueEnd),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawText(arriveText, startX, baseY, arrivePaint)

        val safeX = startX + wArrive + gap
        safePaint.shader = LinearGradient(
            safeX, 0f, safeX + wSafe, 0f,
            intArrayOf(safeStart, safeEnd),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawText(safeText, safeX, baseY, safePaint)

        // Franjas diagonales recortadas al triángulo inferior
        triClipPath.reset()
        triClipPath.moveTo(28f, 116f)
        triClipPath.lineTo(472f, 116f)
        triClipPath.lineTo(250f, 208f)
        triClipPath.close()

        canvas.save()
        canvas.clipPath(triClipPath)
        stripePaint.shader = LinearGradient(
            50f, 116f, 440f, 206f,
            intArrayOf(lavStart, lavMid, lavEnd),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )

        val stripes = listOf(
            -10f to 10f,
            34f to 56f,
            82f to 106f,
            132f to 158f,
            184f to 212f,
            238f to 268f,
            294f to 324f,
            350f to 382f,
            408f to 440f
        )
        for ((x1, x2) in stripes) {
            stripePath.reset()
            stripePath.moveTo(x1, 116f)
            stripePath.lineTo(x2, 116f)
            stripePath.lineTo(x2 + 220f, 214f)
            stripePath.lineTo(x1 + 220f, 214f)
            stripePath.close()
            canvas.drawPath(stripePath, stripePaint)
        }
        canvas.restore()
        canvas.restore()
    }
}
