"use client";
import { type ButtonHTMLAttributes, type ReactNode, useEffect, useId, useRef } from "react";
import type { Licence } from "@/lib/api";

const looks = {
  primary: "bg-ember text-[#1d1208] hover:bg-[#ffa764] font-semibold",
  plain: "bg-raised text-ink border border-edge hover:border-ember",
  quiet: "text-soft hover:text-ink hover:bg-raised",
  danger: "bg-raised text-bad border border-bad/60 hover:bg-bad/10",
};
export const buttonLook = (look: keyof typeof looks = "plain", small = false) =>
  `inline-flex items-center justify-center gap-2 rounded-lg transition-colors disabled:opacity-45 ${small ? "px-2.5 py-1.5 text-sm" : "px-4 py-2 text-sm"} ${looks[look]}`;

export function Button({ look = "plain", small, className = "", ...rest }: ButtonHTMLAttributes<HTMLButtonElement> & { look?: keyof typeof looks; small?: boolean }) {
  return <button type="button" className={`${buttonLook(look, small)} ${className}`} {...rest} />;
}

export function Field({ label, hint, children }: { label: string; hint?: string; children: (id: string) => ReactNode }) {
  const id = useId();
  return (
    <div>
      <label htmlFor={id} className="mb-1 block text-sm text-soft">{label}</label>
      {children(id)}
      {hint && <p className="mt-1 text-xs text-soft">{hint}</p>}
    </div>
  );
}

export function Slider({ label, value, min, max, step, show, onChange }: { label: string; value: number; min: number; max: number; step: number; show: string; onChange: (v: number) => void }) {
  const id = useId();
  return (
    <div>
      <div className="flex justify-between text-sm"><label htmlFor={id} className="text-soft">{label}</label><output htmlFor={id} className="tabular-nums">{show}</output></div>
      <input id={id} type="range" min={min} max={max} step={step} value={value} aria-valuetext={show} onChange={(e) => onChange(Number(e.target.value))}
        style={{ "--fill": `${((value - min) / (max - min)) * 100}%` } as React.CSSProperties} />
    </div>
  );
}

export function Progress({ value, label }: { value: number | null; label: string }) {
  return (
    <div role="progressbar" aria-label={label} aria-valuemin={0} aria-valuemax={100} aria-valuenow={value === null ? undefined : Math.round(value * 100)} className="h-2 overflow-hidden rounded-full bg-raised">
      <div className={`h-full rounded-full bg-ember transition-[width] duration-300 ${value === null ? "w-1/3 animate-pulse" : ""}`} style={value === null ? undefined : { width: `${value * 100}%` }} />
    </div>
  );
}

export function Notice({ tone = "bad", children }: { tone?: "bad" | "info" | "good"; children: ReactNode }) {
  const color = { bad: "border-bad/50 text-bad", info: "border-edge text-soft", good: "border-good/50 text-good" }[tone];
  return <div role={tone === "bad" ? "alert" : "status"} className={`rounded-lg border bg-panel px-4 py-3 text-sm ${color}`}>{children}</div>;
}

export function PageTitle({ title, children }: { title: string; children?: ReactNode }) {
  return <header className="mb-6"><h1 className="text-2xl font-semibold tracking-tight">{title}</h1>{children && <p className="mt-1 max-w-2xl text-sm text-soft">{children}</p>}</header>;
}

export function LicenceLine({ licence }: { licence: Licence }) {
  return (
    <span className="text-xs text-soft">
      <a className="underline decoration-edge underline-offset-2 hover:text-ink" href={licence.url} target="_blank" rel="noreferrer">{licence.name}</a>
      {" · commercial use: "}{licence.commercial}
    </span>
  );
}

export function Confirm({ open, title, action, children, onClose }: { open: boolean; title: string; action: string; children: ReactNode; onClose: (confirmed: boolean) => void }) {
  const ref = useRef<HTMLDialogElement>(null), heading = useId();
  useEffect(() => {
    if (open && !ref.current?.open) ref.current?.showModal();
  }, [open]);
  return (
    <dialog ref={ref} aria-labelledby={heading} className="w-[26rem] max-w-[calc(100vw-2rem)] rounded-xl border border-line bg-panel p-5 text-ink"
      onClose={(e) => { const d = e.currentTarget, yes = d.returnValue === "yes"; d.returnValue = ""; onClose(yes); }}>
      <h1 id={heading} className="text-lg font-semibold">{title}</h1>
      <div className="mt-2 text-sm text-soft">{children}</div>
      <form method="dialog" className="mt-5 flex justify-end gap-2">
        <button value="no" autoFocus className={buttonLook("plain")}>Keep</button>
        <button value="yes" className={buttonLook("danger")}>{action}</button>
      </form>
    </dialog>
  );
}
