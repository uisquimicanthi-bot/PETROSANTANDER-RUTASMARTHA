import { useState } from "react";
import { CarFront } from "lucide-react";
import { VehicleType } from "../data/dispatchStore";

interface VehicleImageProps {
  src: string;
  alt: string;
  type: VehicleType;
  className?: string;
}

export function VehicleImage({
  src,
  alt,
  type,
  className = "",
}: VehicleImageProps) {
  const [hasError, setHasError] = useState(false);

  if (hasError) {
    const isTaxi = type === "taxi";
    return (
      <div
        role="img"
        aria-label={alt}
        className={`flex flex-col items-center justify-center rounded-2xl px-6 py-10 text-center ${
          isTaxi
            ? "bg-amber-50 border border-amber-200/80 text-slate-900"
            : "bg-emerald-50/70 border border-emerald-200/80 text-slate-900"
        } ${className}`}
      >
        <div
          className={`flex h-16 w-16 items-center justify-center rounded-full mb-3 ${
            isTaxi
              ? "bg-amber-400 text-slate-950"
              : "bg-white text-emerald-700 border border-emerald-200"
          }`}
        >
          <CarFront className="h-8 w-8" strokeWidth={1.75} />
        </div>
        <p className="font-display text-base font-semibold text-slate-900">
          {isTaxi ? "Taxi de Servicio Público" : "Camioneta Blanca Especial"}
        </p>
        <p className="mt-1 text-xs text-slate-600">
          {isTaxi ? "taxi.png" : "camioneta.png"}
        </p>
      </div>
    );
  }

  return (
    <img
      src={src}
      alt={alt}
      referrerPolicy="no-referrer"
      onError={() => setHasError(true)}
      className={`select-none object-contain mix-blend-multiply ${className}`}
      loading="eager"
      decoding="async"
    />
  );
}
