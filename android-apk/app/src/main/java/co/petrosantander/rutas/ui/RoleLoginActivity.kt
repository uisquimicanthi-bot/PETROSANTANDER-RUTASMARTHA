package co.petrosantander.rutas.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import co.petrosantander.rutas.R
import co.petrosantander.rutas.data.ServiceRepository
import co.petrosantander.rutas.data.UserRole
import co.petrosantander.rutas.ui.UiHelpers.dp

/**
 * Pantalla inicial de acceso unificada con selector de 3 roles:
 * 1) Usuario (solo lectura por servicioId)
 * 2) Conductor (GPS persistente tras el primer ingreso + estados rápidos)
 * 3) Administrador (Central) (control activo, reasignación y sesiones/roles)
 */
class RoleLoginActivity : AppCompatActivity() {

    private var selectedRole: UserRole = UserRole.USUARIO
    private var pendingDriverServicioId: String = ""
    private var pendingDriverName: String = ""

    private lateinit var serviceIdInput: EditText
    private lateinit var driverNameInput: EditText
    private lateinit var adminPinInput: EditText
    private lateinit var driverHintText: TextView
    private lateinit var enterButton: TextView
    private lateinit var errorText: TextView
    private val roleCards = mutableMapOf<UserRole, TextView>()

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarse = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fine || coarse) {
            ServiceRepository.setDriverGpsAuthorized(this, true)
            launchDriver(pendingDriverServicioId, pendingDriverName)
        } else {
            Toast.makeText(
                this,
                "Se requiere permiso de ubicación para transmitir GPS en ruta.",
                Toast.LENGTH_LONG
            ).show()
            launchDriver(pendingDriverServicioId, pendingDriverName)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Manejar deep link petrorutas://track/<servicioId> si abre desde WhatsApp/web
        val deepLinkId = intent?.data?.lastPathSegment?.trim().orEmpty()
        buildUi()

        if (deepLinkId.isNotEmpty()) {
            selectedRole = UserRole.USUARIO
            serviceIdInput.setText(deepLinkId)
            syncRoleUi()
            val found = ServiceRepository.findServiceByIdOrPlate(this, deepLinkId)
            if (found != null) {
                launchUser(found.servicioId)
                return
            }
        } else {
            ServiceRepository.getLastRole(this)?.let { last ->
                selectedRole = last
            }
            val lastId = ServiceRepository.getLastServicioId(this)
            if (lastId.isNotEmpty()) {
                serviceIdInput.setText(lastId)
            }
            syncRoleUi()
        }
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_bg))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Header oscuro corporativo
        root.addView(
            UiHelpers.createHeaderBar(
                context = this,
                kicker = "PETROSANTANDER · RUTAS",
                title = "Acceso por rol"
            )
        )

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 18), dp(this@RoleLoginActivity, 28))
        }

        // Selector de 3 roles
        content.addView(
            TextView(this).apply {
                text = "SELECCIONA TU ROL"
                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_muted))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                letterSpacing = 0.08f
                setPadding(0, 0, 0, dp(this@RoleLoginActivity, 8))
            }
        )

        val rolesRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        listOf(
            UserRole.USUARIO to "Usuario · Seguimiento en vivo (solo lectura)",
            UserRole.CONDUCTOR to "Conductor · GPS persistente y estados",
            UserRole.ADMIN to "Administrador (Central) · Control y sesiones"
        ).forEach { (role, subtitle) ->
            val card = TextView(this).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(this@RoleLoginActivity, 52)
                setPadding(dp(this@RoleLoginActivity, 16), dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 16), dp(this@RoleLoginActivity, 12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@RoleLoginActivity, 8) }
                setOnClickListener {
                    selectedRole = role
                    errorText.visibility = View.GONE
                    syncRoleUi()
                }
            }
            roleCards[role] = card
            rolesRow.addView(card)
        }
        content.addView(rolesRow)

        // Tarjeta de formulario según rol
        val formCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiHelpers.roundedBg(
                fillColor = Color.WHITE,
                radiusDp = 16f,
                context = this@RoleLoginActivity,
                strokeColor = ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_border_light),
                strokeWidthDp = 1f
            )
            setPadding(dp(this@RoleLoginActivity, 16), dp(this@RoleLoginActivity, 16), dp(this@RoleLoginActivity, 16), dp(this@RoleLoginActivity, 16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@RoleLoginActivity, 8) }
        }

        serviceIdInput = EditText(this).apply {
            hint = "servicioId o placa (ej: cm-3, TPZ-518)"
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_navy))
            background = UiHelpers.roundedBg(
                Color.WHITE,
                12f,
                this@RoleLoginActivity,
                ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_border),
                1.2f
            )
            setPadding(dp(this@RoleLoginActivity, 14), dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 14), dp(this@RoleLoginActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@RoleLoginActivity, 10) }
        }
        formCard.addView(serviceIdInput)

        driverNameInput = EditText(this).apply {
            hint = "Nombre del conductor (opcional)"
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_navy))
            background = UiHelpers.roundedBg(
                Color.WHITE,
                12f,
                this@RoleLoginActivity,
                ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_border),
                1.2f
            )
            setPadding(dp(this@RoleLoginActivity, 14), dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 14), dp(this@RoleLoginActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@RoleLoginActivity, 10) }
        }
        formCard.addView(driverNameInput)

        driverHintText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_teal_text))
            setPadding(0, 0, 0, dp(this@RoleLoginActivity, 10))
        }
        formCard.addView(driverHintText)

        adminPinInput = EditText(this).apply {
            hint = "Clave de Administrador (Central)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            textSize = 15f
            setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_navy))
            background = UiHelpers.roundedBg(
                Color.WHITE,
                12f,
                this@RoleLoginActivity,
                ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_border),
                1.2f
            )
            setPadding(dp(this@RoleLoginActivity, 14), dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 14), dp(this@RoleLoginActivity, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(this@RoleLoginActivity, 10) }
        }
        formCard.addView(adminPinInput)

        errorText = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_danger))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(this@RoleLoginActivity, 8))
        }
        formCard.addView(errorText)

        enterButton = UiHelpers.createActionButton(
            context = this,
            label = "Ingresar",
            bgColor = ContextCompat.getColor(this, R.color.ps_navy),
            textColor = Color.WHITE
        ) {
            handleSubmit()
        }
        formCard.addView(enterButton)
        content.addView(formCard)

        // Atajos rápidos para probar los 3 servicios base
        content.addView(
            TextView(this).apply {
                text = "SERVICIOS BASE (TOCA PARA AUTOCOMPLETAR)"
                setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_muted))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                letterSpacing = 0.08f
                setPadding(0, dp(this@RoleLoginActivity, 16), 0, dp(this@RoleLoginActivity, 8))
            }
        )

        ServiceRepository.getAllServices(this).forEach { s ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiHelpers.roundedBg(
                    Color.WHITE,
                    12f,
                    this@RoleLoginActivity,
                    ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_border_light),
                    1f
                )
                setPadding(dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 10), dp(this@RoleLoginActivity, 12), dp(this@RoleLoginActivity, 10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(this@RoleLoginActivity, 8) }
                setOnClickListener {
                    serviceIdInput.setText(s.servicioId)
                    if (selectedRole == UserRole.CONDUCTOR) {
                        driverNameInput.setText(s.driverName)
                    }
                    errorText.visibility = View.GONE
                }
            }
            row.addView(UiHelpers.createCompactPlateBadge(this, s.plate, s.type))
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(this@RoleLoginActivity, 12)
                }
                addView(
                    TextView(this@RoleLoginActivity).apply {
                        text = "${s.servicioId} · ${s.destination}"
                        setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_navy))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    }
                )
                addView(
                    TextView(this@RoleLoginActivity).apply {
                        text = "${s.driverName} · ${s.status.label}"
                        setTextColor(ContextCompat.getColor(this@RoleLoginActivity, R.color.ps_text_muted))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    }
                )
            }
            row.addView(info)
            content.addView(row)
        }

        root.addView(content)
        scroll.addView(root)
        setContentView(scroll)
        syncRoleUi()
    }

    private fun syncRoleUi() {
        val navy = ContextCompat.getColor(this, R.color.ps_navy)
        val amber = ContextCompat.getColor(this, R.color.ps_amber)
        val border = ContextCompat.getColor(this, R.color.ps_border_light)

        roleCards.forEach { (role, view) ->
            val active = role == selectedRole
            view.background = UiHelpers.roundedBg(
                fillColor = if (active) navy else Color.WHITE,
                radiusDp = 12f,
                context = this,
                strokeColor = if (active) amber else border,
                strokeWidthDp = if (active) 2f else 1f
            )
            view.setTextColor(if (active) Color.WHITE else navy)
        }

        when (selectedRole) {
            UserRole.USUARIO -> {
                serviceIdInput.visibility = View.VISIBLE
                driverNameInput.visibility = View.GONE
                driverHintText.visibility = View.GONE
                adminPinInput.visibility = View.GONE
                enterButton.text = "Ver seguimiento (solo lectura)"
            }
            UserRole.CONDUCTOR -> {
                serviceIdInput.visibility = View.VISIBLE
                driverNameInput.visibility = View.VISIBLE
                driverHintText.visibility = View.VISIBLE
                val gpsOk = ServiceRepository.isDriverGpsAuthorized(this) && hasLocationPermission()
                driverHintText.text = if (gpsOk) {
                    "✓ GPS autorizado permanentemente para este dispositivo."
                } else {
                    "En tu primer ingreso se solicitará permiso de GPS una sola vez."
                }
                adminPinInput.visibility = View.GONE
                enterButton.text = "Iniciar turno de Conductor"
            }
            UserRole.ADMIN -> {
                serviceIdInput.visibility = View.GONE
                driverNameInput.visibility = View.GONE
                driverHintText.visibility = View.GONE
                adminPinInput.visibility = View.VISIBLE
                enterButton.text = "Entrar a Central (Administrador)"
            }
        }
    }

    private fun handleSubmit() {
        when (selectedRole) {
            UserRole.USUARIO -> {
                val raw = serviceIdInput.text.toString().trim()
                val rec = ServiceRepository.findServiceByIdOrPlate(this, raw)
                if (rec == null) {
                    showError("No se encontró el servicioId o placa '$raw'.")
                    return
                }
                launchUser(rec.servicioId)
            }
            UserRole.CONDUCTOR -> {
                val raw = serviceIdInput.text.toString().trim()
                val rec = ServiceRepository.findServiceByIdOrPlate(this, raw)
                if (rec == null) {
                    showError("Ingresa un servicioId o placa válida asignada.")
                    return
                }
                val driverName = driverNameInput.text.toString().trim().ifEmpty { rec.driverName }
                pendingDriverServicioId = rec.servicioId
                pendingDriverName = driverName
                if (ServiceRepository.isDriverGpsAuthorized(this) && hasLocationPermission()) {
                    launchDriver(rec.servicioId, driverName)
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
            UserRole.ADMIN -> {
                val pin = adminPinInput.text.toString().trim()
                if (pin.length < 4) {
                    showError("Ingresa una clave válida de Central (mínimo 4 dígitos).")
                    return
                }
                ServiceRepository.saveLastLogin(this, UserRole.ADMIN, "CENTRAL", "Administrador Central")
                startActivity(Intent(this, AdminDashboardActivity::class.java))
            }
        }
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

    private fun launchUser(servicioId: String) {
        ServiceRepository.saveLastLogin(this, UserRole.USUARIO, servicioId, "Pasajero")
        startActivity(
            Intent(this, UserTrackingActivity::class.java)
                .putExtra(UserTrackingActivity.EXTRA_SERVICIO_ID, servicioId)
        )
    }

    private fun launchDriver(servicioId: String, driverName: String) {
        ServiceRepository.saveLastLogin(this, UserRole.CONDUCTOR, servicioId, driverName)
        startActivity(
            Intent(this, DriverActivity::class.java)
                .putExtra(DriverActivity.EXTRA_SERVICIO_ID, servicioId)
        )
    }

    private fun showError(msg: String) {
        errorText.text = msg
        errorText.visibility = View.VISIBLE
    }
}
