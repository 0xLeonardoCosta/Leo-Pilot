// Tema claro/escuro. Automático = escuro das 18h às 6h (igual ao app).
// Dentro do app, o tema vem do app (?tema=escuro|claro) e não há botão aqui.
const KEY = 'lp.tema';
const fromApp = new URLSearchParams(location.search).get('tema');
const isNight = (h = new Date().getHours()) => h >= 18 || h < 6;

export const themeMode = () => localStorage.getItem(KEY) || 'auto';
export const isDark = (mode, hour) => (mode === 'escuro' ? true : mode === 'claro' ? false : isNight(hour));

export function applyTheme() {
  document.documentElement.dataset.theme = isDark(fromApp || themeMode()) ? 'dark' : 'light';
  if (document.body) document.body.style.background = ''; // o fundo escuro do HTML só vale até aqui
}

const LABEL = { auto: ['◐', 'automático (escuro das 18h às 6h)'], escuro: ['☾', 'escuro'], claro: ['☀', 'claro'] };

/** Botão que alterna automático → escuro → claro. */
export function themeButton() {
  if (fromApp) return null;
  const b = Object.assign(document.createElement('button'), { className: 'icon', id: 'btn-theme' });
  const paint = () => { const [i, t] = LABEL[themeMode()]; b.textContent = i; b.title = `Tema ${t}. Toque para trocar`; b.setAttribute('aria-label', b.title); };
  b.onclick = () => {
    const order = ['auto', 'escuro', 'claro'];
    localStorage.setItem(KEY, order[(order.indexOf(themeMode()) + 1) % 3]);
    paint(); applyTheme();
  };
  paint();
  return b;
}

if (typeof document !== 'undefined') { applyTheme(); setInterval(applyTheme, 60_000); }
