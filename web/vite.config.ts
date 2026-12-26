import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

const bridge = "http://localhost:8000";

export default defineConfig({
  plugins: [react()],
  server: {
    fs: { allow: [".."] }, // bridge/alley.json is shared with the server
    proxy: { "/api": bridge, "/watch": { target: bridge, ws: true }, "/type": { target: bridge, ws: true } },
  },
  build: { chunkSizeWarningLimit: 1200 },
});
