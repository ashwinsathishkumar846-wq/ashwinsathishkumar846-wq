import type { Metadata } from "next";
import type { ReactNode } from "react";
import { AppState } from "@/components/app-state";
import { Shell } from "@/components/shell";
import "./globals.css";

export const metadata: Metadata = { title: "VocalForge Studio", description: "Local text to speech" };

export default function Layout({ children }: { children: ReactNode }) {
  return <html lang="en"><body><AppState><Shell>{children}</Shell></AppState></body></html>;
}
