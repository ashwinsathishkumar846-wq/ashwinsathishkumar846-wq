"use client";
import { Pause, Play } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { clock } from "@/lib/api";

/** Only one recording or sample plays at a time. */
let playing: HTMLAudioElement | null = null;
export function claim(audio: HTMLAudioElement) {
  if (playing && playing !== audio) playing.pause();
  playing = audio;
}

export function Player({ src, seconds, label }: { src: string; seconds: number; label: string }) {
  const audio = useRef<HTMLAudioElement>(null);
  const [on, setOn] = useState(false), [at, setAt] = useState(0), [length, setLength] = useState(seconds), [error, setError] = useState(false);
  useEffect(() => { setAt(0); setOn(false); setError(false); setLength(seconds); }, [src, seconds]);
  return (
    <div className="flex items-center gap-3">
      <audio ref={audio} src={src} preload="metadata" onPlay={(e) => { claim(e.currentTarget); setOn(true); }} onPause={() => setOn(false)} onEnded={() => setOn(false)} onError={() => setError(true)}
        onTimeUpdate={(e) => setAt(e.currentTarget.currentTime)} onLoadedMetadata={(e) => Number.isFinite(e.currentTarget.duration) && setLength(e.currentTarget.duration)} />
      <button type="button" aria-label={`${on ? "Pause" : "Play"} ${label}`} disabled={error} onClick={() => (on ? audio.current?.pause() : audio.current?.play().catch(() => setError(true)))}
        className="grid size-11 shrink-0 place-items-center rounded-full bg-ember text-[#1d1208] hover:bg-[#ffa764] disabled:opacity-45">
        {on ? <Pause size={18} fill="currentColor" /> : <Play size={18} fill="currentColor" className="translate-x-px" />}
      </button>
      {error ? <span className="text-sm text-bad">The audio file could not be played. It may have been moved or deleted.</span> : <>
        <span className="w-10 text-right text-xs tabular-nums text-soft">{clock(at)}</span>
        <input type="range" aria-label="Position" aria-valuetext={`${clock(at)} of ${clock(length)}`} min={0} max={length || 1} step={0.1} value={Math.min(at, length)} style={{ "--fill": `${(at / (length || 1)) * 100}%` } as React.CSSProperties}
          onChange={(e) => { if (audio.current) audio.current.currentTime = Number(e.target.value); setAt(Number(e.target.value)); }} />
        <span className="w-10 text-xs tabular-nums text-soft">{clock(length)}</span>
      </>}
    </div>
  );
}
