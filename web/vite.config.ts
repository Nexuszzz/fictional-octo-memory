import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

const bridge = "http://localhost:8000";

export default defineConfig({
  plugins: [react()],
  server: {
    fs: { allow: [".."] }, // bridge/land.json is shared with the server
    proxy: { "/api": bridge, "/watch": { target: bridge, ws: true }, "/type": { target: bridge, ws: true }, "/fly": { target: bridge, ws: true }, "/view": { target: bridge, ws: true }, "/desk": { target: bridge, ws: true } },
  },
  // three pages that share nothing but the field and the drone: the Halo training call, the control room and the duty officer's desk
  build: { chunkSizeWarningLimit: 1200, rollupOptions: { input: ["index.html", "control/index.html", "admin/index.html"] } },
});
