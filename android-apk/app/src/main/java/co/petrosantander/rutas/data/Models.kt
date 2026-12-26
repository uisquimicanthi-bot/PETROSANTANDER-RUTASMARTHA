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
    LIBRE("libre", "Libre"),
    EN_CAMINO("en_camino", "En camino"),
    EN_EL_PUNTO("en_el_punto", "En el punto"),
    EN_RUTA("en_ruta", "En ruta"),
    FINALIZADO("finalizado", "Finalizado");

    companion object {
        fun fromKey(raw: String?): ServiceStatus =
            values().firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: LIBRE
    }
}

enum class ServiceMode(val key: String, val label: String) {
    EXPRESO("expreso", "Expreso"),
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
    val roleOrArea: String = ""
)

data class ServiceRecord(
    val servicioId: String,
    val type: String, // "taxi" | "camioneta"
    val plate: String,
    val vehicleCode: String = "",
    val serviceMode: ServiceMode = ServiceMode.EXPRESO,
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
    val status: ServiceStatus,
    val lat: Double? = null,
    val lng: Double? = null,
    val gpsAccuracyMeters: Float? = null,
    val gpsUpdatedAt: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
    val note: String = ""
) {
    val hasGps: Boolean
        get() = lat != null && lng != null

    val effectivePassengers: List<PassengerStop>
        get() = if (passengers.isNotEmpty()) {
            passengers.take(3)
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
