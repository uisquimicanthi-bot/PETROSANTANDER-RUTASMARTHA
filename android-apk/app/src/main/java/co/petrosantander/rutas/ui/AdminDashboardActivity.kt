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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ActiveSession
import co.petrosantander.rutas.data.NotificationQueueItem
import co.petrosantander.rutas.data.ServiceMode
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.ui.UiHelpers.dp
import java.util.Locale

/**
 * Pantalla 4 (Administrador · Central / Despacho):
 *  - Pestaña "En vivo": mapa táctico LiveFleetMapView + lista en vivo con placa sin ciudad,
 *    último Lat/Lng, hora, distancia/ETA, alerta automática de demora y registro de motivo.
 *  - Pestaña "Cola / Crear": ingreso de nuevos servicios (Expreso/Colectivo), atención de
 *    cola web (sourceQueue == "web") y enlace oficial Release v1.0.0.
 *  - Pestaña "Avisos WA": cola manual con tarjetica y enlace (sin envío masivo automático).
 *  - Pestaña "Sesiones": revocación y reinicio de permiso GPS.
 */
class AdminDashboardActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var activeTab: String = "vivo" // "vivo" | "cola" | "avisos" | "sesiones"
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
                kicker = "CENTRAL / DESPACHO · EN VIVO",
                title = "Panel Administrador",
                subtitle = "Control flota, demoras y cola · ${getString(R.string.app_version_label)}",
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
        val openServices = services.filter {
            !it.archived && it.status != ServiceStatus.FINALIZADO && it.status != ServiceStatus.CANCELADO
        }
        val activeRuns = openServices.filter { it.isActiveRun }
        val delayedCount = activeRuns.count { ServiceRepository.assessDelayAndEta(it).isDelayed }
        val queue = ServiceRepository.getNotificationQueue(this)
        val sessions = ServiceRepository.getSessions(this)
        val pendingNotifs = queue.count { !it.isNotified }

        // Barra de 4 pestañas
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@AdminDashboardActivity, 12) }
        }
        listOf(
            "vivo" to "En vivo (${activeRuns.size})",
            "cola" to "Cola (${openServices.count { it.status == ServiceStatus.LIBRE }})",
            "avisos" to "WA ($pendingNotifs)",
            "sesiones" to "Sesiones (${sessions.count { it.active }})"
        ).forEachIndexed { idx, (key, label) ->
            val selected = activeTab == key
            val hasDelayBadge = key == "vivo" && delayedCount > 0 && !selected
            tabsRow.addView(
                UiHelpers.createActionButton(
                    context = this,
                    label = label,
                    bgColor = when {
                        selected -> ContextCompat.getColor(this, R.color.ps_navy)
                        hasDelayBadge -> ContextCompat.getColor(this, R.color.ps_danger_soft)
                        else -> Color.WHITE
                    },
                    textColor = when {
                        selected -> Color.WHITE
                        hasDelayBadge -> ContextCompat.getColor(this, R.color.ps_danger)
                        else -> ContextCompat.getColor(this, R.color.ps_navy)
                    },
                    strokeColor = when {
                        selected -> ContextCompat.getColor(this, R.color.ps_amber)
                        hasDelayBadge -> ContextCompat.getColor(this, R.color.ps_danger)
                        else -> ContextCompat.getColor(this, R.color.ps_border)
                    },
                    minHeightDp = 38
                ) {
                    activeTab = key
                    renderDashboard()
                }.apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(dp(this@AdminDashboardActivity, 4), dp(this@AdminDashboardActivity, 8), dp(this@AdminDashboardActivity, 4), dp(this@AdminDashboardActivity, 8))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < 3) marginEnd = dp(this@AdminDashboardActivity, 5)
                    }
                }
            )
        }
        contentContainer.addView(tabsRow)

        when (activeTab) {
            "cola" -> renderQueueAndCreateTab(openServices, services)
            "avisos" -> renderNotificationQueueTab(queue)
            "sesiones" -> renderSessionsTab(sessions)
            else -> renderLiveControlTab(openServices, activeRuns, delayedCount)
        }
    }

    private fun renderLiveControlTab(
        openServices: List<ServiceRecord>,
        activeRuns: List<ServiceRecord>,
        delayedCount: Int
    ) {
        val gpsLiveCount = activeRuns.count { it.hasGps }
        val webQueueCount = openServices.count { it.sourceQueue == "web" }

        val kpiRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@AdminDashboardActivity, 10) }
        }
        listOf(
            Triple(activeRuns.size.toString(), "Activos", R.color.ps_navy),
            Triple(gpsLiveCount.toString(), "GPS vivo", R.color.ps_teal),
            Triple(delayedCount.toString(), "Demoras", if (delayedCount > 0) R.color.ps_danger else R.color.ps_text_subtle),
            Triple(webQueueCount.toString(), "Cola web", R.color.ps_amber_dark)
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

        // Mapa táctico en vivo
        val mapView = LiveFleetMapView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(this@AdminDashboardActivity, 215)
            ).apply { bottomMargin = dp(this@AdminDashboardActivity, 10) }
            submitServices(openServices)
            onServiceSelected = { svc ->
                showDelayReasonDialog(svc)
            }
        }
        contentContainer.addView(mapView)

        val syncRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@AdminDashboardActivity, 8) }
            addView(
                UiHelpers.createActionButton(
                    context = this@AdminDashboardActivity,
                    label = "Sincronizar ahora",
                    bgColor = Color.WHITE,
                    textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                    strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_border),
                    minHeightDp = 40
                ) {
                    ServiceRepository.syncFromRemoteIfConfigured(this@AdminDashboardActivity) { ok ->
                        Toast.makeText(
                            this@AdminDashboardActivity,
                            if (ok) "Flota actualizada" else "Operando con datos locales",
                            Toast.LENGTH_SHORT
                        ).show()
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
                    label = "+ Crear servicio",
                    bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_teal),
                    textColor = Color.WHITE,
                    minHeightDp = 40
                ) {
                    showNewDispatchDialog()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
        }
        contentContainer.addView(syncRow)

        contentContainer.addView(
            UiHelpers.createSectionTitle(this, "Móviles activos en seguimiento (${openServices.size})")
        )
        if (openServices.isEmpty()) {
            contentContainer.addView(
                TextView(this).apply {
                    text = "No hay móviles activos en este momento."
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
            )
            return
        }

        openServices.sortedWith(
            compareByDescending<ServiceRecord> { ServiceRepository.assessDelayAndEta(it).isDelayed }
                .thenByDescending { it.isActiveRun }
        ).forEach { svc ->
            contentContainer.addView(buildLiveServiceCard(svc))
        }
    }

    private fun buildLiveServiceCard(svc: ServiceRecord): LinearLayout {
        val assessment = ServiceRepository.assessDelayAndEta(svc)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 14f, this@AdminDashboardActivity,
                ContextCompat.getColor(
                    this@AdminDashboardActivity,
                    if (assessment.isDelayed) R.color.ps_danger else R.color.ps_border_light
                ),
                if (assessment.isDelayed) 1.5f else 1f
            )
            setPadding(dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 13), dp(this@AdminDashboardActivity, 14), dp(this@AdminDashboardActivity, 13))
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
                                val srcBadge = if (svc.sourceQueue == "web") " · COLA WEB" else ""
                                text = "ID ${svc.servicioId} · ${svc.driverName}$srcBadge"
                                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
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

            // Coordenadas + hora + distancia / ETA
            addView(
                TextView(this@AdminDashboardActivity).apply {
                    val coordTxt = if (svc.hasGps) {
                        "Lat ${String.format(Locale.US, "%.4f", svc.lat)} · Lng ${String.format(Locale.US, "%.4f", svc.lng)}"
                    } else {
                        "Sin GPS activo"
                    }
                    text = "$coordTxt · Act. ${UiHelpers.formatTime(svc.gpsUpdatedAt.takeIf { it > 0L } ?: svc.updatedAt)}\n${UiHelpers.formatDistanceEta(assessment.distanceKm, assessment.etaMinutes)}"
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, dp(this@AdminDashboardActivity, 8), 0, dp(this@AdminDashboardActivity, 6))
                }
            )

            // Bandera automática / motivo de demora
            if (assessment.isDelayed) {
                addView(
                    UiHelpers.createDelayAlertBanner(
                        context = this@AdminDashboardActivity,
                        title = "ALERTA DEMORA · ${assessment.reasonLabel.uppercase(Locale.getDefault())}",
                        detail = if (svc.delayReportedAt > 0L) "Registrada ${UiHelpers.formatTime(svc.delayReportedAt)} · Toca para editar motivo" else "Toca para registrar motivo oficial"
                    ) {
                        showDelayReasonDialog(svc)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(this@AdminDashboardActivity, 8) }
                    }
                )
            }

            addView(
                UiHelpers.createRouteTimeline(this@AdminDashboardActivity, svc.origin, svc.destination).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@AdminDashboardActivity, 8) }
                }
            )

            val btns = LinearLayout(this@AdminDashboardActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(
                    UiHelpers.createActionButton(
                        context = this@AdminDashboardActivity,
                        label = "Motivo demora",
                        bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_danger_soft),
                        textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_danger),
                        strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_danger_border),
                        minHeightDp = 38
                    ) {
                        showDelayReasonDialog(svc)
                    }.apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(this@AdminDashboardActivity, 5)
                        }
                    }
                )
                addView(
                    UiHelpers.createActionButton(
                        context = this@AdminDashboardActivity,
                        label = "Reasignar",
                        bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_amber),
                        textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                        minHeightDp = 38
                    ) {
                        showReassignDialog(svc)
                    }.apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(this@AdminDashboardActivity, 5)
                        }
                    }
                )
                addView(
                    UiHelpers.createActionButton(
                        context = this@AdminDashboardActivity,
                        label = "Maps",
                        bgColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                        textColor = Color.WHITE,
                        minHeightDp = 38
                    ) {
                        if (svc.hasGps) {
                            UiHelpers.openMapsCoords(this@AdminDashboardActivity, svc.lat!!, svc.lng!!)
                        } else {
                            UiHelpers.openMapsQuery(this@AdminDashboardActivity, svc.origin)
                        }
                    }.apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f)
                    }
                )
            }
            addView(btns)
        }
    }

    private fun renderQueueAndCreateTab(
        openServices: List<ServiceRecord>,
        allServices: List<ServiceRecord>
    ) {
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

        contentContainer.addView(
            UiHelpers.createActionButton(
                context = this,
                label = "+ Ingresar nuevo servicio a cola",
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

        val queued = openServices.filter { it.status == ServiceStatus.LIBRE || it.sourceQueue == "web" }
        contentContainer.addView(UiHelpers.createSectionTitle(this, "Servicios en cola / origen web (${queued.size})"))
        if (queued.isEmpty()) {
            contentContainer.addView(
                TextView(this).apply {
                    text = "Sin servicios pendientes en cola."
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
            )
        } else {
            queued.forEach { svc -> contentContainer.addView(buildLiveServiceCard(svc)) }
        }

        val archivedCount = allServices.count { it.archived || it.status == ServiceStatus.FINALIZADO }
        contentContainer.addView(
            TextView(this).apply {
                text = "Servicios cerrados / archivados: $archivedCount"
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_text_subtle))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(this@AdminDashboardActivity, 4), dp(this@AdminDashboardActivity, 12), 0, 0)
            }
        )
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

                val top = LinearLayout(this@AdminDashboardActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(UiHelpers.createCompactPlateBadge(this@AdminDashboardActivity, item.plate, item.vehicleType))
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
                            if (UiHelpers.openWhatsApp(this@AdminDashboardActivity, item.recipientPhone, "")) {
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
                            label = "Frase del día",
                            bgColor = Color.WHITE,
                            textColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_navy),
                            strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.ps_border),
                            minHeightDp = 40
                        ) {
                            val phrase = ServiceRepository.getDailyFooterPhrase()
                            UiHelpers.copyToClipboard(
                                this@AdminDashboardActivity,
                                "Frase del día",
                                phrase,
                                phrase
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

    private fun renderSessionsTab(sessions: List<ActiveSession>) {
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

    private fun showDelayReasonDialog(svc: ServiceRecord) {
        val options = (ServiceRepository.DELAY_REASONS + "Despejar alerta / sin demora").toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Motivo de demora · ${svc.plate}")
            .setItems(options) { _, which ->
                val chosen = if (which == options.lastIndex) "" else options[which]
                ServiceRepository.reportDelayReason(this, svc.servicioId, chosen)
                Toast.makeText(
                    this,
                    if (chosen.isBlank()) "Alerta despejada" else "Demora guardada: $chosen",
                    Toast.LENGTH_SHORT
                ).show()
                renderDashboard()
            }
            .setNegativeButton("Cerrar", null)
            .show()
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
        val colectivoCheck = CheckBox(this).apply { text = "Servicio colectivo (varias paradas)" }
        val queueCheck = CheckBox(this).apply {
            text = "Dejar en bandeja «Disponible» para que el conductor lo tome"
            isChecked = true
        }
        listOf(
            plateEdit, driverEdit, driverPhoneEdit, paxEdit, paxPhoneEdit,
            originEdit, destEdit, timeEdit, colectivoCheck, queueCheck
        ).forEach { layout.addView(it) }

        AlertDialog.Builder(this)
            .setTitle("Crear servicio / montar en cola")
            .setView(layout)
            .setPositiveButton("Guardar") { _, _ ->
                val rawPlate = plateEdit.text.toString().uppercase()
                val created = ServiceRepository.createQuickDispatch(
                    context = this,
                    plate = rawPlate,
                    type = if (rawPlate.startsWith("W")) "taxi" else "camioneta",
                    mode = if (colectivoCheck.isChecked) ServiceMode.COLECTIVO else ServiceMode.EXPRESO,
                    driverName = driverEdit.text.toString(),
                    driverPhone = driverPhoneEdit.text.toString(),
                    passengerName = paxEdit.text.toString(),
                    passengerPhone = paxPhoneEdit.text.toString(),
                    origin = originEdit.text.toString(),
                    destination = destEdit.text.toString(),
                    pickupTime = timeEdit.text.toString(),
                    anchorTag = "Base Payol (Sabana de Torres)",
                    sendToQueueOnly = queueCheck.isChecked,
                    sourceQueue = "central"
                )
                Toast.makeText(this, "Servicio ${created.servicioId} creado", Toast.LENGTH_SHORT).show()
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
