import { defineConfig } from 'vite';

// Só o que o planejador usa pode carregar ou receber dados. Se um dia entrar código estranho na
// página, o navegador bloqueia o envio para qualquer outro endereço.
const CSP = [
  "default-src 'self'",
  "script-src 'self' https://accounts.google.com/gsi/client",
  "style-src 'self' 'unsafe-inline' https://accounts.google.com/gsi/style",
  "img-src 'self' data: blob: https://server.arcgisonline.com https://tile.openstreetmap.org",
  "connect-src 'self' https://www.googleapis.com https://oauth2.googleapis.com https://accounts.google.com/gsi/ https://s3.amazonaws.com https://nominatim.openstreetmap.org",
  'frame-src https://accounts.google.com/gsi/',
  "object-src 'none'",
  "base-uri 'none'",
  "form-action 'self'",
].join('; ');

const cspPlugin = {
  name: 'csp',
  apply: 'build',
  transformIndexHtml: () => [
    { tag: 'meta', attrs: { 'http-equiv': 'Content-Security-Policy', content: CSP }, injectTo: 'head-prepend' },
    { tag: 'meta', attrs: { name: 'referrer', content: 'strict-origin-when-cross-origin' }, injectTo: 'head' },
  ],
};

// GitHub Pages publica em https://<usuario>.github.io/Leo-Pilot/
export default defineConfig({
  base: process.env.BASE_PATH || './',
  build: { outDir: 'dist', sourcemap: true },
  plugins: [cspPlugin],
});
