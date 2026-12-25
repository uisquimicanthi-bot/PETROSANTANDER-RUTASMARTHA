import { useEffect, useState } from "react";
import { Lock, X } from "lucide-react";

interface PinModalProps {
  open: boolean;
  onClose: () => void;
  onUnlock: (pin: string) => boolean;
}

export function PinModal({ open, onClose, onUnlock }: PinModalProps) {
  const [pinInput, setPinInput] = useState("");
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setPinInput("");
    setError(null);
  }, [open]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const ok = onUnlock(pinInput.trim());
    if (!ok) {
      setError("PIN incorrecto. Verifica e intenta de nuevo.");
      setPinInput("");
    }
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="pin-modal-title"
    >
      <div
        onClick={onClose}
        className="absolute inset-0 bg-slate-950/60 backdrop-blur-[2px]"
      />
      <div className="relative z-10 w-full max-w-sm rounded-2xl bg-white p-6 shadow-2xl">
        <div className="flex items-start justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-amber-100 text-slate-950">
              <Lock className="h-5 w-5" />
            </div>
            <div>
              <h2
                id="pin-modal-title"
                className="font-display text-lg font-bold text-slate-950"
              >
                Modo Operador
              </h2>
              <p className="text-xs text-slate-500">
                Ingresa el PIN para editar y despachar
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Cerrar"
            className="flex h-9 w-9 items-center justify-center rounded-lg text-slate-500 hover:bg-slate-100 cursor-pointer"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="mt-5 space-y-4">
          <input
            type="password"
            inputMode="numeric"
            maxLength={8}
            autoFocus
            value={pinInput}
            onChange={(e) => {
              setPinInput(e.target.value.replace(/\D/g, ""));
              if (error) setError(null);
            }}
            placeholder="••••"
            className="block min-h-[54px] w-full rounded-xl border-2 border-slate-300 bg-white px-4 text-center font-display text-2xl font-bold tracking-[0.45em] text-slate-950 focus:border-slate-950 focus:outline-none tabular-nums"
          />

          {error && (
            <p className="text-xs font-semibold text-red-600 text-center">
              {error}
            </p>
          )}

          <button
            type="submit"
            className="min-h-[50px] w-full rounded-xl bg-slate-950 px-4 py-3 text-sm font-bold text-white hover:bg-slate-800 cursor-pointer"
          >
            Activar Modo Operador
          </button>
        </form>
      </div>
    </div>
  );
}
