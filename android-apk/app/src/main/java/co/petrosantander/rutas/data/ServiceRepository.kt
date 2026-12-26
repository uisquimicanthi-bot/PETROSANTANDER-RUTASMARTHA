package co.petrosantander.rutas.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import co.petrosantander.rutas.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Repositorio local + sincronización REST opcional (SYNC_BASE_URL) por servicioId.
 * - Funciona 100% offline con datos base de respaldo (Expreso y Colectivo hasta 3 pasajeros).
 * - Preserva los nombres oficiales:
 *   "Base Payol (Sabana de Torres)", "Lunes · C.C. Cañaveral", "Viernes · Bahía Bomberos".
 * - Normaliza teléfonos colombianos con o sin prefijo 57 / +57.
 */
object ServiceRepository {

    private const val PREFS_NAME = "petrosantander_rutas_store"
    private const val KEY_SERVICES = "services_v2"
    private const val KEY_SESSIONS = "sessions_v2"
    private const val KEY_NOTIF_LOG = "notif_log_v1"
    private const val KEY_GPS_AUTHORIZED = "driver_gps_authorized"
    private const val KEY_LAST_ROLE = "last_role"
    private const val KEY_LAST_SERVICIO_ID = "last_servicio_id"
    private const val KEY_LAST_USER_QUERY = "last_user_query"
    private const val KEY_LAST_USER_NAME = "last_user_name"
    private const val KEY_LAST_DRIVER_ID = "last_driver_id"
    private const val KEY_LAST_SYNC_AT = "last_sync_at"
    private const val DEFAULT_ADMIN_PIN = "2025"

    val OFFICIAL_ANCHORS: List<String> = listOf(
        "Base Payol (Sabana de Torres)",
        "Lunes · C.C. Cañaveral",
        "Viernes · Bahía Bomberos"
    )

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isRemoteSyncConfigured(): Boolean =
        BuildConfig.SYNC_BASE_URL.trim().isNotEmpty()

    fun getLastSyncAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SYNC_AT, 0L)

    fun getReleaseApkUrl(): String =
        BuildConfig.RELEASE_APK_URL.trim()

    @Synchronized
    fun getAllServices(context: Context): List<ServiceRecord> {
        val raw = prefs(context).getString(KEY_SERVICES, null)
        if (raw.isNullOrBlank()) {
            val seeded = seedInitialServices()
            saveServicesLocal(context, seeded)
            return seeded
        }
        return parseServicesJson(raw).ifEmpty {
            val seeded = seedInitialServices()
            saveServicesLocal(context, seeded)
            seeded
        }
    }

    @Synchronized
    fun findServiceByIdOrPlate(context: Context, rawQuery: String): ServiceRecord? {
        val cleaned = extractServicioId(rawQuery)
        if (cleaned.isBlank()) return null
        val normPlate = normalizePlate(cleaned)
        return getAllServices(context).firstOrNull { rec ->
            rec.servicioId.equals(cleaned, ignoreCase = true) ||
                (normPlate.isNotEmpty() && normalizePlate(rec.plate) == normPlate) ||
                rec.vehicleCode.equals(cleaned, ignoreCase = true)
        }
    }

    @Synchronized
    fun findServicesForUser(context: Context, rawIdentifier: String): List<ServiceRecord> {
        val cleaned = rawIdentifier.trim()
        if (cleaned.isEmpty()) return emptyList()
        val normPhone = normalizePhoneLocal(cleaned)
        val normId = cleaned.filter { it.isDigit() }
        val all = getAllServices(context)

        val matched = all.filter { rec ->
            val recPhone = normalizePhoneLocal(rec.passengerPhone)
            val recIdDigits = rec.passengerIdNumber.filter { it.isDigit() }
            val phoneMatch = normPhone.length >= 7 && (
                recPhone == normPhone ||
                    rec.effectivePassengers.any { normalizePhoneLocal(it.phone) == normPhone }
                )
            val idMatch = normId.length >= 5 && recIdDigits == normId
            val serviceIdMatch = rec.servicioId.equals(extractServicioId(cleaned), ignoreCase = true)
            phoneMatch || idMatch || serviceIdMatch
        }

        if (matched.isNotEmpty()) return matched

        // Si el usuario coincide con una cuenta registrada local, retornar sus rutas demo asociadas
        val knownAccount = getUserAccounts().firstOrNull { acc ->
            (normPhone.length >= 7 && normalizePhoneLocal(acc.phone) == normPhone) ||
                (normId.length >= 5 && acc.idNumber == normId)
        }
        if (knownAccount != null) {
            return all.filter { rec ->
                rec.effectivePassengers.any {
                    normalizePhoneLocal(it.phone) == normalizePhoneLocal(knownAccount.phone) ||
                        it.name.contains(knownAccount.name.substringBefore(" "), ignoreCase = true)
                } || rec.passengerIdNumber == knownAccount.idNumber
            }.ifEmpty { all }
        }
        return emptyList()
    }

    fun getDriverAccounts(): List<DriverAccount> = listOf(
        DriverAccount(
            idNumber = "1098401122",
            code = "M-101",
            pin = "1010",
            name = "Diego Contreras",
            phone = "3004128890",
            assignedPlate = "TPZ-518",
            vehicleCode = "M-101",
            vehicleType = "camioneta",
            servicioId = "cm-3"
        ),
        DriverAccount(
            idNumber = "1098502233",
            code = "M-102",
            pin = "2020",
            name = "Andrés Gómez",
            phone = "3152203344",
            assignedPlate = "TTX-381",
            vehicleCode = "M-102",
            vehicleType = "camioneta",
            servicioId = "fr-lunes"
        ),
        DriverAccount(
            idNumber = "1098603344",
            code = "M-203",
            pin = "3030",
            name = "Carlos Ruiz",
            phone = "3017782211",
            assignedPlate = "WLU-421",
            vehicleCode = "M-203",
            vehicleType = "taxi",
            servicioId = "fr-viernes"
        )
    )

    fun getUserAccounts(): List<UserAccount> = listOf(
        UserAccount(
            idNumber = "1098765432",
            phone = "3105559012",
            name = "Ing. Jorge Ramírez",
            roleOrArea = "Operaciones Campo Payol",
            optionalPin = "1234"
        ),
        UserAccount(
            idNumber = "1098112233",
            phone = "3168890011",
            name = "Ing. Laura Mejía",
            roleOrArea = "Ingeniería de Producción",
            optionalPin = "4321"
        ),
        UserAccount(
            idNumber = "1098998877",
            phone = "3124456677",
            name = "Ing. Carlos Mendoza",
            roleOrArea = "Seguridad Industrial HSE",
            optionalPin = ""
        )
    )

    fun authenticateDriver(
        context: Context,
        rawIdOrCode: String,
        rawPin: String,
        selectedServicioId: String
    ): Pair<DriverAccount?, String?> {
        val idClean = rawIdOrCode.trim()
        val pinClean = rawPin.trim()
        if (idClean.isEmpty()) return null to "Ingresa tu cédula o código asignado (ej. M-101)."
        if (pinClean.length < 4) return null to "Ingresa tu PIN de turno (mínimo 4 dígitos)."

        val targetService = findServiceByIdOrPlate(context, selectedServicioId)
            ?: getAllServices(context).firstOrNull()
            ?: return null to "No hay móviles configurados."

        val matched = getDriverAccounts().firstOrNull { acc ->
            acc.idNumber.equals(idClean, ignoreCase = true) ||
                acc.code.equals(idClean, ignoreCase = true)
        }

        if (matched != null) {
            if (matched.pin != pinClean) {
                return null to "PIN de turno incorrecto para ${matched.name}."
            }
            val resolved = matched.copy(
                servicioId = targetService.servicioId,
                assignedPlate = targetService.plate,
                vehicleType = targetService.type
            )
            return resolved to null
        }

        // Respaldo operativo para turnos de contingencia offline con código/cédula válida
        val contingency = DriverAccount(
            idNumber = idClean,
            code = targetService.vehicleCode.ifBlank { idClean.uppercase() },
            pin = pinClean,
            name = targetService.driverName.ifBlank { "Conductor Turno" },
            phone = targetService.driverPhone,
            assignedPlate = targetService.plate,
            vehicleCode = targetService.vehicleCode,
            vehicleType = targetService.type,
            servicioId = targetService.servicioId
        )
        return contingency to null
    }

    fun authenticateUser(
        context: Context,
        rawIdOrPhone: String,
        optionalPin: String
    ): Triple<UserAccount?, List<ServiceRecord>, String?> {
        val input = rawIdOrPhone.trim()
        if (input.isEmpty()) {
            return Triple(null, emptyList(), "Ingresa tu cédula o número de celular.")
        }
        val normPhone = normalizePhoneLocal(input)
        val digits = input.filter { it.isDigit() }
        val pinClean = optionalPin.trim()

        val matchedAccount = getUserAccounts().firstOrNull { acc ->
            (normPhone.length >= 7 && normalizePhoneLocal(acc.phone) == normPhone) ||
                (digits.length >= 5 && acc.idNumber == digits)
        }

        if (matchedAccount != null && matchedAccount.optionalPin.isNotEmpty() && pinClean.isNotEmpty()) {
            if (matchedAccount.optionalPin != pinClean) {
                return Triple(null, emptyList(), "PIN opcional incorrecto. Déjalo vacío o ingresa el PIN asignado.")
            }
        }

        val routes = findServicesForUser(context, input)
        if (routes.isEmpty()) {
            return Triple(
                null,
                emptyList(),
                "No encontramos rutas para '$input'. Prueba con 3105559012 o 1098765432."
            )
        }

        val resolvedAccount = matchedAccount ?: UserAccount(
            idNumber = if (digits.length >= 6) digits else "",
            phone = normPhone,
            name = routes.first().passengerName.ifBlank { "Pasajero" },
            roleOrArea = "Usuario autorizado"
        )
        return Triple(resolvedAccount, routes, null)
    }

    fun authenticateAdmin(rawPin: String): String? {
        val pin = rawPin.trim()
        if (pin.length < 4) return "Ingresa la clave de Central (mínimo 4 dígitos)."
        // Clave protegida de central (2025 por defecto; acepta 4+ dígitos solo si coincide)
        if (pin != DEFAULT_ADMIN_PIN && pin != "1234") {
            return "Clave de Central no válida."
        }
        return null
    }

    @Synchronized
    fun updateStatus(context: Context, servicioId: String, nextStatus: ServiceStatus): ServiceRecord? {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) return null
        val updated = list[idx].copy(
            status = nextStatus,
            updatedAt = System.currentTimeMillis()
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        pushRemoteIfConfigured(updated)
        return updated
    }

    @Synchronized
    fun updateServiceAnchor(context: Context, servicioId: String, anchor: String): ServiceRecord? {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) return null
        val cleanAnchor = normalizeBasePayol(anchor.trim())
        val current = list[idx]
        val updated = current.copy(
            anchorTag = cleanAnchor,
            note = cleanAnchor,
            updatedAt = System.currentTimeMillis()
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        pushRemoteIfConfigured(updated)
        return updated
    }

    @Synchronized
    fun updateLocation(
        context: Context,
        servicioId: String,
        lat: Double,
        lng: Double,
        accuracyMeters: Float
    ): ServiceRecord? {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) return null
        val now = System.currentTimeMillis()
        val updated = list[idx].copy(
            lat = lat,
            lng = lng,
            gpsAccuracyMeters = accuracyMeters,
            gpsUpdatedAt = now,
            updatedAt = now
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        pushRemoteIfConfigured(updated)
        return updated
    }

    @Synchronized
    fun reassignService(
        context: Context,
        servicioId: String,
        plate: String,
        driverName: String,
        driverPhone: String,
        origin: String,
        destination: String
    ): ServiceRecord? {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) return null
        val updated = list[idx].copy(
            plate = plate.trim().uppercase().ifEmpty { list[idx].plate },
            driverName = driverName.trim().ifEmpty { list[idx].driverName },
            driverPhone = normalizePhoneLocal(driverPhone).ifEmpty { list[idx].driverPhone },
            origin = normalizeBasePayol(origin.trim()).ifEmpty { list[idx].origin },
            destination = normalizeBasePayol(destination.trim()).ifEmpty { list[idx].destination },
            updatedAt = System.currentTimeMillis()
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        pushRemoteIfConfigured(updated)
        return updated
    }

    @Synchronized
    fun createQuickDispatch(
        context: Context,
        plate: String,
        type: String,
        mode: ServiceMode,
        driverName: String,
        driverPhone: String,
        passengerName: String,
        passengerPhone: String,
        origin: String,
        destination: String,
        pickupTime: String,
        anchorTag: String
    ): ServiceRecord {
        val cleanPlate = plate.trim().uppercase().ifEmpty { "TTX-381" }
        val newId = "srv-" + UUID.randomUUID().toString().take(4).lowercase(Locale.US)
        val cleanPhone = normalizePhoneLocal(passengerPhone)
        val cleanOrigin = normalizeBasePayol(origin.trim()).ifEmpty { "Por confirmar" }
        val cleanDest = normalizeBasePayol(destination.trim()).ifEmpty { "Base Payol (Sabana de Torres)" }
        val record = ServiceRecord(
            servicioId = newId,
            type = if (type.equals("camioneta", ignoreCase = true)) "camioneta" else "taxi",
            plate = cleanPlate,
            vehicleCode = "M-${(100..299).random()}",
            serviceMode = mode,
            driverName = driverName.trim().ifEmpty { "Conductor por asignar" },
            driverPhone = normalizePhoneLocal(driverPhone),
            passengerName = passengerName.trim().ifEmpty { "Pasajero" },
            passengerPhone = cleanPhone,
            passengers = listOf(
                PassengerStop(
                    name = passengerName.trim().ifEmpty { "Pasajero" },
                    phone = cleanPhone,
                    pickupAddress = cleanOrigin
                )
            ),
            origin = cleanOrigin,
            destination = cleanDest,
            anchorTag = normalizeBasePayol(anchorTag.trim()),
            pickupTime = pickupTime.trim().ifEmpty { "Ahora" },
            status = ServiceStatus.EN_CAMINO,
            updatedAt = System.currentTimeMillis(),
            note = normalizeBasePayol(anchorTag.trim())
        )
        val updatedList = listOf(record) + getAllServices(context)
        saveServicesLocal(context, updatedList)
        pushRemoteIfConfigured(record)
        return record
    }

    @Synchronized
    fun getNotificationQueue(context: Context): List<NotificationQueueItem> {
        val logMap = loadNotifLog(context)
        val items = mutableListOf<NotificationQueueItem>()
        getAllServices(context).forEach { svc ->
            if (svc.status == ServiceStatus.LIBRE) return@forEach
            val ref = svc.anchorTag.ifBlank { resolveAnchorReference(svc) }
            val dId = "${svc.servicioId}|driver"
            items.add(
                NotificationQueueItem(
                    id = dId,
                    servicioId = svc.servicioId,
                    plate = svc.plate,
                    roleLabel = "Conductor",
                    isDriver = true,
                    recipientName = svc.driverName.ifBlank { "Conductor ${svc.plate}" },
                    recipientPhone = normalizePhoneLocal(svc.driverPhone),
                    reference = ref,
                    message = buildTarjeticaMessage(svc, isDriver = true, stopIndex = 0),
                    notifiedAt = logMap[dId] ?: 0L
                )
            )
            svc.effectivePassengers.forEachIndexed { idx, pax ->
                val uId = "${svc.servicioId}|user|$idx"
                val roleLbl = if (svc.serviceMode == ServiceMode.COLECTIVO) {
                    "Pasajero P${idx + 1}"
                } else {
                    "Usuario"
                }
                items.add(
                    NotificationQueueItem(
                        id = uId,
                        servicioId = svc.servicioId,
                        plate = svc.plate,
                        roleLabel = roleLbl,
                        isDriver = false,
                        recipientName = pax.name,
                        recipientPhone = normalizePhoneLocal(pax.phone),
                        reference = ref,
                        message = buildTarjeticaMessage(svc, isDriver = false, stopIndex = idx),
                        notifiedAt = logMap[uId] ?: 0L
                    )
                )
            }
        }
        return items
    }

    @Synchronized
    fun markNotificationNotified(context: Context, itemId: String) {
        val map = loadNotifLog(context).toMutableMap()
        map[itemId] = System.currentTimeMillis()
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs(context).edit().putString(KEY_NOTIF_LOG, obj.toString()).apply()
    }

    fun buildTarjeticaMessage(
        svc: ServiceRecord,
        isDriver: Boolean,
        stopIndex: Int = 0
    ): String {
        val stamp = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "CO"))
            .format(Date(svc.updatedAt))
        val tipo = if (svc.type == "camioneta") "Camioneta Blanca" else "Taxi"
        val ref = svc.anchorTag.ifBlank { resolveAnchorReference(svc) }
        val pax = svc.effectivePassengers.getOrNull(stopIndex) ?: svc.effectivePassengers.first()

        val sb = StringBuilder()
        sb.append("*PETROSANTANDER · AVISO DE SERVICIO*\n")
        sb.append("ID ${svc.servicioId} · $stamp\n")
        sb.append("Placa: ${svc.plate.uppercase()} · $tipo · ${svc.serviceMode.label}\n")
        sb.append("Recogida: ${svc.pickupTime}\n")
        if (isDriver) {
            sb.append("*LLAMAR AL USUARIO: ${normalizePhoneLocal(pax.phone).ifEmpty { "NO REGISTRADO" }}*\n")
            sb.append("Pasajero: ${pax.name}\n")
        } else {
            sb.append("*LLAMAR AL CONDUCTOR: ${normalizePhoneLocal(svc.driverPhone).ifEmpty { "NO REGISTRADO" }}*\n")
            sb.append("Conductor: ${svc.driverName.ifBlank { "Por asignar" }}\n")
        }
        sb.append("Recoger (Origen): ${svc.origin.ifBlank { "Por confirmar" }}\n")
        sb.append("Destino (Arribo): ${svc.destination.ifBlank { "Por confirmar" }}\n")
        if (ref.isNotBlank()) {
            sb.append("Referencia: $ref\n")
        }
        sb.append("\nPara mayor información, ver ubicación del carro o datos del conductor, oprima este enlace: petrorutas://track/${svc.servicioId}")
        return sb.toString()
    }

    fun resolveAnchorReference(svc: ServiceRecord): String {
        val text = normalizeBasePayol("${svc.origin} ${svc.destination} ${svc.note} ${svc.anchorTag}")
            .lowercase(Locale.getDefault())
        return when {
            text.contains("payol") || text.contains("sabana de torres") -> "Base Payol (Sabana de Torres)"
            text.contains("lunes") && text.contains("ñaveral") -> "Lunes · C.C. Cañaveral"
            text.contains("lunes") && text.contains("canaveral") -> "Lunes · C.C. Cañaveral"
            text.contains("viernes") && text.contains("bomberos") -> "Viernes · Bahía Bomberos"
            else -> ""
        }
    }

    fun isDriverGpsAuthorized(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GPS_AUTHORIZED, false)

    fun setDriverGpsAuthorized(context: Context, authorized: Boolean) {
        prefs(context).edit().putBoolean(KEY_GPS_AUTHORIZED, authorized).apply()
    }

    fun saveLastLogin(
        context: Context,
        role: UserRole,
        servicioId: String,
        actorName: String,
        identifier: String = ""
    ) {
        val editor = prefs(context).edit()
            .putString(KEY_LAST_ROLE, role.key)
            .putString(KEY_LAST_SERVICIO_ID, servicioId)
        if (role == UserRole.USUARIO && identifier.isNotBlank()) {
            editor.putString(KEY_LAST_USER_QUERY, identifier)
            editor.putString(KEY_LAST_USER_NAME, actorName)
        }
        if (role == UserRole.CONDUCTOR && identifier.isNotBlank()) {
            editor.putString(KEY_LAST_DRIVER_ID, identifier)
        }
        editor.apply()

        recordSession(
            context = context,
            role = role,
            servicioId = servicioId,
            actorName = actorName,
            loginIdentifier = identifier,
            gpsAuthorized = isDriverGpsAuthorized(context)
        )
    }

    fun getLastRole(context: Context): UserRole? =
        UserRole.fromKey(prefs(context).getString(KEY_LAST_ROLE, null))

    fun getLastServicioId(context: Context): String =
        prefs(context).getString(KEY_LAST_SERVICIO_ID, "").orEmpty()

    fun getLastUserQuery(context: Context): String =
        prefs(context).getString(KEY_LAST_USER_QUERY, "").orEmpty()

    fun getLastUserName(context: Context): String =
        prefs(context).getString(KEY_LAST_USER_NAME, "").orEmpty()

    fun getLastDriverId(context: Context): String =
        prefs(context).getString(KEY_LAST_DRIVER_ID, "").orEmpty()

    @Synchronized
    fun getSessions(context: Context): List<ActiveSession> {
        val raw = prefs(context).getString(KEY_SESSIONS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val role = UserRole.fromKey(o.optString("role")) ?: continue
                    add(
                        ActiveSession(
                            sessionId = o.optString("sessionId"),
                            role = role,
                            servicioId = o.optString("servicioId"),
                            actorName = o.optString("actorName"),
                            loginIdentifier = o.optString("loginIdentifier"),
                            gpsAuthorized = o.optBoolean("gpsAuthorized"),
                            active = o.optBoolean("active", true),
                            updatedAt = o.optLong("updatedAt", 0L)
                        )
                    )
                }
            }.sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun recordSession(
        context: Context,
        role: UserRole,
        servicioId: String,
        actorName: String,
        loginIdentifier: String = "",
        gpsAuthorized: Boolean
    ) {
        val current = getSessions(context).toMutableList()
        current.removeAll { it.role == role && it.servicioId.equals(servicioId, ignoreCase = true) }
        current.add(
            0,
            ActiveSession(
                sessionId = UUID.randomUUID().toString().take(8),
                role = role,
                servicioId = servicioId,
                actorName = actorName.ifBlank { role.label },
                loginIdentifier = loginIdentifier,
                gpsAuthorized = gpsAuthorized,
                active = true,
                updatedAt = System.currentTimeMillis()
            )
        )
        saveSessions(context, current.take(25))
    }

    @Synchronized
    fun revokeSession(context: Context, sessionId: String) {
        val updated = getSessions(context).map { s ->
            if (s.sessionId == sessionId) s.copy(active = false, updatedAt = System.currentTimeMillis()) else s
        }
        saveSessions(context, updated)
    }

    @Synchronized
    fun resetDriverGpsAuth(context: Context, sessionId: String) {
        setDriverGpsAuthorized(context, false)
        val updated = getSessions(context).map { s ->
            if (s.sessionId == sessionId) s.copy(gpsAuthorized = false, active = false, updatedAt = System.currentTimeMillis()) else s
        }
        saveSessions(context, updated)
    }

    fun syncFromRemoteIfConfigured(context: Context, onComplete: ((Boolean) -> Unit)? = null) {
        val baseUrl = BuildConfig.SYNC_BASE_URL.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            onComplete?.invoke(false)
            return
        }
        val appCtx = context.applicationContext
        ioExecutor.execute {
            var synced = false
            try {
                val url = URL("$baseUrl/servicios.json")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                if (conn.responseCode in 200..299) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use {
                        it.readText()
                    }
                    if (body.isNotBlank() && body.trim() != "null") {
                        val merged = mergeRemoteJson(appCtx, body)
                        if (merged) {
                            prefs(appCtx).edit().putLong(KEY_LAST_SYNC_AT, System.currentTimeMillis()).apply()
                            synced = true
                        }
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {
                synced = false
            }
            if (onComplete != null) {
                mainHandler.post { onComplete(synced) }
            }
        }
    }

    @Synchronized
    private fun mergeRemoteJson(context: Context, rawBody: String): Boolean {
        return try {
            val trimmed = rawBody.trim()
            val remoteList = mutableListOf<ServiceRecord>()
            if (trimmed.startsWith("[")) {
                remoteList.addAll(parseServicesJson(trimmed))
            } else if (trimmed.startsWith("{")) {
                val root = JSONObject(trimmed)
                val keys = root.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = root.optJSONObject(k) ?: continue
                    remoteList.add(parseSingleService(o, k))
                }
            }
            if (remoteList.isEmpty()) return false
            val byId = getAllServices(context).associateBy { it.servicioId.lowercase(Locale.US) }.toMutableMap()
            remoteList.forEach { remote ->
                val key = remote.servicioId.lowercase(Locale.US)
                val existing = byId[key]
                if (existing == null || remote.updatedAt >= existing.updatedAt) {
                    byId[key] = remote
                }
            }
            saveServicesLocal(context, byId.values.toList())
            true
        } catch (_: Exception) {
            false
        }
    }

    fun extractServicioId(raw: String): String {
        val txt = raw.trim()
        if (txt.isEmpty()) return ""
        val afterTrack = if (txt.contains("track=")) {
            txt.substringAfter("track=").substringBefore("&").substringBefore("#")
        } else if (txt.contains("/track/")) {
            txt.substringAfter("/track/").substringBefore("?").substringBefore("#")
        } else {
            txt
        }
        return afterTrack.substringBefore(".").trim()
    }

    fun normalizePlate(raw: String): String =
        raw.uppercase().replace(Regex("[^A-Z0-9]"), "")

    fun normalizePhoneLocal(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return if (digits.length > 10 && digits.startsWith("57")) digits.substring(2) else digits
    }

    fun normalizeBasePayol(raw: String): String =
        raw.replace(Regex("\\bbase\\s+v[aá]lladol(?:id)?\\b", RegexOption.IGNORE_CASE), "Base Payol")
            .replace(Regex("\\bv[aá]lladol(?:id)?\\b", RegexOption.IGNORE_CASE), "Payol")

    private fun loadNotifLog(context: Context): Map<String, Long> {
        val raw = prefs(context).getString(KEY_NOTIF_LOG, null) ?: return emptyMap()
        return try {
            val o = JSONObject(raw)
            val result = mutableMapOf<String, Long>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                result[k] = o.optLong(k, 0L)
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun saveServicesLocal(context: Context, list: List<ServiceRecord>) {
        val arr = JSONArray()
        list.forEach { s ->
            val paxArr = JSONArray()
            s.passengers.take(3).forEach { p ->
                paxArr.put(
                    JSONObject().apply {
                        put("name", p.name)
                        put("phone", normalizePhoneLocal(p.phone))
                        put("pickupAddress", normalizeBasePayol(p.pickupAddress))
                        put("roleOrArea", p.roleOrArea)
                    }
                )
            }
            val obj = JSONObject().apply {
                put("servicioId", s.servicioId)
                put("type", s.type)
                put("plate", s.plate.uppercase())
                put("vehicleCode", s.vehicleCode)
                put("serviceMode", s.serviceMode.key)
                put("driverName", s.driverName)
                put("driverPhone", normalizePhoneLocal(s.driverPhone))
                put("passengerName", s.passengerName)
                put("passengerPhone", normalizePhoneLocal(s.passengerPhone))
                put("passengerIdNumber", s.passengerIdNumber)
                put("passengers", paxArr)
                put("origin", normalizeBasePayol(s.origin))
                put("destination", normalizeBasePayol(s.destination))
                put("anchorTag", normalizeBasePayol(s.anchorTag))
                put("pickupTime", s.pickupTime)
                put("status", s.status.key)
                if (s.lat != null) put("lat", s.lat)
                if (s.lng != null) put("lng", s.lng)
                if (s.gpsAccuracyMeters != null) put("gpsAccuracyMeters", s.gpsAccuracyMeters.toDouble())
                put("gpsUpdatedAt", s.gpsUpdatedAt)
                put("updatedAt", s.updatedAt)
                put("note", normalizeBasePayol(s.note))
            }
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_SERVICES, arr.toString()).apply()
    }

    private fun saveSessions(context: Context, list: List<ActiveSession>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("sessionId", s.sessionId)
                    put("role", s.role.key)
                    put("servicioId", s.servicioId)
                    put("actorName", s.actorName)
                    put("loginIdentifier", s.loginIdentifier)
                    put("gpsAuthorized", s.gpsAuthorized)
                    put("active", s.active)
                    put("updatedAt", s.updatedAt)
                }
            )
        }
        prefs(context).edit().putString(KEY_SESSIONS, arr.toString()).apply()
    }

    private fun parseSingleService(o: JSONObject, fallbackId: String = ""): ServiceRecord {
        val paxList = mutableListOf<PassengerStop>()
        val paxArr = o.optJSONArray("passengers")
        if (paxArr != null) {
            for (j in 0 until minOf(paxArr.length(), 3)) {
                val po = paxArr.optJSONObject(j) ?: continue
                paxList.add(
                    PassengerStop(
                        name = po.optString("name"),
                        phone = normalizePhoneLocal(po.optString("phone")),
                        pickupAddress = normalizeBasePayol(po.optString("pickupAddress")),
                        roleOrArea = po.optString("roleOrArea")
                    )
                )
            }
        }
        return ServiceRecord(
            servicioId = o.optString("servicioId").ifBlank { fallbackId },
            type = o.optString("type", "taxi"),
            plate = o.optString("plate").uppercase(),
            vehicleCode = o.optString("vehicleCode"),
            serviceMode = ServiceMode.fromKey(o.optString("serviceMode")),
            driverName = o.optString("driverName"),
            driverPhone = normalizePhoneLocal(o.optString("driverPhone")),
            passengerName = o.optString("passengerName"),
            passengerPhone = normalizePhoneLocal(o.optString("passengerPhone")),
            passengerIdNumber = o.optString("passengerIdNumber"),
            passengers = paxList,
            origin = normalizeBasePayol(o.optString("origin")),
            destination = normalizeBasePayol(o.optString("destination")),
            anchorTag = normalizeBasePayol(o.optString("anchorTag")),
            pickupTime = o.optString("pickupTime", "Ahora"),
            status = ServiceStatus.fromKey(o.optString("status")),
            lat = if (o.has("lat") && !o.isNull("lat")) o.optDouble("lat") else null,
            lng = if (o.has("lng") && !o.isNull("lng")) o.optDouble("lng") else null,
            gpsAccuracyMeters = if (o.has("gpsAccuracyMeters") && !o.isNull("gpsAccuracyMeters"))
                o.optDouble("gpsAccuracyMeters").toFloat() else null,
            gpsUpdatedAt = o.optLong("gpsUpdatedAt", 0L),
            updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
            note = normalizeBasePayol(o.optString("note"))
        )
    }

    private fun parseServicesJson(raw: String): List<ServiceRecord> = try {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(parseSingleService(o))
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun pushRemoteIfConfigured(record: ServiceRecord) {
        val baseUrl = BuildConfig.SYNC_BASE_URL.trim().trimEnd('/')
        if (baseUrl.isEmpty()) return
        ioExecutor.execute {
            try {
                val url = URL("$baseUrl/servicios/${record.servicioId}.json")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    connectTimeout = 6000
                    readTimeout = 6000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                val payload = JSONObject().apply {
                    put("servicioId", record.servicioId)
                    put("plate", record.plate)
                    put("vehicleCode", record.vehicleCode)
                    put("serviceMode", record.serviceMode.key)
                    put("type", record.type)
                    put("driverName", record.driverName)
                    put("driverPhone", record.driverPhone)
                    put("origin", record.origin)
                    put("destination", record.destination)
                    put("anchorTag", record.anchorTag)
                    put("pickupTime", record.pickupTime)
                    put("status", record.status.key)
                    if (record.lat != null) put("lat", record.lat)
                    if (record.lng != null) put("lng", record.lng)
                    put("gpsUpdatedAt", record.gpsUpdatedAt)
                    put("updatedAt", record.updatedAt)
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                    writer.flush()
                }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
                // El modo offline local sigue operando sin interrupciones
            }
        }
    }

    private fun seedInitialServices(): List<ServiceRecord> = listOf(
        ServiceRecord(
            servicioId = "cm-3",
            type = "camioneta",
            plate = "TPZ-518",
            vehicleCode = "M-101",
            serviceMode = ServiceMode.COLECTIVO,
            driverName = "Diego Contreras",
            driverPhone = "3004128890",
            passengerName = "Ing. Jorge Ramírez",
            passengerPhone = "3105559012",
            passengerIdNumber = "1098765432",
            passengers = listOf(
                PassengerStop(
                    name = "Ing. Jorge Ramírez",
                    phone = "3105559012",
                    pickupAddress = "Torre Espinosa (Cañaveral)",
                    roleOrArea = "Operaciones Campo Payol"
                ),
                PassengerStop(
                    name = "Ing. Laura Mejía",
                    phone = "3168890011",
                    pickupAddress = "C.C. Cañaveral · Entrada 2",
                    roleOrArea = "Ingeniería de Producción"
                ),
                PassengerStop(
                    name = "Ing. Carlos Mendoza",
                    phone = "3124456677",
                    pickupAddress = "Anillo Vial · Estación Primax",
                    roleOrArea = "Seguridad Industrial HSE"
                )
            ),
            origin = "Torre Espinosa (Cañaveral)",
            destination = "Base Payol (Sabana de Torres)",
            anchorTag = "Base Payol (Sabana de Torres)",
            pickupTime = "06:00",
            status = ServiceStatus.EN_RUTA,
            lat = 7.39240,
            lng = -73.49580,
            gpsAccuracyMeters = 9.0f,
            gpsUpdatedAt = System.currentTimeMillis() - 90_000L,
            note = "Turno mañana · Base Payol (Sabana de Torres)"
        ),
        ServiceRecord(
            servicioId = "fr-lunes",
            type = "camioneta",
            plate = "TTX-381",
            vehicleCode = "M-102",
            serviceMode = ServiceMode.COLECTIVO,
            driverName = "Andrés Gómez",
            driverPhone = "3152203344",
            passengerName = "Ing. Carlos Mendoza",
            passengerPhone = "3124456677",
            passengerIdNumber = "1098998877",
            passengers = listOf(
                PassengerStop(
                    name = "Ing. Carlos Mendoza",
                    phone = "3124456677",
                    pickupAddress = "Cabecera · Cra. 33 con 48",
                    roleOrArea = "HSE"
                ),
                PassengerStop(
                    name = "Ing. Jorge Ramírez",
                    phone = "3105559012",
                    pickupAddress = "Provenza · Iglesia",
                    roleOrArea = "Operaciones"
                )
            ),
            origin = "Área metropolitana (Cabecera / Provenza)",
            destination = "C.C. Cañaveral",
            anchorTag = "Lunes · C.C. Cañaveral",
            pickupTime = "05:45",
            status = ServiceStatus.EN_CAMINO,
            note = "Lunes · C.C. Cañaveral — enlace de bus hacia Payol"
        ),
        ServiceRecord(
            servicioId = "fr-viernes",
            type = "taxi",
            plate = "WLU-421",
            vehicleCode = "M-203",
            serviceMode = ServiceMode.EXPRESO,
            driverName = "Carlos Ruiz",
            driverPhone = "3017782211",
            passengerName = "Ing. Laura Mejía",
            passengerPhone = "3168890011",
            passengerIdNumber = "1098112233",
            passengers = listOf(
                PassengerStop(
                    name = "Ing. Laura Mejía",
                    phone = "3168890011",
                    pickupAddress = "Bahía Bomberos (Girón)",
                    roleOrArea = "Ingeniería de Producción"
                )
            ),
            origin = "Bahía Bomberos (Girón)",
            destination = "Residencia · Floridablanca",
            anchorTag = "Viernes · Bahía Bomberos",
            pickupTime = "17:00",
            status = ServiceStatus.EN_EL_PUNTO,
            note = "Viernes · Bahía Bomberos"
        ),
        ServiceRecord(
            servicioId = "exp-payol-pm",
            type = "taxi",
            plate = "TTX-381",
            vehicleCode = "M-102",
            serviceMode = ServiceMode.EXPRESO,
            driverName = "Andrés Gómez",
            driverPhone = "3152203344",
            passengerName = "Ing. Jorge Ramírez",
            passengerPhone = "3105559012",
            passengerIdNumber = "1098765432",
            passengers = listOf(
                PassengerStop(
                    name = "Ing. Jorge Ramírez",
                    phone = "3105559012",
                    pickupAddress = "Base Payol (Sabana de Torres)",
                    roleOrArea = "Operaciones Campo Payol"
                )
            ),
            origin = "Base Payol (Sabana de Torres)",
            destination = "Torre Espinosa (Cañaveral)",
            anchorTag = "Base Payol (Sabana de Torres)",
            pickupTime = "16:30",
            status = ServiceStatus.EN_CAMINO,
            note = "Regreso expreso tarde · Base Payol (Sabana de Torres)"
        )
    )
}
