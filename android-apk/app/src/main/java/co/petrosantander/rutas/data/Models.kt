package co.petrosantander.rutas.data

enum class UserRole(val key: String, val label: String) {
    CONDUCTOR("conductor", "Conductor"),
    USUARIO("usuario", "Usuario"),
    ADMIN("admin", "Administrador (Central)");

    companion object {
        fun fromKey(raw: String?): UserRole? =
            values().firstOrNull { it.key.equals(raw, ignoreCase = true) }
    }
}

enum class ServiceStatus(val key: String, val label: String) {
    LIBRE("libre", "Disponible"),
    PROGRAMADO("programado", "Programado"),
    EN_CAMINO("en_camino", "En camino"),
    EN_EL_PUNTO("en_el_punto", "En el punto"),
    EN_RUTA("en_ruta", "En ruta"),
    FINALIZADO("finalizado", "Finalizado"),
    CANCELADO("cancelado", "Cancelado");

    companion object {
        fun fromKey(raw: String?): ServiceStatus =
            values().firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: LIBRE
    }
}

enum class ServiceMode(val key: String, val label: String) {
    EXPRESO("expreso", "Individual"),
    COLECTIVO("colectivo", "Colectivo");

    companion object {
        fun fromKey(raw: String?): ServiceMode =
            if (raw.equals("colectivo", ignoreCase = true)) COLECTIVO else EXPRESO
    }
}

data class PassengerStop(
    val name: String,
    val phone: String,
    val pickupAddress: String,
    val roleOrArea: String = "",
    val barrio: String = "",
    val zona: String = "",
    val pickupTime: String = ""
)

data class ServiceRecord(
    val servicioId: String,
    val type: String, // "taxi" | "camioneta"
    val plate: String,
    val vehicleCode: String = "",
    val serviceMode: ServiceMode = ServiceMode.EXPRESO,
    val driverId: String = "",
    val driverName: String,
    val driverPhone: String,
    val passengerName: String,
    val passengerPhone: String,
    val passengerIdNumber: String = "",
    val passengers: List<PassengerStop> = emptyList(),
    val origin: String,
    val destination: String,
    val anchorTag: String = "",
    val pickupTime: String,
    val scheduledAt: String = "",
    val passengerRefs: List<String> = emptyList(),
    val status: ServiceStatus,
    val lat: Double? = null,
    val lng: Double? = null,
    val heading: Float? = null,
    val speed: Float? = null,
    val gpsActive: Boolean? = null,
    val pickupLat: Double? = null,
    val pickupLng: Double? = null,
    val gpsAccuracyMeters: Float? = null,
    val gpsUpdatedAt: Long = 0L,
    val lastMovedAt: Long = 0L,
    val driverTakenAt: Long = 0L,
    val takenByDriver: Boolean = false,
    val archived: Boolean = false,
    val sourceQueue: String = "central", // "central" | "web"
    val delayReason: String = "",
    val delayReportedAt: Long = 0L,
    val singleTimeForAll: Boolean = false,
    val tier: String = "STANDARD",
    val cardSkin: String = "",
    val esVip: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    val note: String = ""
) {
    val isVip: Boolean
        get() = when {
            cardSkin.equals("vip", ignoreCase = true) -> true
            cardSkin.equals("standard", ignoreCase = true) -> false
            else -> esVip || tier.equals("VIP", ignoreCase = true)
        }

    val hasGps: Boolean
        get() = lat != null && lng != null

    val hasPickupCoords: Boolean
        get() = pickupLat != null && pickupLng != null

    val isActiveRun: Boolean
        get() = !archived && (
            status == ServiceStatus.EN_CAMINO ||
                status == ServiceStatus.EN_EL_PUNTO ||
                status == ServiceStatus.EN_RUTA
            )

    val isScheduledOrActive: Boolean
        get() = !archived &&
            status != ServiceStatus.FINALIZADO &&
            status != ServiceStatus.CANCELADO

    val effectivePassengers: List<PassengerStop>
        get() = if (passengers.isNotEmpty()) {
            passengers.take(8)
        } else {
            listOf(
                PassengerStop(
                    name = passengerName.ifBlank { "Pasajero asignado" },
                    phone = passengerPhone,
                    pickupAddress = origin
                )
            )
        }
}

data class DelayAssessment(
    val isDelayed: Boolean,
    val reasonLabel: String,
    val distanceKm: Double?,
    val etaMinutes: Int?,
    val stationaryMinutes: Long
)

data class DriverAccount(
    val idNumber: String,
    val code: String,
    val pin: String,
    val name: String,
    val phone: String,
    val assignedPlate: String,
    val vehicleCode: String,
    val vehicleType: String,
    val servicioId: String
)

data class UserAccount(
    val idNumber: String,
    val phone: String,
    val name: String,
    val roleOrArea: String,
    val optionalPin: String = ""
)

data class ActiveSession(
    val sessionId: String,
    val role: UserRole,
    val servicioId: String,
    val actorName: String,
    val loginIdentifier: String = "",
    val gpsAuthorized: Boolean,
    val active: Boolean,
    val updatedAt: Long
)

data class NotificationQueueItem(
    val id: String,
    val servicioId: String,
    val plate: String,
    val vehicleType: String,
    val roleLabel: String,
    val isDriver: Boolean,
    val recipientName: String,
    val recipientPhone: String,
    val reference: String,
    val message: String,
    val notifiedAt: Long = 0L
) {
    val isNotified: Boolean
        get() = notifiedAt > 0L
}

data class TripMessage(
    val id: String,
    val text: String,
    val senderRole: String, // "usuario" | "conductor"
    val senderName: String,
    val createdAtMs: Long
)

enum class RoutePhase(val key: String, val label: String) {
    PICKUP("pickup", "Recogidas"),
    TRANSFER("transfer", "Traslado final");

    companion object {
        fun fromKey(raw: String?): RoutePhase =
            if (raw.equals("transfer", ignoreCase = true) || raw.equals("traslado", ignoreCase = true)) {
                TRANSFER
            } else {
                PICKUP
            }
    }
}

data class RoutePoint(
    val lat: Double,
    val lng: Double,
    val timestampMs: Long,
    val phase: RoutePhase,
    val accuracyMeters: Float = 0f,
    val speed: Float? = null,
    val heading: Float? = null,
    val source: String = "GPS" // "GPS" | "AUTO_GEOFENCE" | "MANUAL"
)

data class StopArrivalMark(
    val stopIndex: Int,
    val passengerName: String,
    val lat: Double? = null,
    val lng: Double? = null,
    val arrivedAtMs: Long,
    val source: String = "MANUAL" // "AUTO_GEOFENCE" | "MANUAL"
)

data class ServiceRouteAudit(
    val serviceId: String,
    val plate: String,
    val serviceDate: String = "",
    val geofenceRadiusM: Int = 100,
    val activatedAtMs: Long = 0L,
    val activationSource: String = "", // "AUTO_GEOFENCE" | "MANUAL"
    val activationLat: Double? = null,
    val activationLng: Double? = null,
    val currentPhase: RoutePhase = RoutePhase.PICKUP,
    val pickupPoints: List<RoutePoint> = emptyList(),
    val transferPoints: List<RoutePoint> = emptyList(),
    val stopArrivals: List<StopArrivalMark> = emptyList(),
    val completedPickupsAtMs: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun hasArrivalFor(stopIndex: Int): Boolean =
        stopArrivals.any { it.stopIndex == stopIndex }

    fun arrivalFor(stopIndex: Int): StopArrivalMark? =
        stopArrivals.firstOrNull { it.stopIndex == stopIndex }
}

data class OfflineGpsQueuedPoint(
    val id: String,
    val serviceId: String,
    val plate: String,
    val serviceDate: String = "",
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float = 0f,
    val heading: Float? = null,
    val speed: Float? = null,
    val phase: RoutePhase = RoutePhase.PICKUP,
    val source: String = "GPS",
    val timestampMs: Long = System.currentTimeMillis(),
    val retryCount: Int = 0
)
