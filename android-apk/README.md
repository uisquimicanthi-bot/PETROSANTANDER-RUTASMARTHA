# PETROSANTANDER-RUTAS · APK Unificada (Android)

Aplicación Android con la misma identidad visual de la web (`#09111A`, `#0B192C`, `#F59E0B`, `#0D9488`, placas rectangulares compactas en Arial/sans-serif negrilla sin ciudad, `Base Payol (Sabana de Torres)`, `Lunes · Cañaveral` y `Viernes · Bahía Bomberos`).

## Roles incluidos
1. **Usuario** (`UserTrackingActivity`): vista aislada de solo lectura para su `servicioId` (estado, GPS del móvil `lat/lng`, **Recoger (Origen)** y **Destino (Arribo)** separados, enlace a Maps y teléfono en azul `tel:`).
2. **Conductor** (`DriverActivity`): servicio activo, autorización de GPS persistente tras el primer ingreso, transmisión en primer plano de `lat/lng` y botones de estado (`En camino`, `Llegó al punto`, `En ruta`, `Finalizado`).
3. **Administrador (Central)** (`AdminDashboardActivity`): tablero de control de servicios activos por `servicioId`, GPS en vivo, reasignación rápida y gestión de sesiones/roles (revocar o reiniciar autorización GPS).

## Compilar APK con GitHub Actions
El flujo `.github/workflows/build-apk.yml` compila automáticamente el proyecto y publica el artefacto **`PETROSANTANDER-RUTAS-APK`** (`app-debug.apk`).

Opcionalmente, define la variable de repositorio `SYNC_BASE_URL` en GitHub Settings → Secrets and variables → Actions para habilitar la sincronización REST/Firebase por `servicioId`.
