// Entrada do site: a pessoa entra com a conta Google (as missões vão para o Drive dela) ou
// continua sem conta (as missões ficam só neste navegador). Não há servidor do Leo Pilot:
// ninguém além da própria pessoa recebe os dados.
import './theme.js'; // antes de tudo: à noite a página não pode abrir clara
import './style.css';
import { GOOGLE_CLIENT_ID, APK_URL } from './config.js';
import * as drive from './drive.js';

const ENTRY = 'lp.entry';
localStorage.removeItem('lp.pin'); // versão antiga
sessionStorage.removeItem('lp.pin');

async function start() {
  document.getElementById('lock')?.remove();
  document.getElementById('app').classList.remove('hidden');
  await import('./main.js');
}

function clientId() {
  // enquanto o ID do projeto não está em config.js, vale o que foi salvo neste navegador
  return GOOGLE_CLIENT_ID || JSON.parse(localStorage.getItem('lp.config') || '{}').clientId || '';
}

function showEntry() {
  const el = document.createElement('div');
  el.id = 'lock';
  const canLogin = !!clientId();
  el.innerHTML = `
    <div class="lock-box">
      <img class="lock-logo" src="favicon.svg" alt="" />
      <h1>Leo Pilot</h1>
      <p>Planeje voos de mapeamento com correção de altitude pelo terreno e voe pelo app Android.</p>
      <button class="primary" id="in-google" ${canLogin ? '' : 'disabled'}>Entrar com Google</button>
      <small>${canLogin ? 'Suas missões ficam no seu Google Drive. O Leo Pilot só enxerga os arquivos que ele mesmo cria.' : 'O login com Google será liberado em breve.'}</small>
      <button class="secondary" id="in-local">Continuar sem conta</button>
      <div id="entry-msg" role="alert"></div>
      <nav><a href="${APK_URL}" target="_blank" rel="noopener">App Android</a> · <a href="privacidade.html">Privacidade</a> · <a href="termos.html">Termos de uso</a></nav>
    </div>`;
  document.body.appendChild(el);
  // carrega o login antes do clique: o navegador só deixa abrir a janela logo após o toque
  if (canLogin) drive.preload().catch(() => {});
  el.querySelector('#in-google').onclick = async (e) => {
    const btn = e.currentTarget, msg = el.querySelector('#entry-msg');
    btn.disabled = true; msg.textContent = '';
    try {
      await drive.connect(clientId());
      localStorage.setItem(ENTRY, 'google');
      localStorage.setItem('lp.driveOn', '1');
      await start();
    } catch (err) { msg.textContent = err.message; btn.disabled = false; }
  };
  el.querySelector('#in-local').onclick = () => { localStorage.setItem(ENTRY, 'local'); start(); };
}

// No app Android a conta já é a do app; quem já entrou antes vai direto ao planejador
if (drive.isNative || localStorage.getItem(ENTRY)) start();
else showEntry();
