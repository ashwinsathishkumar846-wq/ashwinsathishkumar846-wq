"use client";
import { Download, Loader2, ShieldCheck, Trash2, X } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { useApp } from "@/components/app-state";
import { Button, Confirm, LicenceLine, Notice, PageTitle, Progress } from "@/components/ui";
import { get, megabytes, type Model, send } from "@/lib/api";

export default function ModelsPage() {
  const { setError, refresh, save } = useApp();
  const [models, setModels] = useState<Model[]>([]), [checks, setChecks] = useState<Record<string, string>>({}), [removing, setRemoving] = useState<Model | null>(null);
  const load = useCallback(() => get<Model[]>("/models").then(setModels).catch((e) => setError(e.message)), [setError]);
  useEffect(() => { void load(); }, [load]);
  const busy = models.some((m) => m.task?.state === "downloading" || m.task?.state === "installing");
  useEffect(() => {
    if (!busy) { void refresh(); return; }
    const timer = setInterval(load, 600);
    return () => clearInterval(timer);
  }, [busy, load, refresh]);
  const act = async (work: () => Promise<unknown>) => { try { setError(""); await work(); await load(); } catch (e) { setError((e as Error).message); } };
  const verify = async (m: Model) => {
    setChecks((c) => ({ ...c, [m.id]: "…" }));
    await act(async () => {
      const r = await send<{ ok: boolean; problems: string[] }>("POST", `/models/${m.id}/verify`);
      setChecks((c) => ({ ...c, [m.id]: r.ok ? "All files are intact." : `${r.problems.join(", ")}. ${m.bundled ? "Extract the VocalForge ZIP file into its folder again" : "Download the model again"}.` }));
    });
  };
  return (
    <>
      <PageTitle title="Models">Each model works without internet once it is here. Downloads are checked against a fixed SHA-256 checksum.</PageTitle>
      <ul className="max-w-4xl space-y-4">
        {models.map((m) => {
          const running = m.task?.state === "downloading" || m.task?.state === "installing";
          return (
            <li key={m.id} className="rounded-xl border border-line bg-panel p-5">
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div className="min-w-0">
                  <h2 className="flex flex-wrap items-center gap-x-3 text-lg font-medium">{m.name}<span className={`text-xs font-normal ${m.installed ? "text-good" : "text-soft"}`}>{m.installed ? `${m.bundled ? "Included" : "Installed"}${m.loaded ? ", in memory" : ""}` : m.damaged ? "Files are missing or damaged" : "Not installed"}</span></h2>
                  <p className="mt-0.5 text-sm text-soft">{m.summary}</p>
                </div>
                <div className="flex flex-wrap gap-2">
                  {running ? <Button small onClick={() => act(() => send("POST", `/models/${m.id}/cancel`))} disabled={m.task?.state === "installing"}><X size={15} />Stop</Button>
                    : !m.installed && !m.bundled && <Button small look="primary" onClick={() => act(() => send("POST", `/models/${m.id}/download`))}><Download size={15} />{m.damaged ? "Repair" : "Download"} · {megabytes(m.download_bytes)}</Button>}
                  {m.installed && !running && <>
                    <Button small onClick={() => verify(m)} disabled={checks[m.id] === "…"}>{checks[m.id] === "…" ? <Loader2 size={15} className="animate-spin" /> : <ShieldCheck size={15} />}Verify</Button>
                    {!m.bundled && <Button small look="danger" onClick={() => setRemoving(m)}><Trash2 size={15} />Delete</Button>}
                  </>}
                </div>
              </div>
              {running && <div className="mt-4 space-y-1.5"><Progress value={m.task!.state === "installing" ? null : m.task!.done / m.task!.total} label={`Download of ${m.name}`} /><p className="text-xs tabular-nums text-soft">{m.task!.state === "installing" ? m.task!.message : `${megabytes(m.task!.done)} of ${megabytes(m.task!.total)} · ${megabytes(m.task!.speed)}/s`}</p></div>}
              {m.bundled && !m.installed && <div className="mt-4"><Notice>This model comes with VocalForge. Extract the VocalForge ZIP file into its folder again to restore it.</Notice></div>}
              {m.task?.state === "failed" && <div className="mt-4"><Notice>{m.task.message}</Notice></div>}
              {m.task?.state === "cancelled" && <div className="mt-4"><Notice tone="info">{m.task.message}</Notice></div>}
              {checks[m.id] && checks[m.id] !== "…" && <p className="mt-3 text-sm" role="status">{checks[m.id]}</p>}
              <dl className="mt-4 grid gap-x-6 gap-y-2 text-sm sm:grid-cols-[auto_1fr_auto_1fr] [&_dt]:text-soft">
                <dt>Version</dt><dd>{m.version}</dd><dt>Size on disk</dt><dd>{megabytes(m.disk_bytes)}</dd>
                <dt>Publisher</dt><dd><a className="underline decoration-edge underline-offset-2" href={m.homepage} target="_blank" rel="noreferrer">{m.publisher}</a></dd><dt>Voices</dt><dd>{m.voices}</dd>
                <dt>Licence</dt><dd className="sm:col-span-3"><LicenceLine licence={m.licence} />{m.licence.note && <p className="text-xs text-soft">{m.licence.note}</p>}</dd>
              </dl>
              {!m.bundled && <details className="mt-3 text-xs text-soft"><summary>Download address and checksum</summary><ul className="mt-2 space-y-2">{m.sources.map((s) => <li key={s.url} className="break-all">{s.url}<br />SHA-256 {s.sha256}</li>)}</ul></details>}
              <label className="mt-3 flex w-fit items-center gap-2 text-sm"><input type="radio" name="default" className="size-4" checked={m.default} onChange={() => act(() => save({ default_engine: m.id }))} />Default engine</label>
            </li>
          );
        })}
      </ul>
      <Confirm open={!!removing} title={`Delete ${removing?.name}?`} action="Delete" onClose={(yes) => { const m = removing; setRemoving(null); if (yes && m) void act(() => send("DELETE", `/models/${m.id}`)).then(refresh); }}>
        This frees {megabytes(removing?.disk_bytes ?? 0)}. Your recordings stay. You can download the model again at any time.
      </Confirm>
    </>
  );
}
