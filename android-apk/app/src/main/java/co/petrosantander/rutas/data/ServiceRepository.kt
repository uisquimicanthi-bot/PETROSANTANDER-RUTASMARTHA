package co.petrosantander.rutas.data

import android.content.Context
import android.content.SharedPreferences
import co.petrosantander.rutas.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Repositorio local + gancho REST opcional sincronizado por servicioId.
 * - Conserva la autorización GPS persistente del conductor tras el primer ingreso.
 * - Mantiene sesiones y roles activos para el panel de Administrador (Central).
 * - Preserva los nombres oficiales: Base Payol (Sabana de Torres), Lunes · Cañaveral, Viernes · Bahía Bomberos.
 */
object ServiceRepository {

    private const val PREFS_NAME = "petrosantander_rutas_store"
    private const val KEY_SERVICES = "services_v1"
    private const val KEY_SESSIONS = "sessions_v1"
    private const val KEY_GPS_AUTHORIZED = "driver_gps_authorized"
    private const val KEY_LAST_ROLE = "last_role"
    private const val KEY_LAST_SERVICIO_ID = "last_servicio_id"
    private const val KEY_LAST_DRIVER_NAME = "last_driver_name"

    private val ioExecutor = Executors.newSingleThreadExecutor()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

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
                (normPlate.isNotEmpty() && normalizePlate(rec.plate) == normPlate)
        }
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

    fun isDriverGpsAuthorized(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GPS_AUTHORIZED, false)

    fun setDriverGpsAuthorized(context: Context, authorized: Boolean) {
        prefs(context).edit().putBoolean(KEY_GPS_AUTHORIZED, authorized).apply()
    }

    fun saveLastLogin(context: Context, role: UserRole, servicioId: String, actorName: String) {
        prefs(context).edit()
            .putString(KEY_LAST_ROLE, role.key)
            .putString(KEY_LAST_SERVICIO_ID, servicioId)
            .putString(KEY_LAST_DRIVER_NAME, actorName)
            .apply()
        recordSession(
            context = context,
            role = role,
            servicioId = servicioId,
            actorName = actorName,
            gpsAuthorized = isDriverGpsAuthorized(context)
        )
    }

    fun getLastRole(context: Context): UserRole? =
        UserRole.fromKey(prefs(context).getString(KEY_LAST_ROLE, null))

    fun getLastServicioId(context: Context): String =
        prefs(context).getString(KEY_LAST_SERVICIO_ID, "").orEmpty()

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
                gpsAuthorized = gpsAuthorized,
                active = true,
                updatedAt = System.currentTimeMillis()
            )
        )
        saveSessions(context, current.take(20))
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
        return if (digits.length == 12 && digits.startsWith("57")) digits.substring(2) else digits
    }

    fun normalizeBasePayol(raw: String): String =
        raw.replace(Regex("\\bbase\\s+v[aá]lladol(?:id)?\\b", RegexOption.IGNORE_CASE), "Base Payol")
            .replace(Regex("\\bv[aá]lladol(?:id)?\\b", RegexOption.IGNORE_CASE), "Payol")

    private fun saveServicesLocal(context: Context, list: List<ServiceRecord>) {
        val arr = JSONArray()
        list.forEach { s ->
            val obj = JSONObject().apply {
                put("servicioId", s.servicioId)
                put("type", s.type)
                put("plate", s.plate)
                put("driverName", s.driverName)
                put("driverPhone", s.driverPhone)
                put("passengerName", s.passengerName)
                put("passengerPhone", s.passengerPhone)
                put("origin", normalizeBasePayol(s.origin))
                put("destination", normalizeBasePayol(s.destination))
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
                    put("gpsAuthorized", s.gpsAuthorized)
                    put("active", s.active)
                    put("updatedAt", s.updatedAt)
                }
            )
        }
        prefs(context).edit().putString(KEY_SESSIONS, arr.toString()).apply()
    }

    private fun parseServicesJson(raw: String): List<ServiceRecord> = try {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    ServiceRecord(
                        servicioId = o.optString("servicioId"),
                        type = o.optString("type", "taxi"),
                        plate = o.optString("plate"),
                        driverName = o.optString("driverName"),
                        driverPhone = o.optString("driverPhone"),
                        passengerName = o.optString("passengerName"),
                        passengerPhone = o.optString("passengerPhone"),
                        origin = normalizeBasePayol(o.optString("origin")),
                        destination = normalizeBasePayol(o.optString("destination")),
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
                )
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
                    put("type", record.type)
                    put("driverName", record.driverName)
                    put("driverPhone", record.driverPhone)
                    put("origin", record.origin)
                    put("destination", record.destination)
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
                // El modo local sigue operando sin interrupciones si no hay red
            }
        }
    }

    private fun seedInitialServices(): List<ServiceRecord> = listOf(
        ServiceRecord(
            servicioId = "cm-3",
            type = "camioneta",
            plate = "TPZ-518",
            driverName = "Diego Contreras",
            driverPhone = "3004128890",
            passengerName = "Ing. Jorge Ramírez",
            passengerPhone = "3105559012",
            origin = "Torre Espinosa (Cañaveral)",
            destination = "Base Payol (Sabana de Torres)",
            pickupTime = "06:00",
            status = ServiceStatus.EN_RUTA,
            note = "Turno mañana · Base Payol (Sabana de Torres)"
        ),
        ServiceRecord(
            servicioId = "fr-lunes",
            type = "camioneta",
            plate = "TTX-381",
            driverName = "Andrés Gómez",
            driverPhone = "3152203344",
            passengerName = "Grupo Operaciones",
            passengerPhone = "3124456677",
            origin = "Rutas del área metropolitana",
            destination = "C.C. Cañaveral",
            pickupTime = "06:00",
            status = ServiceStatus.EN_CAMINO,
            note = "Lunes · Cañaveral — enlace de bus hacia Payol"
        ),
        ServiceRecord(
            servicioId = "fr-viernes",
            type = "taxi",
            plate = "WLU-421",
            driverName = "Carlos Ruiz",
            driverPhone = "3017782211",
            passengerName = "Ing. Laura Mejía",
            passengerPhone = "3168890011",
            origin = "Bahía Bomberos (Girón)",
            destination = "Regreso a domicilio",
            pickupTime = "17:00",
            status = ServiceStatus.EN_EL_PUNTO,
            note = "Viernes · Bahía Bomberos"
        )
    )
}
