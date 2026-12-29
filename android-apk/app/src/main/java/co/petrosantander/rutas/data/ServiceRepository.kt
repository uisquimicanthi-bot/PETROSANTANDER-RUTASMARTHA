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
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Repositorio unificado local + sincronización REST/Firebase RTDB opcional (SYNC_BASE_URL).
 * - Respaldo local automático si falla la red o si no hay SYNC_BASE_URL configurada.
 * - Ciclo cerrado del conductor: bandeja -> Tomar servicio (GPS ON) -> Finalizado (archiva + GPS OFF).
 * - Vista única del usuario: 1 sola tarjeta priorizando En ruta > En el punto > En camino.
 * - Central/Admin: cola web, cálculo de distancia/ETA, alerta automática y registro de motivo de demora.
 */
object ServiceRepository {

    private const val PREFS_NAME = "petrosantander_rutas_store"
    private const val KEY_SERVICES = "services_v3"
    private const val KEY_SESSIONS = "sessions_v3"
    private const val KEY_NOTIF_LOG = "notif_log_v2"
    private const val KEY_GPS_AUTHORIZED = "driver_gps_authorized"
    private const val KEY_LAST_ROLE = "last_role"
    private const val KEY_LAST_SERVICIO_ID = "last_servicio_id"
    private const val KEY_LAST_USER_QUERY = "last_user_query"
    private const val KEY_LAST_USER_NAME = "last_user_name"
    private const val KEY_LAST_DRIVER_ID = "last_driver_id"
    private const val KEY_LAST_SYNC_AT = "last_sync_at"
    private const val DEFAULT_ADMIN_PIN = "2025"

    private const val STATIONARY_DELAY_MS = 4 * 60_000L // 4 minutos sin moverse >= 35m
    private const val EN_CAMINO_DELAY_MS = 12 * 60_000L // 12 minutos en camino sin llegar

    val OFFICIAL_ANCHORS: List<String> = listOf(
        "Base Payoa (Sabana de Torres)",
        "Lunes · C.C. Cañaveral",
        "Viernes · Bahía Bomberos"
    )

    val DELAY_REASONS: List<String> = listOf(
        "Tráfico pesado",
        "Cierre vial",
        "Espera de pasajero",
        "Falla mecánica",
        "Cola web / reasignación"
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

    /**
     * Servicios para la bandeja del conductor:
     * ESTRICTAMENTE filtrados por la placa del conductor (sin mezclar servicios de otras placas),
     * excluyendo los ya finalizados/cancelados/archivados.
     */
    @Synchronized
    fun getDriverInboxServices(
        context: Context,
        driverCodeOrId: String,
        driverPlate: String
    ): List<ServiceRecord> {
        val normPlate = normalizePlate(driverPlate)
        if (normPlate.isEmpty()) return emptyList()
        return getAllServices(context)
            .filter { !it.archived && it.status != ServiceStatus.FINALIZADO && it.status != ServiceStatus.CANCELADO }
            .filter { svc ->
                normalizePlate(svc.plate) == normPlate &&
                    (svc.status == ServiceStatus.PROGRAMADO ||
                        svc.status == ServiceStatus.EN_CAMINO ||
                        svc.status == ServiceStatus.EN_EL_PUNTO ||
                        svc.status == ServiceStatus.EN_RUTA ||
                        svc.status == ServiceStatus.LIBRE)
            }
            .sortedWith(
                compareByDescending<ServiceRecord> { it.takenByDriver && it.isActiveRun }
                    .thenBy { statusPrioritySort(it.status) }
                    .thenBy { parseMilitaryMinutes(it.scheduledAt.ifBlank { it.pickupTime }) ?: 9999 }
                    .thenByDescending { it.updatedAt }
            )
    }

    @Synchronized
    fun getDriverActiveService(
        context: Context,
        driverCodeOrId: String,
        driverPlate: String
    ): ServiceRecord? {
        val normCode = driverCodeOrId.trim().lowercase(Locale.US)
        val normPlate = normalizePlate(driverPlate)
        return getAllServices(context).firstOrNull { svc ->
            svc.takenByDriver && svc.isActiveRun && (
                (normCode.isNotEmpty() && (
                    svc.driverId.equals(normCode, ignoreCase = true) ||
                        svc.vehicleCode.equals(normCode, ignoreCase = true)
                    )) ||
                    (normPlate.isNotEmpty() && normalizePlate(svc.plate) == normPlate)
                )
        }
    }

    @Synchronized
    fun getArchivedCountForDriver(context: Context, driverCodeOrId: String, driverPlate: String): Int {
        val normCode = driverCodeOrId.trim().lowercase(Locale.US)
        val normPlate = normalizePlate(driverPlate)
        return getAllServices(context).count { svc ->
            (svc.archived || svc.status == ServiceStatus.FINALIZADO || svc.status == ServiceStatus.CANCELADO) && (
                (normCode.isNotEmpty() && svc.driverId.equals(normCode, ignoreCase = true)) ||
                    (normPlate.isNotEmpty() && normalizePlate(svc.plate) == normPlate)
                )
        }
    }

    /**
     * Regla estricta de Usuario: devolver ÚNICAMENTE 1 servicio activo en curso,
     * priorizando: En ruta > En el punto > En camino.
     */
    @Synchronized
    fun findSingleActiveServiceForUser(context: Context, rawIdentifier: String): ServiceRecord? {
        val candidates = findServicesForUser(context, rawIdentifier)
            .filter { it.isActiveRun }
        if (candidates.isEmpty()) return null
        return candidates.sortedWith(
            compareBy<ServiceRecord> { userStatusPriority(it.status) }
                .thenByDescending { it.gpsUpdatedAt }
                .thenByDescending { it.updatedAt }
        ).firstOrNull()
    }

    /**
     * Lista completa de servicios activos y programados del usuario ("Mis servicios"),
     * ordenados por prioridad de ejecución y luego por hora militar.
     */
    @Synchronized
    fun findUserServices(context: Context, rawIdentifier: String): List<ServiceRecord> {
        val matches = if (rawIdentifier.trim().isEmpty()) {
            getAllServices(context)
        } else {
            findServicesForUser(context, rawIdentifier)
        }
        return matches
            .filter { it.isScheduledOrActive }
            .sortedWith(
                compareBy<ServiceRecord> { statusPrioritySort(it.status) }
                    .thenBy { parseMilitaryMinutes(it.pickupTime) ?: 9999 }
                    .thenByDescending { it.updatedAt }
            )
    }

    /**
     * Convierte cualquier hora (ej. "7:00 am", "2:40 pm", "07:00", "18:20") a hora militar 24h HH:MM.
     */
    fun formatMilitaryTime(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        if (Regex("^ahora$", RegexOption.IGNORE_CASE).matches(s)) return "Ahora"
        val mins = parseMilitaryMinutes(s) ?: return s
        return String.format(Locale.US, "%02d:%02d", mins / 60, mins % 60)
    }

    private fun parseMilitaryMinutes(raw: String): Int? {
        val s = raw.trim()
        if (s.isEmpty() || Regex("^ahora$", RegexOption.IGNORE_CASE).matches(s)) return null
        val m = Regex("(\\d{1,2})\\s*:\\s*(\\d{2})(?:\\s*(a\\.?\\s*m\\.?|p\\.?\\s*m\\.?|am|pm))?", RegexOption.IGNORE_CASE).find(s)
            ?: return null
        var hh = m.groupValues[1].toIntOrNull() ?: return null
        val mm = m.groupValues[2].toIntOrNull() ?: return null
        if (hh !in 0..23 || mm !in 0..59) return null
        val mer = m.groupValues[3].lowercase(Locale.US).replace(Regex("[^ap]"), "")
        if (mer == "p" && hh < 12) hh += 12
        if (mer == "a" && hh == 12) hh = 0
        return hh * 60 + mm
    }

    /**
     * Etiqueta compacta con hora militar junto a la recogida (ej. "RECOGIDA 1 · 07:00").
     */
    fun formatPickupTag(index: Int, rawTime: String, baseTime: String, singleTimeForAll: Boolean = false): String {
        val effective = when {
            singleTimeForAll -> formatMilitaryTime(baseTime.ifBlank { rawTime })
            rawTime.isNotBlank() -> formatMilitaryTime(rawTime)
            else -> formatMilitaryTime(resolveColectivoStopPickupTime("", index, baseTime))
        }
        val cleanTime = effective.ifBlank { "Por confirmar" }
        return "RECOGIDA ${index + 1} · $cleanTime"
    }

    /**
     * Privacidad estricta en vistas de Usuario: oculta direcciones exactas de residencia.
     */
    fun sanitizePublicPlaceForUser(raw: String, fallback: String = "Punto de recogida"): String {
        val cleaned = normalizeBasePayol(raw.trim())
        if (cleaned.isEmpty() || isBlankOrPlaceholderAddr(cleaned)) return fallback
        if (hasExactStreetAddress(cleaned)) return fallback
        return cleaned
    }

    /**
     * Sanitiza destino para vista de Usuario manteniendo puntos públicos conocidos.
     */
    fun sanitizeDestinationForUser(svc: ServiceRecord): String {
        val readable = resolveReadableDestination(svc.destination, svc.origin, svc.serviceMode, svc.anchorTag, svc.note)
        return if (hasExactStreetAddress(readable)) "Residencia" else readable
    }

    private fun userStatusPriority(status: ServiceStatus): Int = when (status) {
        ServiceStatus.EN_RUTA -> 0
        ServiceStatus.EN_EL_PUNTO -> 1
        ServiceStatus.EN_CAMINO -> 2
        ServiceStatus.PROGRAMADO -> 3
        else -> 9
    }

    private fun statusPrioritySort(status: ServiceStatus): Int = when (status) {
        ServiceStatus.EN_RUTA -> 0
        ServiceStatus.EN_EL_PUNTO -> 1
        ServiceStatus.EN_CAMINO -> 2
        ServiceStatus.PROGRAMADO -> 3
        ServiceStatus.LIBRE -> 4
        ServiceStatus.FINALIZADO -> 9
        ServiceStatus.CANCELADO -> 10
    }

    /**
     * Tokens normalizados (hasta 10) para consultar whereArrayContainsAny("passengerRefs", ...) en Firestore.
     */
    fun buildUserLookupTokens(rawIdentifier: String, userName: String = ""): List<String> {
        val cleaned = rawIdentifier.trim()
        val tokens = linkedSetOf<String>()
        val normPhone = normalizePhoneLocal(cleaned)
        val normDigits = cleaned.filter { it.isDigit() }
        if (normPhone.length >= 7) tokens.add(normPhone.lowercase(Locale.US))
        if (normDigits.length >= 5) tokens.add(normDigits.lowercase(Locale.US))
        if (cleaned.length >= 3 && !cleaned.contains(" ")) tokens.add(cleaned.lowercase(Locale.US))

        val known = getUserAccounts().firstOrNull { acc ->
            (normPhone.length >= 7 && normalizePhoneLocal(acc.phone) == normPhone) ||
                (normDigits.length >= 5 && acc.idNumber == normDigits) ||
                (userName.isNotBlank() && acc.name.equals(userName.trim(), ignoreCase = true))
        }
        if (known != null) {
            normalizePhoneLocal(known.phone).takeIf { it.length >= 7 }?.let { tokens.add(it.lowercase(Locale.US)) }
            known.idNumber.filter { it.isDigit() }.takeIf { it.length >= 5 }?.let { tokens.add(it.lowercase(Locale.US)) }
        }
        return tokens.take(10)
    }

    @Synchronized
    fun findServicesForUser(context: Context, rawIdentifier: String): List<ServiceRecord> {
        val cleaned = rawIdentifier.trim()
        if (cleaned.isEmpty()) return emptyList()
        val normPhone = normalizePhoneLocal(cleaned)
        val normId = cleaned.filter { it.isDigit() }
        val all = getAllServices(context)

        val lookupTokens = buildUserLookupTokens(cleaned)
        val matched = all.filter { rec ->
            val recPhone = normalizePhoneLocal(rec.passengerPhone)
            val recIdDigits = rec.passengerIdNumber.filter { it.isDigit() }
            val refMatch = lookupTokens.isNotEmpty() &&
                rec.passengerRefs.any { ref -> ref.lowercase(Locale.US) in lookupTokens }
            val phoneMatch = normPhone.length >= 7 && (
                recPhone == normPhone ||
                    rec.effectivePassengers.any { normalizePhoneLocal(it.phone) == normPhone }
                )
            val idMatch = normId.length >= 5 && recIdDigits == normId
            val serviceIdMatch = rec.servicioId.equals(extractServicioId(cleaned), ignoreCase = true)
            refMatch || phoneMatch || idMatch || serviceIdMatch
        }

        if (matched.isNotEmpty()) return matched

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
            }
        }
        return emptyList()
    }

    fun getDriverAccounts(): List<DriverAccount> = listOf(
        DriverAccount("1098401122", "M-101", "1010", "Diego Contreras", "3004128890", "TPZ-518", "M-101", "camioneta", "cm-3"),
        DriverAccount("1098502233", "M-102", "2020", "Andrés Gómez", "3152203344", "TTX-381", "M-102", "camioneta", "fr-lunes"),
        DriverAccount("1098603344", "M-203", "3030", "Carlos Ruiz", "3017782211", "WLU-421", "M-203", "taxi", "fr-viernes")
    )

    fun getUserAccounts(): List<UserAccount> = listOf(
        UserAccount("1098765432", "3105559012", "Ing. Jorge Ramírez", "Operaciones Campo Payoa", "1234"),
        UserAccount("1098112233", "3168890011", "Ing. Laura Mejía", "Ingeniería de Producción", "4321"),
        UserAccount("1098998877", "3124456677", "Ing. Carlos Mendoza", "Seguridad Industrial HSE", "")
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

        val matched = getDriverAccounts().firstOrNull { acc ->
            acc.idNumber.equals(idClean, ignoreCase = true) ||
                acc.code.equals(idClean, ignoreCase = true) ||
                normalizePlate(acc.assignedPlate) == normalizePlate(idClean)
        }
        val targetService = findServiceByIdOrPlate(context, selectedServicioId)

        if (matched != null) {
            if (matched.pin != pinClean) {
                return null to "PIN de turno incorrecto para ${matched.name}."
            }
            val resolved = if (targetService != null) {
                matched.copy(
                    servicioId = targetService.servicioId,
                    assignedPlate = targetService.plate,
                    vehicleType = targetService.type
                )
            } else matched
            return resolved to null
        }

        val fallbackSvc = targetService ?: getAllServices(context).firstOrNull()
        val plate = fallbackSvc?.plate ?: "TTX-381"
        val code = fallbackSvc?.vehicleCode?.ifBlank { idClean.uppercase() } ?: idClean.uppercase()
        return DriverAccount(
            idNumber = idClean,
            code = code,
            pin = pinClean,
            name = fallbackSvc?.driverName?.ifBlank { "Conductor $code" } ?: "Conductor $code",
            phone = fallbackSvc?.driverPhone.orEmpty(),
            assignedPlate = plate,
            vehicleCode = code,
            vehicleType = fallbackSvc?.type ?: "camioneta",
            servicioId = fallbackSvc?.servicioId.orEmpty()
        ) to null
    }

    fun authenticateUser(
        context: Context,
        rawIdOrPhone: String,
        optionalPin: String
    ): Triple<UserAccount?, ServiceRecord?, String?> {
        val input = rawIdOrPhone.trim()
        if (input.isEmpty()) {
            return Triple(null, null, "Ingresa tu cédula o número de celular.")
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
                return Triple(null, null, "PIN opcional incorrecto. Déjalo vacío o usa el asignado.")
            }
        }

        val allRoutes = findServicesForUser(context, input)
        if (matchedAccount == null && allRoutes.isEmpty()) {
            return Triple(null, null, "No encontramos usuario para '$input'. Prueba con 3105559012 o 1098765432.")
        }

        val activeOne = findSingleActiveServiceForUser(context, input)
        val resolvedAccount = matchedAccount ?: UserAccount(
            idNumber = if (digits.length >= 6) digits else "",
            phone = normPhone,
            name = allRoutes.firstOrNull()?.passengerName?.ifBlank { "Pasajero" } ?: "Pasajero",
            roleOrArea = "Usuario autorizado"
        )
        return Triple(resolvedAccount, activeOne, null)
    }

    fun authenticateAdmin(rawPin: String): String? {
        val pin = rawPin.trim()
        if (pin.length < 4) return "Ingresa la clave de Central (mínimo 4 dígitos)."
        if (pin != DEFAULT_ADMIN_PIN && pin != "1234") {
            return "Clave de Central no válida."
        }
        return null
    }

    /**
     * Toma un servicio desde la bandeja del conductor:
     * activa estado EN_CAMINO / EN_RUTA, habilita GPS en vivo y sincroniza con Central.
     */
    @Synchronized
    fun takeService(
        context: Context,
        servicioId: String,
        driverId: String,
        driverName: String,
        driverPlate: String,
        initialStatus: ServiceStatus = ServiceStatus.EN_CAMINO
    ): ServiceRecord? {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) return null
        val current = list[idx]
        val now = System.currentTimeMillis()
        val updated = current.copy(
            driverId = driverId.ifBlank { current.driverId },
            driverName = driverName.ifBlank { current.driverName },
            plate = driverPlate.trim().uppercase().ifEmpty { current.plate },
            status = if (current.status == ServiceStatus.LIBRE || current.status == ServiceStatus.PROGRAMADO) initialStatus else current.status,
            takenByDriver = true,
            archived = false,
            driverTakenAt = if (current.driverTakenAt > 0L) current.driverTakenAt else now,
            lastMovedAt = if (current.lastMovedAt > 0L) current.lastMovedAt else now,
            updatedAt = now
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        pushRemoteIfConfigured(updated)
        FirebaseBackend.syncActiveServiceState(context, updated)
        return updated
    }

    /**
     * Actualiza estado. Si pasa a FINALIZADO, archiva la tarjeta de inmediato
     * y libera takenByDriver para cerrar el ciclo y detener el GPS en vivo.
     */
    @Synchronized
    fun updateStatus(context: Context, servicioId: String, nextStatus: ServiceStatus): ServiceRecord? {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) return null
        val current = list[idx]
        val now = System.currentTimeMillis()
        val isFinishing = nextStatus == ServiceStatus.FINALIZADO || nextStatus == ServiceStatus.CANCELADO
        val updated = current.copy(
            status = nextStatus,
            takenByDriver = if (isFinishing) false else true,
            archived = isFinishing,
            gpsActive = if (isFinishing) false else current.gpsActive,
            driverTakenAt = if (current.driverTakenAt > 0L) current.driverTakenAt else now,
            updatedAt = now
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        pushRemoteIfConfigured(updated)
        FirebaseBackend.syncActiveServiceState(context, updated)
        if (isFinishing) {
            FirebaseBackend.markLiveGpsInactive(context, updated.servicioId, nextStatus)
        }
        return updated
    }

    @Synchronized
    fun updateServiceAnchor(context: Context, servicioId: String, anchor: String): ServiceRecord? {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) return null
        val cleanAnchor = normalizeBasePayol(anchor.trim())
        val updated = list[idx].copy(
            anchorTag = cleanAnchor,
            note = cleanAnchor,
            updatedAt = System.currentTimeMillis()
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        pushRemoteIfConfigured(updated)
        FirebaseBackend.syncActiveServiceState(context, updated)
        return updated
    }

    @Synchronized
    fun reportDelayReason(context: Context, servicioId: String, reason: String): ServiceRecord? {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) return null
        val now = System.currentTimeMillis()
        val updated = list[idx].copy(
            delayReason = reason.trim(),
            delayReportedAt = if (reason.isBlank()) 0L else now,
            updatedAt = now
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        pushRemoteIfConfigured(updated)
        FirebaseBackend.syncActiveServiceState(context, updated)
        return updated
    }

    @Synchronized
    fun updateLocation(
        context: Context,
        servicioId: String,
        lat: Double,
        lng: Double,
        accuracyMeters: Float,
        heading: Float? = null,
        speed: Float? = null
    ): ServiceRecord? {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) return null
        val current = list[idx]
        if (!current.isActiveRun) return current

        val now = System.currentTimeMillis()
        val moved = if (current.lat != null && current.lng != null) {
            haversineKm(current.lat, current.lng, lat, lng) * 1000.0 >= 15.0
        } else {
            true
        }
        val updated = current.copy(
            lat = lat,
            lng = lng,
            heading = heading ?: current.heading,
            speed = speed ?: current.speed,
            gpsActive = true,
            gpsAccuracyMeters = accuracyMeters,
            gpsUpdatedAt = now,
            lastMovedAt = if (moved) now else (if (current.lastMovedAt > 0L) current.lastMovedAt else now),
            updatedAt = now
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        pushRemoteIfConfigured(updated)
        FirebaseBackend.publishLiveGps(context, updated)
        return updated
    }

    @Synchronized
    fun setGpsActiveState(context: Context, servicioId: String, active: Boolean) {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(servicioId, ignoreCase = true) }
        if (idx < 0) {
            if (!active) FirebaseBackend.setLiveGpsActive(context, servicioId, false)
            return
        }
        val current = list[idx]
        val updated = current.copy(
            gpsActive = active,
            updatedAt = System.currentTimeMillis()
        )
        list[idx] = updated
        saveServicesLocal(context, list)
        FirebaseBackend.setLiveGpsActive(context, current.servicioId, active, current.status.key)
        FirebaseBackend.syncActiveServiceState(context, updated)
    }

    /**
     * Evalúa demora automática (sin moverse >= 4 min o > 12 min en camino) + distancia/ETA al pickup.
     */
    fun assessDelayAndEta(svc: ServiceRecord, nowMs: Long = System.currentTimeMillis()): DelayAssessment {
        val pickupCoords = resolvePickupCoords(svc)
        val distKm = if (svc.hasGps && pickupCoords != null) {
            haversineKm(svc.lat!!, svc.lng!!, pickupCoords.first, pickupCoords.second)
        } else null
        val etaMin = distKm?.let { km ->
            maxOf(1, ((km / 24.0) * 60.0).roundToInt()) // velocidad urbana promedio 24 km/h
        }

        val lastMoveRef = when {
            svc.lastMovedAt > 0L -> svc.lastMovedAt
            svc.gpsUpdatedAt > 0L -> svc.gpsUpdatedAt
            svc.driverTakenAt > 0L -> svc.driverTakenAt
            else -> svc.updatedAt
        }
        val stationaryMin = if (svc.isActiveRun && nowMs > lastMoveRef) (nowMs - lastMoveRef) / 60_000L else 0L
        val elapsedEnCaminoMs = if (svc.status == ServiceStatus.EN_CAMINO && svc.driverTakenAt > 0L) {
            nowMs - svc.driverTakenAt
        } else 0L

        val stationaryFlag = svc.isActiveRun && svc.status != ServiceStatus.EN_EL_PUNTO && (nowMs - lastMoveRef) >= STATIONARY_DELAY_MS
        val latePickupFlag = svc.status == ServiceStatus.EN_CAMINO && elapsedEnCaminoMs >= EN_CAMINO_DELAY_MS
        val hasManualReason = svc.delayReason.isNotBlank()
        val isDelayed = stationaryFlag || latePickupFlag || hasManualReason

        val label = when {
            hasManualReason -> svc.delayReason
            stationaryFlag -> "Sin movimiento (${stationaryMin} min)"
            latePickupFlag -> "Demora en llegada (${elapsedEnCaminoMs / 60_000L} min)"
            else -> ""
        }
        return DelayAssessment(
            isDelayed = isDelayed,
            reasonLabel = label,
            distanceKm = distKm,
            etaMinutes = etaMin,
            stationaryMinutes = stationaryMin
        )
    }

    fun resolvePickupCoords(svc: ServiceRecord): Pair<Double, Double>? {
        if (svc.pickupLat != null && svc.pickupLng != null) {
            return svc.pickupLat to svc.pickupLng
        }
        val txt = normalizeBasePayol("${svc.origin} ${svc.anchorTag}").lowercase(Locale.getDefault())
        return when {
            txt.contains("payoa") || txt.contains("payol") || txt.contains("sabana de torres") -> 7.3917 to -73.4957
            txt.contains("torre espinosa") -> 7.0689 to -73.1056
            txt.contains("cañaveral") || txt.contains("canaveral") -> 7.0663 to -73.1070
            txt.contains("natura") -> 7.0698 to -73.1045
            txt.contains("bomberos") || txt.contains("girón") || txt.contains("giron") -> 7.0682 to -73.1695
            txt.contains("cabecera") -> 7.1157 to -73.1118
            txt.contains("provenza") -> 7.0975 to -73.1140
            txt.contains("aeropuerto") || txt.contains("palonegro") -> 7.1265 to -73.1848
            else -> 7.0950 to -73.1160 // Centro área metropolitana Bucaramanga/Floridablanca
        }
    }

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * asin(sqrt(a))
        return r * c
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
            destination = resolveReadableDestination(
                destination.trim().ifEmpty { list[idx].destination },
                origin.trim().ifEmpty { list[idx].origin },
                list[idx].serviceMode,
                list[idx].anchorTag,
                list[idx].note
            ),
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
        anchorTag: String,
        sendToQueueOnly: Boolean = true,
        sourceQueue: String = "central"
    ): ServiceRecord {
        val cleanPlate = plate.trim().uppercase().ifEmpty { "TTX-381" }
        val newId = "srv-" + UUID.randomUUID().toString().take(4).lowercase(Locale.US)
        val cleanPhone = normalizePhoneLocal(passengerPhone)
        val cleanOrigin = normalizeBasePayol(origin.trim()).ifEmpty { "Por confirmar" }
        val cleanDest = resolveReadableDestination(destination, cleanOrigin, mode, anchorTag, anchorTag)
        val now = System.currentTimeMillis()
        val matchedDriver = getDriverAccounts().firstOrNull { normalizePlate(it.assignedPlate) == normalizePlate(cleanPlate) }
        val record = ServiceRecord(
            servicioId = newId,
            type = if (type.equals("camioneta", ignoreCase = true)) "camioneta" else "taxi",
            plate = cleanPlate,
            vehicleCode = matchedDriver?.code ?: "M-${(100..299).random()}",
            serviceMode = mode,
            driverId = matchedDriver?.code.orEmpty(),
            driverName = driverName.trim().ifEmpty { matchedDriver?.name ?: "Conductor por asignar" },
            driverPhone = normalizePhoneLocal(driverPhone).ifEmpty { matchedDriver?.phone.orEmpty() },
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
            status = if (sendToQueueOnly) ServiceStatus.LIBRE else ServiceStatus.EN_CAMINO,
            takenByDriver = !sendToQueueOnly,
            archived = false,
            sourceQueue = sourceQueue,
            driverTakenAt = if (sendToQueueOnly) 0L else now,
            updatedAt = now,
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
            if (svc.archived || svc.status == ServiceStatus.FINALIZADO || svc.status == ServiceStatus.CANCELADO) return@forEach
            val ref = svc.anchorTag.ifBlank { resolveAnchorReference(svc) }
            val dId = "${svc.servicioId}|driver"
            items.add(
                NotificationQueueItem(
                    id = dId,
                    servicioId = svc.servicioId,
                    plate = svc.plate,
                    vehicleType = svc.type,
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
                val roleLbl = if (svc.serviceMode == ServiceMode.COLECTIVO) "Pasajero P${idx + 1}" else "Usuario"
                items.add(
                    NotificationQueueItem(
                        id = uId,
                        servicioId = svc.servicioId,
                        plate = svc.plate,
                        vehicleType = svc.type,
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

    const val PUBLIC_INFO_BASE_URL = "https://uisquimicanthi-bot.github.io/PETROSANTANDER-RUTASMARTHA/"

    fun findLastOrActiveService(context: Context): ServiceRecord? {
        val lastId = prefs(context).getString(KEY_LAST_SERVICIO_ID, "").orEmpty().trim()
        if (lastId.isNotEmpty()) {
            findServiceByIdOrPlate(context, lastId)?.let { return it }
        }
        val all = getAllServices(context)
        return all.firstOrNull { !it.archived && it.status != ServiceStatus.FINALIZADO && it.status != ServiceStatus.CANCELADO }
            ?: all.firstOrNull()
    }

    private val DAILY_FOOTER_PHRASES = listOf(
        "SU SEGURIDAD ES NUESTRA PRIORIDAD EN CADA RUTA",
        "VIAJE TRANQUILO, LLEGAMOS A TIEMPO Y SEGUROS",
        "CUIDAMOS CADA KILÓMETRO DE SU TRAYECTO",
        "CONDUCCIÓN RESPONSABLE, SERVICIO CONFIABLE",
        "EL CINTURÓN DE SEGURIDAD PROTEGE SU VIDA",
        "PUNTUALIDAD Y RESPETO EN CADA DESPLAZAMIENTO",
        "SERVICIO EJECUTIVO CON ESTÁNDAR DE SEGURIDAD",
        "CONDUZCA CON PRUDENCIA, LO ESPERAN EN CASA",
        "COMPROMETIDOS CON SU BIENESTAR EN LA VÍA",
        "CADA VIAJE CUENTA: SEGURIDAD Y PUNTUALIDAD"
    )

    fun getDailyFooterPhrase(): String {
        val cal = java.util.Calendar.getInstance()
        val dayUtc = java.util.TimeZone.getTimeZone("UTC").let { tz ->
            val u = java.util.Calendar.getInstance(tz)
            u.clear()
            u.set(cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH))
            u.timeInMillis / 86_400_000L
        }
        val idx = ((dayUtc % DAILY_FOOTER_PHRASES.size) + DAILY_FOOTER_PHRASES.size) % DAILY_FOOTER_PHRASES.size
        return DAILY_FOOTER_PHRASES[idx.toInt()]
    }

    fun buildTarjeticaMessage(svc: ServiceRecord, isDriver: Boolean, stopIndex: Int = 0): String {
        return ""
    }

    fun resolveAnchorReference(svc: ServiceRecord): String {
        val text = normalizeBasePayol("${svc.origin} ${svc.destination} ${svc.note} ${svc.anchorTag}")
            .lowercase(Locale.getDefault())
        return when {
            text.contains("payoa") || text.contains("payol") || text.contains("sabana de torres") -> "Base Payoa (Sabana de Torres)"
            text.contains("lunes") && (text.contains("ñaveral") || text.contains("canaveral")) -> "Lunes · C.C. Cañaveral"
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
                    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                    if (body.isNotBlank() && body.trim() != "null") {
                        if (mergeRemoteJson(appCtx, body)) {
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
            mergeRemoteList(context, remoteList) > 0
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun mergeRemoteJsonArray(context: Context, arr: JSONArray): Int {
        val list = mutableListOf<ServiceRecord>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val parsed = parseSingleService(o)
            if (parsed.servicioId.isNotBlank()) list.add(parsed)
        }
        return if (list.isEmpty()) 0 else mergeRemoteList(context, list)
    }

    /**
     * Actualiza la caché local con el snapshot filtrado por placa proveniente de active_services.
     * Solo reemplaza/actualiza registros de esa placa sin mezclar ni borrar servicios de otras placas.
     */
    @Synchronized
    fun replaceRemoteActiveServicesForPlate(
        context: Context,
        plateKey: String,
        activeArray: JSONArray,
        remoteActiveIds: Set<String>
    ): Int {
        val byId = getAllServices(context).associateBy { it.servicioId.lowercase(Locale.US) }.toMutableMap()
        val now = System.currentTimeMillis()
        var changed = 0

        for (i in 0 until activeArray.length()) {
            val o = activeArray.optJSONObject(i) ?: continue
            val remote = parseSingleService(o)
            val key = remote.servicioId.lowercase(Locale.US)
            if (key.isEmpty()) continue
            val existing = byId[key]
            val mergedRecord = if (!remote.hasGps && existing != null && existing.hasGps) {
                remote.copy(
                    lat = existing.lat,
                    lng = existing.lng,
                    heading = existing.heading,
                    speed = existing.speed,
                    gpsActive = existing.gpsActive ?: remote.gpsActive,
                    gpsAccuracyMeters = existing.gpsAccuracyMeters,
                    gpsUpdatedAt = existing.gpsUpdatedAt,
                    lastMovedAt = existing.lastMovedAt,
                    takenByDriver = existing.takenByDriver || remote.takenByDriver
                )
            } else {
                remote
            }
            byId[key] = mergedRecord
            changed += 1
        }

        // Archivar servicios remotos de ESTA placa que ya no aparecen activos en Firestore
        val lowerActiveIds = remoteActiveIds.map { it.lowercase(Locale.US) }.toSet()
        byId.entries.toList().forEach { (key, svc) ->
            val samePlate = normalizePlate(svc.plate) == plateKey
            val recentlyModifiedLocally = (now - svc.updatedAt) < 8_000L
            if (samePlate && svc.sourceQueue == "web" && !svc.archived &&
                key !in lowerActiveIds && !recentlyModifiedLocally
            ) {
                byId[key] = svc.copy(archived = true, status = ServiceStatus.FINALIZADO, gpsActive = false)
                changed += 1
            }
        }

        if (changed > 0) {
            saveServicesLocal(context, byId.values.toList())
            prefs(context).edit().putLong(KEY_LAST_SYNC_AT, now).apply()
        }
        return changed
    }

    @Synchronized
    private fun mergeRemoteList(context: Context, remoteList: List<ServiceRecord>): Int {
        val byId = getAllServices(context).associateBy { it.servicioId.lowercase(Locale.US) }.toMutableMap()
        var merged = 0
        remoteList.forEach { remote ->
            val key = remote.servicioId.lowercase(Locale.US)
            if (key.isEmpty()) return@forEach
            val existing = byId[key]
            if (existing == null || remote.updatedAt >= existing.updatedAt) {
                // Conservar última lectura GPS en vivo si la hoja web aún no trae lat/lng
                val preserved = if (!remote.hasGps && existing != null && existing.hasGps) {
                    remote.copy(
                        lat = existing.lat,
                        lng = existing.lng,
                        heading = existing.heading,
                        speed = existing.speed,
                        gpsActive = existing.gpsActive,
                        gpsAccuracyMeters = existing.gpsAccuracyMeters,
                        gpsUpdatedAt = existing.gpsUpdatedAt,
                        lastMovedAt = existing.lastMovedAt
                    )
                } else remote
                byId[key] = preserved
                merged += 1
            }
        }
        if (merged > 0) {
            saveServicesLocal(context, byId.values.toList())
            prefs(context).edit().putLong(KEY_LAST_SYNC_AT, System.currentTimeMillis()).apply()
        }
        return merged
    }

    @Synchronized
    fun applyLiveGpsFixLocal(context: Context, fix: FirebaseBackend.LiveGpsFix) {
        val list = getAllServices(context).toMutableList()
        val idx = list.indexOfFirst { it.servicioId.equals(fix.servicioId, ignoreCase = true) }
        if (idx < 0) return
        val current = list[idx]
        val nextStatus = if (fix.statusKey.isNotBlank()) ServiceStatus.fromKey(fix.statusKey) else current.status
        val moved = if (current.lat != null && current.lng != null) {
            haversineKm(current.lat, current.lng, fix.lat, fix.lng) * 1000.0 >= 15.0
        } else true
        val ts = if (fix.updatedAtMs > 0L) fix.updatedAtMs else System.currentTimeMillis()
        val isDeactivated = fix.gpsActive == false
        list[idx] = current.copy(
            lat = fix.lat,
            lng = fix.lng,
            heading = fix.heading ?: current.heading,
            speed = fix.speed ?: current.speed,
            gpsActive = fix.gpsActive ?: current.gpsActive,
            gpsAccuracyMeters = fix.accuracyMeters ?: current.gpsAccuracyMeters,
            gpsUpdatedAt = if (isDeactivated && current.gpsUpdatedAt > 0L) current.gpsUpdatedAt else ts,
            lastMovedAt = if (moved && !isDeactivated) ts else current.lastMovedAt,
            status = nextStatus,
            plate = fix.plate.ifBlank { current.plate },
            updatedAt = maxOf(current.updatedAt, ts)
        )
        saveServicesLocal(context, list)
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

    fun normalizeBasePayol(raw: String): String {
        val baseFixed = raw
            .replace(Regex("\\bbase\\s+(?:v[aá]lladol(?:id)?|pay[oó]l|pay[oó]n)\\b", RegexOption.IGNORE_CASE), "Base Payoa")
            .replace(Regex("\\bcampo\\s+(?:v[aá]lladol(?:id)?|pay[oó]l|pay[oó]n)\\b", RegexOption.IGNORE_CASE), "Campo Payoa")
            .replace(Regex("\\b(?:v[aá]lladol(?:id)?|pay[oó]l|pay[oó]n)\\b", RegexOption.IGNORE_CASE), "Payoa")
        return normalizeAddressForMaps(baseFixed)
    }

    fun isNumericOrBareId(raw: String): Boolean {
        val clean = raw.trim()
        if (clean.isEmpty()) return true
        return Regex("^(?:id\\s*[:#]?\\s*)?#?\\s*\\d+(?:[\\s\\-_]\\d+)*$", RegexOption.IGNORE_CASE).matches(clean) ||
            Regex("^(?:srv|fr|tx|cm|unit|stop|usr|drv)[-_][a-z0-9-]+$", RegexOption.IGNORE_CASE).matches(clean) ||
            Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE).matches(clean)
    }

    fun resolveReadableDestination(
        rawDest: String,
        rawOrigin: String,
        mode: ServiceMode,
        anchorTag: String = "",
        note: String = ""
    ): String {
        val originText = normalizeBasePayol(rawOrigin)
        val cleaned = normalizeBasePayol(rawDest)
        val isBomberosOrigin = originText.contains("bomberos", ignoreCase = true)
        if (isBomberosOrigin && (
                isNumericOrBareId(cleaned) ||
                Regex("^(?:por confirmar|regreso a domicilio|domicilio|residencia|bah[íi]a\\s*bomberos.*|bomberos.*)$", RegexOption.IGNORE_CASE).matches(cleaned)
            )
        ) {
            return "Residencia"
        }
        if (cleaned.isNotEmpty() && !isNumericOrBareId(cleaned)) {
            return cleaned
        }
        val ctxText = "$anchorTag $note".lowercase(Locale.getDefault())
        return when {
            ctxText.contains("torre picasso") -> "Torre Picasso"
            ctxText.contains("torre espinosa") -> "Torre Espinosa"
            ctxText.contains("aeropuerto") || ctxText.contains("palonegro") -> "Aeropuerto Palonegro"
            ctxText.contains("natura") -> "Centro Empresarial Natura"
            ctxText.contains("bomberos") -> "Bahía Bomberos"
            ctxText.contains("payoa") || ctxText.contains("payol") || ctxText.contains("payón") || ctxText.contains("payon") || ctxText.contains("sabana de torres") -> "Base Payoa (Sabana de Torres)"
            ctxText.contains("cañaveral") || ctxText.contains("canaveral") -> "C.C. Cañaveral"
            ctxText.contains("sonesta") -> "Hotel Sonesta"
            ctxText.contains("rosales") -> "Hotel Rosales"
            else -> "Por confirmar"
        }
    }

    fun hasExactStreetAddress(addr: String): Boolean {
        val clean = addr.trim()
        if (clean.isEmpty()) return false
        if (Regex("^(?:por confirmar|direcci[oó]n por confirmar|sin direcci[oó]n|barrio pendiente|residencia|domicilio|regreso a domicilio)$", RegexOption.IGNORE_CASE).matches(clean)) {
            return false
        }
        if (isNumericOrBareId(clean)) return false
        return Regex(
            "\\b(?:calle|cl\\.?|carrera|cra\\.?|kr\\.?|avenida|av\\.?|diagonal|dg\\.?|transversal|tv\\.?|manzana|mz\\.?|torre|apto\\.?|apartamento|casa|cs\\.?|conjunto|conj\\.?|edificio|ed\\.?|bloque|blq\\.?|int\\.?|interior|km\\.?|kil[oó]metro|via|v[íi]a|vereda|local|piso|lote)\\b|#|\\d+\\s*-\\s*\\d+",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(clean)
    }

    fun isBlankOrPlaceholderAddr(raw: String): Boolean {
        val clean = raw.trim()
        if (clean.isEmpty() || isNumericOrBareId(clean)) return true
        return Regex("^(?:por confirmar|direcci[oó]n por confirmar|sin direcci[oó]n|barrio pendiente|\\(barrio pendiente\\)|pendiente|pendiente_revision|otra|residencia|domicilio|regreso a domicilio|null|n/a|-|—)$", RegexOption.IGNORE_CASE).matches(clean)
    }

    private fun extractAddressFromJson(obj: JSONObject, depth: Int = 0): String {
        if (depth > 2) return ""
        val primaryKeys = listOf(
            "direccionExacta",
            "direccion_exacta",
            "direccion",
            "direccion_limpia",
            "direccionLimpia",
            "direccionEntrega",
            "direccion_entrega",
            "direccion_original",
            "pickupAddress",
            "address",
            "pickup",
            "ubicacion"
        )
        val collected = mutableListOf<String>()
        primaryKeys.forEach { key ->
            val v = obj.optString(key, "").trim()
            if (v.isNotEmpty() && !isBlankOrPlaceholderAddr(v)) {
                collected.add(normalizeAddressForMaps(v))
            }
        }
        listOf("usuario", "user", "pasajero", "passenger", "cliente", "datos").forEach { nk ->
            val sub = obj.optJSONObject(nk)
            if (sub != null) {
                val subAddr = extractAddressFromJson(sub, depth + 1)
                if (subAddr.isNotEmpty() && !isBlankOrPlaceholderAddr(subAddr)) {
                    collected.add(subAddr)
                }
            }
        }
        val compParts = mutableListOf<String>()
        listOf("barrio", "sector", "complemento").forEach { sk ->
            val v = obj.optString(sk, "").trim()
            if (v.isNotEmpty() && !isBlankOrPlaceholderAddr(v)) {
                compParts.add(normalizeAddressForMaps(v))
            }
        }
        val exact = collected.filter { hasExactStreetAddress(it) }
        var best = exact.maxByOrNull { it.length } ?: collected.maxByOrNull { it.length } ?: ""
        if (best.isNotEmpty() && compParts.isNotEmpty()) {
            val low = best.lowercase(Locale.US)
            compParts.forEach { part ->
                val core = part.replace(Regex("^barrio\\s+", RegexOption.IGNORE_CASE), "").lowercase(Locale.US)
                if (core.isNotEmpty() && !low.contains(core)) {
                    best = "$best, $part"
                }
            }
            return best
        }
        return best.ifEmpty { compParts.joinToString(", ") }
    }

    fun resolveColectivoStopPickupTime(stopPickupTime: String, stopIndex: Int, baseTime: String): String {
        val own = stopPickupTime.trim()
        if (own.isNotEmpty()) return own
        val base = baseTime.trim()
        if (base.isEmpty() || Regex("^ahora$", RegexOption.IGNORE_CASE).matches(base)) {
            return base.ifEmpty { "Ahora" }
        }
        val m = Regex("(\\d{1,2})\\s*:\\s*(\\d{2})(?:\\s*(a\\.?\\s*m\\.?|p\\.?\\s*m\\.?|am|pm))?", RegexOption.IGNORE_CASE).find(base)
            ?: return base
        var hh = m.groupValues[1].toIntOrNull() ?: return base
        val mm = m.groupValues[2].toIntOrNull() ?: return base
        if (hh !in 0..23 || mm !in 0..59) return base
        val mer = m.groupValues[3].lowercase(Locale.US).replace(Regex("[^ap]"), "")
        if (mer == "p" && hh < 12) hh += 12
        if (mer == "a" && hh == 12) hh = 0
        val offset = when (stopIndex) {
            0 -> 0
            1 -> 20
            2 -> 35
            else -> stopIndex * 20
        }
        val total = ((hh * 60 + mm + offset) % 1440 + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    fun resolveDriverStopDisplay(rawAddr: String, fallbackZone: String = ""): Pair<String, String> {
        val candidate = normalizeAddressForMaps(rawAddr)
        val exactAddr = if (!isBlankOrPlaceholderAddr(candidate)) candidate else "Dirección por confirmar"
        var sector = fallbackZone.trim()
        if (sector.isNotEmpty() && (hasExactStreetAddress(sector) || isBlankOrPlaceholderAddr(sector))) {
            sector = ""
        }
        if (sector.isEmpty() && exactAddr != "Dirección por confirmar") {
            val parts = exactAddr.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                val nonCity = parts.drop(1).firstOrNull {
                    !Regex("^(?:bucaramanga|floridablanca|gir[oó]n|piedecuesta|santander|colombia|barrio pendiente|\\(barrio pendiente\\))$", RegexOption.IGNORE_CASE).matches(it)
                }
                sector = (nonCity ?: parts.last())
                    .replace(Regex("^barrio\\s+", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("\\(barrio pendiente\\)", RegexOption.IGNORE_CASE), "")
                    .trim()
            }
        }
        if (sector.isEmpty() && exactAddr != "Dirección por confirmar") {
            val bMatch = Regex("\\bbarrio\\s+([^,]+)", RegexOption.IGNORE_CASE).find(exactAddr)
            if (bMatch != null) sector = bMatch.groupValues[1].trim()
        }
        return (sector.ifEmpty { if (exactAddr != "Dirección por confirmar") "Área Metropolitana" else "Por confirmar" }) to exactAddr
    }

    fun normalizeAddressForMaps(raw: String): String {
        var s = raw.replace(Regex("\\s+"), " ").trim()
        if (s.isEmpty()) return ""
        s = s
            .replace(Regex("\\b(?:n[uú]mero|n[uú]m\\.?|nro\\.?|no\\.?|n[°º]\\.?)\\s*(?=\\d)", RegexOption.IGNORE_CASE), "# ")
            .replace(Regex("(\\d[a-zA-Z]?)\\s+n\\.?\\s*(?=\\d)", RegexOption.IGNORE_CASE), "$1 # ")
            .replace(Regex("\\s*#\\s*"), " # ")
            .replace(Regex("(#\\s*)+"), "# ")
            .replace(Regex("\\s+,"), ",")
            .replace(Regex("\\s{2,}"), " ")
            .trim()

        val lowerWords = setOf("de", "del", "la", "las", "el", "los", "y", "e", "en", "a", "al", "por", "con", "sin", "para")
        val keepUpper = setOf("HSE", "UIS", "S.A.", "SAS", "C.C.", "C.E.", "KM")
        val properMap = mapOf(
            "canaveral" to "Cañaveral", "cañaveral" to "Cañaveral",
            "giron" to "Girón", "girón" to "Girón",
            "bahia" to "Bahía", "bahía" to "Bahía",
            "payoa" to "Payoa", "floridablanca" to "Floridablanca",
            "bucaramanga" to "Bucaramanga", "piedecuesta" to "Piedecuesta",
            "sabana" to "Sabana", "torres" to "Torres",
            "bomberos" to "Bomberos", "natura" to "Natura",
            "palonegro" to "Palonegro", "aeropuerto" to "Aeropuerto",
            "espinosa" to "Espinosa", "sonesta" to "Sonesta",
            "caracoli" to "Caracolí", "caracolí" to "Caracolí",
            "paicol" to "Paicol", "cll" to "Cll", "cra" to "Cra",
            "kr" to "Kr", "dg" to "Dg", "tv" to "Tv", "av" to "Av",
            "brr" to "Brr", "mz" to "Mz", "cs" to "Cs", "apto" to "Apto",
            "int" to "Int", "ed" to "Ed", "conj" to "Conj", "urb" to "Urb",
            "et" to "Et", "of" to "Of", "bis" to "Bis", "bga" to "Bga"
        )
        val esLocale = Locale("es", "CO")
        val tokenRegex = Regex("^([(\"']*)(.*?)([.,;:)\"']*)$")
        var capNext = true
        return s.split(" ").mapIndexed { idx, tok ->
            if (tok.isEmpty() || tok in listOf("#", "·", "→", "/", "-")) {
                capNext = true
                return@mapIndexed tok
            }
            val m = tokenRegex.find(tok) ?: return@mapIndexed tok
            val lead = m.groupValues[1]
            val core = m.groupValues[2]
            val trail = m.groupValues[3]
            if (core.isEmpty()) {
                if (trail.any { it in ",.:;·" }) capNext = true
                return@mapIndexed tok
            }
            val up = core.uppercase(esLocale)
            val result = when {
                up in keepUpper -> up
                core.any { it.isDigit() } -> core.replace(Regex("(\\d)([a-zA-Z]+)")) { mr ->
                    mr.groupValues[1] + mr.groupValues[2].uppercase(esLocale)
                }
                properMap.containsKey(core.lowercase(esLocale)) -> properMap[core.lowercase(esLocale)]!!
                !capNext && idx > 0 && core.lowercase(esLocale) in lowerWords -> core.lowercase(esLocale)
                else -> core.lowercase(esLocale).replaceFirstChar { it.titlecase(esLocale) }
            }
            capNext = trail.any { it in ",.:;" }
            "$lead$result$trail"
        }.joinToString(" ").replace(Regex("\\s+,"), ",").replace(Regex("\\s{2,}"), " ").trim()
    }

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
            s.passengers.take(8).forEach { p ->
                val cleanAddr = normalizeBasePayol(p.pickupAddress)
                val cleanPhone = normalizePhoneLocal(p.phone)
                paxArr.put(
                    JSONObject().apply {
                        put("name", p.name)
                        put("phone", cleanPhone)
                        put("telefono", cleanPhone)
                        put("pickupAddress", cleanAddr)
                        put("direccion", cleanAddr)
                        put("barrio", p.barrio)
                        put("zona", p.zona)
                        put("pickupTime", p.pickupTime)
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
                put("driverId", s.driverId)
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
                put("scheduledAt", s.scheduledAt)
                if (s.passengerRefs.isNotEmpty()) {
                    val refsArr = JSONArray()
                    s.passengerRefs.take(30).forEach { refsArr.put(it) }
                    put("passengerRefs", refsArr)
                }
                put("status", s.status.key)
                if (s.lat != null) put("lat", s.lat)
                if (s.lng != null) put("lng", s.lng)
                if (s.heading != null) put("heading", s.heading.toDouble())
                if (s.speed != null) put("speed", s.speed.toDouble())
                if (s.gpsActive != null) put("gpsActive", s.gpsActive)
                if (s.pickupLat != null) put("pickupLat", s.pickupLat)
                if (s.pickupLng != null) put("pickupLng", s.pickupLng)
                if (s.gpsAccuracyMeters != null) put("gpsAccuracyMeters", s.gpsAccuracyMeters.toDouble())
                put("gpsUpdatedAt", s.gpsUpdatedAt)
                put("lastMovedAt", s.lastMovedAt)
                put("driverTakenAt", s.driverTakenAt)
                put("takenByDriver", s.takenByDriver)
                put("archived", s.archived)
                put("sourceQueue", s.sourceQueue)
                put("delayReason", s.delayReason)
                put("delayReportedAt", s.delayReportedAt)
                put("singleTimeForAll", s.singleTimeForAll)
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
            ?: o.optJSONArray("routeStops")
            ?: o.optJSONArray("paradas")
            ?: o.optJSONArray("passengerPublic")
        if (paxArr != null) {
            for (j in 0 until minOf(paxArr.length(), 8)) {
                val po = paxArr.optJSONObject(j) ?: continue
                val subUser = po.optJSONObject("usuario") ?: po.optJSONObject("pasajero")
                val paxName = po.optString("name")
                    .ifBlank { po.optString("fullName") }
                    .ifBlank { po.optString("nombre") }
                    .ifBlank { subUser?.optString("nombre").orEmpty() }
                val paxPhone = normalizePhoneLocal(
                    po.optString("phone")
                        .ifBlank { po.optString("telefono") }
                        .ifBlank { po.optString("telefono_principal") }
                        .ifBlank { subUser?.optString("telefono_principal").orEmpty() }
                )
                val paxAddr = normalizeBasePayol(extractAddressFromJson(po))
                val paxBarrio = po.optString("barrio").ifBlank { po.optString("sector") }
                val paxZona = po.optString("zona").ifBlank { po.optString("zone") }.ifBlank { po.optString("zona_inferida") }
                paxList.add(
                    PassengerStop(
                        name = paxName,
                        phone = paxPhone,
                        pickupAddress = paxAddr,
                        roleOrArea = po.optString("roleOrArea").ifBlank { po.optString("role") },
                        barrio = paxBarrio,
                        zona = paxZona,
                        pickupTime = po.optString("pickupTime").ifBlank { po.optString("hora") }
                    )
                )
            }
        }
        val refsList = mutableListOf<String>()
        val refsArr = o.optJSONArray("passengerRefs")
        if (refsArr != null) {
            for (k in 0 until minOf(refsArr.length(), 30)) {
                val v = refsArr.optString(k).trim().lowercase(Locale.US)
                if (v.isNotEmpty()) refsList.add(v)
            }
        }
        val rawUpdatedAt = o.opt("updatedAt")
        val parsedUpdatedAt = FirebaseBackend.readTimestampMs(o.opt("updatedAtMs") ?: rawUpdatedAt).let {
            if (it > 0L) it else System.currentTimeMillis()
        }
        val rawStatus = o.optString("status")
        val parsedStatus = when (rawStatus.lowercase(Locale.US)) {
            "programado", "scheduled" -> ServiceStatus.PROGRAMADO
            "en_servicio", "asignado" -> ServiceStatus.EN_CAMINO
            "disponible" -> ServiceStatus.LIBRE
            else -> ServiceStatus.fromKey(rawStatus)
        }
        val rawMode = o.optString("serviceMode")
        val parsedMode = if (rawMode.equals("colectivo", ignoreCase = true)) ServiceMode.COLECTIVO else ServiceMode.EXPRESO
        val resolvedId = o.optString("servicioId")
            .ifBlank { o.optString("id") }
            .ifBlank { fallbackId }
        val resolvedDriver = o.optString("driverName").ifBlank { o.optString("driver") }
        val resolvedType = o.optString("vehicleType").ifBlank { o.optString("type", "taxi") }
        val resolvedScheduled = o.optString("scheduledAt").ifBlank { o.optString("pickupTime", "Ahora") }
        val resolvedPickup = o.optString("pickupTime").ifBlank { resolvedScheduled }
        val resolvedDest = o.optString("publicDestination").ifBlank { o.optString("destination") }
        val headingVal = if (o.has("heading") && !o.isNull("heading")) {
            o.optDouble("heading").takeIf { !it.isNaN() && !it.isInfinite() }?.toFloat()
        } else null
        val speedVal = if (o.has("speed") && !o.isNull("speed")) {
            o.optDouble("speed").takeIf { !it.isNaN() && !it.isInfinite() }?.toFloat()
        } else null
        val gpsActiveVal = if (o.has("gpsActive") && !o.isNull("gpsActive")) o.optBoolean("gpsActive") else null
        return ServiceRecord(
            servicioId = resolvedId,
            type = resolvedType,
            plate = o.optString("plate").uppercase(),
            vehicleCode = o.optString("vehicleCode"),
            serviceMode = parsedMode,
            driverId = o.optString("driverId"),
            driverName = resolvedDriver,
            driverPhone = normalizePhoneLocal(o.optString("driverPhone")),
            passengerName = o.optString("passengerName"),
            passengerPhone = normalizePhoneLocal(o.optString("passengerPhone")),
            passengerIdNumber = o.optString("passengerIdNumber"),
            passengers = paxList,
            origin = normalizeBasePayol(o.optString("origin")),
            destination = normalizeBasePayol(resolvedDest),
            anchorTag = normalizeBasePayol(o.optString("anchorTag")),
            pickupTime = resolvedPickup,
            scheduledAt = resolvedScheduled,
            passengerRefs = refsList,
            status = parsedStatus,
            lat = if (o.has("lat") && !o.isNull("lat")) o.optDouble("lat").takeIf { !it.isNaN() } else null,
            lng = if (o.has("lng") && !o.isNull("lng")) o.optDouble("lng").takeIf { !it.isNaN() } else null,
            heading = headingVal,
            speed = speedVal,
            gpsActive = gpsActiveVal,
            pickupLat = if (o.has("pickupLat") && !o.isNull("pickupLat")) o.optDouble("pickupLat").takeIf { !it.isNaN() } else null,
            pickupLng = if (o.has("pickupLng") && !o.isNull("pickupLng")) o.optDouble("pickupLng").takeIf { !it.isNaN() } else null,
            gpsAccuracyMeters = if (o.has("gpsAccuracyMeters") && !o.isNull("gpsAccuracyMeters"))
                o.optDouble("gpsAccuracyMeters").toFloat() else null,
            gpsUpdatedAt = FirebaseBackend.readTimestampMs(o.opt("gpsUpdatedAt")),
            lastMovedAt = FirebaseBackend.readTimestampMs(o.opt("lastMovedAt")),
            driverTakenAt = FirebaseBackend.readTimestampMs(o.opt("driverTakenAt")),
            takenByDriver = o.optBoolean("takenByDriver", false),
            archived = o.optBoolean("archived", false),
            sourceQueue = o.optString("sourceQueue", "central"),
            delayReason = o.optString("delayReason", ""),
            delayReportedAt = FirebaseBackend.readTimestampMs(o.opt("delayReportedAt")),
            singleTimeForAll = o.optBoolean("singleTimeForAll", false),
            updatedAt = parsedUpdatedAt,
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
                val paxArr = JSONArray()
                record.passengers.take(3).forEach { p ->
                    val cleanPhone = normalizePhoneLocal(p.phone)
                    paxArr.put(
                        JSONObject().apply {
                            put("name", p.name)
                            put("phone", cleanPhone)
                            put("telefono", cleanPhone)
                            put("pickupAddress", p.pickupAddress)
                            put("direccion", p.pickupAddress)
                            put("barrio", p.barrio)
                            put("zona", p.zona)
                            put("pickupTime", p.pickupTime)
                            put("roleOrArea", p.roleOrArea)
                        }
                    )
                }
                val payload = JSONObject().apply {
                    put("servicioId", record.servicioId)
                    put("plate", record.plate)
                    put("vehicleCode", record.vehicleCode)
                    put("serviceMode", record.serviceMode.key)
                    put("type", record.type)
                    put("driverId", record.driverId)
                    put("driverName", record.driverName)
                    put("driverPhone", record.driverPhone)
                    put("passengerName", record.passengerName)
                    put("passengerPhone", record.passengerPhone)
                    put("passengers", paxArr)
                    put("origin", record.origin)
                    put("destination", record.destination)
                    put("anchorTag", record.anchorTag)
                    put("pickupTime", record.pickupTime)
                    put("status", record.status.key)
                    put("takenByDriver", record.takenByDriver)
                    put("archived", record.archived)
                    put("sourceQueue", record.sourceQueue)
                    put("delayReason", record.delayReason)
                    put("delayReportedAt", record.delayReportedAt)
                    if (record.lat != null) put("lat", record.lat)
                    if (record.lng != null) put("lng", record.lng)
                    if (record.pickupLat != null) put("pickupLat", record.pickupLat)
                    if (record.pickupLng != null) put("pickupLng", record.pickupLng)
                    put("gpsUpdatedAt", record.gpsUpdatedAt)
                    put("lastMovedAt", record.lastMovedAt)
                    put("driverTakenAt", record.driverTakenAt)
                    put("updatedAt", record.updatedAt)
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                    writer.flush()
                }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
                // El respaldo offline local mantiene todo funcionando sin red
            }
        }
    }

    private fun seedInitialServices(): List<ServiceRecord> {
        val now = System.currentTimeMillis()
        return listOf(
            ServiceRecord(
                servicioId = "cm-3",
                type = "camioneta",
                plate = "TPZ-518",
                vehicleCode = "M-101",
                serviceMode = ServiceMode.COLECTIVO,
                driverId = "M-101",
                driverName = "Diego Contreras",
                driverPhone = "3004128890",
                passengerName = "Ing. Jorge Ramírez",
                passengerPhone = "3105559012",
                passengerIdNumber = "1098765432",
                passengers = listOf(
                    PassengerStop("Ing. Jorge Ramírez", "3105559012", "Torre Espinosa (Cañaveral)", "Operaciones Payoa"),
                    PassengerStop("Ing. Laura Mejía", "3168890011", "C.C. Cañaveral · Entrada 2", "Producción"),
                    PassengerStop("Ing. Carlos Mendoza", "3124456677", "Anillo Vial · Estación Primax", "HSE")
                ),
                origin = "Torre Espinosa (Cañaveral)",
                destination = "Base Payoa (Sabana de Torres)",
                anchorTag = "Base Payoa (Sabana de Torres)",
                pickupTime = "06:00",
                status = ServiceStatus.EN_RUTA,
                lat = 7.1210,
                lng = -73.1480,
                pickupLat = 7.0689,
                pickupLng = -73.1056,
                gpsAccuracyMeters = 8.0f,
                gpsUpdatedAt = now - 60_000L,
                lastMovedAt = now - 60_000L,
                driverTakenAt = now - 15 * 60_000L,
                takenByDriver = true,
                archived = false,
                sourceQueue = "central",
                note = "Turno mañana · Base Payoa (Sabana de Torres)"
            ),
            ServiceRecord(
                servicioId = "fr-lunes",
                type = "camioneta",
                plate = "TTX-381",
                vehicleCode = "M-102",
                serviceMode = ServiceMode.COLECTIVO,
                driverId = "M-102",
                driverName = "Andrés Gómez",
                driverPhone = "3152203344",
                passengerName = "Ing. Carlos Mendoza",
                passengerPhone = "3124456677",
                passengerIdNumber = "1098998877",
                passengers = listOf(
                    PassengerStop("Ing. Carlos Mendoza", "3124456677", "Cabecera · Cra. 33 con 48", "HSE"),
                    PassengerStop("Ing. Jorge Ramírez", "3105559012", "Provenza · Iglesia", "Operaciones")
                ),
                origin = "Cabecera · Cra. 33 con 48",
                destination = "C.C. Cañaveral",
                anchorTag = "Lunes · C.C. Cañaveral",
                pickupTime = "05:45",
                status = ServiceStatus.EN_CAMINO,
                lat = 7.1152,
                lng = -73.1120,
                pickupLat = 7.0663,
                pickupLng = -73.1070,
                gpsUpdatedAt = now - 30_000L,
                lastMovedAt = now - 6 * 60_000L, // Simula vehículo detenido 6 min -> alerta automática
                driverTakenAt = now - 14 * 60_000L,
                takenByDriver = true,
                archived = false,
                sourceQueue = "web",
                delayReason = "Tráfico pesado",
                delayReportedAt = now - 4 * 60_000L,
                note = "Lunes · C.C. Cañaveral — enlace de bus hacia Payoa"
            ),
            ServiceRecord(
                servicioId = "fr-viernes",
                type = "taxi",
                plate = "WLU-421",
                vehicleCode = "M-203",
                serviceMode = ServiceMode.EXPRESO,
                driverId = "M-203",
                driverName = "Carlos Ruiz",
                driverPhone = "3017782211",
                passengerName = "Ing. Laura Mejía",
                passengerPhone = "3168890011",
                passengerIdNumber = "1098112233",
                passengers = listOf(
                    PassengerStop("Ing. Laura Mejía", "3168890011", "Bahía Bomberos (Girón)", "Producción")
                ),
                origin = "Bahía Bomberos (Girón)",
                destination = "Residencia · Floridablanca",
                anchorTag = "Viernes · Bahía Bomberos",
                pickupTime = "17:00",
                status = ServiceStatus.LIBRE, // Disponible en bandeja para "Tomar servicio"
                pickupLat = 7.0682,
                pickupLng = -73.1695,
                takenByDriver = false,
                archived = false,
                sourceQueue = "web",
                note = "Cola web · Viernes · Bahía Bomberos"
            )
        )
    }
}
