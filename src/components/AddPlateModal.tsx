import { useEffect, useState } from "react";
import { X } from "lucide-react";
import {
  VehicleType,
  normalizePlate,
} from "../data/dispatchStore";

interface AddPlateModalProps {
  open: boolean;
  vehicleType: VehicleType;
  existingPlates: string[];
  onClose: () => void;
  onAdd: (payload: {
    type: VehicleType;
    plate: string;
    driver: string;
    destination: string;
  }) => void;
}

export function AddPlateModal({
  open,
  vehicleType,
  existingPlates,
  onClose,
  onAdd,
}: AddPlateModalProps) {
  const [plate, setPlate] = useState("");
  const [driver, setDriver] = useState("");
  const [destination, setDestination] = useState("");
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setPlate("");
    setDriver("");
    setDestination("");
    setError(null);
  }, [open, vehicleType]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  const isTaxi = vehicleType === "taxi";

  function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const normalized = normalizePlate(plate);
    if (normalized.replace(/-/g, "").length < 5) {
      setError("Ingresa un número de placa válido (ej: WLU-421).");
      return;
    }
    const alreadyExists = existingPlates.some(
      (item) => normalizePlate(item) === normalized
    );
    if (alreadyExists) {
      setError(`La placa ${normalized} ya está registrada.`);
      return;
    }
    const cleanDriver = driver.trim();
    if (!cleanDriver) {
      setError("Escribe el nombre del conductor.");
      return;
    }

    onAdd({
      type: vehicleType,
      plate: normalized,
      driver: cleanDriver,
      destination: destination.trim(),
    });
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-end justify-center sm:items-center sm:p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="add-plate-title"
    >
      <div
        onClick={onClose}
        className="absolute inset-0 bg-slate-950/60 backdrop-blur-[2px]"
      />

      <div className="relative z-10 w-full max-w-md overflow-hidden rounded-t-3xl bg-white shadow-2xl sm:rounded-2xl">
        <div className="flex justify-center pt-2.5 sm:hidden" aria-hidden="true">
          <div className="h-1.5 w-11 rounded-full bg-slate-300" />
        </div>

        <div className="flex items-center justify-between gap-4 border-b border-slate-200 px-5 py-4 sm:px-6">
          <div>
            <h2
              id="add-plate-title"
              className="font-display text-lg font-bold text-slate-950"
            >
              Agregar placa nueva
            </h2>
            <p className="text-xs text-slate-500">
              {isTaxi ? "Taxi de servicio público" : "Camioneta Blanca"}
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Cerrar"
            className="flex h-11 w-11 items-center justify-center rounded-xl text-slate-600 hover:bg-slate-100 hover:text-slate-950 cursor-pointer"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4 px-5 py-5 sm:px-6">
          <div>
            <label
              htmlFor="new-plate-input"
              className="block text-sm font-bold text-slate-900"
            >
              Número de placa
            </label>
            <input
              id="new-plate-input"
              type="text"
              autoFocus
              maxLength={8}
              value={plate}
              onChange={(e) => {
                setPlate(e.target.value.toUpperCase());
                if (error) setError(null);
              }}
              placeholder="Ej: ABC-123"
              className="mt-1.5 block min-h-[50px] w-full rounded-xl border-2 border-slate-300 bg-white px-4 py-2.5 font-display text-xl font-bold uppercase tracking-[0.12em] text-slate-950 placeholder:font-sans placeholder:text-base placeholder:font-normal placeholder:tracking-normal placeholder:text-slate-400 focus:border-slate-950 focus:outline-none"
            />
          </div>

          <div>
            <label
              htmlFor="new-driver-input"
              className="block text-sm font-bold text-slate-900"
            >
              Nombre del conductor
            </label>
            <input
              id="new-driver-input"
              type="text"
              value={driver}
              onChange={(e) => {
                setDriver(e.target.value);
                if (error) setError(null);
              }}
              placeholder="Ej: Pedro Martínez"
              className="mt-1.5 block min-h-[48px] w-full rounded-xl border-2 border-slate-300 bg-white px-4 py-2.5 text-base font-medium text-slate-950 placeholder:text-slate-400 focus:border-slate-950 focus:outline-none"
            />
          </div>

          <div>
            <label
              htmlFor="new-destination-input"
              className="block text-sm font-bold text-slate-900"
            >
              Destino inicial{" "}
              <span className="font-normal text-slate-500">
                (opcional — vacío = Libre)
              </span>
            </label>
            <input
              id="new-destination-input"
              type="text"
              value={destination}
              onChange={(e) => setDestination(e.target.value)}
              placeholder={
                isTaxi
                  ? "Ej: Aeropuerto Palonegro ↔ Bucaramanga"
                  : "Ej: Base Valladol (Sabana de Torres, Santander)"
              }
              className="mt-1.5 block min-h-[48px] w-full rounded-xl border-2 border-slate-300 bg-white px-4 py-2.5 text-base text-slate-950 placeholder:text-slate-400 focus:border-slate-950 focus:outline-none"
            />
          </div>

          {error && (
            <p className="rounded-lg bg-red-50 border border-red-200 px-3 py-2 text-xs font-semibold text-red-700">
              {error}
            </p>
          )}

          <div className="pt-2 flex flex-col gap-2 sm:flex-row-reverse">
            <button
              type="submit"
              className={`min-h-[50px] flex-1 rounded-xl px-5 py-3 text-base font-bold transition-colors cursor-pointer ${
                isTaxi
                  ? "bg-amber-400 text-slate-950 hover:bg-amber-500"
                  : "bg-emerald-600 text-white hover:bg-emerald-700"
              }`}
            >
              Guardar placa
            </button>
            <button
              type="button"
              onClick={onClose}
              className="min-h-[50px] rounded-xl border-2 border-slate-300 bg-white px-5 py-3 text-sm font-bold text-slate-800 hover:bg-slate-50 cursor-pointer"
            >
              Cancelar
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
