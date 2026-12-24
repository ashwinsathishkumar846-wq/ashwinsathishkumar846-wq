"use client";
import { createContext, type ReactNode, useCallback, useContext, useEffect, useRef, useState } from "react";
import { ApiError, type Engine, get, type Job, send, type Settings, type Voice } from "@/lib/api";
import { claim } from "./player";

type State = {
  voices: Voice[]; engines: Engine[]; settings: Settings | null; job: Job | null; error: string; sound: { key: string; state: "loading" | "playing" } | null;
  refresh: () => Promise<void>; track: (job: Job | null) => void; cancel: () => Promise<void>; setError: (message: string) => void; save: (changes: Partial<Settings>) => Promise<void>;
  favourite: (voice: Voice) => Promise<void>; play: (key: string, source: () => Promise<string>) => Promise<void>;
};
const Context = createContext<State | null>(null);
export const useApp = () => useContext(Context)!;
export const isActive = (job: Job | null) => !!job && ["queued", "loading", "generating", "exporting"].includes(job.state);

export function AppState({ children }: { children: ReactNode }) {
  const [voices, setVoices] = useState<Voice[]>([]), [engines, setEngines] = useState<Engine[]>([]), [settings, setSettings] = useState<Settings | null>(null);
  const [job, setJob] = useState<Job | null>(null), [error, setError] = useState(""), [sound, setSound] = useState<State["sound"]>(null);
  const audio = useRef<HTMLAudioElement | null>(null);

  const refresh = useCallback(async () => {
    try {
      const [v, e, s] = await Promise.all([get<Voice[]>("/voices"), get<Engine[]>("/engines"), get<Settings>("/settings")]);
      setVoices(v); setEngines(e); setSettings(s);
    } catch (e) { setError((e as Error).message); }
  }, []);

  // A page reload picks up a generation that is still running.
  useEffect(() => {
    void refresh();
    get<{ active_jobs: string[] }>("/health").then(async (h) => { if (h.active_jobs[0]) setJob(await get<Job>(`/generate/${h.active_jobs[0]}/status`)); }).catch(() => {});
  }, [refresh]);

  const id = job?.job_id, active = isActive(job);
  useEffect(() => {
    if (!id || !active) return;
    let stop = false, failures = 0;
    const poll = async () => {
      try {
        const next = await get<Job>(`/generate/${id}/status`);
        failures = 0;
        if (!stop) setJob(next);
      } catch (e) {
        if (!stop && (++failures > 5 || (e as ApiError).status === 404)) { setError((e as Error).message); setJob(null); }
      }
      if (!stop) timer = setTimeout(poll, 400);
    };
    let timer = setTimeout(poll, 250);
    return () => { stop = true; clearTimeout(timer); };
  }, [id, active]);

  const attempt = async (work: () => Promise<void>) => { try { setError(""); await work(); } catch (e) { setError((e as Error).message); } };

  const play = async (key: string, source: () => Promise<string>) => {
    const player = (audio.current ??= new Audio());
    if (sound?.key === key) { player.pause(); setSound(null); return; }
    player.pause();
    setSound({ key, state: "loading" });
    try {
      setError("");
      const old = player.src;
      player.src = await source();
      if (old.startsWith("blob:")) URL.revokeObjectURL(old);
      player.onended = player.onpause = () => setSound((s) => (s?.key === key ? null : s));
      claim(player);
      await player.play();
      setSound({ key, state: "playing" });
    } catch (e) { setSound(null); setError((e as Error).message); }
  };

  return (
    <Context.Provider value={{
      voices, engines, settings, job, error, sound, refresh, setError, play, track: setJob,
      cancel: () => attempt(async () => { if (job) setJob(await send<Job>("POST", `/generate/${job.job_id}/cancel`)); }),
      save: (changes) => attempt(async () => setSettings(await send<Settings>("PUT", "/settings", changes))),
      favourite: (voice) => attempt(async () => {
        const list = voices.filter((v) => (v.id === voice.id ? !v.favourite : v.favourite)).map((v) => v.id);
        setSettings(await send<Settings>("PUT", "/settings", { favourites: list }));
        setVoices((all) => all.map((v) => ({ ...v, favourite: list.includes(v.id) })));
      }),
    }}>{children}</Context.Provider>
  );
}
