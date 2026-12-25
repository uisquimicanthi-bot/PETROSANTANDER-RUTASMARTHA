interface LicensePlateProps {
  plate: string;
  size?: "sm" | "md" | "lg";
}

export function LicensePlate({ plate, size = "md" }: LicensePlateProps) {
  const sizeClasses =
    size === "lg"
      ? "px-4 py-1.5 text-2xl sm:text-3xl tracking-[0.14em] border-[2.5px]"
      : size === "sm"
      ? "px-2.5 py-0.5 text-sm tracking-[0.12em] border-[1.5px]"
      : "px-3 py-1 text-lg sm:text-xl tracking-[0.12em] border-2";

  return (
    <span
      className={`inline-flex flex-col items-center justify-center rounded-md border-slate-950 bg-amber-400 font-display font-extrabold leading-none text-slate-950 shadow-[inset_0_0_0_1px_rgba(255,255,255,0.35)] tabular-nums select-all shrink-0 ${sizeClasses}`}
    >
      <span>{plate}</span>
      {size !== "sm" && (
        <span className="mt-0.5 text-[8px] font-bold tracking-[0.22em] text-slate-900/80 uppercase">
          Colombia
        </span>
      )}
    </span>
  );
}
