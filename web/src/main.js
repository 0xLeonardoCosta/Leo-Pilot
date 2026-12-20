import { DRONES, DEFAULT_DRONE } from './drones.js';
import { heightForGsd } from './camera.js';
import { MISSION_TYPES, DEFAULT_SETTINGS, buildPlan } from './mission.js';
import { ElevationGrid, bboxOf, terrariumGrid, googleGrid } from './terrain.js';
import { createMap } from './map.js';
import { drawProfile } from './profile.js';
import { missionDocument, kml, geojson, utmCsv, download, safeName } from './export.js';
import { parseGeoFile } from './import.js';
import * as drive from './drive.js';

const $ = (s) => document.querySelector(s);
const LS_MISSIONS = 'lp.missions', LS_CFG = 'lp.config';

// ---------- Estado ----------
let missions = JSON.parse(localStorage.getItem(LS_MISSIONS) || '[]');
let cfg = { googleKey: '', clientId: '', ...JSON.parse(localStorage.getItem(LS_CFG) || '{}') };
let current = null; // missão aberta
let grid = null; // ElevationGrid da missão aberta
let plan = null;
let dirty = false;
let selectedWp = null;
let showAdvanced = localStorage.getItem('lp.adv') === '1';

const saveMissions = () => localStorage.setItem(LS_MISSIONS, JSON.stringify(missions));
const uid = () => (crypto.randomUUID ? crypto.randomUUID() : Date.now().toString(36) + Math.random().toString(36).slice(2));

// ---------- Mapa ----------
const mapApi = createMap($('#map'), {
  onGeometry: (ev) => {
    if (ev?.selectWaypoint != null) { selectedWp = ev.selectWaypoint; renderForm(); return; }
    markDirty(); schedule();
  },
  onStatus: (msg, kind) => toast(msg, kind),
});
mapApi.setBase(cfg.googleKey);

// ---------- Utilidades de UI ----------
function toast(msg, kind = 'info', ms = 4000) {
  const t = $('#toast');
  t.textContent = msg; t.className = `show ${kind}`;
  clearTimeout(t._h); t._h = setTimeout(() => (t.className = ''), ms);
}

const fmtTime = (s) => { s = Math.round(s); const m = Math.floor(s / 60); return `${m}:${String(s % 60).padStart(2, '0')}`; };
const fmtDist = (m) => (m >= 1000 ? `${(m / 1000).toFixed(2)} km` : `${Math.round(m)} m`);
const fmtArea = (m2) => (m2 >= 10000 ? `${(m2 / 10000).toFixed(2)} ha` : `${Math.round(m2)} m²`);
const relTime = (iso) => {
  const d = (Date.now() - new Date(iso)) / 1000;
  if (d < 60) return 'agora'; if (d < 3600) return `há ${Math.floor(d / 60)} min`;
  if (d < 86400) return `há ${Math.floor(d / 3600)} h`; return `há ${Math.floor(d / 86400)} dias`;
};
const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

function markDirty() {
  if (!current) return;
  dirty = true;
  current.updatedAt = new Date().toISOString();
  current.driveSynced = false;
  saveMissions();
  $('#save-state').textContent = 'Salvo neste navegador';
}

// ---------- Lista ----------
function renderList() {
  const q = $('#search').value.trim().toLowerCase();
  const items = missions.filter((m) => !q || m.name.toLowerCase().includes(q)).sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
  $('#mission-list').innerHTML = items.length ? items.map((m) => `
    <li data-id="${m.id}">
      <span class="mtype">${MISSION_TYPES[m.type].icon}</span>
      <div><b>${esc(m.name)}</b><small>${MISSION_TYPES[m.type].name} · ${relTime(m.updatedAt)} ${m.driveFileId ? (m.driveSynced ? '· ☁ sincronizado' : '· ☁ pendente') : ''}</small></div>
    </li>`).join('') : '<li class="empty">Nenhum voo ainda. Toque em + para criar.</li>';
  renderDriveBar();
}

$('#mission-list').addEventListener('click', (e) => {
  const li = e.target.closest('li[data-id]');
  if (li) openMission(missions.find((m) => m.id === li.dataset.id));
});
$('#search').addEventListener('input', renderList);

function renderDriveBar() {
  const bar = $('#drive-bar');
  if (drive.isNative) {
    bar.innerHTML = '<span>☁ Google Drive do app</span><button id="btn-sync">Sincronizar</button>';
    $('#btn-sync').onclick = syncDrive;
    return;
  }
  if (!cfg.clientId) { bar.innerHTML = '<span>Google Drive: configure o Client ID em ⚙ para sincronizar com o celular.</span>'; return; }
  bar.innerHTML = drive.isConnected()
    ? '<span>☁ Google Drive conectado</span><button id="btn-sync">Sincronizar</button>'
    : '<span>☁ Google Drive desconectado</span><button id="btn-sync">Conectar</button>';
  $('#btn-sync').onclick = syncDrive;
}

// ---------- Novo voo ----------
let newType = 'area';
function openNewDialog() {
  $('#type-picker').innerHTML = Object.entries(MISSION_TYPES).map(([k, t]) => `<button type="button" data-type="${k}" class="${k === newType ? 'sel' : ''}"><span>${t.icon}</span>${t.name}</button>`).join('');
  $('#new-drone').innerHTML = Object.values(DRONES).map((d) => `<option value="${d.id}">${d.name}</option>`).join('');
  const now = new Date();
  $('#new-name').value = `Voo ${now.toLocaleDateString('pt-BR')} ${now.toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' })}`;
  $('#dlg-new').showModal();
}
$('#type-picker').addEventListener('click', (e) => {
  const b = e.target.closest('button[data-type]');
  if (!b) return;
  newType = b.dataset.type;
  [...$('#type-picker').children].forEach((c) => c.classList.toggle('sel', c === b));
});
$('#btn-new').onclick = openNewDialog;
$('#dlg-new').addEventListener('close', () => {
  if ($('#dlg-new').returnValue !== 'ok') return;
  const now = new Date().toISOString();
  const m = {
    id: uid(), name: $('#new-name').value.trim() || 'Novo voo', type: newType,
    settings: { ...DEFAULT_SETTINGS, droneModel: $('#new-drone').value || DEFAULT_DRONE },
    geometry: { takeoff: null }, createdAt: now, updatedAt: now,
  };
  if (newType === 'waypoint') m.settings.headingMode = 'follow';
  missions.push(m); saveMissions();
  openMission(m);
});

// ---------- Edição ----------
function openMission(m) {
  current = m; grid = null; plan = null; dirty = false; selectedWp = null;
  $('#view-list').classList.add('hidden');
  $('#view-edit').classList.remove('hidden');
  $('#edit-title').textContent = m.name;
  $('#save-state').textContent = '';
  mapApi.setMission(m);
  mapApi.setEditing(true);
  mapApi.fit();
  updateHint();
  recompute();
}

function closeMission() {
  if (dirty) uploadCurrent();
  current = null; plan = null;
  mapApi.setMission(null); mapApi.drawPlan(null);
  $('#view-edit').classList.add('hidden');
  $('#view-list').classList.remove('hidden');
  $('#hint').textContent = '';
  renderList();

// Reconecta ao Drive automaticamente no primeiro clique (o Google exige um gesto do usuário)
if (cfg.clientId && localStorage.getItem('lp.driveOn') === '1') {
  document.addEventListener('pointerdown', () => { if (!drive.isConnected()) syncDrive(); }, { once: true });
}
  drawProfile($('#profile'), null, null);
}
$('#btn-back').onclick = closeMission;

function updateHint() {
  const t = current?.type;
  const msg = t === 'linear' ? 'Clique no mapa para desenhar o eixo do corredor.'
    : t === 'waypoint' ? 'Clique no mapa para adicionar waypoints. Clique num waypoint para editar.'
      : 'Clique no mapa para adicionar os vértices da área.';
  $('#hint').textContent = `${msg} Arraste para mover · clique direito remove · ● no meio insere · H = decolagem de referência.`;
}

// ---------- Terreno ----------
let terrainJob = null;
async function ensureTerrain() {
  const g = current.geometry;
  const pts = [...(g.polygon || []), ...(g.polyline || []), ...(g.waypoints || []).map((w) => [w.lat, w.lon]), ...(g.takeoff ? [g.takeoff] : [])];
  if (!pts.length) return null;
  const s = { ...DEFAULT_SETTINGS, ...current.settings };
  // oblíquo e margem expandem a área: inclui folga
  const need = bboxOf(pts, 300 + (current.type === 'oblique' ? s.altitude * 1.5 : 0) + (s.gridMargin || 0));
  if (grid && grid.source === s.terrainSource && grid.contains(need.south, need.west) && grid.contains(need.north, need.east)) return grid;
  const box = bboxOf(pts, 1500 + (current.type === 'oblique' ? s.altitude * 1.5 : 0));
  const areaKm2 = ((box.north - box.south) * 111.32) * ((box.east - box.west) * 111.32);
  const key = JSON.stringify([box, s.terrainSource]);
  if (terrainJob?.key === key) return terrainJob.promise;
  $('#save-state').textContent = 'Baixando terreno...';
  const promise = (async () => {
    if (s.terrainSource === 'google') {
      if (!cfg.googleKey) throw new Error('Terreno do Google precisa da chave da API (⚙).');
      const svc = await googleElevation();
      return googleGrid(box, svc, { stepM: Math.max(30, Math.sqrt(areaKm2 * 1e6 / 30000)) });
    }
    return terrariumGrid(box, { stepM: Math.max(15, Math.sqrt(areaKm2 * 1e6 / 200000)) });
  })();
  terrainJob = { key, promise };
  try {
    grid = await promise;
    $('#save-state').textContent = '';
    return grid;
  } catch (e) {
    toast(e.message, 'error', 8000);
    $('#save-state').textContent = 'Terreno indisponível (usando 0 m)';
    return null;
  } finally { terrainJob = null; }
}

let mapsJsPromise = null;
function googleElevation() {
  mapsJsPromise ||= new Promise((resolve, reject) => {
    window.__lpMapsReady = resolve;
    const s = document.createElement('script');
    s.src = `https://maps.googleapis.com/maps/api/js?key=${encodeURIComponent(cfg.googleKey)}&v=weekly&loading=async&callback=__lpMapsReady`;
    s.onerror = () => reject(new Error('Falha ao carregar a Maps JavaScript API.'));
    document.head.appendChild(s);
  }).then(async () => { const { ElevationService } = await google.maps.importLibrary('elevation'); return new ElevationService(); });
  return mapsJsPromise;
}

// ---------- Recalcular ----------
let timer = null;
function schedule() { clearTimeout(timer); timer = setTimeout(recompute, 250); }

async function recompute() {
  if (!current) return;
  const m = current;
  const gr = await ensureTerrain();
  if (current !== m) return;
  plan = buildPlan(m, gr);
  mapApi.drawPlan(plan);
  renderStats();
  renderForm();
  if (!$('#profile-wrap').classList.contains('collapsed')) drawProfile($('#profile'), plan, gr);
  if (dirty) scheduleUpload();
}

// Envio automático ao Google Drive alguns segundos depois da última alteração
let uploadTimer = null;
function scheduleUpload() {
  clearTimeout(uploadTimer);
  uploadTimer = setTimeout(uploadCurrent, 3000);
}
async function uploadCurrent() {
  if (!current || !plan || plan.error) return;
  if (!drive.isConnected()) {
    $('#save-state').textContent = cfg.clientId ? 'Salvo neste navegador · Drive desconectado' : 'Salvo neste navegador';
    return;
  }
  const m = current, p = plan, g = grid;
  try {
    $('#save-state').textContent = 'Enviando ao Drive...';
    m.driveFileId = await drive.saveMission(missionDocument(m, p, g), m.driveFileId);
    if (m.updatedAt && plan === p) { m.driveSynced = true; dirty = false; }
    saveMissions();
    if (current === m) $('#save-state').textContent = 'Sincronizado com o celular ☁';
  } catch (e) {
    $('#save-state').textContent = 'Falha ao enviar ao Drive';
    toast(e.message, 'error', 8000);
  }
}

function renderStats() {
  const st = plan?.stats;
  $('#stats').innerHTML = st ? `
    <div title="Tempo estimado"><i>⏱</i>${fmtTime(st.time)}</div>
    <div title="Distância total"><i>📏</i>${fmtDist(st.distance)}</div>
    <div title="Área"><i>▦</i>${fmtArea(st.area)}</div>
    <div title="Waypoints"><i>📍</i>${st.waypoints}</div>
    <div title="Fotos"><i>📷</i>${st.photos}</div>
    <div title="Baterias estimadas (${st.usableMinPerBattery.toFixed(0)} min úteis cada)"><i>🔋</i>${st.batteries}</div>` : '';
  const w = [];
  if (plan?.error) w.push(['info', plan.error]);
  else if (plan) {
    const s = plan.settings, drone = DRONES[s.droneModel];
    if (s.speed && s.speed > plan.capture.maxSpeed + 1e-6 && s.captureMode === 'photo') w.push(['warn', `Velocidade acima do máximo para as fotos (${plan.capture.maxSpeed} m/s): a sobreposição frontal vai cair.`]);
    if (plan.safety.limitExceeded) w.push(['error', `Altura acima de ${drone.maxAltitude} m do solo em algum ponto (limite legal).`]);
    if (plan.stats.batteries > 1) w.push(['info', `Missão maior que uma bateria: o app pausa e salva o ponto para você trocar a bateria e retomar (estimativa: ${plan.stats.batteries} baterias).`]);
    if (!grid) w.push(['warn', 'Sem modelo de terreno: altitudes calculadas como terreno plano.']);
    if (s.altitudeMode === 'agl' && grid?.source === 'terrarium') w.push(['info', 'Terreno: SRTM 30 m (AWS Terrain Tiles). Em mata fechada o modelo fica entre o chão e a copa — confira o perfil.']);
  }
  $('#warnings').innerHTML = w.map(([k, t]) => `<div class="warn ${k}">${esc(t)}</div>`).join('');
}

// ---------- Formulário de configurações ----------
const S = () => ({ ...DEFAULT_SETTINGS, ...current.settings });

function stepper(key, label, steps, { unit = '', decimals = 0, value, help } = {}) {
  const v = value ?? S()[key];
  return `<div class="row"><label>${label}${help ? ` <span class="help" title="${esc(help)}">ⓘ</span>` : ''}</label>
    <div class="stepper" data-key="${key}">
      ${steps.filter((x) => x < 0).map((x) => `<button type="button" data-step="${x}">${x}</button>`).join('')}
      <input type="number" step="any" value="${v == null ? '' : Number(v).toFixed(decimals)}" data-input="${key}" /><span class="unit">${unit}</span>
      ${steps.filter((x) => x > 0).map((x) => `<button type="button" data-step="${x}">+${x}</button>`).join('')}
    </div></div>`;
}
function seg(key, label, opts, help) {
  const v = S()[key];
  return `<div class="row"><label>${label}${help ? ` <span class="help" title="${esc(help)}">ⓘ</span>` : ''}</label><div class="seg" data-key="${key}">
    ${opts.map(([val, txt, dis]) => `<button type="button" data-val="${val}" class="${String(v) === String(val) ? 'sel' : ''}" ${dis ? 'disabled' : ''}>${txt}</button>`).join('')}</div></div>`;
}
function select(key, label, opts, help) {
  const v = S()[key];
  return `<div class="row inline"><label>${label}${help ? ` <span class="help" title="${esc(help)}">ⓘ</span>` : ''}</label><select data-key="${key}">
    ${opts.map(([val, txt]) => `<option value="${val}" ${String(v) === String(val) ? 'selected' : ''}>${txt}</option>`).join('')}</select></div>`;
}
function toggle(key, label, help) {
  return `<div class="row inline"><label>${label}${help ? ` <span class="help" title="${esc(help)}">ⓘ</span>` : ''}</label><input type="checkbox" class="switch" data-key="${key}" ${S()[key] ? 'checked' : ''} /></div>`;
}

function renderForm() {
  if (!current) return;
  const s = S(), t = current.type, cap = plan?.capture;
  const grid_ = t === 'area' || t === 'crosshatch' || t === 'oblique';
  const drone = DRONES[s.droneModel];
  let h = '';
  h += select('droneModel', 'Modelo do drone', Object.values(DRONES).map((d) => [d.id, d.name]));
  h += seg('altitudeMode', 'Modo de altitude', [['takeoff', 'Acima do ponto de decolagem'], ['agl', 'Acima do solo']], 'Acima do solo: a altitude acompanha o relevo usando o modelo de terreno. No campo, o app recalcula tudo a partir do ponto real de decolagem.');
  h += stepper('altitude', 'Altitude', [-10, -1, 1, 10], { unit: 'm' });
  if (s.altitudeMode === 'agl') h += stepper('terrainThreshold', 'Limite de mudança do terreno', [-10, -1, 1, 10], { unit: 'm', help: 'Quanto a altitude real pode se afastar da desejada antes de criar um waypoint extra. Menor = acompanha melhor o relevo, com mais waypoints.' });
  if (t !== 'waypoint') h += stepper('gsd', 'GSD', [-1, -0.1, 0.1, 1], { unit: 'cm/pixel', decimals: 2, value: cap?.gsd, help: 'Tamanho do pixel no solo. Alterar o GSD muda a altitude.' });
  h += seg('captureMode', 'Modo de captura', [['photo', 'Foto'], ['video', 'Vídeo'], ['manual', 'Manual']]);
  if (s.captureMode === 'photo') {
    h += seg('resolution', 'Resolução da foto', [['12MP', '12 MP'], ['48MP', '48 MP', t === 'oblique']], t === 'oblique' ? 'No smart oblíquo só 12 MP.' : '48 MP exige intervalo maior entre fotos (voo mais lento).');
    if (t !== 'waypoint') h += select('photoTrigger', 'Modo de captura de fotos', [['auto', 'Automático (por tempo)'], ['distance', 'Por distância'], ['stop', 'Parar e fotografar']], 'Parar e fotografar dá fotos mais nítidas, mas o voo fica bem mais lento.');
  }
  h += stepper('speed', `Velocidade${cap ? ` <small>(máx. ${cap.maxSpeed})</small>` : ''}`, [-1, -0.1, 0.1, 1], { unit: 'm/s', decimals: 1, value: cap?.speed });
  h += select('finalAction', 'Ação final', [['rth', 'Retornar ao ponto inicial (RTH)'], ['hover', 'Pairar'], ['land', 'Pousar no último ponto'], ['first', 'Voltar ao primeiro waypoint']]);
  if (t === 'linear') h += stepper('corridorWidth', 'Largura do corredor', [-10, -1, 1, 10], { unit: 'm' });
  if (t === 'crosshatch' || t === 'oblique') h += toggle('splitStages', t === 'crosshatch' ? 'Dividir em 2 etapas' : 'Dividir em 5 etapas (uma por passada)', 'Cada etapa pode ser voada numa bateria. O app pausa entre as etapas.');
  if (t === 'oblique') h += stepper('obliquePitch', 'Inclinação da câmera nas oblíquas', [-10, -1, 1, 10], { unit: '°' });
  if (t === 'waypoint') h += waypointEditor();

  h += `<button type="button" class="adv-toggle" data-act="adv">Avançado ${showAdvanced ? '▲' : '▼'}</button>`;
  if (showAdvanced) {
    h += `<button type="button" class="import" data-act="import">${t === 'linear' ? 'IMPORTAR EIXO (KML/GeoJSON)' : t === 'waypoint' ? 'IMPORTAR PONTOS (KML/GeoJSON)' : 'IMPORTAR ÁREA DE MAPEAMENTO (KML/GeoJSON)'}</button>`;
    if (grid_) {
      const o = Math.round(s.orientation ?? plan?.orientation ?? 0);
      h += `<div class="row"><label>Orientação <span class="help" title="Rumo das linhas de voo. ↺ volta ao automático (menor número de linhas).">ⓘ</span></label>
        <div class="slider"><input type="range" min="0" max="359" value="${o}" data-key="orientation" /><input type="number" min="0" max="359" value="${o}" data-key="orientation" />°
        <button type="button" data-act="orient-auto" title="Automático">↺</button></div></div>`;
      h += `<div class="row inline"><label>Ponto de entrada <span class="help" title="Canto onde o voo começa.">ⓘ</span></label><button type="button" class="linkbtn" data-act="entry">${s.entry === 'auto' ? 'Automático' : `Canto ${Number(s.entry) + 1}`} ✎</button></div>`;
    }
    if (t !== 'waypoint') h += stepper('surfaceHeight', 'Altura da superfície', [-10, -1, 1, 10], { unit: 'm', help: 'Altura do que está sendo mapeado acima do solo (ex.: telhados). Entra no cálculo do GSD.' });
    if (t !== 'waypoint') h += stepper('frontOverlap', 'Sobreposição frontal', [-10, -1, 1, 10], { unit: '%' });
    if (t !== 'waypoint') h += stepper('sideOverlap', 'Sobreposição lateral', [-10, -1, 1, 10], { unit: '%' });
    if (grid_) h += stepper('gridMargin', 'Margem da grade', [-10, -1, 1, 10], { unit: 'm', help: 'Amplia a área para garantir cobertura nas bordas.' });
    h += select('trajectory', 'Modo de trajetória', [['straight', 'Reto'], ['curved', 'Curvo']]);
    if (t !== 'oblique') h += select('headingMode', 'Modo de direção', [['locked', 'Bloqueado'], ['follow', 'Seguir rota']], 'Bloqueado: o drone mantém o mesmo rumo em todas as linhas (melhor para fotogrametria).');
    h += select('battery', 'Bateria', Object.entries(drone.batteries).map(([k, b]) => [k, b.name]));
    h += stepper('batteryReservePct', 'Reserva de bateria', [-10, -1, 1, 10], { unit: '%', help: 'Parte da bateria que não entra no planejamento (vento, retorno, imprevistos).' });
    h += select('terrainSource', 'Modelo de terreno', [['terrarium', 'Aberto — SRTM 30 m (AWS)'], ['google', 'Google Elevation (chave)']]);
  }
  if (plan && !plan.error) {
    const c = plan.capture;
    h += `<div class="info">
      <div>Linhas a cada <b>${c.lineSpacing.toFixed(1)} m</b> · fotos a cada <b>${c.photoSpacing.toFixed(1)} m</b> (${c.interval.toFixed(1)} s)</div>
      <div>Pegada da foto: ${c.footprint.across.toFixed(0)} × ${c.footprint.along.toFixed(0)} m</div>
      <div>Decolagem de referência: solo ${plan.refTakeoff.ground.toFixed(1)} m · terreno ${plan.safety.minGround.toFixed(0)}–${plan.safety.maxGround.toFixed(0)} m</div>
      <div>RTH sugerido: <b>${plan.safety.rthAltitudeRef} m</b> acima da decolagem de referência</div>
      <div>Sistema de coordenadas: <b>${plan.crs.name}</b>${plan.crs.epsg ? ` (EPSG:${plan.crs.epsg})` : ''}</div>
    </div>`;
  }
  const form = $('#form');
  const sc = form.scrollTop;
  form.innerHTML = h;
  form.scrollTop = sc;
}

function waypointEditor() {
  const wps = current.geometry.waypoints || [];
  if (selectedWp == null || !wps[selectedWp]) return '<div class="info">Clique num waypoint no mapa para editar altura, câmera e ações.</div>';
  const w = wps[selectedWp], s = S();
  const acts = w.actions || [];
  const has = (k) => acts.some((a) => a.type === k);
  const hover = acts.find((a) => a.type === 'hover')?.seconds ?? 0;
  return `<div class="wp-edit"><h3>Waypoint ${selectedWp + 1}</h3>
    ${stepper('wp.agl', 'Altura', [-10, -1, 1, 10], { unit: 'm', value: w.agl ?? s.altitude })}
    ${stepper('wp.gimbal', 'Inclinação da câmera', [-10, -1, 1, 10], { unit: '°', value: w.gimbal ?? s.gimbalPitch })}
    <div class="row inline"><label>Rumo fixo (vazio = segue a rota)</label><input type="number" min="0" max="359" data-wp="heading" value="${w.heading ?? ''}" /></div>
    <div class="row inline"><label>Tirar foto</label><input type="checkbox" class="switch" data-wp="photo" ${has('photo') ? 'checked' : ''} /></div>
    <div class="row inline"><label>Iniciar vídeo</label><input type="checkbox" class="switch" data-wp="startVideo" ${has('startVideo') ? 'checked' : ''} /></div>
    <div class="row inline"><label>Parar vídeo</label><input type="checkbox" class="switch" data-wp="stopVideo" ${has('stopVideo') ? 'checked' : ''} /></div>
    <div class="row inline"><label>Pairar (s)</label><input type="number" min="0" data-wp="hover" value="${hover}" /></div>
  </div>`;
}

function setSetting(key, val) {
  const s = current.settings;
  const drone = DRONES[S().droneModel];
  if (key === 'gsd') {
    const cur = S();
    s.altitude = Math.round((heightForGsd(drone, cur.resolution, Math.max(0.1, val)) + (cur.surfaceHeight || 0)) * 10) / 10;
  } else if (key === 'speed') {
    s.speed = Math.max(1, Math.min(drone.maxSpeed, Math.round(val * 10) / 10));
  } else if (key.startsWith('wp.')) {
    const w = current.geometry.waypoints[selectedWp];
    w[key.slice(3)] = key === 'wp.gimbal' ? Math.max(-90, Math.min(0, val)) : Math.max(5, Math.min(drone.maxAltitude, val));
  } else {
    const lim = {
      altitude: [5, drone.maxAltitude], terrainThreshold: [0, 50], surfaceHeight: [0, 100], frontOverlap: [10, 95], sideOverlap: [10, 95],
      gridMargin: [-50, 300], corridorWidth: [5, 2000], obliquePitch: [-80, -20], batteryReservePct: [10, 60], orientation: [0, 359],
    }[key];
    if (lim && typeof val === 'number') val = Math.max(lim[0], Math.min(lim[1], val));
    s[key] = val;
    if (key === 'resolution' || key === 'altitude' || key === 'frontOverlap' || key === 'surfaceHeight') { /* velocidade automática recalcula */ }
    if (current.type === 'oblique' && key === 'resolution') s.resolution = '12MP';
  }
  markDirty();
  schedule();
}

const form = $('#form');
form.addEventListener('click', (e) => {
  const b = e.target.closest('button');
  if (!b || !current) return;
  if (b.dataset.step) {
    const key = b.closest('.stepper').dataset.key;
    const input = b.closest('.stepper').querySelector('input');
    const cur = parseFloat(input.value) || 0;
    setSetting(key, Math.round((cur + parseFloat(b.dataset.step)) * 100) / 100);
  } else if (b.dataset.val != null) {
    const key = b.closest('.seg').dataset.key;
    setSetting(key, b.dataset.val);
  } else if (b.dataset.act === 'adv') {
    showAdvanced = !showAdvanced; localStorage.setItem('lp.adv', showAdvanced ? '1' : '0'); renderForm();
  } else if (b.dataset.act === 'orient-auto') {
    current.settings.orientation = null; markDirty(); schedule();
  } else if (b.dataset.act === 'entry') {
    const e0 = S().entry;
    setSetting('entry', e0 === 'auto' ? 0 : Number(e0) >= 3 ? 'auto' : Number(e0) + 1);
  } else if (b.dataset.act === 'import') {
    $('#file-import').click();
  }
});
form.addEventListener('change', (e) => {
  const el = e.target;
  if (!current) return;
  if (el.dataset.input) setSetting(el.dataset.input, parseFloat(el.value));
  else if (el.dataset.wp) {
    const w = current.geometry.waypoints[selectedWp];
    const k = el.dataset.wp;
    if (k === 'heading') w.heading = el.value === '' ? null : ((parseFloat(el.value) % 360) + 360) % 360;
    else {
      w.actions = (w.actions || []).filter((a) => a.type !== k);
      if (k === 'hover') { const v = parseFloat(el.value) || 0; if (v > 0) w.actions.push({ type: 'hover', seconds: v }); }
      else if (el.checked) w.actions.push({ type: k });
    }
    markDirty(); schedule();
  } else if (el.dataset.key) {
    const k = el.dataset.key;
    const v = el.type === 'checkbox' ? el.checked : el.type === 'range' || el.type === 'number' ? parseFloat(el.value) : el.value;
    setSetting(k, v);
  }
});
form.addEventListener('input', (e) => {
  // arrastar o slider de orientação atualiza a rota em tempo real
  if (e.target.type === 'range' && e.target.dataset.key === 'orientation') {
    current.settings.orientation = parseFloat(e.target.value);
    e.target.nextElementSibling.value = e.target.value;
    markDirty();
    plan = buildPlan(current, grid); mapApi.drawPlan(plan); renderStats();
  }
});

// Importar geometria
$('#file-import').addEventListener('change', async (e) => {
  const f = e.target.files[0];
  e.target.value = '';
  if (!f || !current) return;
  try {
    const g = parseGeoFile(f.name, await f.text());
    const t = current.type;
    if (t === 'linear') current.geometry.polyline = g.polyline || g.polygon || g.points;
    else if (t === 'waypoint') current.geometry.waypoints = (g.points || g.polyline || g.polygon).map(([lat, lon]) => ({ lat, lon }));
    else current.geometry.polygon = g.polygon || g.polyline || g.points;
    current.geometry.takeoff ||= (current.geometry.polygon || current.geometry.polyline || [[current.geometry.waypoints[0].lat, current.geometry.waypoints[0].lon]])[0];
    mapApi.setMission(current); mapApi.fit(); markDirty(); schedule();
    toast(`Importado de ${f.name}`, 'ok');
  } catch (err) { toast(err.message, 'error'); }
});

// ---------- Menu ----------
$('#btn-menu').onclick = (e) => { e.stopPropagation(); $('#menu').classList.toggle('hidden'); };
document.addEventListener('click', () => $('#menu').classList.add('hidden'));
$('#menu').addEventListener('click', async (e) => {
  const act = e.target.dataset.act;
  if (!act || !current) return;
  const name = safeName(current.name);
  const saved = (p) => { if (p?.then) p.then((r) => toast(`Salvo em Downloads: ${r?.name || ''}`, 'ok'), (err) => toast(err.message, 'error')); };
  const needPlan = () => { if (!plan || plan.error) { toast(plan?.error || 'Plano ainda não calculado.', 'error'); return false; } return true; };
  switch (act) {
    case 'rename': {
      const n = prompt('Novo nome', current.name);
      if (n) { current.name = n.trim(); $('#edit-title').textContent = current.name; markDirty(); }
      break;
    }
    case 'duplicate': {
      const now = new Date().toISOString();
      const c = { ...JSON.parse(JSON.stringify(current)), id: uid(), name: `${current.name} (cópia)`, createdAt: now, updatedAt: now, driveFileId: null, driveSynced: false };
      missions.push(c); saveMissions(); openMission(c); dirty = true; toast('Voo duplicado', 'ok');
      break;
    }
    case 'clear': if (confirm('Apagar o desenho desta missão?')) mapApi.clearGeometry(); break;
    case 'exp-leo': if (needPlan()) saved(download(`${name}.leopilot.json`, JSON.stringify(missionDocument(current, plan, grid)), 'application/json')); break;
    case 'exp-kml': if (needPlan()) saved(download(`${name}.kml`, kml(current, plan), 'application/vnd.google-earth.kml+xml')); break;
    case 'exp-geojson': if (needPlan()) saved(download(`${name}.geojson`, JSON.stringify(geojson(current, plan)), 'application/geo+json')); break;
    case 'exp-utm': if (needPlan()) saved(download(`${name}_${plan.crs.epsg || 'utm'}.csv`, utmCsv(plan), 'text/csv')); break;
    case 'delete':
      if (!confirm(`Excluir "${current.name}"?`)) break;
      if (current.driveFileId && drive.isConnected()) { try { await drive.deleteMission(current.driveFileId); } catch (err) { toast(err.message, 'error'); } }
      missions = missions.filter((m) => m !== current); saveMissions(); dirty = false; closeMission();
      break;
  }
});

// ---------- Salvar e sincronizar ----------
$('#btn-save').onclick = async () => {
  if (!current) return;
  saveMissions();
  if (!drive.isConnected() && cfg.clientId) { try { await drive.connect(cfg.clientId); localStorage.setItem('lp.driveOn', '1'); renderDriveBar(); } catch (e) { return toast(e.message, 'error'); } }
  await uploadCurrent();
};

async function syncDrive() {
  try {
    if (!drive.isConnected()) await drive.connect(cfg.clientId);
    localStorage.setItem('lp.driveOn', '1');
    renderDriveBar();
    toast('Sincronizando...');
    const remote = await drive.listMissions();
    let down = 0, up = 0;
    for (const f of remote) {
      const id = f.appProperties?.missionId;
      const local = missions.find((m) => m.id === id || m.driveFileId === f.id);
      if (local && local.driveSynced === false) continue; // local mais novo, sobe abaixo
      if (!local || new Date(f.modifiedTime) > new Date(local.updatedAt)) {
        const doc = await drive.downloadMission(f.id);
        const m = { id: doc.id, name: doc.name, type: doc.type, settings: doc.settings, geometry: doc.geometry, createdAt: doc.createdAt, updatedAt: doc.updatedAt, driveFileId: f.id, driveSynced: true, flightLog: doc.flightLog };
        if (local) Object.assign(local, m); else missions.push(m);
        down++;
      }
    }
    for (const m of missions.filter((x) => !x.driveSynced)) {
      const gr = await terrainFor(m);
      const p = buildPlan(m, gr);
      if (p.error) continue;
      m.driveFileId = await drive.saveMission(missionDocument(m, p, gr), m.driveFileId);
      m.driveSynced = true; up++;
    }
    saveMissions(); renderList();
    // guarda a chave do mapa no Drive para o planejador do app usar
    if (!drive.isNative && cfg.googleKey && localStorage.getItem('lp.cfgSaved') !== cfg.googleKey) {
      drive.saveConfig({ googleKey: cfg.googleKey }).then(() => localStorage.setItem('lp.cfgSaved', cfg.googleKey)).catch((e) => console.warn(e));
    }

// Reconecta ao Drive automaticamente no primeiro clique (o Google exige um gesto do usuário)
if (cfg.clientId && localStorage.getItem('lp.driveOn') === '1') {
  document.addEventListener('pointerdown', () => { if (!drive.isConnected()) syncDrive(); }, { once: true });
}
    toast(`Drive sincronizado: ${down} baixada(s), ${up} enviada(s).`, 'ok');
  } catch (e) { toast(e.message, 'error', 8000); renderDriveBar(); }
}

async function terrainFor(m) {
  const prev = [current, grid];
  current = m; grid = null;
  try { return await ensureTerrain(); } finally { [current, grid] = prev; }
}

// ---------- Configurações ----------
$('#btn-settings').onclick = () => { $('#cfg-key').value = cfg.googleKey; $('#cfg-client').value = cfg.clientId; $('#dlg-settings').showModal(); };
$('#dlg-settings').addEventListener('close', () => {
  if ($('#dlg-settings').returnValue !== 'ok') return;
  const keyChanged = cfg.googleKey !== $('#cfg-key').value.trim();
  cfg = { googleKey: $('#cfg-key').value.trim(), clientId: $('#cfg-client').value.trim() };
  localStorage.setItem(LS_CFG, JSON.stringify(cfg));
  if (keyChanged) mapApi.setBase(cfg.googleKey);
  if (keyChanged && cfg.googleKey && drive.isConnected() && !drive.isNative) {
    drive.saveConfig({ googleKey: cfg.googleKey }).then(() => localStorage.setItem('lp.cfgSaved', cfg.googleKey)).catch((e) => console.warn(e));
  }
  renderDriveBar();
});

// ---------- Ferramentas do mapa ----------
$('#goto').addEventListener('submit', async (e) => {
  e.preventDefault();
  const q = $('#goto-input').value.trim();
  const m = q.match(/^\s*(-?\d+(?:[.,]\d+)?)\s*[,;\s]\s*(-?\d+(?:[.,]\d+)?)\s*$/);
  if (m) return mapApi.goTo(parseFloat(m[1].replace(',', '.')), parseFloat(m[2].replace(',', '.')));
  try {
    const r = await fetch(`https://nominatim.openstreetmap.org/search?format=json&limit=1&q=${encodeURIComponent(q)}`);
    const j = await r.json();
    if (!j.length) return toast('Endereço não encontrado.', 'error');
    mapApi.goTo(parseFloat(j[0].lat), parseFloat(j[0].lon));
  } catch { toast('Busca indisponível.', 'error'); }
});
$('#btn-locate').onclick = () => navigator.geolocation?.getCurrentPosition(
  (p) => mapApi.goTo(p.coords.latitude, p.coords.longitude, 17),
  () => toast('Localização indisponível.', 'error'),
);
$('#btn-fit').onclick = () => mapApi.fit();
$('#btn-profile').onclick = () => {
  const w = $('#profile-wrap');
  w.classList.toggle('collapsed');
  $('#btn-profile').textContent = `Perfil do terreno ${w.classList.contains('collapsed') ? '▲' : '▼'}`;
  if (!w.classList.contains('collapsed')) setTimeout(() => drawProfile($('#profile'), plan, grid), 260);
};
window.addEventListener('resize', () => { if (!$('#profile-wrap').classList.contains('collapsed')) drawProfile($('#profile'), plan, grid); });

// Ganchos para testes automatizados
window.__lp = {
  get plan() { return plan; }, get current() { return current; },
  setGrid: (g) => { grid = g instanceof ElevationGrid ? g : ElevationGrid.fromJSON(g); }, recompute,
  // usados pelo app Android
  back() {
    if (!$('#dlg-new').open && !$('#dlg-settings').open && current) { closeMission(); return true; }
    return false;
  },
  async flush() { clearTimeout(uploadTimer); if (current && dirty) await uploadCurrent(); },
  async open(missionId) {
    let m = missions.find((x) => x.id === missionId);
    if (!m) { await syncDrive(); m = missions.find((x) => x.id === missionId); }
    if (m) openMission(m); else toast('Missão não encontrada no Drive.', 'error');
  },
  newMission: () => openNewDialog(),
  sync: () => syncDrive(),
};

renderList();

// Reconecta ao Drive automaticamente no primeiro clique (o Google exige um gesto do usuário)
if (cfg.clientId && localStorage.getItem('lp.driveOn') === '1') {
  document.addEventListener('pointerdown', () => { if (!drive.isConnected()) syncDrive(); }, { once: true });
}

// No app Android: o Drive já está autorizado (sincroniza ao abrir) e há um botão para voltar ao app
if (drive.isNative) {
  document.body.classList.add('in-app');
  syncDrive();
  // chave do Google Maps guardada pelo site no Drive
  if (!cfg.googleKey) drive.loadConfig().then((c) => {
    if (c?.googleKey) { cfg.googleKey = c.googleKey; localStorage.setItem(LS_CFG, JSON.stringify(cfg)); mapApi.setBase(cfg.googleKey); toast('Mapa do Google ativado', 'ok'); }
  }).catch(() => {});
  const b = Object.assign(document.createElement('button'), { className: 'icon', title: 'Voltar ao app', textContent: '⌂' });
  b.onclick = () => drive.native('exit');
  document.querySelector('#view-list .panel-head').prepend(b);
}
