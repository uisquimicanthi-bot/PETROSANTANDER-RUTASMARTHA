/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import { useEffect, useMemo, useState } from "react";
import { ArrowLeft, ChevronRight, Lock, Plus, UserCheck } from "lucide-react";
import {
  BRAND_NAME,
  DispatchState,
  DispatchUnit,
  OPERATOR_PIN,
  SHORT_BRAND,
  STATUS_LABELS,
  VEHICLE_IMAGES,
  VehicleStatus,
  VehicleType,
  loadDispatchState,
  saveDispatchState,
} from "./data/dispatchStore";
import { VehicleImage } from "./components/VehicleImage";
import { LicensePlate } from "./components/LicensePlate";
import {
  DispatchModal,
  DispatchModalMode,
} from "./components/DispatchModal";
import { AddPlateModal } from "./components/AddPlateModal";
import { PinModal } from "./components/PinModal";
import { PWAInstallButton } from "./components/PWAInstallButton";
import { OfflineIndicator } from "./components/OfflineIndicator";

type Screen = "home" | "taxi" | "camioneta";
type StatusFilter = "todas" | VehicleStatus;

const STATUS_BADGE_TEXT: Record<VehicleStatus, string> = {
  libre: "text-emerald-700",
  en_ruta: "text-orange-700",
  finalizado: "text-slate-600",
};

export default function App() {
  const [state, setState] = useState<DispatchState>(() => loadDispatchState());
  const [screen, setScreen] = useState<Screen>("home");
  const [statusFilter, setStatusFilter] = useState<StatusFilter>("todas");
  const [activeUnitId, setActiveUnitId] = useState<string | null>(null);
  const [addModalOpen, setAddModalOpen] = useState(false);
  const [pinModalOpen, setPinModalOpen] = useState(false);
  const [toast, setToast] = useState<string | null>(null);

  const isOperator = state.appMode === "operador";

  useEffect(() => {
    saveDispatchState(state);
  }, [state]);

  useEffect(() => {
    if (!toast) return;
    const timer = window.setTimeout(() => setToast(null), 2600);
    return () => window.clearTimeout(timer);
  }, [toast]);

  const activeVehicleType: VehicleType | null =
    screen === "home" ? null : screen;

  const allOfType = useMemo(() => {
    if (!activeVehicleType) return [];
    return state.units.filter((u) => u.type === activeVehicleType);
  }, [state.units, activeVehicleType]);

  // En TAXI + Modo Conductor: solo servicios asignados / pendientes (no libres sin destino ni finalizados)
  const visibleUnits = useMemo(() => {
    if (screen === "taxi" && !isOperator) {
      return allOfType.filter(
        (u) => u.destination.trim().length > 0 && u.status !== "finalizado"
      );
    }
    if (statusFilter === "todas") return allOfType;
    return allOfType.filter((u) => u.status === statusFilter);
  }, [screen, isOperator, allOfType, statusFilter]);

  const freeCount = useMemo(
    () => allOfType.filter((u) => u.status === "libre").length,
    [allOfType]
  );
  const enRutaCount = useMemo(
    () => allOfType.filter((u) => u.status === "en_ruta").length,
    [allOfType]
  );
  const doneCount = useMemo(
    () => allOfType.filter((u) => u.status === "finalizado").length,
    [allOfType]
  );

  const taxiTotal = useMemo(
    () => state.units.filter((u) => u.type === "taxi").length,
    [state.units]
  );
  const taxiAssignedCount = useMemo(
    () =>
      state.units.filter(
        (u) =>
          u.type === "taxi" &&
          u.destination.trim().length > 0 &&
          u.status !== "finalizado"
      ).length,
    [state.units]
  );
  const camionetaTotal = useMemo(
    () => state.units.filter((u) => u.type === "camioneta").length,
    [state.units]
  );

  const activeUnit = useMemo(
    () => state.units.find((u) => u.id === activeUnitId) ?? null,
    [state.units, activeUnitId]
  );

  const driverSuggestions = useMemo(() => {
    const names = new Set<string>();
    state.units.forEach((u) => {
      if (u.driver.trim()) names.add(u.driver.trim());
    });
    return Array.from(names).sort();
  }, [state.units]);

  const modalMode: DispatchModalMode = isOperator
    ? "operator"
    : screen === "taxi"
    ? "taxi_driver"
    : "camioneta_readonly";

  function openScreen(next: Screen) {
    setScreen(next);
    setStatusFilter("todas");
    setActiveUnitId(null);
    window.scrollTo({ top: 0, behavior: "instant" as ScrollBehavior });
  }

  function handleModeToggle() {
    if (isOperator) {
      setState((prev) => ({ ...prev, appMode: "conductor" }));
      setAddModalOpen(false);
      setActiveUnitId(null);
      setToast("Modo Conductor activado");
    } else {
      setPinModalOpen(true);
    }
  }

  function handleUnlockOperator(enteredPin: string): boolean {
    if (enteredPin === OPERATOR_PIN) {
      setState((prev) => ({ ...prev, appMode: "operador" }));
      setPinModalOpen(false);
      setToast("Modo Operador activado");
      return true;
    }
    return false;
  }

  function handleSaveDispatch(
    id: string,
    patch: Pick<DispatchUnit, "driver" | "destination" | "note" | "status">
  ) {
    const now = new Date().toISOString();
    let updatedPlate = "";
    setState((prev) => ({
      ...prev,
      units: prev.units.map((u) => {
        if (u.id !== id) return u;
        updatedPlate = u.plate;
        return { ...u, ...patch, updatedAt: now };
      }),
    }));
    setActiveUnitId(null);
    setToast(
      patch.status === "libre"
        ? `${updatedPlate} marcada como Libre`
        : patch.status === "finalizado"
        ? `${updatedPlate} marcada como Finalizado`
        : `${updatedPlate} despachada`
    );
  }

  function handleQuickStatus(id: string, nextStatus: VehicleStatus) {
    const now = new Date().toISOString();
    let updatedPlate = "";
    setState((prev) => ({
      ...prev,
      units: prev.units.map((u) => {
        if (u.id !== id) return u;
        updatedPlate = u.plate;
        return { ...u, status: nextStatus, updatedAt: now };
      }),
    }));
    setActiveUnitId(null);
    setToast(
      nextStatus === "en_ruta"
        ? `${updatedPlate} marcada En ruta`
        : `${updatedPlate} finalizada`
    );
  }

  function handleDeleteUnit(id: string) {
    const target = state.units.find((u) => u.id === id);
    setState((prev) => ({
      ...prev,
      units: prev.units.filter((u) => u.id !== id),
    }));
    setActiveUnitId(null);
    if (target) {
      setToast(`Placa ${target.plate} eliminada`);
    }
  }

  function handleAddPlate(payload: {
    type: VehicleType;
    plate: string;
    driver: string;
    destination: string;
  }) {
    const hasDestination = payload.destination.length > 0;
    const newUnit: DispatchUnit = {
      id: `${payload.type}-${Date.now()}`,
      type: payload.type,
      plate: payload.plate,
      driver: payload.driver,
      destination: payload.destination,
      note: "",
      status: hasDestination ? "en_ruta" : "libre",
      updatedAt: new Date().toISOString(),
    };
    setState((prev) => ({
      ...prev,
      units: [newUnit, ...prev.units],
    }));
    setAddModalOpen(false);
    setStatusFilter("todas");
    setToast(`Placa ${payload.plate} agregada`);
  }

  return (
    <div className="min-h-screen flex flex-col bg-slate-50 text-slate-950">
      {/* Compact high-contrast top bar */}
      <header className="sticky top-0 z-30 h-16 border-b border-slate-200 bg-white">
        <div className="mx-auto flex h-full max-w-5xl items-center justify-between gap-2 px-3 sm:px-6">
          {screen === "home" ? (
            <h1 className="font-display text-sm sm:text-lg font-extrabold tracking-tight text-slate-950 truncate">
              <span className="hidden sm:inline">{BRAND_NAME}</span>
              <span className="sm:hidden">{SHORT_BRAND}</span>
            </h1>
          ) : (
            <button
              type="button"
              onClick={() => openScreen("home")}
              className="inline-flex min-h-[44px] items-center gap-1.5 rounded-xl px-2.5 -ml-1.5 text-sm font-bold text-slate-950 hover:bg-slate-100 transition-colors cursor-pointer shrink-0"
            >
              <ArrowLeft className="h-5 w-5" />
              <span>Volver</span>
            </button>
          )}

          <div className="flex items-center gap-2 shrink-0">
            <PWAInstallButton />

            <button
              type="button"
              onClick={handleModeToggle}
              aria-label={
                isOperator
                  ? "Cambiar a Modo Conductor"
                  : "Cambiar a Modo Operador (requiere PIN)"
              }
              className={`inline-flex min-h-[40px] items-center gap-1.5 rounded-xl border px-3 py-1.5 text-xs font-bold whitespace-nowrap transition-colors cursor-pointer ${
                isOperator
                  ? "border-slate-950 bg-slate-950 text-white hover:bg-slate-800"
                  : "border-slate-300 bg-white text-slate-800 hover:bg-slate-100"
              }`}
            >
              {isOperator ? (
                <>
                  <UserCheck className="h-3.5 w-3.5 text-amber-400 shrink-0" />
                  <span>Modo Operador</span>
                </>
              ) : (
                <>
                  <Lock className="h-3.5 w-3.5 text-slate-500 shrink-0" />
                  <span>Modo Conductor</span>
                </>
              )}
            </button>
          </div>
        </div>
      </header>

      <main className="flex-1 mx-auto w-full max-w-5xl px-4 py-6 sm:px-6 sm:py-8">
        {/* LEVEL 1: PANTALLA PRINCIPAL — SOLO DOS TARJETAS GRANDES */}
        {screen === "home" && (
          <section
            aria-label="Seleccionar tipo de vehículo"
            className="flex min-h-[calc(100vh-8rem)] flex-col justify-center"
          >
            <div className="mb-4 sm:hidden text-center">
              <p className="font-display text-sm font-bold text-slate-700">
                {BRAND_NAME}
              </p>
            </div>

            <div className="grid grid-cols-1 gap-5 sm:grid-cols-2 sm:gap-6 items-stretch">
              {/* TAXI */}
              <button
                type="button"
                onClick={() => openScreen("taxi")}
                className="group flex flex-col justify-between overflow-hidden rounded-3xl border-2 border-slate-950 bg-white p-5 sm:p-7 text-left shadow-[0_14px_30px_-20px_rgba(15,23,42,0.28)] transition-transform duration-150 hover:-translate-y-1 active:scale-[0.99] focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-amber-400 cursor-pointer"
              >
                <div className="flex aspect-[16/10] w-full items-center justify-center rounded-2xl bg-amber-50/70 p-4">
                  <VehicleImage
                    src={VEHICLE_IMAGES.taxi}
                    alt="Taxi amarillo de servicio público"
                    type="taxi"
                    className="h-full w-full max-w-xs transition-transform duration-200 group-hover:scale-[1.04]"
                  />
                </div>
                <div className="mt-5 flex items-end justify-between gap-4">
                  <div>
                    <span className="font-display text-3xl font-extrabold tracking-tight text-slate-950 sm:text-4xl block">
                      TAXI
                    </span>
                    <span className="mt-1 block text-sm font-medium text-slate-600 tabular-nums">
                      {isOperator
                        ? `${taxiTotal} placas registradas`
                        : `${taxiAssignedCount} ${
                            taxiAssignedCount === 1
                              ? "servicio pendiente"
                              : "servicios pendientes"
                          }`}
                    </span>
                  </div>
                  <span className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-amber-400 text-slate-950 transition-colors group-hover:bg-amber-500">
                    <ChevronRight className="h-6 w-6" strokeWidth={2.5} />
                  </span>
                </div>
              </button>

              {/* CAMIONETA BLANCA */}
              <button
                type="button"
                onClick={() => openScreen("camioneta")}
                className="group flex flex-col justify-between overflow-hidden rounded-3xl border-2 border-slate-950 bg-white p-5 sm:p-7 text-left shadow-[0_14px_30px_-20px_rgba(15,23,42,0.28)] transition-transform duration-150 hover:-translate-y-1 active:scale-[0.99] focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-emerald-600 cursor-pointer"
              >
                <div className="flex aspect-[16/10] w-full items-center justify-center rounded-2xl bg-emerald-50/60 p-4">
                  <VehicleImage
                    src={VEHICLE_IMAGES.camioneta}
                    alt="Camioneta blanca cerrada de servicio público"
                    type="camioneta"
                    className="h-full w-full max-w-xs transition-transform duration-200 group-hover:scale-[1.04]"
                  />
                </div>
                <div className="mt-5 flex items-end justify-between gap-4">
                  <div>
                    <span className="font-display text-3xl font-extrabold tracking-tight text-slate-950 sm:text-4xl block">
                      CAMIONETA BLANCA
                    </span>
                    <span className="mt-1 block text-sm font-medium text-slate-600 tabular-nums">
                      {camionetaTotal} placas registradas
                      {!isOperator && " · solo consulta"}
                    </span>
                  </div>
                  <span className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-emerald-600 text-white transition-colors group-hover:bg-emerald-700">
                    <ChevronRight className="h-6 w-6" strokeWidth={2.5} />
                  </span>
                </div>
              </button>
            </div>
          </section>
        )}

        {/* LEVEL 2: LISTA DE PLACAS */}
        {(screen === "taxi" || screen === "camioneta") && (
          <section
            aria-label={
              screen === "taxi" ? "Placas de taxis" : "Placas de camionetas blancas"
            }
          >
            {/* View title + + Agregar placa (solo Modo Operador) */}
            <div className="flex flex-wrap items-center justify-between gap-3 mb-5">
              <div>
                <h2 className="font-display text-2xl sm:text-3xl font-extrabold tracking-tight text-slate-950">
                  {screen === "taxi" ? "Taxis" : "Camionetas Blancas"}
                </h2>
                {screen === "camioneta" && !isOperator && (
                  <p className="mt-0.5 text-xs font-semibold text-slate-600">
                    Asignado por operador — solo consulta
                  </p>
                )}
                {screen === "taxi" && !isOperator && (
                  <p className="mt-0.5 text-xs font-semibold text-slate-600">
                    Servicios asignados y pendientes
                  </p>
                )}
              </div>

              {isOperator && (
                <button
                  type="button"
                  onClick={() => setAddModalOpen(true)}
                  className={`inline-flex min-h-[46px] items-center gap-1.5 rounded-xl px-4 py-2.5 text-sm font-bold whitespace-nowrap transition-colors cursor-pointer ${
                    screen === "taxi"
                      ? "bg-amber-400 text-slate-950 hover:bg-amber-500"
                      : "bg-emerald-600 text-white hover:bg-emerald-700"
                  }`}
                >
                  <Plus className="h-4 w-4 shrink-0" strokeWidth={2.5} />
                  <span>Agregar placa</span>
                </button>
              )}
            </div>

            {/* Counts + filters (full filters in Operador or Camioneta consulta) */}
            {(isOperator || screen === "camioneta") && (
              <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                <div className="text-sm font-medium text-slate-600 tabular-nums flex flex-wrap items-center gap-x-2 gap-y-1">
                  <span className="font-semibold text-emerald-700">
                    {freeCount} {freeCount === 1 ? "libre" : "libres"}
                  </span>
                  <span aria-hidden="true" className="text-slate-300">
                    ·
                  </span>
                  <span className="font-semibold text-orange-700">
                    {enRutaCount} en ruta
                  </span>
                  <span aria-hidden="true" className="text-slate-300">
                    ·
                  </span>
                  <span className="font-semibold text-slate-700">
                    {doneCount} {doneCount === 1 ? "finalizado" : "finalizados"}
                  </span>
                </div>

                <div className="inline-flex w-full sm:w-auto items-center gap-1 rounded-xl bg-slate-200/70 p-1 overflow-x-auto">
                  {(
                    [
                      { id: "todas", label: "Todas" },
                      { id: "libre", label: "Libres" },
                      { id: "en_ruta", label: "En ruta" },
                      { id: "finalizado", label: "Finalizados" },
                    ] as const
                  ).map((tab) => (
                    <button
                      key={tab.id}
                      type="button"
                      onClick={() => setStatusFilter(tab.id)}
                      className={`min-h-[38px] flex-1 sm:flex-none rounded-lg px-3 py-1.5 text-xs sm:text-sm font-bold whitespace-nowrap transition-colors cursor-pointer ${
                        statusFilter === tab.id
                          ? "bg-white text-slate-950 shadow-sm"
                          : "text-slate-600 hover:text-slate-950"
                      }`}
                    >
                      {tab.label}
                    </button>
                  ))}
                </div>
              </div>
            )}

            {/* Plates grid */}
            {visibleUnits.length === 0 ? (
              <div className="mt-6 rounded-2xl border border-dashed border-slate-300 bg-white px-6 py-12 text-center">
                <p className="font-display text-lg font-bold text-slate-900">
                  {screen === "taxi" && !isOperator
                    ? "No hay servicios asignados pendientes"
                    : "No hay placas en esta vista"}
                </p>
                <p className="mt-1 text-sm text-slate-500">
                  {screen === "taxi" && !isOperator
                    ? "Cuando el operador despache un servicio, aparecerá aquí."
                    : "Cambia el filtro o agrega una placa nueva."}
                </p>
              </div>
            ) : (
              <div className="mt-5 grid grid-cols-1 gap-4 md:grid-cols-2">
                {visibleUnits.map((unit) => (
                  <button
                    key={unit.id}
                    type="button"
                    onClick={() => setActiveUnitId(unit.id)}
                    className="group flex flex-col justify-between gap-4 rounded-2xl border-2 border-slate-200 bg-white p-5 text-left transition-all duration-150 hover:border-slate-950 active:scale-[0.99] focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-slate-900/20 cursor-pointer"
                  >
                    <div className="flex items-start justify-between gap-3 w-full">
                      <LicensePlate plate={unit.plate} size="md" />
                      <span
                        className={`text-sm font-extrabold whitespace-nowrap ${
                          STATUS_BADGE_TEXT[unit.status]
                        }`}
                      >
                        {STATUS_LABELS[unit.status]}
                      </span>
                    </div>

                    <div className="w-full space-y-2 border-t border-slate-100 pt-3.5">
                      <div className="flex items-baseline justify-between gap-3">
                        <span className="text-xs font-medium text-slate-500 shrink-0">
                          Conductor
                        </span>
                        <span className="font-display text-base font-bold text-slate-950 text-right truncate">
                          {unit.driver}
                        </span>
                      </div>
                      <div className="flex items-start justify-between gap-3">
                        <span className="text-xs font-medium text-slate-500 shrink-0 pt-0.5">
                          Destino
                        </span>
                        <span
                          className={`font-display text-sm sm:text-base font-bold text-right leading-snug ${
                            unit.destination ? "text-slate-950" : "text-emerald-700"
                          }`}
                        >
                          {unit.destination || "Disponible"}
                        </span>
                      </div>
                    </div>

                    <div className="flex items-center justify-between gap-2 w-full text-xs font-semibold text-slate-500 group-hover:text-slate-950 transition-colors">
                      <span>
                        {isOperator
                          ? "Tocar para cuadrar servicio"
                          : screen === "taxi"
                          ? "Tocar para marcar en ruta o finalizar"
                          : "Ver ficha (solo consulta)"}
                      </span>
                      <ChevronRight className="h-4 w-4 shrink-0" />
                    </div>
                  </button>
                ))}
              </div>
            )}
          </section>
        )}
      </main>

      <DispatchModal
        unit={activeUnit}
        mode={modalMode}
        driverSuggestions={driverSuggestions}
        onClose={() => setActiveUnitId(null)}
        onSave={handleSaveDispatch}
        onQuickStatus={handleQuickStatus}
        onDelete={handleDeleteUnit}
      />

      {activeVehicleType && isOperator && (
        <AddPlateModal
          open={addModalOpen}
          vehicleType={activeVehicleType}
          existingPlates={state.units.map((u) => u.plate)}
          onClose={() => setAddModalOpen(false)}
          onAdd={handleAddPlate}
        />
      )}

      <PinModal
        open={pinModalOpen}
        onClose={() => setPinModalOpen(false)}
        onUnlock={handleUnlockOperator}
      />

      <OfflineIndicator />

      {toast && (
        <div
          role="status"
          aria-live="polite"
          className="fixed bottom-5 left-1/2 z-50 -translate-x-1/2 rounded-xl bg-slate-950 px-4 py-3 text-sm font-semibold text-white shadow-xl whitespace-nowrap"
        >
          {toast}
        </div>
      )}
    </div>
  );
}
