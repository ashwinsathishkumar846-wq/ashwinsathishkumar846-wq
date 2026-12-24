import type { NextConfig } from "next";

// The interface is built to plain files, which the Python server delivers. Node.js is needed only to change it.
const config: NextConfig = {
  output: "export",
  trailingSlash: true,
  reactStrictMode: true,
  async rewrites() {
    return process.env.NODE_ENV === "development" ? [{ source: "/api/:path*", destination: "http://127.0.0.1:8765/api/:path*" }] : [];
  },
};
if (process.env.NODE_ENV !== "development") delete config.rewrites;

export default config;
