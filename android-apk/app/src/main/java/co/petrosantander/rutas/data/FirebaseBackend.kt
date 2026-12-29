package co.petrosantander.rutas.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import co.petrosantander.rutas.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Conector Firebase Auth + Cloud Firestore (default) sin requerir google-services.json.
 * - Inicializa FirebaseApp por código usando BuildConfig (petrosantander-rutas).
 * - Lee el mismo esquema compartido de la web: petrosantander_shared/active_sheet_meta + chunks.
 * - Escucha / publica GPS en vivo en live_gps/{servicioId} (lat, lng, heading, updatedAt).
 * - Incluye throttle y handles removibles para pausar lecturas cuando el viaje no está activo
 *   o la pantalla pasa a segundo plano.
 */
object FirebaseBackend {

    data class LiveGpsFix(
        val servicioId: String,
        val lat: Double,
        val lng: Double,
        val heading: Float? = null,
        val speed: Float? = null,
        val gpsActive: Boolean? = null,
        val accuracyMeters: Float? = null,
        val updatedAtMs: Long = 0L,
        val statusKey: String = "",
        val plate: String = ""
    )

    class SubscriptionHandle(private val registration: ListenerRegistration?) {
        fun remove() {
            runCatching { registration?.remove() }
        }
    }

    private const val DOC_ACTIVE_SHEET_META = "active_sheet_meta"
    private const val PREFIX_ACTIVE_SHEET_CHUNK = "active_sheet_chunk_"
    private const val GPS_PUBLISH_MIN_INTERVAL_MS = 5000L
    private const val GPS_PUBLISH_MIN_DISTANCE_M = 15.0
    private const val GPS_LISTEN_THROTTLE_MS = 1200L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val authInFlight = AtomicBoolean(false)
    private val lastPublishByService = ConcurrentHashMap<String, Pair<Long, Pair<Double, Double>>>()

    @Volatile
    private var initializedApp: FirebaseApp? = null

    @Volatile
    private var lastSheetVersionMs: Long = -1L

    fun isConfigured(): Boolean =
        BuildConfig.FIREBASE_PROJECT_ID.isNotBlank() &&
            BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
            BuildConfig.FIREBASE_APP_ID.isNotBlank()

    @Synchronized
    private fun getApp(context: Context): FirebaseApp? {
        if (!isConfigured()) return null
        initializedApp?.let { return it }
        val appCtx = context.applicationContext
        return try {
            val existing = FirebaseApp.getApps(appCtx).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
                ?: FirebaseApp.getApps(appCtx).firstOrNull()
            val app = existing ?: FirebaseApp.initializeApp(
                appCtx,
                FirebaseOptions.Builder()
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID.trim())
                    .setApiKey(BuildConfig.FIREBASE_API_KEY.trim())
                    .setApplicationId(BuildConfig.FIREBASE_APP_ID.trim())
                    .setStorageBucket(BuildConfig.FIREBASE_STORAGE_BUCKET.trim())
                    .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID.trim())
                    .build()
            )
            initializedApp = app
            app
        } catch (_: Exception) {
            null
        }
    }

    fun getFirestore(context: Context): FirebaseFirestore? {
        val app = getApp(context) ?: return null
        return try {
            FirebaseFirestore.getInstance(app)
        } catch (_: Exception) {
            null
        }
    }

    fun getAuth(context: Context): FirebaseAuth? {
        val app = getApp(context) ?: return null
        return try {
            FirebaseAuth.getInstance(app)
        } catch (_: Exception) {
            null
        }
    }

    fun getCurrentUid(context: Context): String? =
        runCatching { getAuth(context)?.currentUser?.uid }.getOrNull()

    /**
     * Garantiza sesión de Firebase Auth (reutiliza sesión actual o inicia anónima si está habilitada).
     * Nunca bloquea ni lanza excepción si la red o el proveedor anónimo no están activos.
     */
    fun ensureAuthenticated(context: Context, onComplete: ((Boolean) -> Unit)? = null) {
        val auth = getAuth(context)
        if (auth == null) {
            postMain { onComplete?.invoke(false) }
            return
        }
        if (auth.currentUser != null) {
            postMain { onComplete?.invoke(true) }
            return
        }
        if (!authInFlight.compareAndSet(false, true)) {
            postMain { onComplete?.invoke(auth.currentUser != null) }
            return
        }
        try {
            auth.signInAnonymously()
                .addOnCompleteListener { task ->
                    authInFlight.set(false)
                    postMain { onComplete?.invoke(task.isSuccessful) }
                }
        } catch (_: Exception) {
            authInFlight.set(false)
            postMain { onComplete?.invoke(false) }
        }
    }

    /**
     * Descarga manual puntual del active_sheet compartido en Firestore (default).
     */
    fun fetchSheetOnce(
        context: Context,
        onComplete: ((updatedCount: Int, errorMessage: String?) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx)
        if (db == null) {
            postMain { onComplete?.invoke(0, "Firebase no configurado") }
            return
        }
        ensureAuthenticated(appCtx) {
            try {
                db.collection(BuildConfig.FIRESTORE_COLLECTION)
                    .document(DOC_ACTIVE_SHEET_META)
                    .get()
                    .addOnSuccessListener { metaSnap ->
                        if (metaSnap == null || !metaSnap.exists()) {
                            postMain { onComplete?.invoke(0, null) }
                            return@addOnSuccessListener
                        }
                        loadSheetChunks(appCtx, db, metaSnap, forceReload = true, onComplete = onComplete)
                    }
                    .addOnFailureListener { err ->
                        postMain { onComplete?.invoke(0, friendlyError(err)) }
                    }
            } catch (e: Exception) {
                postMain { onComplete?.invoke(0, friendlyError(e)) }
            }
        }
    }

    /**
     * Escucha en tiempo real cambios de petrosantander_shared/active_sheet_meta.
     * Solo lee chunks cuando updatedAtMs cambia para minimizar lecturas de Firestore.
     */
    fun listenUserSheet(
        context: Context,
        onUpdated: (updatedCount: Int) -> Unit,
        onStatus: ((label: String, isLive: Boolean) -> Unit)? = null
    ): SubscriptionHandle {
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx)
        if (db == null) {
            postMain { onStatus?.invoke("Caché local", false) }
            return SubscriptionHandle(null)
        }
        ensureAuthenticated(appCtx)
        return try {
            postMain { onStatus?.invoke("Sincronizando…", false) }
            val reg = db.collection(BuildConfig.FIRESTORE_COLLECTION)
                .document(DOC_ACTIVE_SHEET_META)
                .addSnapshotListener { metaSnap, err ->
                    if (err != null) {
                        postMain { onStatus?.invoke("Caché local", false) }
                        return@addSnapshotListener
                    }
                    if (metaSnap == null || !metaSnap.exists()) {
                        postMain { onStatus?.invoke("Firestore activo", true) }
                        return@addSnapshotListener
                    }
                    loadSheetChunks(appCtx, db, metaSnap, forceReload = false) { count, loadErr ->
                        if (loadErr != null) {
                            postMain { onStatus?.invoke("Caché local", false) }
                        } else {
                            postMain {
                                onStatus?.invoke("En vivo · Firestore", true)
                                if (count > 0) onUpdated(count)
                            }
                        }
                    }
                }
            SubscriptionHandle(reg)
        } catch (_: Exception) {
            postMain { onStatus?.invoke("Caché local", false) }
            SubscriptionHandle(null)
        }
    }

    private fun loadSheetChunks(
        appCtx: Context,
        db: FirebaseFirestore,
        metaSnap: DocumentSnapshot,
        forceReload: Boolean,
        onComplete: ((Int, String?) -> Unit)?
    ) {
        val totalChunks = (metaSnap.getLong("totalChunks") ?: 0L).toInt().coerceIn(0, 20)
        val versionMs = readTimestampMs(metaSnap.get("updatedAtMs") ?: metaSnap.get("updatedAt"))
        if (!forceReload && versionMs > 0L && versionMs == lastSheetVersionMs) {
            postMain { onComplete?.invoke(0, null) }
            return
        }
        if (totalChunks <= 0) {
            if (versionMs > 0L) lastSheetVersionMs = versionMs
            postMain { onComplete?.invoke(0, null) }
            return
        }

        val parts = arrayOfNulls<String>(totalChunks)
        val remaining = java.util.concurrent.atomic.AtomicInteger(totalChunks)
        val failed = AtomicBoolean(false)

        for (i in 0 until totalChunks) {
            db.collection(BuildConfig.FIRESTORE_COLLECTION)
                .document("$PREFIX_ACTIVE_SHEET_CHUNK$i")
                .get()
                .addOnSuccessListener { chunkSnap ->
                    if (failed.get()) return@addOnSuccessListener
                    if (chunkSnap == null || !chunkSnap.exists()) {
                        if (failed.compareAndSet(false, true)) {
                            postMain { onComplete?.invoke(0, "Falta fragmento $i") }
                        }
                        return@addOnSuccessListener
                    }
                    parts[i] = chunkSnap.getString("payloadJson").orEmpty()
                    if (remaining.decrementAndGet() == 0) {
                        val combined = parts.joinToString("")
                        val mergedCount = try {
                            val arr = JSONArray(combined)
                            val merged = ServiceRepository.mergeRemoteJsonArray(appCtx, arr)
                            if (versionMs > 0L) lastSheetVersionMs = versionMs
                            merged
                        } catch (e: Exception) {
                            postMain { onComplete?.invoke(0, friendlyError(e)) }
                            return@addOnSuccessListener
                        }
                        postMain { onComplete?.invoke(mergedCount, null) }
                    }
                }
                .addOnFailureListener { err ->
                    if (failed.compareAndSet(false, true)) {
                        postMain { onComplete?.invoke(0, friendlyError(err)) }
                    }
                }
        }
    }

    /**
     * Suscripción en tiempo real al documento GPS en vivo del servicio: live_gps/{servicioId}.
     * Solo debe activarse cuando el viaje esté en curso; llamar remove() en onPause().
     */
    fun listenLiveGps(
        context: Context,
        servicioId: String,
        onFix: (LiveGpsFix) -> Unit,
        onError: ((String) -> Unit)? = null
    ): SubscriptionHandle {
        val cleanId = servicioId.trim()
        if (cleanId.isEmpty()) return SubscriptionHandle(null)
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx)
        if (db == null) {
            postMain { onError?.invoke("Firestore no disponible") }
            return SubscriptionHandle(null)
        }
        ensureAuthenticated(appCtx)
        var lastEmitAtMs = 0L
        var lastLat = Double.NaN
        var lastLng = Double.NaN
        var lastStatus = ""

        return try {
            val reg = db.collection(BuildConfig.FIRESTORE_LIVE_GPS_COLLECTION)
                .document(cleanId)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        postMain { onError?.invoke(friendlyError(err)) }
                        return@addSnapshotListener
                    }
                    if (snap == null || !snap.exists()) return@addSnapshotListener
                    val lat = readDouble(snap.get("lat")) ?: return@addSnapshotListener
                    val lng = readDouble(snap.get("lng")) ?: return@addSnapshotListener
                    val heading = readDouble(snap.get("heading"))?.toFloat()
                    val speed = readDouble(snap.get("speed"))?.toFloat()
                    val gpsActiveVal = snap.getBoolean("gpsActive")
                    val accuracy = readDouble(snap.get("accuracy") ?: snap.get("gpsAccuracyMeters"))?.toFloat()
                    val updatedAtMs = readTimestampMs(snap.get("updatedAtMs") ?: snap.get("updatedAt") ?: snap.get("gpsUpdatedAt"))
                        .let { if (it > 0L) it else System.currentTimeMillis() }
                    val statusKey = snap.getString("status").orEmpty()
                    val plate = snap.getString("plate").orEmpty().uppercase(Locale.US)

                    val now = System.currentTimeMillis()
                    val movedEnough = lastLat.isNaN() ||
                        ServiceRepository.haversineKm(lastLat, lastLng, lat, lng) * 1000.0 >= 5.0
                    val statusChanged = statusKey.isNotEmpty() && statusKey != lastStatus
                    val activeChanged = gpsActiveVal != null && gpsActiveVal == false
                    if (!movedEnough && !statusChanged && !activeChanged && (now - lastEmitAtMs) < GPS_LISTEN_THROTTLE_MS) {
                        return@addSnapshotListener
                    }
                    lastEmitAtMs = now
                    lastLat = lat
                    lastLng = lng
                    lastStatus = statusKey

                    val fix = LiveGpsFix(
                        servicioId = cleanId,
                        lat = lat,
                        lng = lng,
                        heading = heading,
                        speed = speed,
                        gpsActive = gpsActiveVal,
                        accuracyMeters = accuracy,
                        updatedAtMs = updatedAtMs,
                        statusKey = statusKey,
                        plate = plate
                    )
                    ServiceRepository.applyLiveGpsFixLocal(appCtx, fix)
                    postMain { onFix(fix) }
                }
            SubscriptionHandle(reg)
        } catch (e: Exception) {
            postMain { onError?.invoke(friendlyError(e)) }
            SubscriptionHandle(null)
        }
    }

    /**
     * Publica GPS en vivo del conductor con throttle (cada 5s o desplazamiento > 15m).
     */
    fun publishLiveGps(context: Context, record: ServiceRecord) {
        if (!record.isActiveRun || !record.hasGps) return
        val lat = record.lat ?: return
        val lng = record.lng ?: return
        val now = System.currentTimeMillis()
        val key = record.servicioId.trim()
        if (key.isEmpty()) return

        val prev = lastPublishByService[key]
        if (prev != null) {
            val elapsed = now - prev.first
            val movedMeters = ServiceRepository.haversineKm(prev.second.first, prev.second.second, lat, lng) * 1000.0
            if (elapsed < GPS_PUBLISH_MIN_INTERVAL_MS && movedMeters <= GPS_PUBLISH_MIN_DISTANCE_M) return
        }
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx) ?: return
        lastPublishByService[key] = now to (lat to lng)

        val payload = hashMapOf<String, Any>(
            "servicioId" to key,
            "plate" to record.plate.uppercase(Locale.US),
            "status" to record.status.key,
            "lat" to lat,
            "lng" to lng,
            "gpsActive" to true,
            "updatedAt" to now,
            "updatedAtMs" to now
        )
        record.heading?.let { payload["heading"] = it.toDouble() }
        record.speed?.let { payload["speed"] = it.toDouble() }
        record.gpsAccuracyMeters?.let { payload["accuracy"] = it.toDouble() }
        getCurrentUid(appCtx)?.let { payload["driverUid"] = it }

        ensureAuthenticated(appCtx) {
            runCatching {
                db.collection(BuildConfig.FIRESTORE_LIVE_GPS_COLLECTION)
                    .document(key)
                    .set(payload, SetOptions.merge())
            }
        }
    }

    /**
     * Actualiza la bandera gpsActive en Firestore (default) sin sobrescribir últimas coordenadas válidas.
     */
    fun setLiveGpsActive(context: Context, servicioId: String, active: Boolean, statusKey: String = "") {
        val key = servicioId.trim()
        if (key.isEmpty()) return
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx) ?: return
        val now = System.currentTimeMillis()
        if (!active) lastPublishByService.remove(key)

        val payload = hashMapOf<String, Any>(
            "servicioId" to key,
            "gpsActive" to active,
            "updatedAt" to now,
            "updatedAtMs" to now
        )
        if (statusKey.isNotBlank()) payload["status"] = statusKey
        ensureAuthenticated(appCtx) {
            runCatching {
                db.collection(BuildConfig.FIRESTORE_LIVE_GPS_COLLECTION)
                    .document(key)
                    .set(payload, SetOptions.merge())
            }
        }
    }

    /**
     * Marca en live_gps que el viaje ya no está activo para que los usuarios pausen su seguimiento.
     */
    fun markLiveGpsInactive(context: Context, servicioId: String, status: ServiceStatus) {
        setLiveGpsActive(context, servicioId, active = false, statusKey = status.key)
    }

    /**
     * Suscripción en tiempo real (onSnapshot) a la bandeja filtrada por placa del conductor:
     * consulta únicamente documentos de active_services donde plate coincide con conductor.plate.
     */
    fun listenDriverServicesByPlate(
        context: Context,
        driverPlate: String,
        onUpdated: (count: Int) -> Unit,
        onError: ((String) -> Unit)? = null
    ): SubscriptionHandle {
        val cleanPlate = driverPlate.trim().uppercase(Locale.US)
        val plateKey = ServiceRepository.normalizePlate(cleanPlate)
        if (plateKey.isEmpty()) {
            return SubscriptionHandle(null)
        }
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx)
        if (db == null) {
            postMain { onError?.invoke("Firestore no disponible") }
            return SubscriptionHandle(null)
        }
        val plateCandidates = listOf(cleanPlate, plateKey).distinct()
        ensureAuthenticated(appCtx)
        return try {
            val reg = db.collection(BuildConfig.FIRESTORE_ACTIVE_SERVICES_COLLECTION)
                .whereIn("plate", plateCandidates)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        postMain { onError?.invoke(friendlyError(err)) }
                        return@addSnapshotListener
                    }
                    if (snap == null) return@addSnapshotListener
                    val activeDocs = JSONArray()
                    val activeIds = mutableSetOf<String>()
                    snap.documents.forEach { doc ->
                        val data = doc.data ?: return@forEach
                        val obj = mapToJsonObject(data)
                        if (!obj.has("servicioId") || obj.optString("servicioId").isBlank()) {
                            obj.put("servicioId", doc.id)
                        }
                        val st = obj.optString("status").lowercase(Locale.US)
                        val archived = obj.optBoolean("archived", false)
                        val isOpen = !archived && (
                            st == "programado" || st == "en_camino" || st == "en_el_punto" || st == "en_ruta"
                            )
                        val docPlateKey = ServiceRepository.normalizePlate(
                            obj.optString("plate").ifBlank { obj.optString("plateKey") }
                        )
                        if (isOpen && docPlateKey == plateKey) {
                            activeDocs.put(obj)
                            activeIds.add(obj.optString("servicioId").ifBlank { doc.id })
                        }
                    }
                    val count = ServiceRepository.replaceRemoteActiveServicesForPlate(
                        context = appCtx,
                        plateKey = plateKey,
                        activeArray = activeDocs,
                        remoteActiveIds = activeIds
                    )
                    postMain { onUpdated(count) }
                }
            SubscriptionHandle(reg)
        } catch (e: Exception) {
            postMain { onError?.invoke(friendlyError(e)) }
            SubscriptionHandle(null)
        }
    }

    /**
     * Suscripción en tiempo real (onSnapshot) para la APK de Usuario:
     * lee únicamente servicios en active_services donde passengerRefs contiene el identificador del pasajero.
     */
    fun listenUserAssignedServices(
        context: Context,
        passengerTokens: List<String>,
        onUpdated: (count: Int) -> Unit,
        onStatus: ((label: String, isLive: Boolean) -> Unit)? = null
    ): SubscriptionHandle {
        val cleanTokens = passengerTokens
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(10)
        if (cleanTokens.isEmpty()) {
            return SubscriptionHandle(null)
        }
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx)
        if (db == null) {
            postMain { onStatus?.invoke("Caché local", false) }
            return SubscriptionHandle(null)
        }
        ensureAuthenticated(appCtx)
        return try {
            val reg = db.collection(BuildConfig.FIRESTORE_ACTIVE_SERVICES_COLLECTION)
                .whereArrayContainsAny("passengerRefs", cleanTokens)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        postMain { onStatus?.invoke("Caché local", false) }
                        return@addSnapshotListener
                    }
                    if (snap == null) return@addSnapshotListener
                    val arr = JSONArray()
                    snap.documents.forEach { doc ->
                        val data = doc.data ?: return@forEach
                        val obj = mapToJsonObject(data)
                        if (!obj.has("servicioId") || obj.optString("servicioId").isBlank()) {
                            obj.put("servicioId", doc.id)
                        }
                        arr.put(obj)
                    }
                    val merged = if (arr.length() > 0) {
                        ServiceRepository.mergeRemoteJsonArray(appCtx, arr)
                    } else 0
                    postMain {
                        onStatus?.invoke("En vivo · Firestore", true)
                        onUpdated(merged)
                    }
                }
            SubscriptionHandle(reg)
        } catch (_: Exception) {
            postMain { onStatus?.invoke("Caché local", false) }
            SubscriptionHandle(null)
        }
    }

    /**
     * Sincroniza cambios de estado/GPS del conductor hacia active_services/{servicioId}
     * sin sobrescribir passengerRefs ni datos cargados desde la web.
     */
    fun syncActiveServiceState(context: Context, record: ServiceRecord) {
        val key = record.servicioId.trim()
        if (key.isEmpty()) return
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx) ?: return
        val now = System.currentTimeMillis()
        val cleanPlate = record.plate.trim().uppercase(Locale.US)
        val payload = hashMapOf<String, Any>(
            "servicioId" to key,
            "id" to key,
            "plate" to cleanPlate,
            "plateKey" to ServiceRepository.normalizePlate(cleanPlate),
            "status" to record.status.key,
            "archived" to record.archived,
            "takenByDriver" to record.takenByDriver,
            "gpsActive" to (record.gpsActive == true && record.isActiveRun),
            "updatedAt" to now,
            "updatedAtMs" to now
        )
        if (record.driverName.isNotBlank()) payload["driverName"] = record.driverName.uppercase(Locale.US)
        if (record.driverPhone.isNotBlank()) payload["driverPhone"] = record.driverPhone
        if (record.anchorTag.isNotBlank()) payload["anchorTag"] = record.anchorTag
        payload["delayReason"] = record.delayReason
        if (record.hasGps) {
            payload["lat"] = record.lat!!
            payload["lng"] = record.lng!!
            record.heading?.let { payload["heading"] = it.toDouble() }
            record.speed?.let { payload["speed"] = it.toDouble() }
            payload["gpsUpdatedAt"] = record.gpsUpdatedAt
        }
        ensureAuthenticated(appCtx) {
            runCatching {
                db.collection(BuildConfig.FIRESTORE_ACTIVE_SERVICES_COLLECTION)
                    .document(key)
                    .set(payload, SetOptions.merge())
            }
        }
    }

    /**
     * Suscripción en tiempo real (onSnapshot) al chat del viaje: trips/{tripId}/messages.
     * Devuelve los últimos 80 mensajes ordenados cronológicamente.
     */
    fun listenTripMessages(
        context: Context,
        tripId: String,
        onMessages: (List<TripMessage>) -> Unit,
        onError: ((String) -> Unit)? = null
    ): SubscriptionHandle {
        val cleanTripId = sanitizeTripId(tripId)
        if (cleanTripId.isEmpty()) {
            postMain { onMessages(emptyList()) }
            return SubscriptionHandle(null)
        }
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx)
        if (db == null) {
            postMain { onError?.invoke("Firestore no disponible") }
            return SubscriptionHandle(null)
        }
        ensureAuthenticated(appCtx)
        return try {
            val reg = db.collection(TRIPS_COLLECTION)
                .document(cleanTripId)
                .collection(MESSAGES_SUBCOLLECTION)
                .orderBy("createdAtMs", Query.Direction.ASCENDING)
                .limitToLast(80)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        postMain { onError?.invoke(friendlyError(err)) }
                        return@addSnapshotListener
                    }
                    if (snap == null) return@addSnapshotListener
                    val list = snap.documents.mapNotNull { doc ->
                        val text = doc.getString("text").orEmpty().trim()
                        if (text.isEmpty()) return@mapNotNull null
                        val role = doc.getString("senderRole").orEmpty()
                            .trim()
                            .lowercase(Locale.US)
                            .let { if (it == "conductor") "conductor" else "usuario" }
                        val senderName = doc.getString("senderName").orEmpty().trim()
                            .ifBlank { if (role == "conductor") "Conductor" else "Pasajero" }
                        val ts = readTimestampMs(doc.get("createdAtMs") ?: doc.get("createdAt"))
                            .let { if (it > 0L) it else System.currentTimeMillis() }
                        TripMessage(
                            id = doc.id,
                            text = text,
                            senderRole = role,
                            senderName = senderName,
                            createdAtMs = ts
                        )
                    }.sortedBy { it.createdAtMs }
                    postMain { onMessages(list) }
                }
            SubscriptionHandle(reg)
        } catch (e: Exception) {
            postMain { onError?.invoke(friendlyError(e)) }
            SubscriptionHandle(null)
        }
    }

    /**
     * Envía un mensaje al chat del viaje: trips/{tripId}/messages.
     * Sanitiza y trunca el texto a 300 caracteres para respetar cuotas de Firestore.
     */
    fun sendTripMessage(
        context: Context,
        tripId: String,
        text: String,
        senderRole: String,
        senderName: String,
        onComplete: ((ok: Boolean, errorMessage: String?) -> Unit)? = null
    ) {
        val cleanTripId = sanitizeTripId(tripId)
        val cleanText = text.trim().replace(Regex("\\s+"), " ").take(300)
        if (cleanTripId.isEmpty() || cleanText.isEmpty()) {
            postMain { onComplete?.invoke(false, "Mensaje vacío") }
            return
        }
        val appCtx = context.applicationContext
        val db = getFirestore(appCtx)
        if (db == null) {
            postMain { onComplete?.invoke(false, "Firestore no disponible") }
            return
        }
        val now = System.currentTimeMillis()
        val roleKey = if (senderRole.equals("conductor", ignoreCase = true)) "conductor" else "usuario"
        val cleanSender = senderName.trim().take(80).ifBlank {
            if (roleKey == "conductor") "Conductor" else "Pasajero"
        }
        val payload = hashMapOf<String, Any>(
            "text" to cleanText,
            "senderRole" to roleKey,
            "senderName" to cleanSender,
            "createdAtMs" to now,
            "createdAt" to Timestamp.now()
        )
        getCurrentUid(appCtx)?.let { payload["senderUid"] = it }

        ensureAuthenticated(appCtx) {
            runCatching {
                db.collection(TRIPS_COLLECTION)
                    .document(cleanTripId)
                    .collection(MESSAGES_SUBCOLLECTION)
                    .add(payload)
                    .addOnSuccessListener {
                        postMain { onComplete?.invoke(true, null) }
                    }
                    .addOnFailureListener { err ->
                        postMain { onComplete?.invoke(false, friendlyError(err)) }
                    }
            }.onFailure { err ->
                postMain { onComplete?.invoke(false, friendlyError(err)) }
            }
        }
    }

    private fun sanitizeTripId(raw: String): String =
        raw.trim().replace("/", "_").replace("\\", "_").take(120)

    private const val TRIPS_COLLECTION = "trips"
    private const val MESSAGES_SUBCOLLECTION = "messages"

    private fun mapToJsonObject(map: Map<*, *>): JSONObject {
        val obj = JSONObject()
        map.forEach { (k, v) ->
            val key = k?.toString() ?: return@forEach
            when (v) {
                null -> obj.put(key, JSONObject.NULL)
                is Timestamp -> obj.put(key, v.toDate().time)
                is Map<*, *> -> obj.put(key, mapToJsonObject(v))
                is List<*> -> obj.put(key, listToJsonArray(v))
                is Boolean, is Int, is Long, is Double, is Float, is String -> obj.put(key, v)
                else -> obj.put(key, v.toString())
            }
        }
        return obj
    }

    private fun listToJsonArray(list: List<*>): JSONArray {
        val arr = JSONArray()
        list.forEach { item ->
            when (item) {
                null -> arr.put(JSONObject.NULL)
                is Timestamp -> arr.put(item.toDate().time)
                is Map<*, *> -> arr.put(mapToJsonObject(item))
                is List<*> -> arr.put(listToJsonArray(item))
                is Boolean, is Int, is Long, is Double, is Float, is String -> arr.put(item)
                else -> arr.put(item.toString())
            }
        }
        return arr
    }

    private fun readDouble(raw: Any?): Double? = when (raw) {
        is Double -> if (raw.isNaN() || raw.isInfinite()) null else raw
        is Float -> if (raw.isNaN() || raw.isInfinite()) null else raw.toDouble()
        is Long -> raw.toDouble()
        is Int -> raw.toDouble()
        is Number -> raw.toDouble().takeIf { !it.isNaN() && !it.isInfinite() }
        is String -> raw.trim().toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }
        else -> null
    }

    fun readTimestampMs(raw: Any?): Long = when (raw) {
        is Long -> raw
        is Int -> raw.toLong()
        is Double -> raw.toLong()
        is Number -> raw.toLong()
        is Timestamp -> raw.toDate().time
        is String -> parseIsoOrMillis(raw)
        else -> 0L
    }

    fun parseIsoOrMillis(raw: String): Long {
        val s = raw.trim()
        if (s.isEmpty()) return 0L
        s.toLongOrNull()?.let { return it }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX"
        )
        for (p in patterns) {
            try {
                val fmt = SimpleDateFormat(p, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = fmt.parse(s)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }

    private fun friendlyError(err: Throwable?): String {
        val msg = err?.message.orEmpty().lowercase(Locale.US)
        return when {
            msg.contains("permission") -> "Sin permisos en Firestore"
            msg.contains("unavailable") || msg.contains("network") -> "Sin conexión a la red"
            else -> "Error de sincronización"
        }
    }

    private fun postMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
