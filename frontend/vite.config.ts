import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    // Fail instead of silently moving to another port.
    strictPort: true,
    proxy: {
      // The UI calls relative /api/... URLs; Vite forwards them to Spring Boot.
      // 127.0.0.1 rather than localhost avoids Node resolving localhost to IPv6 ::1.
      '/api': 'http://127.0.0.1:8080',
    },
  },
  test: {
    environment: 'jsdom',
  },
});
