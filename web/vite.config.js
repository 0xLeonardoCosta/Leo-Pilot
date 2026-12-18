import { defineConfig } from 'vite';

// GitHub Pages publica em https://<usuario>.github.io/Leo-Pilot/
export default defineConfig({
  base: process.env.BASE_PATH || './',
  build: { outDir: 'dist', sourcemap: true },
});
