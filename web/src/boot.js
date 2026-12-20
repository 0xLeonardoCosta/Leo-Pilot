// Entrada do site: tela de PIN antes de carregar o planejador.
//
// O PIN não fica no código: só um hash PBKDF2-SHA256 com sal. Como o site é estático e o
// repositório é público, isso é uma trava de acesso ao planejador, não uma proteção forte.
// Os dados de verdade (missões no Google Drive) continuam protegidos pelo login do Google.
import './style.css';

const PIN = {"salt":"b2b5b2b45f7f21288ef5c14cd851a66f","iterations":600000,"hash":"8581e13b0457c3a571dd2e324920ff3fe9f009c90a36df70cd2fcb7e868fd48a"};
const KEY = 'lp.pin';

async function derive(pin) {
  const enc = new TextEncoder();
  const base = await crypto.subtle.importKey('raw', enc.encode(pin), 'PBKDF2', false, ['deriveBits']);
  const salt = new Uint8Array(PIN.salt.match(/../g).map((h) => parseInt(h, 16)));
  const bits = await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: PIN.iterations }, base, 256);
  return [...new Uint8Array(bits)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

async function start() {
  document.getElementById('lock')?.remove();
  document.getElementById('app').classList.remove('hidden');
  await import('./main.js');
}

function showLock() {
  const el = document.createElement('div');
  el.id = 'lock';
  el.innerHTML = `
    <form class="lock-box">
      <img class="lock-logo" src="favicon.svg" alt="Leo Pilot" />
      <h1>Leo Pilot</h1>
      <p>Digite o PIN de acesso</p>
      <input id="pin" type="password" inputmode="numeric" autocomplete="current-password" maxlength="12" autofocus />
      <label class="lock-remember"><input id="remember" type="checkbox" checked /> Lembrar neste dispositivo</label>
      <button class="primary" id="pin-ok">Entrar</button>
      <div id="pin-msg"></div>
    </form>`;
  document.body.appendChild(el);
  el.querySelector('form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const btn = el.querySelector('#pin-ok'), msg = el.querySelector('#pin-msg');
    btn.disabled = true; msg.textContent = 'Verificando...';
    const h = await derive(el.querySelector('#pin').value.trim());
    if (h === PIN.hash) {
      (el.querySelector('#remember').checked ? localStorage : sessionStorage).setItem(KEY, h);
      start();
    } else {
      msg.textContent = 'PIN incorreto.';
      el.querySelector('#pin').value = '';
      setTimeout(() => { btn.disabled = false; }, 1500); // atrasa tentativas seguidas
    }
  });
}

// dentro do app Android o acesso já é do dono do celular: sem PIN
if (window.LeoPilotNative || (localStorage.getItem(KEY) || sessionStorage.getItem(KEY)) === PIN.hash) start();
else showLock();
