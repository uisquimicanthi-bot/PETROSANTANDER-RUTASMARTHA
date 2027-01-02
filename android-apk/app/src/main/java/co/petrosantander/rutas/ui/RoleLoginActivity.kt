package co.petrosantander.rutas.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ServiceRecord
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.UserRole
import co.petrosantander.rutas.ui.UiHelpers.dp

/**
 * Pantalla 1: Banner corporativo de entrada con el escudo oficial
 * PETROSANTANDER-RUTAS / ARRIVESAFE y los 3 accesos claros:
 *  - INGRESO CONDUCTORES
 *  - INGRESO USUARIOS
 *  - INGRESO ADMINISTRADOR (Central / Despacho)
 *
 * Al seleccionar un rol se abre un formulario limpio de login ligero
 * con botón para volver al banner principal.
 */
class RoleLoginActivity : AppCompatActivity() {

    private var activeFormRole: UserRole? = null
    private var selectedDriverServicioId: String = ""
    private var pendingDriverServicioId: String = ""
    private var pendingDriverName: String = ""
    private var pendingDriverId: String = ""
    private var pendingDriverPlate: String = ""
    private var pendingDriverLaunchAfterResume: Boolean = false
    private var pendingDegradedNote: String = ""
    private var isLaunchingDriver: Boolean = false
    private var isResumedNow: Boolean = false

    private lateinit var rootContainer: LinearLayout
    private var errorText: TextView? = null

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasAnyLoc = fine || coarse
        val hasBgLoc = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

        ServiceRepository.setDriverGpsAuthorized(this, hasAnyLoc)

        pendingDegradedNote = when {
            !hasAnyLoc -> "Ubicación no concedida: entrando en modo degradado. Actívala en Ajustes cuando desees."
            !hasBgLoc -> "Falta 'Permitir todo el tiempo' para rastreo con pantalla apagada. Puedes ajustarlo desde la tarjeta."
            else -> ""
        }

        if (pendingDegradedNote.isNotEmpty()) {
            Toast.makeText(this, pendingDegradedNote, Toast.LENGTH_LONG).show()
        }

        // Nunca hacer finish()/onBackPressed() al volver del diálogo de permisos.
        // Diferir la transición para asegurar que el Activity esté en primer plano (evita rebote en Android 12/14+).
        val sId = pendingDriverServicioId
        val dName = pendingDriverName
        val dId = pendingDriverId
        val dPlate = pendingDriverPlate
        val note = pendingDegradedNote
        if (dId.isNotBlank() || dPlate.isNotBlank() || sId.isNotBlank()) {
            if (isResumedNow) {
                window?.decorView?.post {
                    if (!isFinishing && !isDestroyed) {
                        launchDriver(sId, dName, dId, dPlate, note)
                    }
                }
            } else {
                pendingDriverLaunchAfterResume = true
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Sincronización silenciosa si SYNC_BASE_URL está configurada (respaldo offline inmediato)
        ServiceRepository.syncFromRemoteIfConfigured(this)

        val incomingData = intent?.data
        if (incomingData != null) {
            val rawSegment = incomingData.lastPathSegment?.trim().orEmpty()
            val isCleanBase = incomingData.host.equals("uisquimicanthi-bot.github.io", ignoreCase = true) &&
                (rawSegment.isEmpty() || rawSegment.equals("PETROSANTANDER-RUTASMARTHA", ignoreCase = true))
            val found = if (isCleanBase) {
                ServiceRepository.findLastOrActiveService(this)
            } else if (rawSegment.isNotEmpty()) {
                ServiceRepository.findServiceByIdOrPlate(this, rawSegment)
            } else {
                null
            }
            if (found != null) {
                ServiceRepository.saveLastLogin(this, UserRole.USUARIO, found.servicioId, "Enlace directo", found.servicioId)
                startActivity(
                    Intent(this, UserTrackingActivity::class.java)
                        .putExtra(UserTrackingActivity.EXTRA_SERVICIO_ID, found.servicioId)
                )
            }
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_bg))
            isFillViewport = true
        }
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(rootContainer)
        setContentView(scroll)

        selectedDriverServicioId = savedInstanceState?.getString(STATE_SELECTED_SERVICE).orEmpty()
        pendingDriverServicioId = savedInstanceState?.getString(STATE_PENDING_SERVICE).orEmpty()
        pendingDriverName = savedInstanceState?.getString(STATE_PENDING_NAME).orEmpty()
        pendingDriverId = savedInstanceState?.getString(STATE_PENDING_ID).orEmpty()
        pendingDriverPlate = savedInstanceState?.getString(STATE_PENDING_PLATE).orEmpty()
        pendingDriverLaunchAfterResume = savedInstanceState?.getBoolean(STATE_PENDING_LAUNCH, false) ?: false
        pendingDegradedNote = savedInstanceState?.getString(STATE_PENDING_NOTE).orEmpty()
        val savedRoleName = savedInstanceState?.getString(STATE_ACTIVE_ROLE).orEmpty()
        if (savedRoleName.isNotEmpty()) {
            activeFormRole = runCatching { UserRole.valueOf(savedRoleName) }.getOrNull()
        }
        renderScreen()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ACTIVE_ROLE, activeFormRole?.name.orEmpty())
        outState.putString(STATE_SELECTED_SERVICE, selectedDriverServicioId)
        outState.putString(STATE_PENDING_SERVICE, pendingDriverServicioId)
        outState.putString(STATE_PENDING_NAME, pendingDriverName)
        outState.putString(STATE_PENDING_ID, pendingDriverId)
        outState.putString(STATE_PENDING_PLATE, pendingDriverPlate)
        outState.putBoolean(STATE_PENDING_LAUNCH, pendingDriverLaunchAfterResume)
        outState.putString(STATE_PENDING_NOTE, pendingDegradedNote)
    }

    override fun onResume() {
        super.onResume()
        isResumedNow = true
        isLaunchingDriver = false
        if (pendingDriverLaunchAfterResume) {
            pendingDriverLaunchAfterResume = false
            val sId = pendingDriverServicioId
            val dName = pendingDriverName
            val dId = pendingDriverId
            val dPlate = pendingDriverPlate
            val note = pendingDegradedNote
            window?.decorView?.post {
                if (!isFinishing && !isDestroyed) {
                    launchDriver(sId, dName, dId, dPlate, note)
                }
            }
        }
    }

    override fun onPause() {
        isResumedNow = false
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (activeFormRole != null) {
            activeFormRole = null
            renderScreen()
        } else {
            super.onBackPressed()
        }
    }

    private fun renderScreen() {
        rootContainer.removeAllViews()
        val role = activeFormRole
        if (role == null) {
            renderRoleBanner()
        } else {
            renderRoleLoginForm(role)
        }
    }

    private fun renderRoleBanner() {
        val navy = ContextCompat.getColor(this, R.color.ps_navy)
        val amber = ContextCompat.getColor(this, R.color.ps_amber)
        val amberDark = ContextCompat.getColor(this, R.color.ps_amber_dark)
        val teal = ContextCompat.getColor(this, R.color.ps_teal)

        // Banner corporativo superior con escudo oficial
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundResource(R.drawable.bg_header_gradient)
            setPadding(dp(this@RoleLoginActivity, 20), dp(this@RoleLoginActivity, 26), dp(this@RoleLoginActivity, 20), dp(this@RoleLoginActivity, 24))

            addView(
                ImageView(this@RoleLoginActivity).apply {
                    setImageResource(R.drawable.img_petrosantander_shield)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = "Escudo PETROSANTANDER-RUTAS / ARRIVESAFE"
                    layoutParams = LinearLayout.LayoutParams(dp(this@RoleLoginActivity, 108), dp(this@RoleLoginActivity, 108)).apply {
                        bottomMargin = dp(this@RoleLoginActivity, 12)
                    }
                }
            )
            addView(
                TextView(this@RoleLoginActivity).apply {
                    text = getString(R.string.app_brand_kicker)
                    setTextColor(amber)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = 0.1f
                    gravity = Gravity.CENTER
                }
            )
            addView(
                TextView(this@RoleLoginActivity).apply {
                    text = "PETROSANTANDER-RUTAS"
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = 0.03f
                    gravity = Gravity.CENTER
                    setPadding(0, dp(this@RoleLoginActivity, 4), 0, dp(this@RoleLoginActivity, 4))
                }
            )
            addView(
                TextView(this@RoleLoginActivity).apply {
                    text = "CONTROL DE FLOTA & RUTAS · INDIVIDUAL Y COLECTIVO"
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    gravity = Gravity.CENTER
                }
            )

            // Chips de versión y estado de sincronización
            val metaRow = LinearLayout(this@RoleLoginActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(this@RoleLoginActivity, 14) }

                addView(
                    TextView(this@RoleLoginActivity).apply {
                        text = getString(R.string.app_version_label)
                        setTextColor(navy)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        background = UiHelpers.roundedBg(amber, 8f, this@RoleLoginActivity)
                        setPadding(dp(this@RoleLoginActivity, 10), dp(this@RoleLoginActivity, 4), dp(this@RoleLoginActivity, 10), dp(this@RoleLoginActivity, 4))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(this@RoleLoginActivity, 8) }
                    }
                )
                val syncActive = ServiceRepository.isRemoteSyncConfigured()
                addView(
                    TextView(this@RoleLoginActivity).apply {
                        text = if (syncActive) "SYNC_BASE_URL activo" else "Respaldo offline activo"
                        setTextColor(Color.parseColor("#E2E8F0"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        background = UiHelpers.roundedBg(
                            Color.parseColor("#22FFFFFF"), 8f, this@RoleLoginActivity,
                            Color.parseColor("#44FFFFFF"), 1f
                        )
                        setPadding(dp(this@RoleLoginActivity, 10), dp(this@RoleLoginActivity, 4), dp(this@RoleLoginActivity, 10), dp(this@RoleLoginActivity, 4))
                    }
                )
            }
            addView(metaRow)
        }
        rootContainer.addView(hero)

        // Franja ámbar corporativa
        rootContainer.addView(
            View(this).apply {
                setBackgroundColor(amber)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(this@RoleLoginActivity, 4)
                )
            }
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 28))
        }

        body.addView(UiHelpers.createSectionTitle(this, "Selecciona tu módulo de ingreso"))

        // 3 accesos claros requeridos
        body.addView(
            UiHelpers.createRoleBannerCard(
                context = this,
                title = "INGRESO CONDUCTORES",
                badgeLabel = "GPS persistente y control de ruta",
                subtitle = "Cédula o código + PIN de turno y móvil activo",
                iconRes = R.drawable.ic_truck,
                accentColor = amberDark,
                iconBgColor = ContextCompat.getColor(this, R.color.ps_amber_soft)
            ) {
                activeFormRole = UserRole.CONDUCTOR
                renderScreen()
            }
        )

        body.addView(
            UiHelpers.createRoleBannerCard(
                context = this,
                title = "INGRESO USUARIOS",
                badgeLabel = "Ingenieros / Pasajeros · Sin fricción",
                subtitle = "Mis rutas del día, placa, estado y llamada directa",
                iconRes = R.drawable.ic_users,
                accentColor = teal,
                iconBgColor = ContextCompat.getColor(this, R.color.ps_teal_soft)
            ) {
                activeFormRole = UserRole.USUARIO
                renderScreen()
            }
        )

        body.addView(
            UiHelpers.createRoleBannerCard(
                context = this,
                title = "INGRESO ADMINISTRADOR",
                badgeLabel = "Central / Despacho",
                subtitle = "Resumen, cola de avisos WA, sesiones y enlace APK",
                iconRes = R.drawable.ic_shield_lock,
                accentColor = navy,
                iconBgColor = ContextCompat.getColor(this, R.color.ps_navy_soft)
            ) {
                activeFormRole = UserRole.ADMIN
                renderScreen()
            }
        )

        // Vista previa corporativa de flota activa (placas compactas sin ciudad)
        body.addView(UiHelpers.createSectionTitle(this, "Flota habilitada (placas sin ciudad)"))
        val fleetCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 14f, this@RoleLoginActivity,
                ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_border_light), 1f
            )
            setPadding(dp(this@RoleLoginActivity, 14), dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 14), dp(this@RoleLoginActivity, 12))

            val platesRow = LinearLayout(this@RoleLoginActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                listOf(
                    "TTX-381" to "camioneta",
                    "TPZ-518" to "camioneta",
                    "WLU-421" to "taxi"
                ).forEachIndexed { idx, (plate, type) ->
                    addView(
                        UiHelpers.createCompactPlateBadge(this@RoleLoginActivity, plate, type).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                if (idx < 2) marginEnd = dp(this@RoleLoginActivity, 8)
                            }
                        }
                    )
                }
            }
            addView(platesRow)

            addView(
                TextView(this@RoleLoginActivity).apply {
                    text = "Anclas oficiales: Base Payoa (Sabana de Torres) · Lunes · C.C. Cañaveral · Viernes · Bahía Bomberos"
                    setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_muted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, dp(this@RoleLoginActivity, 10), 0, 0)
                }
            )
        }
        body.addView(fleetCard)

        rootContainer.addView(body)
    }

    private fun renderRoleLoginForm(role: UserRole) {
        val headerTitle = when (role) {
            UserRole.CONDUCTOR -> "Ingreso Conductores"
            UserRole.USUARIO -> "Ingreso Usuarios"
            UserRole.ADMIN -> "Central / Despacho"
        }
        val headerKicker = when (role) {
            UserRole.CONDUCTOR -> "OPERACIÓN DE MÓVIL"
            UserRole.USUARIO -> "INGENIEROS Y PASAJEROS"
            UserRole.ADMIN -> "ADMINISTRADOR PROTEGIDO"
        }

        rootContainer.addView(
            UiHelpers.createCorporateHeader(
                context = this,
                kicker = headerKicker,
                title = headerTitle,
                subtitle = "PETROSANTANDER-RUTAS · ${getString(R.string.app_version_label)}",
                showBackArrow = true,
                onBackClick = {
                    activeFormRole = null
                    renderScreen()
                }
            )
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 28))
        }

        val formCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                Color.WHITE, 16f, this@RoleLoginActivity,
                ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_border_light), 1f
            )
            elevation = dp(this@RoleLoginActivity, 2).toFloat()
            setPadding(dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 18))
        }

        errorText = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_danger))
            background = UiHelpers.roundedBg(
                ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_danger_soft), 8f,
                this@RoleLoginActivity,
                ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_danger_border), 1f
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setPadding(dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 9), dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 9))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@RoleLoginActivity, 10) }
        }

        when (role) {
            UserRole.CONDUCTOR -> buildDriverForm(formCard, body)
            UserRole.USUARIO -> buildUserForm(formCard, body)
            UserRole.ADMIN -> buildAdminForm(formCard, body)
        }

        body.addView(formCard)
        rootContainer.addView(body)
    }

    private fun buildDriverForm(formCard: LinearLayout, outerBody: LinearLayout) {
        val services = ServiceRepository.getAllServices(this)
        if (services.none { it.servicioId == selectedDriverServicioId }) {
            selectedDriverServicioId = services.firstOrNull()?.servicioId.orEmpty()
        }

        formCard.addView(
            TextView(this).apply {
                text = "Accede con tu cédula o código asignado y selecciona el móvil activo para habilitar estados y GPS persistente."
                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_muted))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, dp(this@RoleLoginActivity, 8))
            }
        )

        formCard.addView(UiHelpers.createInputLabel(this, "Cédula o código de conductor"))
        val idInput = UiHelpers.createStyledInput(
            this, "Ej: 1098401122 o M-101",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        ).apply {
            setText(ServiceRepository.getLastDriverId(this@RoleLoginActivity).ifEmpty { "M-101" })
        }
        formCard.addView(idInput)

        formCard.addView(UiHelpers.createInputLabel(this, "Clave / PIN de turno"))
        val pinInput = UiHelpers.createStyledInput(
            this, "PIN de 4 dígitos (ej: 1010)",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        )
        formCard.addView(pinInput)

        formCard.addView(UiHelpers.createInputLabel(this, "Móvil / Placa activa"))
        val plateChipsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@RoleLoginActivity, 10) }
        }
        formCard.addView(plateChipsContainer)

        fun refreshPlateChoices() {
            plateChipsContainer.removeAllViews()
            services.take(4).forEach { svc: ServiceRecord ->
                val active = svc.servicioId == selectedDriverServicioId
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiHelpers.roundedBg(
                        if (active) ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_amber_soft) else Color.WHITE,
                        10f, this@RoleLoginActivity,
                        if (active) ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_amber_dark) else ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_border_light),
                        if (active) 2f else 1f
                    )
                    setPadding(dp(this@RoleLoginActivity, 10), dp(this@RoleLoginActivity, 9), dp(this@RoleLoginActivity, 10), dp(this@RoleLoginActivity, 9))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(this@RoleLoginActivity, 6) }
                    setOnClickListener {
                        selectedDriverServicioId = svc.servicioId
                        refreshPlateChoices()
                    }
                    addView(UiHelpers.createCompactPlateBadge(this@RoleLoginActivity, svc.plate, svc.type))
                    addView(
                        LinearLayout(this@RoleLoginActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginStart = dp(this@RoleLoginActivity, 10)
                            }
                            addView(
                                TextView(this@RoleLoginActivity).apply {
                                    text = "${svc.vehicleCode.ifBlank { svc.servicioId }} · ${svc.destination}"
                                    setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_navy))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                                    maxLines = 1
                                }
                            )
                            addView(
                                TextView(this@RoleLoginActivity).apply {
                                    text = "${svc.driverName} · ${svc.serviceMode.label}"
                                    setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_muted))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                }
                            )
                        }
                    )
                }
                plateChipsContainer.addView(row)
            }
        }
        refreshPlateChoices()

        val gpsOk = ServiceRepository.isDriverGpsAuthorized(this) && hasLocationPermission()
        formCard.addView(
            TextView(this).apply {
                text = if (gpsOk) {
                    "GPS persistente ya autorizado en este equipo."
                } else {
                    "Al ingresar se solicitará permiso de GPS en segundo plano una sola vez."
                }
                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_teal_text))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setPadding(0, dp(this@RoleLoginActivity, 2), 0, dp(this@RoleLoginActivity, 10))
            }
        )

        formCard.addView(errorText)
        formCard.addView(
            UiHelpers.createActionButton(
                context = this,
                label = "Iniciar turno y activar ruta",
                bgColor = ContextCompat.getColor(this, R.color.ps_navy),
                textColor = Color.WHITE,
                minHeightDp = 48
            ) {
                val (account, err) = ServiceRepository.authenticateDriver(
                    this,
                    idInput.text.toString(),
                    pinInput.text.toString(),
                    selectedDriverServicioId
                )
                if (account == null) {
                    showError(err ?: "No se pudo iniciar sesión.")
                    return@createActionButton
                }
                pendingDriverServicioId = account.servicioId
                pendingDriverName = account.name
                pendingDriverId = account.code.ifBlank { account.idNumber }
                pendingDriverPlate = account.assignedPlate
                if (ServiceRepository.isDriverGpsAuthorized(this) && hasLocationPermission()) {
                    launchDriver(pendingDriverServicioId, pendingDriverName, pendingDriverId, pendingDriverPlate)
                } else {
                    val perms = mutableListOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        perms.add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    locationPermissionLauncher.launch(perms.toTypedArray())
                }
            }
        )

        // Atajos de prueba offline
        outerBody.addView(UiHelpers.createSectionTitle(this, "Turnos de prueba (toca para completar)"))
        val demoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ServiceRepository.getDriverAccounts().forEachIndexed { idx, d ->
            demoRow.addView(
                UiHelpers.createActionButton(
                    context = this,
                    label = "${d.code}\n${d.assignedPlate}",
                    bgColor = Color.WHITE,
                    textColor = ContextCompat.getColor(this, R.color.ps_navy),
                    strokeColor = ContextCompat.getColor(this, R.color.ps_border),
                    minHeightDp = 44
                ) {
                    idInput.setText(d.code)
                    pinInput.setText(d.pin)
                    selectedDriverServicioId = d.servicioId
                    refreshPlateChoices()
                    errorText?.visibility = View.GONE
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < 2) marginEnd = dp(this@RoleLoginActivity, 6)
                    }
                }
            )
        }
        outerBody.addView(demoRow)
    }

    private fun buildUserForm(formCard: LinearLayout, outerBody: LinearLayout) {
        formCard.addView(
            TextView(this).apply {
                text = "Acceso rápido sin fricción: ingresa tu cédula o celular (con o sin prefijo +57) para ver únicamente tus rutas asignadas."
                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_muted))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, dp(this@RoleLoginActivity, 8))
            }
        )

        formCard.addView(UiHelpers.createInputLabel(this, "Cédula o número de celular"))
        val idOrPhoneInput = UiHelpers.createStyledInput(
            this, "Ej: 3105559012 o +57 3105559012",
            InputType.TYPE_CLASS_TEXT
        ).apply {
            setText(ServiceRepository.getLastUserQuery(this@RoleLoginActivity))
        }
        formCard.addView(idOrPhoneInput)

        formCard.addView(UiHelpers.createInputLabel(this, "Clave corta / PIN de verificación (opcional)"))
        val optionalPinInput = UiHelpers.createStyledInput(
            this, "Opcional · 4 dígitos",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        )
        formCard.addView(optionalPinInput)

        formCard.addView(errorText)
        formCard.addView(
            UiHelpers.createActionButton(
                context = this,
                label = "Ver mis rutas del día",
                bgColor = ContextCompat.getColor(this, R.color.ps_teal),
                textColor = Color.WHITE,
                minHeightDp = 48
            ) {
                val (account, activeOne, err) = ServiceRepository.authenticateUser(
                    this,
                    idOrPhoneInput.text.toString(),
                    optionalPinInput.text.toString()
                )
                if (account == null) {
                    showError(err ?: "No se pudo validar tu perfil.")
                    return@createActionButton
                }
                val identifier = idOrPhoneInput.text.toString().trim()
                ServiceRepository.saveLastLogin(
                    context = this,
                    role = UserRole.USUARIO,
                    servicioId = activeOne?.servicioId.orEmpty().ifBlank { "SIN-ACTIVO" },
                    actorName = account.name,
                    identifier = identifier
                )
                ServiceRepository.syncFromRemoteIfConfigured(this)
                startActivity(
                    Intent(this, UserRoutesActivity::class.java)
                        .putExtra(UserRoutesActivity.EXTRA_USER_QUERY, identifier)
                        .putExtra(UserRoutesActivity.EXTRA_USER_NAME, account.name)
                        .putExtra(UserRoutesActivity.EXTRA_USER_AREA, account.roleOrArea)
                )
            }
        )

        outerBody.addView(UiHelpers.createSectionTitle(this, "Perfiles de prueba (toca para completar)"))
        ServiceRepository.getUserAccounts().forEach { u ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiHelpers.roundedBg(
                    Color.WHITE, 11f, this@RoleLoginActivity,
                    ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_border_light), 1f
                )
                setPadding(dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 10), dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@RoleLoginActivity, 6) }
                setOnClickListener {
                    idOrPhoneInput.setText(u.phone)
                    optionalPinInput.setText("")
                    errorText?.visibility = View.GONE
                }
                addView(
                    LinearLayout(this@RoleLoginActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            TextView(this@RoleLoginActivity).apply {
                                text = u.name
                                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_navy))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            }
                        )
                        addView(
                            TextView(this@RoleLoginActivity).apply {
                                text = "CC ${u.idNumber} · Cel ${u.phone}"
                                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_muted))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            }
                        )
                    }
                )
                addView(
                    TextView(this@RoleLoginActivity).apply {
                        text = "Usar"
                        setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_teal_text))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    }
                )
            }
            outerBody.addView(chip)
        }
    }

    private fun buildAdminForm(formCard: LinearLayout, outerBody: LinearLayout) {
        formCard.addView(
            TextView(this).apply {
                text = "Panel protegido de Central / Despacho para control de sesiones, despliegue de rutas, cola de avisos WhatsApp y enlace de descarga del Release v1.0.0."
                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_muted))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, dp(this@RoleLoginActivity, 8))
            }
        )

        formCard.addView(UiHelpers.createInputLabel(this, "Clave de Administrador (Central)"))
        val pinInput = UiHelpers.createStyledInput(
            this, "PIN de Central (4 dígitos)",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        )
        formCard.addView(pinInput)

        formCard.addView(
            TextView(this).apply {
                text = "Clave local de demostración: 2025"
                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_subtle))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, 0, 0, dp(this@RoleLoginActivity, 10))
            }
        )

        formCard.addView(errorText)
        formCard.addView(
            UiHelpers.createActionButton(
                context = this,
                label = "Entrar a Central / Despacho",
                bgColor = ContextCompat.getColor(this, R.color.ps_navy),
                textColor = Color.WHITE,
                minHeightDp = 48
            ) {
                val err = ServiceRepository.authenticateAdmin(pinInput.text.toString())
                if (err != null) {
                    showError(err)
                    return@createActionButton
                }
                ServiceRepository.saveLastLogin(this, UserRole.ADMIN, "CENTRAL", "Administrador Central", "CENTRAL")
                startActivity(Intent(this, AdminDashboardActivity::class.java))
            }
        )

        outerBody.addView(
            TextView(this).apply {
                text = "Release activo: ${ServiceRepository.getReleaseApkUrl()}"
                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_subtle))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(dp(this@RoleLoginActivity, 4), dp(this@RoleLoginActivity, 14), 0, 0)
            }
        )
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun launchDriver(
        servicioId: String,
        driverName: String,
        driverId: String,
        driverPlate: String,
        degradedNote: String = ""
    ) {
        if (isLaunchingDriver) return
        isLaunchingDriver = true
        try {
            pendingDriverLaunchAfterResume = false
            ServiceRepository.saveLastLogin(this, UserRole.CONDUCTOR, servicioId.ifBlank { "BANDEJA" }, driverName, driverId)
            runCatching { ServiceRepository.syncFromRemoteIfConfigured(this) }
                .onFailure { Log.w(TAG, "Sincronización remota diferida al entrar como conductor: ${it.message}") }
            val intent = Intent(this, DriverActivity::class.java)
                .putExtra(DriverActivity.EXTRA_SERVICIO_ID, servicioId)
                .putExtra(DriverActivity.EXTRA_DRIVER_NAME, driverName)
                .putExtra(DriverActivity.EXTRA_DRIVER_CODE, driverId)
                .putExtra(DriverActivity.EXTRA_DRIVER_PLATE, driverPlate)
                .putExtra(DriverActivity.EXTRA_DEGRADED_NOTE, degradedNote)
                .putExtra(DriverActivity.EXTRA_SKIP_AUTO_PERMISSION_PROMPT, true)
            startActivity(intent)
        } catch (t: Throwable) {
            isLaunchingDriver = false
            val msg = "No se pudo abrir la vista de Conductor: ${t.javaClass.simpleName}: ${t.message ?: "error inesperado"}"
            Log.e(TAG, msg, t)
            showError(msg)
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun showError(msg: String) {
        errorText?.text = msg
        errorText?.visibility = View.VISIBLE
    }

    companion object {
        private const val TAG = "RoleLoginActivity"
        private const val STATE_ACTIVE_ROLE = "state_active_role"
        private const val STATE_SELECTED_SERVICE = "state_selected_service"
        private const val STATE_PENDING_SERVICE = "state_pending_service"
        private const val STATE_PENDING_NAME = "state_pending_name"
        private const val STATE_PENDING_ID = "state_pending_id"
        private const val STATE_PENDING_PLATE = "state_pending_plate"
        private const val STATE_PENDING_LAUNCH = "state_pending_launch"
        private const val STATE_PENDING_NOTE = "state_pending_note"
    }
}
