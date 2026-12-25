"use client";
import { Search, Star } from "lucide-react";
import { useRouter } from "next/navigation";
import { useApp } from "@/components/app-state";
import { Button, LicenceLine, PageTitle } from "@/components/ui";
import { SampleButton, StarButton, useVoiceFilter, VoiceFilters } from "@/components/voice-picker";

export default function VoicesPage() {
  const { voices } = useApp(), filter = useVoiceFilter(voices), router = useRouter();
  return (
    <>
      <PageTitle title="Voices">Accent, language and voice type come from the documentation of each model.</PageTitle>
      <div className="mb-5 grid items-end gap-3 sm:grid-cols-2 lg:grid-cols-[1.4fr_1fr_1fr_1.2fr_auto]">
        <div className="relative"><Search size={15} className="absolute top-2.5 left-3 text-soft" aria-hidden="true" /><input type="search" aria-label="Search voices" placeholder="Search voices" className="field !pl-9" value={filter.search} onChange={(e) => filter.setSearch(e.target.value)} /></div>
        <VoiceFilters filter={filter} />
        <Button aria-pressed={filter.starred} onClick={() => filter.setStarred(!filter.starred)} className={filter.starred ? "!border-ember" : ""}><Star size={15} fill={filter.starred ? "currentColor" : "none"} />Favourites</Button>
      </div>
      <p className="mb-3 text-sm text-soft" role="status">{filter.found.length} {filter.found.length === 1 ? "voice" : "voices"}</p>
      <ul className="grid gap-3 sm:grid-cols-2 2xl:grid-cols-3">
        {filter.found.map((v) => (
          <li key={v.id} className="flex flex-col gap-3 rounded-xl border border-line bg-panel p-4">
            <div className="flex items-start gap-3">
              <SampleButton voice={v} />
              <div className="min-w-0 flex-1"><h2 className="font-medium">{v.name}</h2><p className="text-sm text-soft">{v.accent} · {v.gender}</p></div>
              <StarButton voice={v} />
            </div>
            <p className="text-xs text-soft">{v.engine_name}{v.quality && ` · graded ${v.quality} by its authors`}{v.note && ` · ${v.note}`}{" · "}<a href={v.source} target="_blank" rel="noreferrer" className="underline decoration-edge underline-offset-2 hover:text-ink">source</a></p>
            <div className="mt-auto flex items-center justify-between gap-3"><LicenceLine licence={v.licence} />
              <Button small onClick={() => router.push(v.installed ? `/?voice=${encodeURIComponent(v.id)}` : "/models/")}>{v.installed ? "Use" : "Get model"}</Button></div>
          </li>
        ))}
      </ul>
      {voices.length > 0 && !filter.found.length && <p className="text-sm text-soft">No voice matches these filters.</p>}
    </>
  );
}
