import { defineConfig } from 'vite';
import preact from '@preact/preset-vite';

// Vite config for the Summit SPA.
//   • @preact/preset-vite auto-aliases react/react-dom -> preact/compat (so any
//     react-flavored lib resolves to Preact) and wires HMR/prefresh.
//   • In dev, /api is proxied to the Javalin backend on :8080 so the SPA and API
//     share one origin exactly as in production (AGENTS.md Q11).
//   • build -> dist/ which Maven bundles into the fat jar at /web.
export default defineConfig({
  plugins: [preact()],
  build: {
    outDir: 'dist',
    sourcemap: false,
    target: 'es2022',
  },
  server: {
    port: 5173,
    proxy: { '/api': 'http://localhost:8080' },
  },
});
