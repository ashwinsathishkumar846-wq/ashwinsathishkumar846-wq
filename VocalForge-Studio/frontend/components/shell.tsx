"use client";
import { AudioLines, Box, History, Mic2, SlidersHorizontal, X } from "lucide-react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import { isActive, useApp } from "./app-state";

const pages = [["/", "Studio", Mic2], ["/voices/", "Voices", AudioLines], ["/models/", "Models", Box], ["/history/", "History", History], ["/settings/", "Settings", SlidersHorizontal]] as const;

export function Shell({ children }: { children: ReactNode }) {
  const path = usePathname(), { error, setError, job } = useApp();
  return (
    <div className="flex min-h-dvh flex-col md:flex-row">
      <nav aria-label="Pages" className="flex shrink-0 items-center gap-1 overflow-x-auto border-b border-line bg-panel p-2 md:sticky md:top-0 md:h-dvh md:w-52 md:flex-col md:items-stretch md:border-r md:border-b-0 md:p-3">
        <div className="hidden items-center gap-2.5 px-2 pt-2 pb-6 md:flex">
          <svg viewBox="0 0 32 32" className="size-7" aria-hidden="true"><g fill="var(--color-ember)"><rect x="3" y="12" width="4" height="8" rx="2" /><rect x="10" y="7" width="4" height="18" rx="2" /><rect x="17" y="3" width="4" height="26" rx="2" /><rect x="24" y="10" width="4" height="12" rx="2" /></g></svg>
          <span className="leading-tight font-semibold">VocalForge<br /><span className="text-xs font-normal text-soft">Studio</span></span>
        </div>
        {pages.map(([href, name, Icon]) => {
          const here = path === href || path + "/" === href;
          return (
            <Link key={href} href={href} aria-current={here ? "page" : undefined} className={`flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm ${here ? "bg-raised text-ink" : "text-soft hover:bg-raised hover:text-ink"}`}>
              <Icon size={17} aria-hidden="true" className={here ? "text-ember" : ""} />{name}
              {href === "/" && isActive(job) && <span className="ml-auto text-xs tabular-nums text-ember">{Math.round(job!.progress * 100)} %</span>}
            </Link>
          );
        })}
        <p className="mt-auto hidden px-2 text-xs text-soft md:block">Scripts and audio stay on this computer.</p>
      </nav>
      <main className="min-w-0 flex-1 p-4 md:p-7">
        {error && (
          <div role="alert" className="mb-5 flex items-start gap-3 rounded-lg border border-bad/50 bg-panel px-4 py-3 text-sm text-bad">
            <span className="flex-1">{error}</span>
            <button type="button" aria-label="Close message" onClick={() => setError("")}><X size={16} /></button>
          </div>
        )}
        {children}
      </main>
    </div>
  );
}
