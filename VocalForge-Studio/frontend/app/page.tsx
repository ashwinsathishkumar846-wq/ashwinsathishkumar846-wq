"use client";
import { Download, FolderOpen, Loader2, Sparkles, Square, Volume2 } from "lucide-react";
import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { isActive, useApp } from "@/components/app-state";
import { Player } from "@/components/player";
import { Button, buttonLook, Field, Notice, Progress, Slider } from "@/components/ui";
import { VoicePicker } from "@/components/voice-picker";
import { audioUrl, type Job, megabytes, previewUrl, send, spoken, type Studio } from "@/lib/api";

const DRAFT = "vocalforge-draft";
const LIMIT = 200_000;
const TAMIL_PACE = { traditional: 98, modern: 128 } as Record<string, number>;  // words per minute without pauses; written Tamil has long words
const pause = (ms: number) => (ms ? `${(ms / 1000).toFixed(2)} s` : "none");

export default function StudioPage() {
  const { voices, engines, settings, job, track, cancel, setError, play, sound } = useApp();
  const [script, setScript] = useState(""), [title, setTitle] = useState(""), [options, setOptions] = useState<Studio | null>(null), [starting, setStarting] = useState(false);
  const [before, setBefore] = useState<string | null>(null), [converting, setConverting] = useState(false);  // the script as it was typed, while Tamil letters are shown

  useEffect(() => {
    const draft = JSON.parse(localStorage.getItem(DRAFT) ?? "{}");
    const wanted = new URLSearchParams(location.search).get("voice");
    setScript(draft.script ?? ""); setTitle(draft.title ?? "");
    if (settings) setOptions((o) => o ?? { ...settings.studio, ...(wanted ? { voice: wanted } : {}) });
  }, [settings]);
  const edit = (next: { script?: string; title?: string }) => {
    const draft = { script, title, ...next };
    setScript(draft.script); setTitle(draft.title);
    try { localStorage.setItem(DRAFT, JSON.stringify(draft)); } catch { /* a very long draft is simply not kept */ }
  };

  const voice = voices.find((v) => v.id === options?.voice), speaksTamil = voice?.locale.startsWith("ta") ?? false;
  const words = useMemo(() => script.trim().split(/\s+/).filter(Boolean).length, [script]);
  const seconds = useMemo(() => {
    if (!options || !words) return 0;
    const paragraphs = script.trim().split(/\n\s*\n/).length, sentences = Math.max(1, (script.match(/[.!?…]+(\s|$)/g) ?? []).length);
    const pace = TAMIL_PACE[voice?.style ?? ""] ?? 172;
    return (words / pace) * 60 / options.speed + ((sentences - paragraphs) * options.sentence_pause_ms + (paragraphs - 1) * options.paragraph_pause_ms) / 1000;
  }, [script, words, options, voice]);

  if (!options) return <p className="text-sm text-soft">Loading…</p>;
  const set = (changes: Partial<Studio>) => setOptions({ ...options, ...changes });
  const engine = engines.find((e) => e.id === voice?.engine), active = isActive(job);

  const letters = script.match(/\p{L}/gu)?.length ?? 0, tamil = script.match(/[\u0b85-\u0bb9]/g)?.length ?? 0;
  const mismatch = letters > 8 && voice && !speaksTamil && tamil > 0.4 * letters, tunglish = /[a-z]{2}/i.test(script);
  const tamilVoices = voices.filter((v) => v.marks);

  const toTamil = async () => {
    setConverting(true); setError("");
    try { const { text } = await send<{ text: string }>("POST", "/tamil-script", { text: script }); setBefore(script); edit({ script: text }); } catch (e) { setError((e as Error).message); }
    setConverting(false);
  };
  const generate = async () => {
    setStarting(true); setError("");
    try { track(await send<Job>("POST", "/generate", { ...options, script, title })); } catch (e) { setError((e as Error).message); }
    setStarting(false);
  };
  const previewing = sound?.key === "preview" ? sound.state : null;
  const preview = () => play("preview", () => {
    const first = script.trim().slice(0, 300).match(/^[\s\S]{20,}?[.!?…](?=\s|$)/)?.[0] ?? script.trim().slice(0, 200);
    return previewUrl({ voice: options.voice, text: first, speed: options.speed, variation: options.variation });
  });

  return (
    <div className="grid grid-cols-[minmax(0,1fr)] gap-6 xl:grid-cols-[minmax(0,1fr)_23rem]">
      <h1 className="sr-only">Speech studio</h1>
      <section aria-label="Script" className="flex min-w-0 flex-col gap-4 xl:sticky xl:top-7 xl:h-[calc(100dvh-3.5rem)] xl:self-start xl:overflow-y-auto">
        {voice && !voice.installed && (
          <Notice tone="info">{voice.engine_name} is not installed yet. <Link href="/models/" className="text-ember underline">Download it on the Models page</Link> to use {voice.name}.</Notice>
        )}
        {mismatch && (
          <Notice tone="info">This script is in Tamil, but {voice?.name} speaks English. <span className="mt-2 flex flex-wrap gap-2">{tamilVoices.map((v) => <Button key={v.id} small onClick={() => set({ voice: v.id })}>Use {v.name}</Button>)}</span></Notice>
        )}
        {speaksTamil && (tunglish || before !== null) && (
          <Notice tone="info">
            {tunglish ? <>English letters are read as Tunglish, and English words stay English. Look at it in Tamil letters first if you want to check or correct a word.</> : <>This is what {voice?.name} will read. Correct any word that came out wrong.</>}
            <span className="mt-2 flex flex-wrap gap-2">
              {tunglish && <Button small onClick={toTamil} disabled={converting}>{converting && <Loader2 size={14} className="animate-spin" />}Show in Tamil letters</Button>}
              {before !== null && <Button small onClick={() => { edit({ script: before }); setBefore(null); }}>Back to my text</Button>}
            </span>
          </Notice>
        )}
        <div className="flex min-h-72 flex-1 flex-col rounded-xl border border-line bg-panel focus-within:border-edge">
          <input aria-label="Title" placeholder="Title (optional)" maxLength={120} value={title} onChange={(e) => edit({ title: e.target.value })} className="border-b border-line bg-transparent px-5 py-3 text-sm outline-none placeholder:text-soft" />
          <textarea aria-label="Script" lang={speaksTamil ? "ta" : "en"} spellCheck placeholder={`${!speaksTamil ? "Write or paste your script here." : voice?.style === "modern" ? "Write in Tamil or in Tunglish, for example: Vanakkam makkale, innaiku oru semma topic pathi pesa porom." : "உங்கள் கதையை இங்கே எழுதுங்கள்."} Leave an empty line between paragraphs. Add [pause 1.5s] where you want a longer break.`} maxLength={LIMIT} value={script}
            onChange={(e) => edit({ script: e.target.value })} className="min-h-40 flex-1 resize-y xl:resize-none bg-transparent px-5 py-4 text-[1.05rem] leading-relaxed outline-none placeholder:text-soft" />
          <div className="flex flex-wrap gap-x-5 gap-y-1 border-t border-line px-5 py-2.5 text-xs tabular-nums text-soft">
            <span>{words.toLocaleString("en")} words</span><span>{script.length.toLocaleString("en")} characters</span>{words > 0 && <span>about {spoken(seconds)} of speech</span>}
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-3">
          {active ? <Button onClick={cancel} disabled={job?.message === "Cancelling"}><Square size={14} fill="currentColor" />Cancel</Button>
            : <Button look="primary" onClick={generate} disabled={!words || starting || !voice?.installed}>{starting ? <Loader2 size={16} className="animate-spin" /> : <Sparkles size={16} />}Generate {options.format.toUpperCase()}</Button>}
          <Button onClick={preview} disabled={active || !voice?.installed || previewing === "loading"}>
            {previewing === "loading" ? <Loader2 size={16} className="animate-spin" /> : previewing ? <Square size={14} fill="currentColor" /> : <Volume2 size={16} />}{previewing === "playing" ? "Stop" : "Preview first sentence"}
          </Button>
        </div>
        {job && <Result job={job} />}
      </section>

      <aside aria-label="Voice and output" className="space-y-5 rounded-xl border border-line bg-panel p-5">
        <section><h2 className="mb-3 font-medium">Voice</h2><VoicePicker value={options.voice} onChange={(id) => set({ voice: id })} /></section>
        <section className="space-y-2">
          <h2 className="font-medium">Delivery</h2>
          <Slider label="Speed" min={0.5} max={2} step={0.05} value={options.speed} show={`${options.speed.toFixed(2)}×`} onChange={(speed) => set({ speed })} />
          {engine?.capabilities.variation && <Slider label="Variation" min={0} max={1} step={0.05} value={options.variation} show={options.variation < 0.35 ? "even" : options.variation > 0.65 ? "lively" : "normal"} onChange={(variation) => set({ variation })} />}
          <Slider label="Pause between sentences" min={0} max={1500} step={50} value={options.sentence_pause_ms} show={pause(options.sentence_pause_ms)} onChange={(v) => set({ sentence_pause_ms: v })} />
          <Slider label="Pause between paragraphs" min={0} max={3000} step={100} value={options.paragraph_pause_ms} show={pause(options.paragraph_pause_ms)} onChange={(v) => set({ paragraph_pause_ms: v })} />
          <p className="text-xs text-soft">{engine?.name ?? "This engine"} has no pitch or emotion control. {speaksTamil && !voice?.marks ? "Commas and full stops shape the delivery; questions sound like statements. Nila and Arun sound livelier." : speaksTamil ? "Commas and full stops shape the delivery, and a question mark raises the end of the sentence." : "Punctuation shapes the delivery."}</p>
        </section>
        <section className="space-y-3">
          <h2 className="font-medium">Output</h2>
          <div className="grid grid-cols-2 gap-3">
            <Field label="Format">{(id) => <select id={id} className="field" value={options.format} onChange={(e) => set({ format: e.target.value as "mp3" })}><option value="mp3">MP3 and WAV</option><option value="wav">WAV only</option></select>}</Field>
            <Field label="MP3 bitrate">{(id) => <select id={id} className="field" disabled={options.format === "wav"} value={options.bitrate} onChange={(e) => set({ bitrate: Number(e.target.value) })}>{[128, 192, 256, 320].map((b) => <option key={b} value={b}>{b} kbps</option>)}</select>}</Field>
            <Field label="Sample rate">{(id) => <select id={id} className="field" value={options.sample_rate} onChange={(e) => set({ sample_rate: Number(e.target.value) })}><option value={0}>Automatic</option>{[22050, 24000, 44100, 48000].map((r) => <option key={r} value={r}>{r / 1000} kHz</option>)}</select>}</Field>
            <Field label="Channels">{(id) => <select id={id} className="field" value={options.channels} onChange={(e) => set({ channels: Number(e.target.value) })}><option value={1}>Mono</option><option value={2}>Stereo</option></select>}</Field>
          </div>
          <label className="flex items-center gap-2 text-sm"><input type="checkbox" className="size-4" checked={options.normalize} onChange={(e) => set({ normalize: e.target.checked })} />Even out the loudness</label>
        </section>
      </aside>
    </div>
  );
}

function Result({ job }: { job: Job }) {
  const { voices, setError } = useApp();
  if (job.state === "failed") return <Notice><strong className="font-medium">The audio could not be generated.</strong> {job.error}</Notice>;
  if (job.state === "cancelled") return <Notice tone="info">The generation was cancelled. Nothing was saved.</Notice>;
  if (!job.result) return (
    <div className="space-y-3 rounded-xl border border-line bg-panel p-5" aria-live="polite">
      <div className="flex justify-between gap-3 text-sm"><span>{job.message}</span><span className="tabular-nums">{Math.round(job.progress * 100)} %</span></div>
      <Progress value={job.state === "generating" || job.state === "exporting" ? job.progress : null} label="Generation" />
      <div className="flex justify-between text-xs tabular-nums text-soft"><span>{voices.find((v) => v.id === job.voice)?.name} · {spoken(job.elapsed_seconds)} elapsed</span>{job.eta_seconds !== null && <span>about {spoken(job.eta_seconds)} left</span>}</div>
    </div>
  );
  const r = job.result, file = r.mp3 ?? r.wav;
  return (
    <div className="space-y-4 rounded-xl border border-line bg-panel p-5">
      <div><h2 className="truncate font-medium">{r.title}</h2><p className="text-xs tabular-nums text-soft">{r.voice_name} · {spoken(r.audio_seconds)} of audio, made in {spoken(r.generation_seconds)}</p></div>
      <Player src={audioUrl(r.job_id, r.mp3 ? "mp3" : "wav")} seconds={r.audio_seconds} label={r.title} />
      <div className="flex flex-wrap gap-2">
        {r.mp3 && <a className={buttonLook("primary")} href={audioUrl(r.job_id, "mp3", true)} download><Download size={16} />MP3 · {megabytes(r.mp3.bytes)}</a>}
        {r.wav && <a className={buttonLook(r.mp3 ? "plain" : "primary")} href={audioUrl(r.job_id, "wav", true)} download><Download size={16} />WAV · {megabytes(r.wav.bytes)}</a>}
        <Button look="quiet" onClick={() => send("POST", "/output/open").catch((e) => setError(e.message))}><FolderOpen size={16} />Open folder</Button>
      </div>
      {file && <p className="text-xs break-all text-soft">Saved as {file.path}</p>}
    </div>
  );
}
