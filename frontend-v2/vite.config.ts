import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

const backendTarget =
  process.env.PRESS_BACKEND_URL || "http://127.0.0.1:8080";

export default defineConfig({
  plugins: [react()],
  build: {
    rollupOptions: { output: { manualChunks: { pdfjs: ["pdfjs-dist"] } } },
  },
  server: {
    port: 5174,
    strictPort: true,
    proxy: {
      "/api": backendTarget,
      "/v3": backendTarget,
      "/swagger-ui": backendTarget,
    },
  },
});