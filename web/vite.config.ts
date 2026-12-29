import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

const bridge = process.env.BRIDGE ?? "http://localhost:8000"; // where uvicorn listens

export default defineConfig({
  plugins: [react()],
  server: {
    fs: { allow: [".."] }, // bridge/sites is shared with the server
    proxy: { "/api": bridge, "/watch": { target: bridge, ws: true }, "/type": { target: bridge, ws: true }, "/fly": { target: bridge, ws: true }, "/view": { target: bridge, ws: true }, "/desk": { target: bridge, ws: true } },
  },
  // the story with the training call, the drone, the duty officer's desk, and the four pages of an account (one script for all four)
  build: { chunkSizeWarningLimit: 1200, rollupOptions: { input: ["index.html", "control/index.html", "admin/index.html", "login/index.html", "signup/index.html", "setup/index.html", "account/index.html"] } },
});
