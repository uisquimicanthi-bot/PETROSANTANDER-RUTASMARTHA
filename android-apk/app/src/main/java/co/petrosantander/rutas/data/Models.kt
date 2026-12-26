package co.petrosantander.rutas.data

enum class UserRole(val key: String, val label: String) {
    USUARIO("usuario", "Usuario"),
    CONDUCTOR("conductor", "Conductor"),
    ADMIN("admin", "Administrador (Central)");

    companion object {
        fun fromKey(raw: String?): UserRole? = values().firstOrNull { it.key.equals(raw, ignoreCase = true) }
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

data class ServiceRecord(
    val servicioId: String,
    val type: String, // "taxi" | "camioneta"
    val plate: String,
    val driverName: String,
    val driverPhone: String,
    val passengerName: String,
    val passengerPhone: String,
    val origin: String,
    val destination: String,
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
}

data class ActiveSession(
    val sessionId: String,
    val role: UserRole,
    val servicioId: String,
    val actorName: String,
    val gpsAuthorized: Boolean,
    val active: Boolean,
    val updatedAt: Long
)
