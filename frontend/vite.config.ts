import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

// In development the browser only talks to Vite, which passes API calls on to the backend.
// That keeps everything on one origin, so the backend doesn't need CORS settings.
const backend = process.env.BACKEND_URL ?? 'http://localhost:8080'

export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      '/api': backend,
      '/actuator': backend,
      // the dashboard's live connection. The Origin header is left as the browser sent it
      // (no rewriteWsOrigin), so the backend's same-origin check still applies.
      '/ws': { target: backend, ws: true },
    },
  },
  test: {
    environment: 'jsdom',
    setupFiles: './src/test/setup.ts',
  },
})
