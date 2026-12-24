"use client";
import { Gauge, Loader2 } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { useApp } from "@/components/app-state";
import { Button, Field, Notice, PageTitle } from "@/components/ui";
import { get, send, type System } from "@/lib/api";

export default function SettingsPage() {
  const { settings, save, setError } = useApp();
  const [system, setSystem] = useState<System | null>(null);
  const load = useCallback(() => get<System>("/system-info").then(setSystem).catch((e) => setError(e.message)), [setError]);
  useEffect(() => { void load(); }, [load, settings]);
  const running = system?.tuning.running;
  useEffect(() => {
    if (!running) return;
    const timer = setInterval(load, 700);
    return () => clearInterval(timer);
  }, [running, load]);
  if (!settings || !system) return <PageTitle title="Settings" />;
  const result = system.tuning.result, threads = [...new Set([1, 2, 4, 6, 8, system.physical_cores, system.logical_cores])].filter((n) => n <= system.logical_cores).sort((a, b) => a - b);
  return (
    <div className="max-w-4xl space-y-8">
      <PageTitle title="Settings" />
      <section className="space-y-4">
        <h2 className="text-lg font-medium">Speed</h2>
        <div className="grid gap-4 sm:grid-cols-3">
          <Field label="Runs on" hint={`Now: ${system.active_backend}`}>{(id) => <select id={id} className="field" value={settings.backend} onChange={(e) => save({ backend: e.target.value })}><option value="auto">Automatic</option>{system.backends.map((b) => <option key={b.id} value={b.id} disabled={!b.available}>{b.name}{b.available ? "" : " (not installed)"}</option>)}</select>}</Field>
          <Field label="CPU threads" hint={`Now: ${system.active_threads}`}>{(id) => <select id={id} className="field" value={settings.threads} onChange={(e) => save({ threads: Number(e.target.value) })}><option value={0}>Automatic</option>{threads.map((n) => <option key={n} value={n}>{n}</option>)}</select>}</Field>
          <Field label="Free the memory after">{(id) => <select id={id} className="field" value={settings.idle_unload_minutes} onChange={(e) => save({ idle_unload_minutes: Number(e.target.value) })}>{[1, 5, 10, 30, 60].map((n) => <option key={n} value={n}>{n} min without use</option>)}<option value={0}>Never</option></select>}</Field>
        </div>
        <div className="flex flex-wrap items-center gap-3">
          <Button onClick={() => send("POST", "/tune").then(load).catch((e) => setError(e.message))} disabled={running}>{running ? <Loader2 size={16} className="animate-spin" /> : <Gauge size={16} />}Find the fastest setting</Button>
          <span className="text-sm text-soft" role="status">{running ? system.tuning.message : "Tests this computer with a short sentence. Automatic then uses the result."}</span>
        </div>
        {system.tuning.error && <Notice>{system.tuning.error}</Notice>}
        {result && !running && (
          <table className="w-full max-w-xl text-sm">
            <caption className="mb-2 text-left text-soft">Measured {result.measured_at}. Lower is faster: 0.30 means 18 seconds of work for a minute of speech.</caption>
            <thead><tr className="border-b border-line text-left text-soft"><th className="py-1.5 font-normal">Setting</th><th className="font-normal">Real-time factor</th></tr></thead>
            <tbody>{result.results.map((r) => <tr key={r.name} className="border-b border-line"><td className="py-1.5">{r.name}</td><td className="tabular-nums">{r.ok ? r.rtf?.toFixed(3) : <span className="text-bad">{r.error}</span>}{r.ok && r.rtf === result.rtf && <span className="ml-2 text-good">chosen</span>}</td></tr>)}</tbody>
          </table>
        )}
      </section>
      <section>
        <h2 className="mb-3 text-lg font-medium">This computer</h2>
        {!system.ffmpeg && <div className="mb-3"><Notice>FFmpeg is missing, so MP3 export is not possible. Run SETUP.bat again to repair it.</Notice></div>}
        <dl className="grid gap-x-6 gap-y-2 text-sm sm:grid-cols-[12rem_1fr] [&_dd]:break-all [&_dt]:text-soft">
          {([["Computer", system.computer], ["System", system.os], ["Processor", `${system.cpu} (${system.physical_cores} cores, ${system.logical_cores} threads)`], ["Memory", `${system.ram_free_gb} GB free of ${system.ram_gb} GB; VocalForge uses ${system.process_memory_mb} MB`], ["Free disk space", `${system.disk_free_gb} GB`],
            ["Versions", `VocalForge ${system.version}, Python ${system.python}, ONNX Runtime ${system.onnxruntime ?? "missing"}${system.openvino ? `, OpenVINO ${system.openvino}` : ""}`], ["FFmpeg", system.ffmpeg?.version ?? "missing"], ["Recordings", system.output_dir], ["Models", system.models_dir]] as const)
            .filter(([, v]) => v).map(([k, v]) => <div key={k} className="contents"><dt>{k}</dt><dd>{v}</dd></div>)}
        </dl>
      </section>
    </div>
  );
}
