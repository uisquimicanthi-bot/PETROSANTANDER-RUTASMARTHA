# PETROSANTANDER-RUTAS · APK Android Corporativa (v1.0.0)

Aplicación Android multipantalla con la identidad corporativa azul oscuro / ámbar / teal, escudo oficial **PETROSANTANDER-RUTAS / ARRIVESAFE** (`ic_launcher` / `ic_launcher_round` y encabezados), placas rectangulares sin nombre de ciudad (`TTX-381`, `TPZ-518`, `WLU-421`), y respaldo offline con sincronización opcional vía `SYNC_BASE_URL`.

## Pantallas y flujos
1. **Pantalla 1 — Banner de entrada (`RoleLoginActivity`)**:
   - **INGRESO CONDUCTORES**: cédula o código (`M-101`, `M-102`, `M-203`) + PIN de turno (`1010`, `2020`, `3030`) + selección de móvil/placa activa.
   - **INGRESO USUARIOS**: acceso sin fricción por cédula o celular (con o sin prefijo `+57`/`57`) + PIN corto opcional.
   - **INGRESO ADMINISTRADOR (Central / Despacho)**: acceso protegido (PIN local demo: `2025`).
   - Deep link desde WhatsApp/web: `petrorutas://track/<servicioId>`.
2. **Pantalla 2 — Usuario (`UserRoutesActivity` + `UserTrackingActivity`)**:
   - **Regla estricta: 1 sola tarjeta activa** (prioridad: **En ruta > En el punto > En camino**) con ubicación GPS, distancia/ETA, novedad de demora si aplica, placa sin ciudad y llamada directa (`tel:`). Si no hay servicio corriendo muestra **"Sin servicio activo por ahora"**.
3. **Pantalla 3 — Conductor (`DriverActivity`)**:
   - **Ciclo cerrado**: abre en la **Bandeja de servicios** con GPS apagado; al oprimir **"Tomar servicio"** activa GPS en vivo y muestra 1–3 direcciones con navegación individual a **Google Maps**, **`tel:`** y botón de **ruta completa**. Al marcar **"Finalizado"** archiva la tarjeta, detiene el GPS y regresa a la bandeja.
4. **Pantalla 4 — Administrador Central / Despacho (`AdminDashboardActivity`)**:
   - Pestañas **En vivo** (mapa táctico `LiveFleetMapView`, ETA/distancia, alerta automática y registro de motivo de demora, reasignación), **Cola / Crear** (cola web, ingreso Expreso/Colectivo y enlace APK Release **v1.0.0**), **Avisos WA** (cola individual manual con tarjetica + enlace) y **Sesiones**.

## Compilar con GitHub Actions
El workflow `.github/workflows/build-apk.yml` (JDK 17, Gradle 8.7, Android SDK 34) compila `app-debug.apk` y publica el artefacto **`PETROSANTANDER-RUTAS-APK`**.

Variables opcionales de repositorio en GitHub Actions:
- `SYNC_BASE_URL`: endpoint REST/Firebase para sincronización por `servicioId`.
- `RELEASE_APK_URL`: URL del Release `v1.0.0` que se muestra en Central/Despacho.
