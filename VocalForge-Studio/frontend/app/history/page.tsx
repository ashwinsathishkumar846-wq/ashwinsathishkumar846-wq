"use client";
import { Download, FolderOpen, Search, Trash2 } from "lucide-react";
import { useEffect, useState } from "react";
import { useApp } from "@/components/app-state";
import { Player } from "@/components/player";
import { Button, buttonLook, Confirm, PageTitle } from "@/components/ui";
import { audioUrl, get, megabytes, type Recording, send, spoken } from "@/lib/api";

const STEP = 30;

export default function HistoryPage() {
  const { setError, engines, job } = useApp();
  const [items, setItems] = useState<Recording[] | null>(null), [total, setTotal] = useState(0), [search, setSearch] = useState(""), [limit, setLimit] = useState(STEP), [removing, setRemoving] = useState<Recording | null>(null), [round, setRound] = useState(0);
  useEffect(() => {
    let stop = false;
    const timer = setTimeout(() => get<{ items: Recording[]; total: number }>(`/history?limit=${limit}&search=${encodeURIComponent(search)}`).then((r) => { if (!stop) { setItems(r.items); setTotal(r.total); } }).catch((e) => setError(e.message)), search ? 200 : 0);
    return () => { stop = true; clearTimeout(timer); };
  }, [search, limit, round, job?.state, setError]);
  return (
    <>
      <PageTitle title="History" />
      <div className="mb-5 flex max-w-4xl flex-wrap gap-3">
        <div className="relative min-w-60 flex-1"><Search size={15} className="absolute top-2.5 left-3 text-soft" aria-hidden="true" /><input type="search" aria-label="Search recordings" placeholder="Search titles, scripts and voices" className="field !pl-9" value={search} onChange={(e) => { setSearch(e.target.value); setLimit(STEP); }} /></div>
        <Button onClick={() => send("POST", "/output/open").catch((e) => setError(e.message))}><FolderOpen size={16} />Open folder</Button>
      </div>
      {items && !items.length && <p className="text-sm text-soft">{search ? "No recording matches your search." : "Your recordings will appear here."}</p>}
      <ul className="max-w-4xl space-y-3">
        {items?.map((r) => (
          <li key={r.job_id} className="space-y-3 rounded-xl border border-line bg-panel p-4">
            <div className="flex items-start justify-between gap-3">
              <div className="min-w-0"><h2 className="truncate font-medium">{r.title}</h2>
                <p className="text-xs tabular-nums text-soft">{new Date(r.created_at).toLocaleString([], { dateStyle: "medium", timeStyle: "short" })} · {r.voice_name} · {engines.find((e) => e.id === r.engine)?.name ?? r.engine} · {spoken(r.audio_seconds)} of audio · made in {spoken(r.generation_seconds)}</p></div>
              <Button small look="quiet" aria-label={`Delete ${r.title}`} onClick={() => setRemoving(r)}><Trash2 size={16} /></Button>
            </div>
            {r.mp3 || r.wav ? <Player src={audioUrl(r.job_id, r.mp3 ? "mp3" : "wav")} seconds={r.audio_seconds} label={r.title} /> : <p className="text-sm text-bad">The audio files were moved or deleted.</p>}
            <div className="flex flex-wrap items-center gap-2">
              {r.mp3 && <a className={buttonLook("plain", true)} href={audioUrl(r.job_id, "mp3", true)} download><Download size={14} />MP3 · {megabytes(r.mp3.bytes)}</a>}
              {r.wav && <a className={buttonLook("plain", true)} href={audioUrl(r.job_id, "wav", true)} download><Download size={14} />WAV · {megabytes(r.wav.bytes)}</a>}
              <details className="w-full text-sm text-soft"><summary>Script</summary><p className="mt-2 max-h-60 overflow-y-auto whitespace-pre-wrap text-ink">{r.script}</p></details>
            </div>
          </li>
        ))}
      </ul>
      {items && total > items.length && <Button className="mt-4" onClick={() => setLimit(Math.min(200, limit + STEP))}>Show more</Button>}
      <Confirm open={!!removing} title="Delete this recording?" action="Delete" onClose={(yes) => {
        const r = removing; setRemoving(null);
        if (yes && r) send("DELETE", `/history/${r.job_id}`).then(() => setRound((n) => n + 1)).catch((e) => setError(e.message));
      }}>“{removing?.title}” and its audio files will be deleted from this computer. This cannot be undone.</Confirm>
    </>
  );
}
