import react from '@vitejs/plugin-react';
import { loadEnv } from 'vite';
import { defineConfig } from 'vitest/config';

/** Where the dev server forwards /api requests: the backend in serve mode. Override with BACKEND_URL. */
const DEFAULT_BACKEND_URL = 'http://127.0.0.1:8080';

export default defineConfig(({ mode }) => {
  // BACKEND_URL from the environment or a .env file. Without the VITE_ prefix it stays in this config and never
  // reaches the browser bundle.
  const backend = loadEnv(mode, '.', 'BACKEND_').BACKEND_URL || DEFAULT_BACKEND_URL;
  return {
    plugins: [react()],
    server: {
      port: 5173,
      // Fail instead of silently moving to another port.
      strictPort: true,
      proxy: {
        // The UI calls relative /api/... URLs; Vite forwards them to Spring Boot, so no CORS setup is needed.
        // 127.0.0.1 rather than localhost avoids Node resolving localhost to IPv6 ::1.
        '/api': backend,
      },
    },
    test: {
      environment: 'jsdom',
    },
  };
});
