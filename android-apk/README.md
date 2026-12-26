# PETROSANTANDER-RUTAS · APK Android Corporativa (v1.0.0)

Aplicación Android multipantalla con la identidad corporativa azul oscuro / ámbar / teal, escudo oficial **PETROSANTANDER-RUTAS / ARRIVESAFE** (`ic_launcher` / `ic_launcher_round` y encabezados), placas rectangulares sin nombre de ciudad (`TTX-381`, `TPZ-518`, `WLU-421`), y respaldo offline con sincronización opcional vía `SYNC_BASE_URL`.

## Pantallas y flujos
1. **Pantalla 1 — Banner de entrada (`RoleLoginActivity`)**:
   - **INGRESO CONDUCTORES**: cédula o código (`M-101`, `M-102`, `M-203`) + PIN de turno (`1010`, `2020`, `3030`) + selección de móvil/placa activa.
   - **INGRESO USUARIOS**: acceso sin fricción por cédula o celular (con o sin prefijo `+57`/`57`) + PIN corto opcional.
   - **INGRESO ADMINISTRADOR (Central / Despacho)**: acceso protegido (PIN local demo: `2025`).
   - Deep link desde WhatsApp/web: `petrorutas://track/<servicioId>`.
2. **Pantalla 2 — Mis rutas del día (`UserRoutesActivity` + `UserTrackingActivity`)**:
   - Rutas asignadas (**Expreso** y **Colectivo** hasta 3 pasajeros), estado en tiempo real, botón **Llamar** (`tel:`) al conductor y ubicación en Google Maps.
3. **Pantalla 3 — Conductor (`DriverActivity`)**:
   - Ruta activa, toggle de **GPS persistente** en primer plano, anclas rápidas (`Base Payol (Sabana de Torres)`, `Lunes · C.C. Cañaveral`, `Viernes · Bahía Bomberos`) y botones de estado (`En camino`, `En el punto`, `En ruta`, `Finalizado`).
4. **Pantalla 4 — Administrador Central / Despacho (`AdminDashboardActivity`)**:
   - Pestañas **Resumen** (KPIs, despliegue de rutas y reasignación), **Avisos WA** (cola individual manual con tarjetica + enlace, sin envío masivo automático), **Sesiones** (revocar sesión / reiniciar permiso GPS) y tarjeta para copiar/compartir el enlace del Release **v1.0.0**.

## Compilar con GitHub Actions
El workflow `.github/workflows/build-apk.yml` (JDK 17, Gradle 8.7, Android SDK 34) compila `app-debug.apk` y publica el artefacto **`PETROSANTANDER-RUTAS-APK`**.

Variables opcionales de repositorio en GitHub Actions:
- `SYNC_BASE_URL`: endpoint REST/Firebase para sincronización por `servicioId`.
- `RELEASE_APK_URL`: URL del Release `v1.0.0` que se muestra en Central/Despacho.
