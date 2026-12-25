import { useEffect, useState } from "react";
import { Check, CheckCircle2, Lock, Navigation, Trash2, X } from "lucide-react";
import {
  DispatchUnit,
  QUICK_DESTINATIONS,
  STATUS_LABELS,
  VehicleStatus,
  buildDispatchWhatsAppUrl,
  formatShortTime,
} from "../data/dispatchStore";
import { LicensePlate } from "./LicensePlate";
import { WhatsAppIcon } from "./WhatsAppIcon";

export type DispatchModalMode =
  | "operator"
  | "taxi_driver"
  | "camioneta_readonly";

interface DispatchModalProps {
  unit: DispatchUnit | null;
  mode: DispatchModalMode;
  driverSuggestions: string[];
  onClose: () => void;
  onSave: (
    id: string,
    patch: Pick<DispatchUnit, "driver" | "destination" | "note" | "status">
  ) => void;
  onQuickStatus: (id: string, nextStatus: VehicleStatus) => void;
  onDelete: (id: string) => void;
}

const STATUS_STYLE: Record<VehicleStatus, string> = {
  libre: "text-emerald-700",
  en_ruta: "text-orange-700",
  finalizado: "text-slate-600",
};

export function DispatchModal({
  unit,
  mode,
  driverSuggestions,
  onClose,
  onSave,
  onQuickStatus,
  onDelete,
}: DispatchModalProps) {
  const [driver, setDriver] = useState("");
  const [destination, setDestination] = useState("");
  const [note, setNote] = useState("");
  const [status, setStatus] = useState<VehicleStatus>("libre");
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!unit) return;
    setDriver(unit.driver);
    setDestination(unit.destination);
    setNote(unit.note);
    setStatus(unit.status);
    setConfirmDelete(false);
    setError(null);
  }, [unit]);

  useEffect(() => {
    if (!unit) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [unit, onClose]);

  if (!unit) return null;

  const isTaxi = unit.type === "taxi";
  const quickDestinations = QUICK_DESTINATIONS[unit.type];
  const datalistId = `drivers-${unit.type}`;

  const previewUrl = buildDispatchWhatsAppUrl({
    type: unit.type,
    plate: unit.plate,
    driver: mode === "operator" ? driver.trim() || unit.driver : unit.driver,
    destination: mode === "operator" ? destination.trim() : unit.destination,
    note: mode === "operator" ? note.trim() : unit.note,
    status: mode === "operator" ? status : unit.status,
  });

  function handleDestinationPick(value: string) {
    setDestination(value);
    setStatus("en_ruta");
    setError(null);
  }

  function handleMarkFree() {
    setDestination("");
    setStatus("libre");
    setError(null);
  }

  function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (mode !== "operator" || !unit) return;
    const trimmedDriver = driver.trim();
    if (!trimmedDriver) {
      setError("Escribe el nombre del conductor.");
      return;
    }
    const cleanDestination = destination.trim();
    const resolvedStatus: VehicleStatus =
      cleanDestination.length === 0 && status === "en_ruta" ? "libre" : status;

    onSave(unit.id, {
      driver: trimmedDriver,
      destination: resolvedStatus === "libre" ? "" : cleanDestination,
      note: note.trim(),
      status: resolvedStatus,
    });
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-end justify-center sm:items-center sm:p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="dispatch-modal-title"
    >
      <div
        onClick={onClose}
        className="absolute inset-0 bg-slate-950/60 backdrop-blur-[2px]"
      />

      <div className="relative z-10 flex max-h-[92vh] w-full max-w-lg flex-col overflow-hidden rounded-t-3xl bg-white shadow-2xl sm:rounded-2xl">
        {/* Mobile drag indicator */}
        <div className="flex justify-center pt-2.5 sm:hidden" aria-hidden="true">
          <div className="h-1.5 w-11 rounded-full bg-slate-300" />
        </div>

        {/* Header */}
        <div className="flex items-start justify-between gap-4 border-b border-slate-200 px-5 py-4 sm:px-6">
          <div className="flex items-center gap-3">
            <LicensePlate plate={unit.plate} size="md" />
            <div>
              <h2
                id="dispatch-modal-title"
                className="font-display text-lg font-bold text-slate-950"
              >
                {mode === "operator"
                  ? "Cuadrar servicio"
                  : mode === "taxi_driver"
                  ? "Servicio asignado"
                  : "Ficha del vehículo"}
              </h2>
              <p className="text-xs text-slate-500">
                {isTaxi ? "Taxi" : "Camioneta Blanca"}
                {unit.updatedAt && (
                  <>
                    <span aria-hidden="true" className="mx-1.5">
                      ·
                    </span>
                    <span className="tabular-nums">
                      Act. {formatShortTime(unit.updatedAt)}
                    </span>
                  </>
                )}
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Cerrar panel"
            className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl text-slate-600 hover:bg-slate-100 hover:text-slate-950 transition-colors cursor-pointer"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* MODE 1: TAXI CONDUCTOR — 2 big buttons: Marcar en ruta / Finalizar */}
        {mode === "taxi_driver" && (
          <div className="flex-1 overflow-y-auto px-5 py-5 sm:px-6">
            <dl className="divide-y divide-slate-200 border-y border-slate-200">
              <div className="py-3.5 flex items-center justify-between gap-4">
                <dt className="text-sm font-medium text-slate-500">Estado</dt>
                <dd className={`text-sm font-extrabold ${STATUS_STYLE[unit.status]}`}>
                  {STATUS_LABELS[unit.status]}
                </dd>
              </div>
              <div className="py-3.5">
                <dt className="text-xs font-semibold text-slate-500">
                  Conductor
                </dt>
                <dd className="mt-1 font-display text-xl font-bold text-slate-950">
                  {unit.driver}
                </dd>
              </div>
              <div className="py-3.5">
                <dt className="text-xs font-semibold text-slate-500">
                  Destino asignado
                </dt>
                <dd className="mt-1 font-display text-xl font-bold leading-snug text-slate-950">
                  {unit.destination || "Disponible"}
                </dd>
              </div>
              {unit.note && (
                <div className="py-3.5">
                  <dt className="text-xs font-semibold text-slate-500">
                    Observación
                  </dt>
                  <dd className="mt-1 text-base text-slate-800">{unit.note}</dd>
                </div>
              )}
            </dl>

            <div className="mt-6 flex flex-col gap-3">
              <button
                type="button"
                onClick={() => onQuickStatus(unit.id, "en_ruta")}
                className="inline-flex min-h-[56px] w-full items-center justify-center gap-2.5 rounded-2xl bg-amber-400 px-5 py-3.5 text-base font-extrabold text-slate-950 hover:bg-amber-500 active:scale-[0.99] transition-all cursor-pointer"
              >
                <Navigation className="h-5 w-5" strokeWidth={2.5} />
                <span>Marcar en ruta</span>
              </button>

              <button
                type="button"
                onClick={() => onQuickStatus(unit.id, "finalizado")}
                className="inline-flex min-h-[56px] w-full items-center justify-center gap-2.5 rounded-2xl bg-slate-950 px-5 py-3.5 text-base font-extrabold text-white hover:bg-slate-800 active:scale-[0.99] transition-all cursor-pointer"
              >
                <CheckCircle2 className="h-5 w-5 text-emerald-400" strokeWidth={2.5} />
                <span>Finalizar</span>
              </button>
            </div>
          </div>
        )}

        {/* MODE 2: CAMIONETA BLANCA CONDUCTOR — SOLO CONSULTA */}
        {mode === "camioneta_readonly" && (
          <div className="flex-1 overflow-y-auto px-5 py-5 sm:px-6">
            <div className="flex items-center gap-2.5 rounded-xl border border-slate-300 bg-slate-100 px-4 py-3 text-sm font-bold text-slate-900">
              <Lock className="h-4 w-4 shrink-0 text-slate-700" aria-hidden="true" />
              <span>Asignado por operador — solo consulta</span>
            </div>

            <dl className="mt-5 divide-y divide-slate-200 border-y border-slate-200">
              <div className="py-3.5 flex items-center justify-between gap-4">
                <dt className="text-sm font-medium text-slate-500">Estado</dt>
                <dd className={`text-sm font-extrabold ${STATUS_STYLE[unit.status]}`}>
                  {STATUS_LABELS[unit.status]}
                </dd>
              </div>
              <div className="py-3.5">
                <dt className="text-xs font-semibold text-slate-500">
                  Conductor asignado
                </dt>
                <dd className="mt-1 font-display text-xl font-bold text-slate-950">
                  {unit.driver}
                </dd>
              </div>
              <div className="py-3.5">
                <dt className="text-xs font-semibold text-slate-500">
                  Destino asignado
                </dt>
                <dd className="mt-1 font-display text-xl font-bold leading-snug text-slate-950">
                  {unit.destination || "Disponible"}
                </dd>
              </div>
              {unit.note && (
                <div className="py-3.5">
                  <dt className="text-xs font-semibold text-slate-500">
                    Observación
                  </dt>
                  <dd className="mt-1 text-base text-slate-800">{unit.note}</dd>
                </div>
              )}
            </dl>

            <button
              type="button"
              onClick={onClose}
              className="mt-6 min-h-[52px] w-full rounded-xl border-2 border-slate-300 bg-white px-5 py-3 text-sm font-bold text-slate-950 hover:bg-slate-50 transition-colors cursor-pointer"
            >
              Cerrar
            </button>
          </div>
        )}

        {/* MODE 3: OPERADOR — CUADRAR Y DESPACHAR */}
        {mode === "operator" && (
          <form onSubmit={handleSubmit} className="flex flex-1 flex-col overflow-hidden">
            <div className="flex-1 overflow-y-auto px-5 py-5 sm:px-6 space-y-5">
              {/* Estado (Libre / En ruta / Finalizado) */}
              <div>
                <span className="block text-sm font-bold text-slate-900">
                  Estado actual
                </span>
                <div className="mt-2 grid grid-cols-3 gap-2">
                  <button
                    type="button"
                    onClick={handleMarkFree}
                    className={`min-h-[46px] flex items-center justify-center gap-1 rounded-xl border-2 px-2 text-xs sm:text-sm font-bold transition-colors cursor-pointer ${
                      status === "libre"
                        ? "border-emerald-600 bg-emerald-50 text-emerald-900"
                        : "border-slate-200 bg-white text-slate-600 hover:border-slate-300"
                    }`}
                  >
                    {status === "libre" && <Check className="h-3.5 w-3.5" strokeWidth={2.75} />}
                    <span>Libre</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => setStatus("en_ruta")}
                    className={`min-h-[46px] flex items-center justify-center gap-1 rounded-xl border-2 px-2 text-xs sm:text-sm font-bold transition-colors cursor-pointer ${
                      status === "en_ruta"
                        ? "border-orange-600 bg-orange-50 text-orange-900"
                        : "border-slate-200 bg-white text-slate-600 hover:border-slate-300"
                    }`}
                  >
                    {status === "en_ruta" && <Check className="h-3.5 w-3.5" strokeWidth={2.75} />}
                    <span>En ruta</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => setStatus("finalizado")}
                    className={`min-h-[46px] flex items-center justify-center gap-1 rounded-xl border-2 px-2 text-xs sm:text-sm font-bold transition-colors cursor-pointer ${
                      status === "finalizado"
                        ? "border-slate-950 bg-slate-100 text-slate-950"
                        : "border-slate-200 bg-white text-slate-600 hover:border-slate-300"
                    }`}
                  >
                    {status === "finalizado" && <Check className="h-3.5 w-3.5" strokeWidth={2.75} />}
                    <span>Finalizado</span>
                  </button>
                </div>
              </div>

              {/* Conductor */}
              <div>
                <label
                  htmlFor="dispatch-driver"
                  className="block text-sm font-bold text-slate-900"
                >
                  Conductor
                </label>
                <input
                  id="dispatch-driver"
                  type="text"
                  list={datalistId}
                  value={driver}
                  onChange={(e) => {
                    setDriver(e.target.value);
                    if (error) setError(null);
                  }}
                  placeholder="Nombre del conductor"
                  className="mt-1.5 block min-h-[48px] w-full rounded-xl border-2 border-slate-300 bg-white px-4 py-2.5 text-base font-medium text-slate-950 placeholder:text-slate-400 focus:border-slate-950 focus:outline-none"
                />
                <datalist id={datalistId}>
                  {driverSuggestions.map((name) => (
                    <option key={name} value={name} />
                  ))}
                </datalist>
                {error && (
                  <p className="mt-1.5 text-xs font-semibold text-red-600">
                    {error}
                  </p>
                )}
              </div>

              {/* Destino */}
              <div>
                <div className="flex items-center justify-between gap-2">
                  <label
                    htmlFor="dispatch-destination"
                    className="block text-sm font-bold text-slate-900"
                  >
                    Destino
                  </label>
                  {destination && (
                    <button
                      type="button"
                      onClick={handleMarkFree}
                      className="text-xs font-semibold text-emerald-700 hover:text-emerald-900 underline underline-offset-2 cursor-pointer"
                    >
                      Dejar Disponible
                    </button>
                  )}
                </div>
                <input
                  id="dispatch-destination"
                  type="text"
                  value={destination}
                  onChange={(e) => {
                    const next = e.target.value;
                    setDestination(next);
                    if (next.trim().length > 0 && status === "libre") {
                      setStatus("en_ruta");
                    } else if (next.trim().length === 0) {
                      setStatus("libre");
                    }
                  }}
                  placeholder="Elige abajo o escribe otro destino"
                  className="mt-1.5 block min-h-[48px] w-full rounded-xl border-2 border-slate-300 bg-white px-4 py-2.5 text-base font-medium text-slate-950 placeholder:text-slate-400 focus:border-slate-950 focus:outline-none"
                />

                <div className="mt-3">
                  <span className="block text-xs font-semibold text-slate-500 mb-2">
                    Destinos frecuentes (un toque)
                  </span>
                  <div className="flex flex-col gap-2">
                    {quickDestinations.map((dest) => {
                      const active = destination === dest;
                      return (
                        <button
                          key={dest}
                          type="button"
                          onClick={() => handleDestinationPick(dest)}
                          className={`min-h-[44px] w-full rounded-xl border px-3.5 py-2.5 text-left text-sm font-semibold leading-snug transition-colors cursor-pointer ${
                            active
                              ? "border-slate-950 bg-slate-950 text-white"
                              : "border-slate-200 bg-slate-50 text-slate-900 hover:border-slate-400 hover:bg-slate-100"
                          }`}
                        >
                          {dest}
                        </button>
                      );
                    })}
                  </div>
                </div>
              </div>

              {/* Observación */}
              <div>
                <label
                  htmlFor="dispatch-note"
                  className="block text-sm font-bold text-slate-900"
                >
                  Observación{" "}
                  <span className="font-normal text-slate-500">(opcional)</span>
                </label>
                <input
                  id="dispatch-note"
                  type="text"
                  value={note}
                  onChange={(e) => setNote(e.target.value)}
                  placeholder="Ej: hotel, hora, vuelo"
                  className="mt-1.5 block min-h-[48px] w-full rounded-xl border-2 border-slate-300 bg-white px-4 py-2.5 text-base text-slate-950 placeholder:text-slate-400 focus:border-slate-950 focus:outline-none"
                />
              </div>

              {/* Eliminar placa */}
              <div className="border-t border-slate-100 pt-3">
                {!confirmDelete ? (
                  <button
                    type="button"
                    onClick={() => setConfirmDelete(true)}
                    className="inline-flex min-h-[40px] items-center gap-1.5 text-xs font-semibold text-slate-500 hover:text-red-700 transition-colors cursor-pointer"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                    <span>Eliminar esta placa</span>
                  </button>
                ) : (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-red-200 bg-red-50 px-3.5 py-2.5">
                    <span className="text-xs font-semibold text-red-900">
                      ¿Eliminar la placa {unit.plate}?
                    </span>
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        onClick={() => setConfirmDelete(false)}
                        className="min-h-[36px] rounded-lg border border-slate-300 bg-white px-3 text-xs font-semibold text-slate-800 cursor-pointer"
                      >
                        Cancelar
                      </button>
                      <button
                        type="button"
                        onClick={() => onDelete(unit.id)}
                        className="min-h-[36px] rounded-lg bg-red-600 px-3 text-xs font-bold text-white hover:bg-red-700 cursor-pointer"
                      >
                        Sí, eliminar
                      </button>
                    </div>
                  </div>
                )}
              </div>
            </div>

            {/* Pinned actions */}
            <div className="border-t border-slate-200 bg-slate-50 px-5 py-4 sm:px-6 flex flex-col gap-2.5">
              <button
                type="submit"
                className={`min-h-[52px] w-full rounded-xl px-5 py-3 text-base font-bold transition-colors cursor-pointer ${
                  isTaxi
                    ? "bg-amber-400 text-slate-950 hover:bg-amber-500"
                    : "bg-slate-950 text-white hover:bg-slate-800"
                }`}
              >
                Guardar y despachar
              </button>

              <a
                href={previewUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="inline-flex min-h-[48px] w-full items-center justify-center gap-2 rounded-xl bg-emerald-600 px-5 py-2.5 text-sm font-bold text-white hover:bg-emerald-700 transition-colors"
              >
                <WhatsAppIcon className="h-4 w-4" />
                <span>Enviar por WhatsApp</span>
              </a>
            </div>
          </form>
        )}
      </div>
    </div>
  );
}
