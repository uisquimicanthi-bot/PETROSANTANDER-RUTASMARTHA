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
import co.petrosantander.rutas.data.NotificationQueueItem
import co.petrosantander.rutas.data.ServiceMode
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * Pantalla 4 (Administrador · Central / Despacho):
 * - Navegación por pestañas: Resumen, Avisos WA (cola manual sin envío masivo automático), Sesiones.
 * - Despliegue rápido de nuevas rutas y reasignación de placa / conductor / origen / destino.
 * - Tarjeta para copiar / compartir el enlace oficial del APK Release v1.0.0.
 */
class AdminDashboardActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var activeTab: String = "resumen" // "resumen" | "avisos" | "sesiones"
    private lateinit var contentContainer: LinearLayout

    private val pollTask = object : Runnable {
        override fun run() {
            renderDashboard()
            handler.postDelayed(this, 6000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_bg))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val exitBtn = UiHelpers.createHeaderPillButton(this, "Salir") { finish() }

        root.addView(
            UiHelpers.createCorporateHeader(
                context = this,
                kicker = "CENTRAL / DESPACHO · PROTEGIDO",
                title = "Panel Administrador",
                subtitle = "Control operativo · ${getString(R.string.app_version_label)}",
                rightView = exitBtn,
                showBackArrow = true,
                onBackClick = { finish() }
            )
        )

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@AdminDashboardActivity, 16), dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 16), dp(this@AdminDashboardActivity, 28))
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)

        ServiceRepository.syncFromRemoteIfConfigured(this) { updated ->
            if (updated && !isFinishing) renderDashboard()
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

    private fun renderDashboard() {
        contentContainer.removeAllViews()
        val services = ServiceRepository.getAllServices(this)
        val queue = ServiceRepository.getNotificationQueue(this)
        val sessions = ServiceRepository.getSessions(this)

        // Barra de pestañas multipantalla dentro de Central
        val pendingNotifs = queue.count { !it.isNotified }
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@AdminDashboardActivity, 12) }
        }
        listOf(
            "resumen" to "Resumen (${services.size})",
            "avisos" to "Avisos WA ($pendingNotifs)",
            "sesiones" to "Sesiones (${sessions.count { it.active }})"
        ).forEachIndexed { idx, (key, label) ->
            val selected = activeTab == key
            tabsRow.addView(
                UiHelpers.createActionButton(
                    context = this,
                    label = label,
                    bgColor = if (selected) ContextCompat.getColor(this, R.color.ps_navy) else Color.WHITE,
                    textColor = if (selected) Color.WHITE else ContextCompat.getColor(this, R.color.ps_navy),
                    strokeColor = if (selected) ContextCompat.getColor(this, R.color.ps_amber) else ContextCompat.getColor(this, R.color.ps_border),
                    minHeightDp = 40
                ) {
                    activeTab = key
                    renderDashboard()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < 2) marginEnd = dp(this@AdminDashboardActivity, 6)
                    }
                }
            )
        }
        contentContainer.addView(tabsRow)

        when (activeTab) {
            "avisos" -> renderNotificationQueueTab(queue)
            "sesiones" -> renderSessionsTab(sessions)
            else -> renderSummaryTab(services, sessions, pendingNotifs)
        }
    }

    private fun renderSummaryTab(
        services: List<ServiceRecord>,
        sessions: List<co.petrosantander.rutas.data.ActiveSession>,
        pendingNotifs: Int
    ) {
        val activeCount = services.count {
            it.status == ServiceStatus.EN_CAMINO ||
                it.status == ServiceStatus.EN_EL_PUNTO ||
                it.status == ServiceStatus.EN_RUTA
        }
        val gpsLiveCount = services.count { it.hasGps }
        val activeSessions = sessions.count { it.active }

        val kpiRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@AdminDashboardActivity, 12) }
        }
        listOf(
            Triple(activeCount.toString(), "Activos", R.color.ps_navy),
            Triple(gpsLiveCount.toString(), "GPS vivo", R.color.ps_teal),
            Triple(pendingNotifs.toString(), "Avisos", R.color.ps_amber_dark),
            Triple(activeSessions.toString(), "Sesiones", R.color.ps_indigo_text)
        ).forEachIndexed { idx, (value, label, colorRes) ->
            kpiRow.addView(
                UiHelpers.createMetricTile(this, value, label, ContextCompat.getColor(this, colorRes)).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < 3) marginEnd = dp(this@AdminDashboardActivity, 6)
                    }
                }
            )
        }
        contentContainer.addView(kpiRow)

        // Tarjeta de enlace del Release APK v1.0.0
        val releaseUrl = ServiceRepository.getReleaseApkUrl()
        val releaseCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy), 14f,
                this@AdminDashboardActivity,
                ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_amber), 1.4f
            )
            setPadding(dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 12), dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@AdminDashboardActivity, 12) }

            addView(
                TextView(this@AdminDashboardActivity).apply {
                    text = "DESCARGA DEL APK · ${getString(R.string.app_version_label).uppercase(Locale.getDefault())}"
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_amber))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = 0.08f
                }
            )
            addView(
                TextView(this@AdminDashboardActivity).apply {
                    text = releaseUrl
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, dp(this@AdminDashboardActivity, 3), 0, dp(this@AdminDashboardActivity, 10))
                }
            )
            val btnRow = LinearLayout(this@AdminDashboardActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(
                    UiHelpers.createActionButton(
                        context = this@AdminDashboardActivity,
                        label = "Copiar enlace APK",
                        bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_amber),
                        textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                        minHeightDp = 40
                    ) {
                        UiHelpers.copyToClipboard(
                            this@AdminDashboardActivity,
                            "Release APK PETROSANTANDER-RUTAS",
                            releaseUrl,
                            "Enlace del APK copiado"
                        )
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(this@AdminDashboardActivity, 6)
                        }
                    }
                )
                addView(
                    UiHelpers.createActionButton(
                        context = this@AdminDashboardActivity,
                        label = "Compartir",
                        bgColor = Color.parseColor("#22FFFFFF"),
                        textColor = Color.WHITE,
                        strokeColor = Color.parseColor("#55FFFFFF"),
                        minHeightDp = 40
                    ) {
                        UiHelpers.shareText(
                            this@AdminDashboardActivity,
                            "PETROSANTANDER-RUTAS APK v1.0.0",
                            "Descarga la app oficial PETROSANTANDER-RUTAS (Release v1.0.0): $releaseUrl"
                        )
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
            }
            addView(btnRow)
        }
        contentContainer.addView(releaseCard)

        // Acción desplegar ruta
        contentContainer.addView(
            UiHelpers.createActionButton(
                context = this,
                label = "+ Desplegar nueva ruta",
                bgColor = ContextCompat.getColor(this, R.color.ps_teal),
                textColor = Color.WHITE,
                minHeightDp = 46
            ) {
                showNewDispatchDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@AdminDashboardActivity, 10) }
            }
        )

        contentContainer.addView(UiHelpers.createSectionTitle(this, "Despachos activos"))
        services.forEach { svc ->
            contentContainer.addView(buildServiceCard(svc))
        }
    }

    private fun renderNotificationQueueTab(queue: List<NotificationQueueItem>) {
        contentContainer.addView(
            TextView(this).apply {
                text = "Antecedente de avisos para WhatsApp (envío individual manual, sin envío masivo automático). Incluye tarjetica + enlace del servicio."
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = UiHelpers.roundedBg(
                    ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_amber_soft), 10f,
                    this@AdminDashboardActivity,
                    ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_amber), 1f
                )
                setPadding(dp(this@AdminDashboardActivity, 12), dp(this@AdminDashboardActivity, 10), dp(this@AdminDashboardActivity, 12), dp(this@AdminDashboardActivity, 10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@AdminDashboardActivity, 10) }
            }
        )

        if (queue.isEmpty()) {
            contentContainer.addView(
                TextView(this).apply {
                    text = "No hay avisos pendientes en cola."
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                }
            )
            return
        }

        queue.forEach { item ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiHelpers.roundedBg(
                    Color.WHITE, 14f, this@AdminDashboardActivity,
                    ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_border_light), 1f
                )
                setPadding(dp(this@AdminDashboardActivity, 13), dp(this@AdminDashboardActivity, 12), dp(this@AdminDashboardActivity, 13), dp(this@AdminDashboardActivity, 12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@AdminDashboardActivity, 10) }

                val svcType = ServiceRepository.findServiceByIdOrPlate(this@AdminDashboardActivity, item.servicioId)?.type ?: "camioneta"
                val top = LinearLayout(this@AdminDashboardActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(UiHelpers.createCompactPlateBadge(this@AdminDashboardActivity, item.plate, svcType))
                    addView(
                        TextView(this@AdminDashboardActivity).apply {
                            text = "${item.roleLabel} · ${item.servicioId}"
                            setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginStart = dp(this@AdminDashboardActivity, 8)
                            }
                        }
                    )
                    addView(
                        TextView(this@AdminDashboardActivity).apply {
                            text = if (item.isNotified) "✓ Avisado ${UiHelpers.formatTime(item.notifiedAt)}" else "Pendiente"
                            setTextColor(
                                ContextCompat.getColor(
                                    this@AdminDashboardActivity,
                                    if (item.isNotified) R.color.ps_emerald_text else R.color.ps_amber_text
                                )
                            )
                            background = UiHelpers.roundedBg(
                                ContextCompat.getColor(
                                    this@AdminDashboardActivity,
                                    if (item.isNotified) R.color.ps_emerald_soft else R.color.ps_amber_soft
                                ),
                                6f, this@AdminDashboardActivity
                            )
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            setPadding(dp(this@AdminDashboardActivity, 8), dp(this@AdminDashboardActivity, 4), dp(this@AdminDashboardActivity, 8), dp(this@AdminDashboardActivity, 4))
                        }
                    )
                }
                addView(top)

                val paxRow = LinearLayout(this@AdminDashboardActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@AdminDashboardActivity, 8) }
                    addView(
                        TextView(this@AdminDashboardActivity).apply {
                            text = item.recipientName
                            setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }
                    )
                    addView(UiHelpers.createPhoneLinkChip(this@AdminDashboardActivity, item.recipientPhone))
                }
                addView(paxRow)

                if (item.reference.isNotBlank()) {
                    addView(
                        UiHelpers.createAnchorChip(this@AdminDashboardActivity, item.reference).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = dp(this@AdminDashboardActivity, 6) }
                        }
                    )
                }

                val btns = LinearLayout(this@AdminDashboardActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@AdminDashboardActivity, 10) }
                    addView(
                        UiHelpers.createActionButton(
                            context = this@AdminDashboardActivity,
                            label = if (item.isNotified) "Reenviar WA" else "Avisar por WA",
                            bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_emerald),
                            textColor = Color.WHITE,
                            minHeightDp = 40
                        ) {
                            if (UiHelpers.openWhatsApp(this@AdminDashboardActivity, item.recipientPhone, item.message)) {
                                ServiceRepository.markNotificationNotified(this@AdminDashboardActivity, item.id)
                                renderDashboard()
                            }
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = dp(this@AdminDashboardActivity, 6)
                            }
                        }
                    )
                    addView(
                        UiHelpers.createActionButton(
                            context = this@AdminDashboardActivity,
                            label = "Copiar tarjetica",
                            bgColor = Color.WHITE,
                            textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                            strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_border),
                            minHeightDp = 40
                        ) {
                            UiHelpers.copyToClipboard(
                                this@AdminDashboardActivity,
                                "Tarjetica ${item.servicioId}",
                                item.message,
                                "Tarjetica copiada al portapapeles"
                            )
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }
                    )
                }
                addView(btns)
            }
            contentContainer.addView(card)
        }
    }

    private fun renderSessionsTab(sessions: List<co.petrosantander.rutas.data.ActiveSession>) {
        contentContainer.addView(UiHelpers.createSectionTitle(this, "Control de sesiones y autorización GPS"))
        if (sessions.isEmpty()) {
            contentContainer.addView(
                TextView(this).apply {
                    text = "Sin sesiones registradas aún."
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
            )
            return
        }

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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, dp(this@AdminDashboardActivity, 2), 0, dp(this@AdminDashboardActivity, 8))
                    }
                )
                val actions = LinearLayout(this@AdminDashboardActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(
                        UiHelpers.createActionButton(
                            context = this@AdminDashboardActivity,
                            label = "Revocar sesión",
                            bgColor = Color.WHITE,
                            textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_danger),
                            strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_danger),
                            minHeightDp = 40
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
                            bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy_soft),
                            textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                            strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_border),
                            minHeightDp = 40
                        ) {
                            ServiceRepository.resetDriverGpsAuth(this@AdminDashboardActivity, session.sessionId)
                            Toast.makeText(this@AdminDashboardActivity, "Permiso GPS reiniciado", Toast.LENGTH_SHORT).show()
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
                                text = "ID ${svc.servicioId} · ${svc.driverName}"
                                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                        addView(
                            LinearLayout(this@AdminDashboardActivity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { topMargin = dp(this@AdminDashboardActivity, 4) }
                                addView(UiHelpers.createStatusPill(this@AdminDashboardActivity, svc.status))
                                addView(
                                    UiHelpers.createModePill(
                                        this@AdminDashboardActivity,
                                        svc.serviceMode,
                                        svc.effectivePassengers.size
                                    ).apply {
                                        layoutParams = LinearLayout.LayoutParams(
                                            LinearLayout.LayoutParams.WRAP_CONTENT,
                                            LinearLayout.LayoutParams.WRAP_CONTENT
                                        ).apply { marginStart = dp(this@AdminDashboardActivity, 6) }
                                    }
                                )
                            }
                        )
                    }
                )
                addView(UiHelpers.createCompactPlateBadge(this@AdminDashboardActivity, svc.plate, svc.type))
            }
            addView(head)

            addView(
                UiHelpers.createRouteTimeline(this@AdminDashboardActivity, svc.origin, svc.destination).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@AdminDashboardActivity, 10) }
                }
            )

            val btns = LinearLayout(this@AdminDashboardActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@AdminDashboardActivity, 10) }
                addView(
                    UiHelpers.createActionButton(
                        context = this@AdminDashboardActivity,
                        label = "Reasignar",
                        bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_amber),
                        textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                        minHeightDp = 40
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
                        label = "Ver detalle",
                        bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                        textColor = Color.WHITE,
                        minHeightDp = 40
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

    private fun showNewDispatchDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@AdminDashboardActivity, 20), dp(this@AdminDashboardActivity, 10), dp(this@AdminDashboardActivity, 20), 0)
        }
        val plateEdit = EditText(this).apply { hint = "Placa (ej: TTX-381)"; setText("TTX-381") }
        val driverEdit = EditText(this).apply { hint = "Conductor"; setText("Andrés Gómez") }
        val driverPhoneEdit = EditText(this).apply { hint = "Tel. conductor"; setText("3152203344") }
        val paxEdit = EditText(this).apply { hint = "Pasajero / Ingeniero" }
        val paxPhoneEdit = EditText(this).apply { hint = "Cel. pasajero" }
        val originEdit = EditText(this).apply { hint = "Recoger (Origen)" }
        val destEdit = EditText(this).apply { hint = "Destino (Arribo)"; setText("Base Payol (Sabana de Torres)") }
        val timeEdit = EditText(this).apply { hint = "Hora (ej: 06:30)"; setText("Ahora") }
        listOf(plateEdit, driverEdit, driverPhoneEdit, paxEdit, paxPhoneEdit, originEdit, destEdit, timeEdit)
            .forEach { layout.addView(it) }

        AlertDialog.Builder(this)
            .setTitle("Desplegar nueva ruta")
            .setView(layout)
            .setPositiveButton("Desplegar") { _, _ ->
                val created = ServiceRepository.createQuickDispatch(
                    context = this,
                    plate = plateEdit.text.toString(),
                    type = if (plateEdit.text.toString().uppercase().startsWith("W")) "taxi" else "camioneta",
                    mode = ServiceMode.EXPRESO,
                    driverName = driverEdit.text.toString(),
                    driverPhone = driverPhoneEdit.text.toString(),
                    passengerName = paxEdit.text.toString(),
                    passengerPhone = paxPhoneEdit.text.toString(),
                    origin = originEdit.text.toString(),
                    destination = destEdit.text.toString(),
                    pickupTime = timeEdit.text.toString(),
                    anchorTag = "Base Payol (Sabana de Torres)"
                )
                Toast.makeText(this, "Ruta ${created.servicioId} desplegada", Toast.LENGTH_SHORT).show()
                renderDashboard()
            }
            .setNegativeButton("Cancelar", null)
            .show()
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
}
