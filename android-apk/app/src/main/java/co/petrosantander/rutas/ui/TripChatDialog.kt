package co.petrosantander.rutas.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.FirebaseBackend
import co.petrosantander.rutas.data.TripMessage
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Chat en tiempo real compartido entre Conductor y Usuario sobre Firestore (default):
 * ruta `trips/{tripId}/messages`.
 * - Incluye respuestas rápidas por rol (ej. "Ya salgo", "En portería").
 * - No expone direcciones exactas ni teléfonos de otros pasajeros.
 * - Libera el listener `onSnapshot` automáticamente al cerrar el diálogo.
 */
object TripChatDialog {

    private val USER_QUICK_REPLIES = listOf(
        "Ya salgo",
        "En portería",
        "En 2 minutos",
        "Gracias, ya te veo"
    )

    private val DRIVER_QUICK_REPLIES = listOf(
        "Voy en camino",
        "Llegué al punto",
        "Tráfico pesado",
        "Te espero en portería"
    )

    fun show(
        context: Context,
        tripId: String,
        plate: String,
        vehicleType: String,
        senderRole: String, // "usuario" | "conductor"
        senderName: String,
        onMessagesCountChanged: ((Int) -> Unit)? = null
    ) {
        val cleanTripId = tripId.trim()
        if (cleanTripId.isEmpty()) {
            Toast.makeText(context, "Servicio inválido para chat", Toast.LENGTH_SHORT).show()
            return
        }
        val myRole = if (senderRole.equals("conductor", ignoreCase = true)) "conductor" else "usuario"
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE,
                18f,
                context,
                ContextCompat.getColor(context, R.color.ps_border),
                1f
            )
            clipToOutline = true
        }

        // Cabecera oscura unificada con placa y cierre
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_header_gradient)
            setPadding(dp(context, 14), dp(context, 12), dp(context, 12), dp(context, 12))

            addView(
                UiHelpers.createCompactPlateBadge(context, plate, vehicleType).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(dp(context, 9), dp(context, 4), dp(context, 9), dp(context, 4))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(context, 10) }
                }
            )

            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(
                        TextView(context).apply {
                            text = "Chat del viaje"
                            setTextColor(Color.WHITE)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                    addView(
                        TextView(context).apply {
                            text = if (myRole == "conductor") "En vivo con pasajeros · $cleanTripId"
                            else "En vivo con conductor · $cleanTripId"
                            setTextColor(Color.parseColor("#CBD5E1"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            maxLines = 1
                        }
                    )
                }
            )

            addView(
                TextView(context).apply {
                    text = "✕"
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    background = UiHelpers.roundedBg(
                        Color.parseColor("#24FFFFFF"), 16f, context,
                        Color.parseColor("#44FFFFFF"), 1f
                    )
                    layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32))
                    setOnClickListener { dialog.dismiss() }
                }
            )
        }
        root.addView(header)

        // Franja ámbar corporativa
        root.addView(
            View(context).apply {
                setBackgroundColor(ContextCompat.getColor(context, R.color.ps_amber))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 2)
                )
            }
        )

        // Banner de error opcional
        val errorBanner = TextView(context).apply {
            visibility = View.GONE
            setTextColor(ContextCompat.getColor(context, R.color.ps_danger))
            setBackgroundColor(ContextCompat.getColor(context, R.color.ps_danger_soft))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6))
        }
        root.addView(errorBanner)

        // Área de mensajes con scroll automático al último
        val messagesContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12))
        }
        val scrollView = ScrollView(context).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.ps_surface_alt))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(messagesContainer)
        }
        root.addView(scrollView)

        fun renderMessages(items: List<TripMessage>) {
            messagesContainer.removeAllViews()
            if (items.isEmpty()) {
                messagesContainer.addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        setPadding(dp(context, 16), dp(context, 32), dp(context, 16), dp(context, 32))
                        addView(
                            TextView(context).apply {
                                text = "Sin mensajes todavía"
                                setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                gravity = Gravity.CENTER
                            }
                        )
                        addView(
                            TextView(context).apply {
                                text = "Usa una respuesta rápida o escribe un mensaje corto para coordinar el punto de recogida."
                                setTextColor(ContextCompat.getColor(context, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                gravity = Gravity.CENTER
                                setPadding(0, dp(context, 4), 0, 0)
                            }
                        )
                    }
                )
                return
            }

            val timeFmt = SimpleDateFormat("HH:mm", Locale.US)
            items.forEach { msg ->
                val isMine = msg.senderRole.equals(myRole, ignoreCase = true)
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = if (isMine) Gravity.END else Gravity.START
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(context, 8) }
                }

                val maxBubbleWidth = (context.resources.displayMetrics.widthPixels * 0.72f).toInt()
                val bubble = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiHelpers.roundedBg(
                        fillColor = if (isMine) {
                            ContextCompat.getColor(context, R.color.ps_teal)
                        } else {
                            Color.WHITE
                        },
                        radiusDp = 13f,
                        context = context,
                        strokeColor = if (isMine) null else ContextCompat.getColor(context, R.color.ps_border_light),
                        strokeWidthDp = 1f
                    )
                    setPadding(dp(context, 11), dp(context, 7), dp(context, 11), dp(context, 7))

                    if (!isMine) {
                        addView(
                            TextView(context).apply {
                                val roleLabel = if (msg.senderRole == "conductor") "CONDUCTOR" else "PASAJERO"
                                val label = if (msg.senderName.isNotBlank() &&
                                    !msg.senderName.equals("Pasajero", ignoreCase = true) &&
                                    !msg.senderName.equals("Conductor", ignoreCase = true)
                                ) {
                                    "$roleLabel · ${msg.senderName.uppercase(Locale("es", "CO"))}"
                                } else roleLabel
                                text = label
                                setTextColor(ContextCompat.getColor(context, R.color.ps_teal_text))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                letterSpacing = 0.05f
                                setPadding(0, 0, 0, dp(context, 2))
                            }
                        )
                    }

                    addView(
                        TextView(context).apply {
                            text = msg.text
                            maxWidth = maxBubbleWidth
                            setTextColor(
                                if (isMine) Color.WHITE else ContextCompat.getColor(context, R.color.ps_navy)
                            )
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        }
                    )

                    addView(
                        TextView(context).apply {
                            text = timeFmt.format(Date(msg.createdAtMs))
                            gravity = Gravity.END
                            setTextColor(
                                if (isMine) Color.parseColor("#CCFFFFFF")
                                else ContextCompat.getColor(context, R.color.ps_text_subtle)
                            )
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                            setPadding(0, dp(context, 2), 0, 0)
                        }
                    )
                }
                row.addView(bubble)
                messagesContainer.addView(row)
            }
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }

        // Divisor superior sobre respuestas rápidas
        root.addView(
            View(context).apply {
                setBackgroundColor(ContextCompat.getColor(context, R.color.ps_border_light))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)
                )
            }
        )

        var sending = false
        lateinit var inputBox: EditText
        lateinit var sendBtn: TextView

        fun dispatchMessage(rawText: String, clearInput: Boolean) {
            val txt = rawText.trim()
            if (txt.isEmpty() || sending) return
            sending = true
            sendBtn.alpha = 0.6f
            FirebaseBackend.sendTripMessage(
                context = context,
                tripId = cleanTripId,
                text = txt,
                senderRole = myRole,
                senderName = senderName
            ) { ok, err ->
                sending = false
                sendBtn.alpha = 1f
                if (ok) {
                    errorBanner.visibility = View.GONE
                    if (clearInput) inputBox.setText("")
                } else {
                    errorBanner.text = err ?: "No se pudo enviar el mensaje"
                    errorBanner.visibility = View.VISIBLE
                }
            }
        }

        // Respuestas rápidas horizontales
        val quickReplies = if (myRole == "conductor") DRIVER_QUICK_REPLIES else USER_QUICK_REPLIES
        val quickScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.WHITE)
            setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 4))
            val chipsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            quickReplies.forEachIndexed { idx, label ->
                chipsRow.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(ContextCompat.getColor(context, R.color.ps_teal_text))
                        background = UiHelpers.roundedBg(
                            ContextCompat.getColor(context, R.color.ps_teal_soft),
                            16f,
                            context,
                            ContextCompat.getColor(context, R.color.ps_teal_border),
                            1f
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        maxLines = 1
                        setPadding(dp(context, 11), dp(context, 6), dp(context, 11), dp(context, 6))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (idx < quickReplies.lastIndex) marginEnd = dp(context, 6)
                        }
                        setOnClickListener { dispatchMessage(label, clearInput = false) }
                    }
                )
            }
            addView(chipsRow)
        }
        root.addView(quickScroll)

        // Barra inferior de escritura y envío
        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(context, 10), dp(context, 6), dp(context, 10), dp(context, 10))
        }

        inputBox = EditText(context).apply {
            hint = "Escribe un mensaje…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 2
            setTextColor(ContextCompat.getColor(context, R.color.ps_navy))
            setHintTextColor(ContextCompat.getColor(context, R.color.ps_text_subtle))
            textSize = 13.5f
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(context, R.color.ps_surface_alt),
                20f,
                context,
                ContextCompat.getColor(context, R.color.ps_border),
                1f
            )
            minHeight = dp(context, 42)
            setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 8)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    dispatchMessage(text.toString(), clearInput = true)
                    true
                } else false
            }
        }

        sendBtn = TextView(context).apply {
            text = "Enviar"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(context, R.color.ps_navy), 18f, context
            )
            minHeight = dp(context, 42)
            setPadding(dp(context, 15), dp(context, 8), dp(context, 15), dp(context, 8))
            setOnClickListener { dispatchMessage(inputBox.text.toString(), clearInput = true) }
        }

        inputRow.addView(inputBox)
        inputRow.addView(sendBtn)
        root.addView(inputRow)

        renderMessages(emptyList())

        val handle = FirebaseBackend.listenTripMessages(
            context = context,
            tripId = cleanTripId,
            onMessages = { list ->
                if (dialog.isShowing) {
                    errorBanner.visibility = View.GONE
                    renderMessages(list)
                }
                onMessagesCountChanged?.invoke(list.size)
            },
            onError = { err ->
                if (dialog.isShowing) {
                    errorBanner.text = err
                    errorBanner.visibility = View.VISIBLE
                }
            }
        )

        dialog.setOnDismissListener {
            handle.remove()
        }

        dialog.setContentView(root)
        val metrics = context.resources.displayMetrics
        val dialogW = (metrics.widthPixels * 0.94f).toInt()
        val dialogH = (metrics.heightPixels * 0.72f).toInt().coerceAtLeast(dp(context, 420))
        dialog.window?.setLayout(dialogW, dialogH)
        dialog.show()
    }
}
