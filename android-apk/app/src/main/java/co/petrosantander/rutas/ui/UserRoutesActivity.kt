package co.petrosantander.rutas.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ServiceMode
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.ServiceStatus
import co.petrosantander.rutas.ui.UiHelpers.dp

/**
 * Pantalla 2 (Usuario / Ingeniero):
 * - "Mis rutas del día" con filtro Expreso / Colectivo (hasta 3 pasajeros).
 * - Placa compacta sin ciudad, estado en tiempo real, botón Llamar a conductor
 *   y acceso directo a ubicación en Maps o detalle en vivo.
 */
class UserRoutesActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var userQuery: String = ""
    private var userName: String = "Usuario"
    private var userArea: String = ""
    private var activeFilter: String = "todas" // "todas" | "expreso" | "colectivo"

    private lateinit var contentContainer: LinearLayout

    private val pollTask = object : Runnable {
        override fun run() {
            renderRoutes()
            handler.postDelayed(this, 6000L)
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
                kicker = "MIS RUTAS DEL DÍA",
                title = userName,
                subtitle = userArea.ifBlank { "Acceso solo lectura · ${ServiceRepository.normalizePhoneLocal(userQuery)}" },
                rightView = exitBtn,
                showBackArrow = true,
                onBackClick = { finish() }
            )
        )

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 14), dp(this@UserRoutesActivity, 16), dp(this@UserRoutesActivity, 28))
        }
        root.addView(contentContainer)
        scroll.addView(root)
        setContentView(scroll)

        // Consultar SYNC_BASE_URL en segundo plano si está configurada
        ServiceRepository.syncFromRemoteIfConfigured(this) { updated ->
            if (updated && !isFinishing) renderRoutes()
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

    private fun renderRoutes() {
        contentContainer.removeAllViews()
        val allUserRoutes = ServiceRepository.findServicesForUser(this, userQuery)
        val filtered = when (activeFilter) {
            "expreso" -> allUserRoutes.filter { it.serviceMode == ServiceMode.EXPRESO }
            "colectivo" -> allUserRoutes.filter { it.serviceMode == ServiceMode.COLECTIVO }
            else -> allUserRoutes
        }

        // KPIs rápidos
        val kpiRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@UserRoutesActivity, 12) }
        }
        val activeCount = allUserRoutes.count {
            it.status == ServiceStatus.EN_CAMINO ||
                it.status == ServiceStatus.EN_EL_PUNTO ||
                it.status == ServiceStatus.EN_RUTA
        }
        val colectivoCount = allUserRoutes.count { it.serviceMode == ServiceMode.COLECTIVO }

        listOf(
            Triple(allUserRoutes.size.toString(), "Asignadas", R.color.ps_navy),
            Triple(activeCount.toString(), "En curso", R.color.ps_teal),
            Triple(colectivoCount.toString(), "Colectivo", R.color.ps_indigo_text)
        ).forEachIndexed { idx, (value, label, colorRes) ->
            kpiRow.addView(
                UiHelpers.createMetricTile(this, value, label, ContextCompat.getColor(this, colorRes)).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < 2) marginEnd = dp(this@UserRoutesActivity, 8)
                    }
                }
            )
        }
        contentContainer.addView(kpiRow)

        // Tabs de filtro
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@UserRoutesActivity, 12) }
        }
        listOf(
            "todas" to "Todas (${allUserRoutes.size})",
            "expreso" to "Expreso",
            "colectivo" to "Colectivo"
        ).forEachIndexed { idx, (key, label) ->
            val selected = activeFilter == key
            filterRow.addView(
                UiHelpers.createActionButton(
                    context = this,
                    label = label,
                    bgColor = if (selected) ContextCompat.getColor(this, R.color.ps_navy) else Color.WHITE,
                    textColor = if (selected) Color.WHITE else ContextCompat.getColor(this, R.color.ps_navy),
                    strokeColor = if (selected) ContextCompat.getColor(this, R.color.ps_amber) else ContextCompat.getColor(this, R.color.ps_border),
                    minHeightDp = 38
                ) {
                    activeFilter = key
                    renderRoutes()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < 2) marginEnd = dp(this@UserRoutesActivity, 6)
                    }
                }
            )
        }
        contentContainer.addView(filterRow)

        if (filtered.isEmpty()) {
            contentContainer.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = UiHelpers.roundedBg(
                        Color.WHITE, 14f, this@UserRoutesActivity,
                        ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_border_light), 1f
                    )
                    setPadding(dp(this@UserRoutesActivity, 20), dp(this@UserRoutesActivity, 28), dp(this@UserRoutesActivity, 20), dp(this@UserRoutesActivity, 28))
                    addView(
                        TextView(this@UserRoutesActivity).apply {
                            text = "Sin rutas en esta categoría"
                            setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        }
                    )
                    addView(
                        TextView(this@UserRoutesActivity).apply {
                            text = "Cambia el filtro o espera la próxima asignación de Central."
                            setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_muted))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setPadding(0, dp(this@UserRoutesActivity, 4), 0, 0)
                        }
                    )
                }
            )
            return
        }

        filtered.forEach { svc ->
            contentContainer.addView(buildRouteCard(svc))
        }
    }

    private fun buildRouteCard(svc: ServiceRecord): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 16f, this@UserRoutesActivity,
                ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_border_light), 1f
            )
            elevation = dp(this@UserRoutesActivity, 2).toFloat()
            setPadding(dp(this@UserRoutesActivity, 14), dp(this@UserRoutesActivity, 14), dp(this@UserRoutesActivity, 14), dp(this@UserRoutesActivity, 14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@UserRoutesActivity, 12) }

            // Cabecera: modalidad + estado + placa compacta sin ciudad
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
                                addView(
                                    UiHelpers.createModePill(
                                        this@UserRoutesActivity,
                                        svc.serviceMode,
                                        svc.effectivePassengers.size
                                    )
                                )
                                addView(
                                    UiHelpers.createStatusPill(this@UserRoutesActivity, svc.status).apply {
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
                                text = "Hora ${svc.pickupTime} · ID ${svc.servicioId}"
                                setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                setPadding(0, dp(this@UserRoutesActivity, 4), 0, 0)
                            }
                        )
                    }
                )
                addView(UiHelpers.createCompactPlateBadge(this@UserRoutesActivity, svc.plate, svc.type))
            }
            addView(top)

            if (svc.anchorTag.isNotBlank()) {
                addView(
                    UiHelpers.createAnchorChip(this@UserRoutesActivity, svc.anchorTag).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(this@UserRoutesActivity, 8) }
                    }
                )
            }

            // Línea de tiempo Recoger -> Destino
            addView(
                UiHelpers.createRouteTimeline(this@UserRoutesActivity, svc.origin, svc.destination).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(this@UserRoutesActivity, 10) }
                }
            )

            // Resumen de pasajeros si es colectivo
            if (svc.serviceMode == ServiceMode.COLECTIVO) {
                val names = svc.effectivePassengers.joinToString(" · ") { it.name.trim() }
                addView(
                    TextView(this@UserRoutesActivity).apply {
                        text = "Pasajeros (${svc.effectivePassengers.size}/3): $names"
                        setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_indigo_text))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setPadding(0, dp(this@UserRoutesActivity, 8), 0, 0)
                    }
                )
            }

            // Conductor + enlace directo tel:
            val driverRow = LinearLayout(this@UserRoutesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@UserRoutesActivity, 10) }
                addView(
                    TextView(this@UserRoutesActivity).apply {
                        text = "Conductor: ${svc.driverName.ifBlank { "Por asignar" }}"
                        setTextColor(ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
                addView(UiHelpers.createPhoneLinkChip(this@UserRoutesActivity, svc.driverPhone))
            }
            addView(driverRow)

            // Acciones: Maps + Seguimiento en vivo
            val actions = LinearLayout(this@UserRoutesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@UserRoutesActivity, 10) }
                addView(
                    UiHelpers.createActionButton(
                        context = this@UserRoutesActivity,
                        label = if (svc.hasGps) "Ubicación en vivo" else "Ver punto en Maps",
                        bgColor = ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal_soft),
                        textColor = ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal_text),
                        strokeColor = ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_teal_border),
                        minHeightDp = 42
                    ) {
                        if (svc.hasGps) {
                            UiHelpers.openMapsCoords(this@UserRoutesActivity, svc.lat!!, svc.lng!!)
                        } else {
                            UiHelpers.openMapsQuery(this@UserRoutesActivity, svc.origin)
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(this@UserRoutesActivity, 6)
                        }
                    }
                )
                addView(
                    UiHelpers.createActionButton(
                        context = this@UserRoutesActivity,
                        label = "Detalle y estado",
                        bgColor = ContextCompat.getColor(this@UserRoutesActivity, R.color.ps_navy),
                        textColor = Color.WHITE,
                        minHeightDp = 42
                    ) {
                        startActivity(
                            Intent(this@UserRoutesActivity, UserTrackingActivity::class.java)
                                .putExtra(UserTrackingActivity.EXTRA_SERVICIO_ID, svc.servicioId)
                        )
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
            }
            addView(actions)
        }
    }

    companion object {
        const val EXTRA_USER_QUERY = "extra_user_query"
        const val EXTRA_USER_NAME = "extra_user_name"
        const val EXTRA_USER_AREA = "extra_user_area"
    }
}
