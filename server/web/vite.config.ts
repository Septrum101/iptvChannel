import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      '/api': 'http://127.0.0.1:8888',
    },
  },
  build: {
    // Build straight into the go:embed directory.
    outDir: '../internal/server/web/dist',
    emptyOutDir: false,
    chunkSizeWarningLimit: 1500,
  },
});
