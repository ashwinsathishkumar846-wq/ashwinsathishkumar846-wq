export type Licence = { name: string; url: string; commercial: string; note: string };
export type Voice = {
  id: string; name: string; engine: string; engine_name: string; accent: string; locale: string; style: string; marks: boolean; gender: string; source: string; quality: string; note: string;
  licence: Licence; installed: boolean; favourite: boolean; sample: boolean;
};
export type Engine = {
  id: string; name: string; description: string; sample_rate: number; voices: number; installed: boolean; loaded: boolean; default: boolean; licence: Licence;
  capabilities: { speed: [number, number]; variation: boolean; pitch: boolean; emotion: boolean };
};
export type AudioFile = { name: string; bytes: number; path: string } | null;
export type Recording = {
  job_id: string; title: string; script: string; voice_id: string; voice_name: string; engine: string; created_at: string; words: number; audio_seconds: number;
  generation_seconds: number; sample_rate: number; options: Studio; mp3: AudioFile; wav: AudioFile;
};
export type Job = {
  job_id: string; title: string; state: "queued" | "loading" | "generating" | "exporting" | "done" | "failed" | "cancelled"; progress: number; message: string; error: string; error_code: string;
  chunks_done: number; chunks_total: number; elapsed_seconds: number; eta_seconds: number | null; voice: string; result: Recording | null;
};
export type Studio = {
  voice: string; speed: number; variation: number; sentence_pause_ms: number; paragraph_pause_ms: number; format: "mp3" | "wav"; bitrate: number; sample_rate: number; channels: number; normalize: boolean;
};
export type Tuning = { backend: string; threads: number; rtf: number; measured_at: string; results: { name: string; rtf: number | null; ok: boolean; error: string }[] };
export type Settings = { default_engine: string; backend: string; threads: number; idle_unload_minutes: number; favourites: string[]; studio: Studio };
export type Model = {
  id: string; name: string; version: string; publisher: string; homepage: string; summary: string; recommended: boolean; bundled: boolean; download_bytes: number; disk_bytes: number;
  sources: { url: string; sha256: string; bytes: number }[]; licence: Licence; voices: number; default: boolean; loaded: boolean; installed: boolean; damaged: boolean;
  task: { state: "downloading" | "installing" | "done" | "failed" | "cancelled"; done: number; total: number; message: string; speed: number } | null;
};
export type System = {
  version: string; os: string; computer: string; cpu: string; physical_cores: number; logical_cores: number; ram_gb: number; ram_free_gb: number; process_memory_mb: number; disk_free_gb: number;
  python: string; onnxruntime: string | null; openvino: string | null; ffmpeg: { path: string; version: string } | null; backends: { id: string; name: string; available: boolean }[];
  models_dir: string; output_dir: string; active_backend: string; active_threads: number; loaded: { engine: string } | null; tuning: { running: boolean; message: string; error: string; result: Tuning | null };
};

export class ApiError extends Error {
  constructor(message: string, readonly code: string, readonly status: number) { super(message); }
}

async function request(path: string, init?: RequestInit): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(`/api${path}`, init);
  } catch {
    throw new ApiError("VocalForge is not running. Start it again with START_VOCALFORGE.bat.", "offline", 0);
  }
  if (!response.ok) {
    const body = await response.json().catch(() => null);
    throw new ApiError(body?.error?.message ?? `The request failed (${response.status}).`, body?.error?.code ?? "error", response.status);
  }
  return response;
}

const json = (method: string, body?: unknown): RequestInit => ({ method, headers: { "Content-Type": "application/json" }, body: body === undefined ? undefined : JSON.stringify(body) });

export const get = async <T,>(path: string): Promise<T> => (await request(path, { cache: "no-store" })).json();
export const send = async <T,>(method: "POST" | "PUT" | "DELETE", path: string, body?: unknown): Promise<T> => (await request(path, json(method, body))).json();
export const previewUrl = async (body: { voice: string; text: string; speed: number; variation: number }) => URL.createObjectURL(await (await request("/preview", json("POST", body))).blob());
export const audioUrl = (id: string, format: "mp3" | "wav", download = false) => `/api/audio/${id}?format=${format}${download ? "&download=true" : ""}`;
export const sampleUrl = (voice: string) => `/api/voices/${encodeURIComponent(voice)}/sample`;

export const clock = (seconds: number) => {
  const s = Math.max(0, Math.round(seconds)), h = Math.floor(s / 3600), m = Math.floor(s / 60) % 60;
  return (h ? `${h}:${String(m).padStart(2, "0")}` : `${m}`) + `:${String(s % 60).padStart(2, "0")}`;
};
export const spoken = (seconds: number) => {
  const s = Math.max(0, Math.round(seconds));
  return s < 60 ? `${s} s` : s < 3600 ? `${Math.floor(s / 60)} min ${s % 60} s` : `${Math.floor(s / 3600)} h ${Math.floor(s / 60) % 60} min`;
};
export const megabytes = (bytes: number) => (bytes < 1e6 ? `${Math.max(1, Math.round(bytes / 1e3))} KB` : bytes < 1e9 ? `${(bytes / 1e6).toFixed(bytes < 1e7 ? 1 : 0)} MB` : `${(bytes / 1e9).toFixed(1)} GB`);
