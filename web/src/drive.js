// Sincronização com uma pasta "Leo Pilot" no Google Drive do usuário.
// Usa o escopo drive.file: o app só enxerga os arquivos que ele mesmo criou.
// O app Android usa o mesmo projeto do Google Cloud, então enxerga a mesma pasta.

const SCOPE = 'https://www.googleapis.com/auth/drive.file';
const FOLDER = 'Leo Pilot';
const MIME_FOLDER = 'application/vnd.google-apps.folder';
const API = 'https://www.googleapis.com/drive/v3';
const UPLOAD = 'https://www.googleapis.com/upload/drive/v3';

let token = null, tokenExp = 0, tokenClient = null, folderId = null;

// ---------- Dentro do app Android ----------
// O app expõe window.LeoPilotNative e usa o login do Google que ele já tem (o login do Google
// não funciona dentro de WebView). As chamadas são assíncronas: o app responde em __lpNativeCb.
const N = typeof window !== 'undefined' ? window.LeoPilotNative : null;
export const isNative = !!N;
let seq = 0;
const pending = new Map();
if (N) {
  window.__lpNativeCb = (id, ok, payload) => {
    const p = pending.get(id);
    if (!p) return;
    pending.delete(id);
    if (ok) p.resolve(payload ? JSON.parse(payload) : null); else p.reject(new Error(payload || 'Falha no app'));
  };
}
export function native(method, ...args) {
  return new Promise((resolve, reject) => {
    const id = ++seq;
    pending.set(id, { resolve, reject });
    N.call(id, method, JSON.stringify(args));
  });
}

function loadGis() {
  if (window.google?.accounts?.oauth2) return Promise.resolve();
  return new Promise((resolve, reject) => {
    const s = document.createElement('script');
    s.src = 'https://accounts.google.com/gsi/client';
    s.onload = resolve;
    s.onerror = () => reject(new Error('Não foi possível carregar o login do Google.'));
    document.head.appendChild(s);
  });
}

export function isConnected() { return isNative || (!!token && Date.now() < tokenExp); }

export async function connect(clientId, { silent = false } = {}) {
  if (isNative) return;
  if (!clientId) throw new Error('Configure o OAuth Client ID em Configurações.');
  await loadGis();
  await new Promise((resolve, reject) => {
    tokenClient = google.accounts.oauth2.initTokenClient({
      client_id: clientId,
      scope: SCOPE,
      callback: (r) => {
        if (r.error) return reject(new Error(r.error_description || r.error));
        token = r.access_token;
        tokenExp = Date.now() + (r.expires_in - 60) * 1000;
        resolve();
      },
      error_callback: (e) => reject(new Error(e.message || 'Login cancelado.')),
    });
    tokenClient.requestAccessToken({ prompt: silent ? '' : undefined });
  });
  folderId = null;
}

async function api(url, opts = {}) {
  if (!isConnected()) throw new Error('Conecte ao Google Drive.');
  const res = await fetch(url, { ...opts, headers: { Authorization: `Bearer ${token}`, ...(opts.headers || {}) } });
  if (!res.ok) throw new Error(`Google Drive: HTTP ${res.status} ${await res.text()}`);
  return res.status === 204 ? null : res.json();
}

async function ensureFolder() {
  if (folderId) return folderId;
  const q = encodeURIComponent(`name='${FOLDER}' and mimeType='${MIME_FOLDER}' and trashed=false`);
  const r = await api(`${API}/files?q=${q}&fields=files(id,name)`);
  folderId = r.files[0]?.id || (await api(`${API}/files`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: FOLDER, mimeType: MIME_FOLDER }),
  })).id;
  return folderId;
}

/** Lista as missões da pasta: [{ id, name, modifiedTime, appProperties }]. */
export async function listMissions() {
  if (isNative) return native('list');
  const fid = await ensureFolder();
  const q = encodeURIComponent(`'${fid}' in parents and trashed=false and name contains '.leopilot.json'`);
  const r = await api(`${API}/files?q=${q}&fields=files(id,name,modifiedTime,appProperties)&orderBy=modifiedTime desc&pageSize=200`);
  return r.files;
}

export async function downloadMission(fileId) {
  if (isNative) return native('download', fileId);
  return api(`${API}/files/${fileId}?alt=media`);
}

/** Cria ou atualiza o arquivo da missão. Retorna o id do arquivo no Drive. */
export async function saveMission(doc, existingFileId) {
  if (isNative) return (await native('save', JSON.stringify(doc), existingFileId || null)).id;
  const fid = await ensureFolder();
  const meta = {
    name: `${doc.name || 'missao'}.leopilot.json`,
    mimeType: 'application/json',
    appProperties: { missionId: doc.id, type: doc.type },
    ...(existingFileId ? {} : { parents: [fid] }),
  };
  const boundary = 'leopilot' + Math.random().toString(36).slice(2);
  const body = `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(meta)}\r\n--${boundary}\r\nContent-Type: application/json\r\n\r\n${JSON.stringify(doc)}\r\n--${boundary}--`;
  const url = existingFileId ? `${UPLOAD}/files/${existingFileId}?uploadType=multipart` : `${UPLOAD}/files?uploadType=multipart`;
  const r = await api(url, { method: existingFileId ? 'PATCH' : 'POST', headers: { 'Content-Type': `multipart/related; boundary=${boundary}` }, body });
  return r.id;
}

export async function deleteMission(fileId) {
  if (isNative) return native('delete', fileId);
  await api(`${API}/files/${fileId}`, { method: 'PATCH', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ trashed: true }) });
}

// ---------- Configuração compartilhada (chave do Google Maps) ----------
// O site guarda a chave num arquivo da pasta Leo Pilot; o planejador do app lê de lá
// (digitar a chave no celular não é prático). A chave já é restrita ao endereço do site.
const CONFIG = 'leopilot-config.json';

export async function loadConfig() {
  if (isNative) return native('getConfig');
  const fid = await ensureFolder();
  const q = encodeURIComponent(`'${fid}' in parents and trashed=false and name='${CONFIG}'`);
  const f = (await api(`${API}/files?q=${q}&fields=files(id)`)).files[0];
  return f ? api(`${API}/files/${f.id}?alt=media`) : null;
}

export async function saveConfig(obj) {
  if (isNative) return;
  const fid = await ensureFolder();
  const q = encodeURIComponent(`'${fid}' in parents and trashed=false and name='${CONFIG}'`);
  const f = (await api(`${API}/files?q=${q}&fields=files(id)`)).files[0];
  const meta = { name: CONFIG, mimeType: 'application/json', ...(f ? {} : { parents: [fid] }) };
  const boundary = 'leopilot' + Math.random().toString(36).slice(2);
  const body = `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(meta)}\r\n--${boundary}\r\nContent-Type: application/json\r\n\r\n${JSON.stringify(obj)}\r\n--${boundary}--`;
  const url = f ? `${UPLOAD}/files/${f.id}?uploadType=multipart` : `${UPLOAD}/files?uploadType=multipart`;
  await api(url, { method: f ? 'PATCH' : 'POST', headers: { 'Content-Type': `multipart/related; boundary=${boundary}` }, body });
}
