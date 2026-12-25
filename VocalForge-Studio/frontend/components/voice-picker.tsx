"use client";
import { Loader2, Play, Square, Star } from "lucide-react";
import { useEffect, useMemo, useRef, useState } from "react";
import { sampleUrl, type Voice } from "@/lib/api";
import { useApp } from "./app-state";
import { Field } from "./ui";

export function useVoiceFilter(voices: Voice[]) {
  const [engine, setEngine] = useState(""), [accent, setAccent] = useState(""), [gender, setGender] = useState(""), [search, setSearch] = useState(""), [starred, setStarred] = useState(false);
  const accents = useMemo(() => [...new Set(voices.filter((v) => !engine || v.engine === engine).map((v) => v.accent))], [voices, engine]);
  const found = useMemo(() => {
    const words = search.toLowerCase().split(/\s+/).filter(Boolean);
    return voices.filter((v) => (!engine || v.engine === engine) && (!accent || v.accent === accent) && (!gender || v.gender === gender) && (!starred || v.favourite)
      && words.every((w) => `${v.name} ${v.accent} ${v.gender} ${v.engine_name} ${v.note}`.toLowerCase().split(/[\s,()]+/).some((x) => x.startsWith(w))));
  }, [voices, engine, accent, gender, search, starred]);
  return { engine, setEngine: (e: string) => { setEngine(e); if (e && accent && !voices.some((v) => v.engine === e && v.accent === accent)) setAccent(""); }, accent, setAccent, gender, setGender, search, setSearch, starred, setStarred, accents, found };
}
type Filter = ReturnType<typeof useVoiceFilter>;

export function VoiceFilters({ filter: f }: { filter: Filter }) {
  const { engines } = useApp();
  return (
    <>
      <Field label="Engine">{(id) => <select id={id} className="field" value={f.engine} onChange={(e) => f.setEngine(e.target.value)}><option value="">All engines</option>{engines.map((e) => <option key={e.id} value={e.id}>{e.name}{e.installed ? "" : " (not installed)"}</option>)}</select>}</Field>
      <Field label="Accent or language">{(id) => <select id={id} className="field" value={f.accent} onChange={(e) => f.setAccent(e.target.value)}><option value="">All</option>{f.accents.map((a) => <option key={a}>{a}</option>)}</select>}</Field>
      <fieldset>
        <legend className="mb-1 text-sm text-soft">Voice type</legend>
        <div className="flex rounded-lg border border-edge bg-raised p-0.5 text-sm">
          {[["", "All"], ["Female", "Female"], ["Male", "Male"]].map(([value, name]) => (
            <label key={name} className="flex-1 rounded-md px-2 py-1 text-center has-checked:bg-ember has-checked:font-medium has-checked:text-[#1d1208] has-focus-visible:outline-2">
              <input type="radio" className="sr-only" name="gender" checked={f.gender === value} onChange={() => f.setGender(value)} />{name}
            </label>
          ))}
        </div>
      </fieldset>
    </>
  );
}

export function SampleButton({ voice }: { voice: Voice }) {
  const { play, sound } = useApp();
  const key = `sample:${voice.id}`, state = sound?.key === key ? sound.state : null;
  return (
    <button type="button" disabled={!voice.sample} aria-label={state ? `Stop ${voice.name}` : `Play a sample of ${voice.name}`} onClick={() => play(key, async () => sampleUrl(voice.id))}
      className="grid size-9 shrink-0 place-items-center rounded-full border border-edge bg-raised text-ink hover:border-ember disabled:opacity-40">
      {state === "loading" ? <Loader2 size={15} className="animate-spin" /> : state ? <Square size={13} fill="currentColor" /> : <Play size={14} fill="currentColor" className="translate-x-px" />}
    </button>
  );
}

export function StarButton({ voice }: { voice: Voice }) {
  const { favourite } = useApp();
  return (
    <button type="button" aria-pressed={voice.favourite} aria-label={`Favourite: ${voice.name}`} onClick={() => favourite(voice)} className={`grid size-8 place-items-center rounded-md hover:bg-raised ${voice.favourite ? "text-ember" : "text-soft"}`}>
      <Star size={16} fill={voice.favourite ? "currentColor" : "none"} />
    </button>
  );
}

export function VoicePicker({ value, onChange }: { value: string; onChange: (id: string) => void }) {
  const { voices } = useApp(), filter = useVoiceFilter(voices);
  const box = useRef<HTMLDivElement>(null), loaded = voices.length > 0;
  useEffect(() => {  // show the chosen voice without moving the page
    const chosen = box.current?.querySelector<HTMLElement>("[data-chosen]");
    if (chosen && box.current) box.current.scrollTop = chosen.offsetTop - box.current.offsetTop - 60;
  }, [loaded]);
  const list = [...filter.found].sort((a, b) => Number(b.favourite) - Number(a.favourite));
  return (
    <div className="space-y-3">
      <div className="grid grid-cols-2 gap-3 [&>fieldset]:col-span-2"><VoiceFilters filter={filter} /></div>
      <fieldset>
        <legend className="sr-only">Voice</legend>
        <div ref={box} className="h-64 space-y-1 overflow-y-auto rounded-lg border border-line p-1">
          {list.map((v) => (
            <div key={v.id} data-chosen={v.id === value || undefined} className={`flex items-center gap-2 rounded-md p-1.5 ${v.id === value ? "bg-raised ring-1 ring-ember" : "hover:bg-raised"}`}>
              <SampleButton voice={v} />
              <label className="min-w-0 flex-1 has-focus-visible:outline-2">
                <input type="radio" name="voice" className="sr-only" checked={v.id === value} onChange={() => onChange(v.id)} />
                <span className="block truncate text-sm font-medium">{v.name}{v.favourite && <Star size={11} fill="currentColor" className="ml-1 inline text-ember" aria-label="favourite" />}</span>
                <span className="block truncate text-xs text-soft">{v.accent} · {v.gender} · {v.engine_name}{v.installed ? "" : " · not installed"}</span>
              </label>
            </div>
          ))}
          {!list.length && <p className="p-3 text-sm text-soft">No voice matches these filters.</p>}
        </div>
      </fieldset>
    </div>
  );
}
