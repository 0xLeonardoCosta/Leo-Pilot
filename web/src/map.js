// Mapa (Leaflet) com imagem do Google (Map Tiles API oficial) ou Esri/OSM sem chave,
// edição da geometria da missão e desenho da rota planejada.
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';

const STAGE_COLORS = ['#ffe600', '#00e5ff', '#ff6bd6', '#7cff6b', '#ff9f43', '#b18cff'];

// ---------- Camadas base ----------

async function googleSession(key, mapType, layerTypes) {
  const cacheKey = `lp.gsession.${mapType}.${(layerTypes || []).join('+')}.${key.slice(-6)}`;
  const cached = JSON.parse(localStorage.getItem(cacheKey) || 'null');
  if (cached && cached.expiry * 1000 > Date.now() + 3600e3) return cached.session;
  const res = await fetch(`https://tile.googleapis.com/v1/createSession?key=${encodeURIComponent(key)}`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ mapType, language: 'pt-BR', region: 'BR', ...(layerTypes ? { layerTypes } : {}) }),
  });
  if (!res.ok) throw new Error(`Google Map Tiles: HTTP ${res.status}. Verifique se a "Map Tiles API" está ativa para a chave.`);
  const j = await res.json();
  localStorage.setItem(cacheKey, JSON.stringify({ session: j.session, expiry: Number(j.expiry) }));
  return j.session;
}

function googleLayer(key, session) {
  const layer = L.tileLayer(`https://tile.googleapis.com/v1/2dtiles/{z}/{x}/{y}?session=${session}&key=${encodeURIComponent(key)}`, {
    maxZoom: 22, maxNativeZoom: 21, attribution: 'Google',
  });
  // Atribuição dinâmica exigida pelo Google
  layer.on('add', () => {
    const map = layer._map;
    const update = async () => {
      const b = map.getBounds();
      try {
        const r = await fetch(`https://tile.googleapis.com/tile/v1/viewport?session=${session}&key=${encodeURIComponent(key)}&zoom=${Math.round(map.getZoom())}&north=${b.getNorth()}&south=${b.getSouth()}&east=${b.getEast()}&west=${b.getWest()}`);
        if (r.ok) {
          const j = await r.json();
          map.attributionControl.removeAttribution(layer._lpAttr || '');
          layer._lpAttr = `<b>Google</b> ${j.copyright || ''}`;
          map.attributionControl.addAttribution(layer._lpAttr);
        }
      } catch { /* sem rede */ }
    };
    layer._lpUpdate = update;
    map.on('moveend', update);
    update();
  });
  layer.on('remove', () => {
    const map = layer._map;
    if (map) { map.off('moveend', layer._lpUpdate); map.attributionControl.removeAttribution(layer._lpAttr || ''); }
  });
  return layer;
}

export async function baseLayers(googleKey) {
  const layers = {};
  if (googleKey) {
    try {
      layers['Google Satélite'] = googleLayer(googleKey, await googleSession(googleKey, 'satellite', ['layerRoadmap']));
      layers['Google Satélite (sem rótulos)'] = googleLayer(googleKey, await googleSession(googleKey, 'satellite'));
      layers['Google Mapa'] = googleLayer(googleKey, await googleSession(googleKey, 'roadmap'));
    } catch (e) {
      console.warn(e);
      layers._error = e.message;
    }
  }
  layers['Esri Satélite'] = L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}', {
    maxZoom: 21, maxNativeZoom: 19, attribution: 'Imagens © Esri, Maxar, Earthstar Geographics',
  });
  layers['OpenStreetMap'] = L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 21, maxNativeZoom: 19, attribution: '© colaboradores do OpenStreetMap',
  });
  return layers;
}

// ---------- Mapa e edição ----------

const vertexIcon = (cls, html = '') => L.divIcon({ className: `lp-vertex ${cls}`, html, iconSize: [16, 16], iconAnchor: [8, 8] });

export function createMap(el, { onGeometry, onStatus }) {
  const map = L.map(el, { zoomControl: false, attributionControl: true }).setView([-1.3632, -48.3417], 14);
  L.control.zoom({ position: 'bottomright' }).addTo(map);
  L.control.scale({ imperial: false, position: 'bottomleft' }).addTo(map);
  let baseCtl = null;

  const editLayer = L.layerGroup().addTo(map);
  const planLayer = L.layerGroup().addTo(map);
  let mission = null;
  let editing = true;

  async function setBase(googleKey) {
    const layers = await baseLayers(googleKey);
    const err = layers._error; delete layers._error;
    if (baseCtl) { baseCtl.remove(); map.eachLayer((l) => { if (l instanceof L.TileLayer) map.removeLayer(l); }); }
    const pref = localStorage.getItem('lp.base');
    const first = layers[pref] || layers['Google Satélite'] || layers['Esri Satélite'];
    first.addTo(map);
    baseCtl = L.control.layers(layers, {}, { position: 'topright' }).addTo(map);
    map.on('baselayerchange', (e) => localStorage.setItem('lp.base', e.name));
    if (err) onStatus?.(err, 'error');
  }

  const geomKind = () => (mission?.type === 'linear' ? 'polyline' : mission?.type === 'waypoint' ? 'waypoints' : 'polygon');

  function getPoints() {
    const g = mission.geometry;
    const k = geomKind();
    if (k === 'waypoints') return (g.waypoints || []).map((w) => [w.lat, w.lon]);
    return g[k] || [];
  }

  function setPoints(pts) {
    const g = mission.geometry;
    const k = geomKind();
    if (k === 'waypoints') {
      const old = g.waypoints || [];
      g.waypoints = pts.map((p, i) => ({ ...(old[i] || {}), lat: p[0], lon: p[1] }));
    } else g[k] = pts;
  }

  function changed() { drawEdit(); onGeometry?.(); }

  function drawEdit() {
    editLayer.clearLayers();
    if (!mission) return;
    const pts = getPoints();
    const k = geomKind();
    if (k === 'polygon' && pts.length >= 2) L.polygon(pts, { color: '#6a3df0', weight: 2, fillOpacity: 0.15, interactive: false }).addTo(editLayer);
    if (k !== 'polygon' && pts.length >= 2) L.polyline(pts, { color: '#6a3df0', weight: 2, dashArray: k === 'waypoints' ? '6 6' : null, interactive: false }).addTo(editLayer);

    if (editing) {
      pts.forEach((p, i) => {
        const m = L.marker(p, { draggable: true, icon: vertexIcon(k === 'waypoints' ? 'wp' : '', k === 'waypoints' ? String(i + 1) : ''), zIndexOffset: 500 }).addTo(editLayer);
        m.on('drag', (e) => { const q = getPoints(); q[i] = [e.latlng.lat, e.latlng.lng]; setPoints(q); });
        m.on('dragend', changed);
        m.on('contextmenu', () => { const q = getPoints(); q.splice(i, 1); setPoints(q); changed(); });
        m.on('dblclick', (e) => { L.DomEvent.stop(e); const q = getPoints(); q.splice(i, 1); setPoints(q); changed(); });
        m.bindTooltip(k === 'waypoints' ? `Waypoint ${i + 1} — clique direito remove` : 'Arraste para mover · clique direito remove', { direction: 'top' });
        if (k === 'waypoints') m.on('click', () => onGeometry?.({ selectWaypoint: i }));
      });
      // pontos médios para inserir vértices
      const n = pts.length;
      const segs = k === 'polygon' && n >= 3 ? n : n - 1;
      for (let i = 0; i < segs; i++) {
        const a = pts[i], b = pts[(i + 1) % n];
        const mid = [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2];
        const m = L.marker(mid, { draggable: true, icon: vertexIcon('mid'), opacity: 0.7 }).addTo(editLayer);
        m.on('dragend', (e) => { const q = getPoints(); q.splice(i + 1, 0, [e.target.getLatLng().lat, e.target.getLatLng().lng]); setPoints(q); changed(); });
        m.on('click', () => { const q = getPoints(); q.splice(i + 1, 0, mid); setPoints(q); changed(); });
      }
    }
    // ponto de decolagem de referência
    const t = mission.geometry.takeoff;
    if (t) {
      const h = L.marker(t, { draggable: editing, icon: L.divIcon({ className: 'lp-home', html: 'H', iconSize: [26, 26], iconAnchor: [13, 13] }), zIndexOffset: 1000 }).addTo(editLayer);
      h.bindTooltip('Decolagem de referência (no campo vale a posição real)', { direction: 'top' });
      h.on('dragend', (e) => { mission.geometry.takeoff = [e.target.getLatLng().lat, e.target.getLatLng().lng]; changed(); });
    }
  }

  map.on('click', (e) => {
    if (!mission || !editing) return;
    const ll = [e.latlng.lat, e.latlng.lng];
    if (!mission.geometry.takeoff && getPoints().length === 0) mission.geometry.takeoff = ll;
    const q = getPoints(); q.push(ll); setPoints(q);
    changed();
  });

  function drawPlan(plan) {
    planLayer.clearLayers();
    if (!plan || plan.error) return;
    plan.stages.forEach((st, si) => {
      const color = STAGE_COLORS[si % STAGE_COLORS.length];
      st.segments.forEach((sg) => {
        const ll = sg.waypoints.map((w) => [w.lat, w.lon]);
        L.polyline(ll, { color: '#000', weight: 5, opacity: 0.35, interactive: false }).addTo(planLayer);
        L.polyline(ll, { color, weight: 2.5, interactive: false }).addTo(planLayer);
        sg.waypoints.forEach((w, i) => {
          if (w.kind === 'terrain') L.circleMarker([w.lat, w.lon], { radius: 2, color, weight: 1, fillOpacity: 1, interactive: true })
            .bindTooltip(`Solo ${w.ground.toFixed(1)} m · voo ${w.alt.toFixed(1)} m rel.`).addTo(planLayer);
        });
        if (ll.length) {
          L.marker(ll[0], { icon: L.divIcon({ className: 'lp-start', html: `▶${si + 1}`, iconSize: [26, 18], iconAnchor: [13, 9] }), interactive: false }).addTo(planLayer);
          L.marker(ll[ll.length - 1], { icon: L.divIcon({ className: 'lp-end', html: '⚑', iconSize: [18, 18], iconAnchor: [4, 16] }), interactive: false }).addTo(planLayer);
        }
      });
    });
  }

  return {
    map,
    setBase,
    setMission(m) { mission = m; drawEdit(); },
    setEditing(v) { editing = v; drawEdit(); },
    drawPlan,
    redraw: drawEdit,
    fit() {
      const pts = mission ? getPoints() : [];
      if (pts.length) map.fitBounds(L.latLngBounds(pts).pad(0.25));
    },
    goTo(lat, lon, z = 16) { map.setView([lat, lon], z); },
    clearGeometry() { setPoints([]); mission.geometry.takeoff = null; changed(); },
    center() { const c = map.getCenter(); return [c.lat, c.lng]; },
  };
}
