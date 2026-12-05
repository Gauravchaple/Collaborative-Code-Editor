import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    host: true,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
        secure: false
      },
      '/ws': {
        target: 'http://localhost:8080',
        ws: true,
        changeOrigin: true
      }
    }
  },
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (!id.includes('node_modules')) {
            return undefined;
          }
          if (id.includes('@monaco-editor') || id.includes('monaco-editor')) {
            return 'vendor-monaco';
          }
          if (id.includes('@stomp') || id.includes('sockjs-client')) {
            return 'vendor-realtime';
          }
          if (id.includes('react-router') || id.includes('react-dom') || /[\\/]react[\\/]/.test(id)) {
            return 'vendor-react';
          }
          if (id.includes('lucide-react') || id.includes('react-toastify')) {
            return 'vendor-ui';
          }
          if (id.includes('axios')) {
            return 'vendor-http';
          }
          return undefined;
        }
      }
    }
  },
  define: {
    global: 'window'
  }
});
