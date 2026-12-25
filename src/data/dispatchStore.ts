// =============================================================================
// CONFIGURACIÓN PRINCIPAL (FÁCIL DE EDITAR)
// =============================================================================

/** PIN para activar el Modo Operador desde el Modo Conductor */
export const OPERATOR_PIN = "1234";

/** Número de WhatsApp para enviar el resumen (código país + número, sin '+' ni espacios) */
export const WHATSAPP_NUMBER = "573000000000";

export const BRAND_NAME = "Rutas Santander — Petrosantander";
export const SHORT_BRAND = "Rutas Santander";

/**
 * SINCRONIZACIÓN EN TIEMPO REAL CON FIREBASE REALTIME DATABASE (OPCIONAL)
 * -----------------------------------------------------------------------------
 * 1. Crea un proyecto en https://console.firebase.google.com/
 * 2. Activa "Realtime Database" (en modo prueba o con tus reglas de seguridad).
 * 3. Pega tus credenciales aquí abajo y cambia ENABLE_FIREBASE_SYNC a true.
 * 4. Descomenta el bloque de importación/conexión en tu despliegue (npm install firebase).
 *
 * export const ENABLE_FIREBASE_SYNC = false;
 * export const firebaseConfig = {
 *   apiKey: "TU_API_KEY",
 *   authDomain: "tu-proyecto.firebaseapp.com",
 *   databaseURL: "https://tu-proyecto-default-rtdb.firebaseio.com",
 *   projectId: "tu-proyecto",
 *   storageBucket: "tu-proyecto.appspot.com",
 *   messagingSenderId: "000000000000",
 *   appId: "1:000000000000:web:xxxxxxxxxxxxxxxx",
 * };
 *
 * Ejemplo de lectura/escritura en tiempo real:
 *   import { initializeApp } from "firebase/app";
 *   import { getDatabase, ref, onValue, set } from "firebase/database";
 *   const app = initializeApp(firebaseConfig);
 *   const db = getDatabase(app);
 *   const unitsRef = ref(db, "petrosantander/units");
 *   // Escuchar cambios: onValue(unitsRef, (snap) => { ... });
 *   // Guardar cambios:  set(unitsRef, units);
 */

// Imágenes de referencia de la carpeta del proyecto
// Si despliegas de forma estática con los archivos en la raíz, usa "./taxi.png" y "./camioneta.png".
export const VEHICLE_IMAGES = {
  taxi: "/assets/aistudio/image_4cf27b8a-e874-46b5-94c7-93ee79dacd55_a49e7f34.png",
  camioneta: "/assets/aistudio/Camioneta__8a1fb06c",
} as const;

export type VehicleType = "taxi" | "camioneta";
export type VehicleStatus = "libre" | "en_ruta" | "finalizado";
export type AppMode = "operador" | "conductor";

export const STATUS_LABELS: Record<VehicleStatus, string> = {
  libre: "Libre",
  en_ruta: "En ruta",
  finalizado: "Finalizado",
};

export interface DispatchUnit {
  id: string;
  type: VehicleType;
  plate: string;
  driver: string;
  destination: string; // "" significa Disponible
  note: string;
  status: VehicleStatus;
  updatedAt: string; // ISO string
}

export interface DispatchState {
  units: DispatchUnit[];
  appMode: AppMode;
}

export const STORAGE_KEY = "petrosantander_rutas_v2";

export const FREQUENT_DESTINATIONS: string[] = [
  "Interno Bucaramanga",
  "Aeropuerto Palonegro ↔ Bucaramanga",
  "Aeropuerto Palonegro ↔ Torre Picasso (Hoteles)",
  "Torre Picasso (Hoteles) ↔ Natura (Anillo Vial - Central Petrosantander)",
  "Base Valladol (Sabana de Torres, Santander)",
];

export const QUICK_DESTINATIONS: Record<VehicleType, string[]> = {
  taxi: FREQUENT_DESTINATIONS,
  camioneta: FREQUENT_DESTINATIONS,
};

export const INITIAL_UNITS: DispatchUnit[] = [
  // Taxis iniciales
  {
    id: "tx-1",
    type: "taxi",
    plate: "WLU-421",
    driver: "Carlos Méndez",
    destination: "",
    note: "Sector Cabecera",
    status: "libre",
    updatedAt: "2026-12-24T17:40:00.000Z",
  },
  {
    id: "tx-2",
    type: "taxi",
    plate: "SXT-809",
    driver: "Luis Fernando Pérez",
    destination: "Aeropuerto Palonegro ↔ Torre Picasso (Hoteles)",
    note: "Vuelo Avianca 6:30 p. m.",
    status: "en_ruta",
    updatedAt: "2026-12-24T17:55:00.000Z",
  },
  {
    id: "tx-3",
    type: "taxi",
    plate: "KTR-154",
    driver: "Javier Gómez",
    destination: "Interno Bucaramanga",
    note: "Recogida en Parque Santander",
    status: "en_ruta",
    updatedAt: "2026-12-24T18:02:00.000Z",
  },
  {
    id: "tx-4",
    type: "taxi",
    plate: "MNY-632",
    driver: "Andrés Rojas",
    destination: "Aeropuerto Palonegro ↔ Bucaramanga",
    note: "Servicio completado 4:15 p. m.",
    status: "finalizado",
    updatedAt: "2026-12-24T16:15:00.000Z",
  },
  // Camionetas blancas iniciales
  {
    id: "cm-1",
    type: "camioneta",
    plate: "WNA-310",
    driver: "Hernán Quintero",
    destination:
      "Torre Picasso (Hoteles) ↔ Natura (Anillo Vial - Central Petrosantander)",
    note: "Salida 7:00 a. m. · 3 ingenieros",
    status: "en_ruta",
    updatedAt: "2026-12-24T17:20:00.000Z",
  },
  {
    id: "cm-2",
    type: "camioneta",
    plate: "SQV-745",
    driver: "Mauricio Díaz",
    destination: "",
    note: "Disponible en Torre Picasso",
    status: "libre",
    updatedAt: "2026-12-24T17:45:00.000Z",
  },
  {
    id: "cm-3",
    type: "camioneta",
    plate: "TPZ-518",
    driver: "Diego Contreras",
    destination: "Base Valladol (Sabana de Torres, Santander)",
    note: "Turno mañana · recogida Hotel Holiday",
    status: "en_ruta",
    updatedAt: "2026-12-24T16:50:00.000Z",
  },
  {
    id: "cm-4",
    type: "camioneta",
    plate: "LCR-902",
    driver: "Ricardo Vera",
    destination: "Aeropuerto Palonegro ↔ Bucaramanga",
    note: "Llegada vuelo 3:40 p. m.",
    status: "finalizado",
    updatedAt: "2026-12-24T15:40:00.000Z",
  },
];

export function loadDispatchState(): DispatchState {
  if (typeof window === "undefined") {
    return {
      units: INITIAL_UNITS,
      appMode: "operador",
    };
  }
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) {
      return {
        units: INITIAL_UNITS,
        appMode: "operador",
      };
    }
    const parsed = JSON.parse(raw) as Partial<DispatchState>;
    const units = Array.isArray(parsed.units) ? parsed.units : INITIAL_UNITS;
    const appMode: AppMode =
      parsed.appMode === "conductor" ? "conductor" : "operador";
    return { units, appMode };
  } catch {
    return {
      units: INITIAL_UNITS,
      appMode: "operador",
    };
  }
}

export function saveDispatchState(state: DispatchState): void {
  if (typeof window === "undefined") return;
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
  } catch {
    // Ignore storage quota issues silently
  }
}

export function normalizePlate(raw: string): string {
  const cleaned = raw.toUpperCase().replace(/[^A-Z0-9-]/g, "").trim();
  const compact = cleaned.replace(/-/g, "");
  if (/^[A-Z]{3}\d{3}$/.test(compact)) {
    return `${compact.slice(0, 3)}-${compact.slice(3)}`;
  }
  return cleaned;
}

export function formatShortTime(iso: string): string {
  try {
    const date = new Date(iso);
    return date.toLocaleTimeString("es-CO", {
      hour: "2-digit",
      minute: "2-digit",
      hour12: true,
    });
  } catch {
    return "";
  }
}

export function buildDispatchWhatsAppUrl(unit: {
  type: VehicleType;
  plate: string;
  driver: string;
  destination: string;
  note: string;
  status: VehicleStatus;
}): string {
  const cleanNumber = WHATSAPP_NUMBER.replace(/\D/g, "");
  const tipo = unit.type === "taxi" ? "TAXI" : "CAMIONETA BLANCA";
  const estado = STATUS_LABELS[unit.status].toUpperCase();
  const destino = unit.destination.trim() || "Disponible";
  const lines = [
    `*${BRAND_NAME}*`,
    `Servicio: ${tipo}`,
    `Placa: ${unit.plate}`,
    `Conductor: ${unit.driver || "Por asignar"}`,
    `Destino: ${destino}`,
    `Estado: ${estado}`,
  ];
  if (unit.note.trim()) {
    lines.push(`Observación: ${unit.note.trim()}`);
  }
  return `https://wa.me/${cleanNumber}?text=${encodeURIComponent(
    lines.join("\n")
  )}`;
}
