package co.petrosantander.rutas.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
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
 * ROL ADMINISTRADOR (CENTRAL):
 * - Tablero de control de servicios activos y estados en vivo sincronizados por servicioId.
 * - Reasignación rápida de placa / conductor / teléfono / origen / destino.
 * - Gestión de sesiones y roles activos (revocar sesión o reiniciar autorización GPS).
 */
class AdminDashboardActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var contentContainer: LinearLayout

    private val pollTask = object : Runnable {
        override fun run() {
            renderDashboard()
            handler.postDelayed(this, 5000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_bg))
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val exitBtn = TextView(this).apply {
            text = "Salir"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = UiHelpers.roundedBg(
                Color.parseColor("#1FFFFFFF"), 8f, this@AdminDashboardActivity, Color.parseColor("#40FFFFFF"), 1f
            )
            setPadding(dp(this@AdminDashboardActivity, 12), dp(this@AdminDashboardActivity, 7), dp(this@AdminDashboardActivity, 12), dp(this@AdminDashboardActivity, 7))
            setOnClickListener { finish() }
        }

        root.addView(
            UiHelpers.createHeaderBar(
                context = this,
                kicker = "CENTRAL · ADMINISTRADOR",
                title = "Control de flota y sesiones",
                rightView = exitBtn
            )
        )

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@AdminDashboardActivity, 16), dp(this@AdminDashboardActivity, 16), dp(this@AdminDashboardActivity, 16), dp(this@AdminDashboardActivity, 28))
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        handler.post(pollTask)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(pollTask)
    }

    private fun renderDashboard() {
        contentContainer.removeAllViews()
        val services = ServiceRepository.getAllServices(this)
        val sessions = ServiceRepository.getSessions(this)

        // KPIs rápidos
        val kpiRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@AdminDashboardActivity, 14) }
        }
        val activeCount = services.count {
            it.status == ServiceStatus.EN_CAMINO ||
                it.status == ServiceStatus.EN_EL_PUNTO ||
                it.status == ServiceStatus.EN_RUTA
        }
        val doneCount = services.count { it.status == ServiceStatus.FINALIZADO }
        val activeSessions = sessions.count { it.active }

        listOf(
            "Activos" to activeCount,
            "Finalizados" to doneCount,
            "Sesiones" to activeSessions
        ).forEachIndexed { idx, (label, count) ->
            kpiRow.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = UiHelpers.roundedBg(
                        Color.WHITE, 12f, this@AdminDashboardActivity,
                        ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_border_light), 1f
                    )
                    setPadding(dp(this@AdminDashboardActivity, 10), dp(this@AdminDashboardActivity, 12), dp(this@AdminDashboardActivity, 10), dp(this@AdminDashboardActivity, 12))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = if (idx < 2) dp(this@AdminDashboardActivity, 8) else 0
                    }
                    addView(
                        TextView(this@AdminDashboardActivity).apply {
                            text = count.toString()
                            setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                    addView(
                        TextView(this@AdminDashboardActivity).apply {
                            text = label.uppercase(Locale.getDefault())
                            setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                }
            )
        }
        contentContainer.addView(kpiRow)

        // Servicios activos sincronizados por servicioId
        contentContainer.addView(sectionTitle("SERVICIOS POR servicioId"))
        services.forEach { svc ->
            contentContainer.addView(buildServiceCard(svc))
        }

        // Gestión de sesiones y roles
        contentContainer.addView(sectionTitle("SESIONES Y ROLES ACTIVOS"))
        if (sessions.isEmpty()) {
            contentContainer.addView(
                TextView(this).apply {
                    text = "Sin sesiones recientes registradas."
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                }
            )
        } else {
            sessions.forEach { session ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiHelpers.roundedBg(
                        Color.WHITE, 12f, this@AdminDashboardActivity,
                        ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_border_light), 1f
                    )
                    setPadding(dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 12), dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 12))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@AdminDashboardActivity, 8) }
                    addView(
                        TextView(this@AdminDashboardActivity).apply {
                            val flag = if (session.active) "ACTIVA" else "CERRADA"
                            val gps = if (session.gpsAuthorized) " · GPS OK" else ""
                            text = "${session.role.label} · ${session.servicioId} ($flag$gps)"
                            setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                    addView(
                        TextView(this@AdminDashboardActivity).apply {
                            text = "${session.actorName} · Act. ${UiHelpers.formatTime(session.updatedAt)}"
                            setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setPadding(0, dp(this@AdminDashboardActivity, 2), 0, dp(this@AdminDashboardActivity, 8))
                        }
                    )
                    val actions = LinearLayout(this@AdminDashboardActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        addView(
                            UiHelpers.createActionButton(
                                context = this@AdminDashboardActivity,
                                label = "Revocar",
                                bgColor = Color.WHITE,
                                textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_danger),
                                strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_danger)
                            ) {
                                ServiceRepository.revokeSession(this@AdminDashboardActivity, session.sessionId)
                                renderDashboard()
                            }.apply {
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    marginEnd = dp(this@AdminDashboardActivity, 6)
                                }
                            }
                        )
                        addView(
                            UiHelpers.createActionButton(
                                context = this@AdminDashboardActivity,
                                label = "Reiniciar GPS",
                                bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_bg),
                                textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                                strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_border)
                            ) {
                                ServiceRepository.resetDriverGpsAuth(this@AdminDashboardActivity, session.sessionId)
                                Toast.makeText(this@AdminDashboardActivity, "Autorización GPS reiniciada", Toast.LENGTH_SHORT).show()
                                renderDashboard()
                            }.apply {
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            }
                        )
                    }
                    addView(actions)
                }
                contentContainer.addView(row)
            }
        }
    }

    private fun buildServiceCard(svc: ServiceRecord): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 14f, this@AdminDashboardActivity,
                ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_border_light), 1f
            )
            setPadding(dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@AdminDashboardActivity, 10) }

            val head = LinearLayout(this@AdminDashboardActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    LinearLayout(this@AdminDashboardActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            TextView(this@AdminDashboardActivity).apply {
                                text = "ID: ${svc.servicioId} · ${svc.driverName}"
                                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                        addView(UiHelpers.createStatusPill(this@AdminDashboardActivity, svc.status))
                    }
                )
                addView(UiHelpers.createCompactPlateBadge(this@AdminDashboardActivity, svc.plate, svc.type))
            }
            addView(head)

            addView(
                TextView(this@AdminDashboardActivity).apply {
                    text = "Recoger: ${svc.origin}\nDestino: ${svc.destination}"
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, dp(this@AdminDashboardActivity, 8), 0, dp(this@AdminDashboardActivity, 4))
                }
            )

            addView(
                TextView(this@AdminDashboardActivity).apply {
                    text = if (svc.hasGps) {
                        "GPS: ${String.format(Locale.US, "%.5f", svc.lat)}, ${String.format(Locale.US, "%.5f", svc.lng)}"
                    } else {
                        "GPS: esperando señal del conductor"
                    }
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_teal_text))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(0, 0, 0, dp(this@AdminDashboardActivity, 10))
                }
            )

            val btns = LinearLayout(this@AdminDashboardActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(
                    UiHelpers.createActionButton(
                        context = this@AdminDashboardActivity,
                        label = "Reasignar",
                        bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_amber),
                        textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy)
                    ) {
                        showReassignDialog(svc)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(this@AdminDashboardActivity, 6)
                        }
                    }
                )
                addView(
                    UiHelpers.createActionButton(
                        context = this@AdminDashboardActivity,
                        label = "Ver Pasajero",
                        bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                        textColor = Color.WHITE
                    ) {
                        startActivity(
                            Intent(this@AdminDashboardActivity, UserTrackingActivity::class.java)
                                .putExtra(UserTrackingActivity.EXTRA_SERVICIO_ID, svc.servicioId)
                        )
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
            }
            addView(btns)
        }
    }

    private fun showReassignDialog(svc: ServiceRecord) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@AdminDashboardActivity, 20), dp(this@AdminDashboardActivity, 10), dp(this@AdminDashboardActivity, 20), 0)
        }
        val plateEdit = EditText(this).apply { hint = "Placa"; setText(svc.plate) }
        val driverEdit = EditText(this).apply { hint = "Conductor"; setText(svc.driverName) }
        val phoneEdit = EditText(this).apply { hint = "Teléfono"; setText(svc.driverPhone) }
        val originEdit = EditText(this).apply { hint = "Recoger (Origen)"; setText(svc.origin) }
        val destEdit = EditText(this).apply { hint = "Destino (Arribo)"; setText(svc.destination) }
        listOf(plateEdit, driverEdit, phoneEdit, originEdit, destEdit).forEach { layout.addView(it) }

        AlertDialog.Builder(this)
            .setTitle("Reasignar ${svc.servicioId}")
            .setView(layout)
            .setPositiveButton("Guardar") { _, _ ->
                ServiceRepository.reassignService(
                    context = this,
                    servicioId = svc.servicioId,
                    plate = plateEdit.text.toString(),
                    driverName = driverEdit.text.toString(),
                    driverPhone = phoneEdit.text.toString(),
                    origin = originEdit.text.toString(),
                    destination = destEdit.text.toString()
                )
                Toast.makeText(this, "Servicio ${svc.servicioId} reasignado", Toast.LENGTH_SHORT).show()
                renderDashboard()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        letterSpacing = 0.08f
        setPadding(0, dp(this@AdminDashboardActivity, 8), 0, dp(this@AdminDashboardActivity, 8))
    }
}
