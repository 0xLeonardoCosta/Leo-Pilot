// Gráfico do perfil: terreno (do modelo de elevação) × altitude de voo ao longo da rota.
import { distanceM } from './geo.js';

export function drawProfile(canvas, plan, grid, { stage = null } = {}) {
  const dpr = window.devicePixelRatio || 1;
  const W = canvas.clientWidth, H = canvas.clientHeight;
  canvas.width = W * dpr; canvas.height = H * dpr;
  const ctx = canvas.getContext('2d');
  ctx.scale(dpr, dpr);
  ctx.clearRect(0, 0, W, H);
  if (!plan || plan.error) return;

  const wps = plan.stages.filter((_, i) => stage == null || i === stage).flatMap((st) => st.segments.flatMap((sg) => sg.waypoints));
  if (wps.length < 2) return;
  // pontos densos do terreno e da rota
  const ground = [], flight = [];
  let d = 0;
  for (let i = 0; i < wps.length; i++) {
    if (i > 0) {
      const a = wps[i - 1], b = wps[i];
      const len = distanceM([a.lat, a.lon], [b.lat, b.lon]);
      const n = Math.max(1, Math.ceil(len / 15));
      for (let k = 1; k <= n; k++) {
        const t = k / n;
        const lat = a.lat + (b.lat - a.lat) * t, lon = a.lon + (b.lon - a.lon) * t;
        ground.push([d + len * t, grid ? grid.sample(lat, lon) : 0]);
      }
      d += len;
    } else ground.push([0, wps[0].ground]);
    flight.push([d, wps[i].ground + wps[i].agl]);
  }
  const ref = plan.refTakeoff.ground;
  const ys = [...ground.map((p) => p[1]), ...flight.map((p) => p[1]), ref];
  const yMin = Math.floor(Math.min(...ys) - 5), yMax = Math.ceil(Math.max(...ys) + 5);
  const pad = { l: 44, r: 10, t: 10, b: 20 };
  const X = (x) => pad.l + (x / d) * (W - pad.l - pad.r);
  const Y = (y) => H - pad.b - ((y - yMin) / (yMax - yMin)) * (H - pad.t - pad.b);

  // grade
  ctx.font = '11px system-ui'; ctx.fillStyle = '#8a93a6'; ctx.strokeStyle = '#2a3142'; ctx.lineWidth = 1;
  const stepY = niceStep((yMax - yMin) / 4);
  for (let y = Math.ceil(yMin / stepY) * stepY; y <= yMax; y += stepY) {
    ctx.beginPath(); ctx.moveTo(pad.l, Y(y)); ctx.lineTo(W - pad.r, Y(y)); ctx.stroke();
    ctx.fillText(`${y} m`, 4, Y(y) + 4);
  }
  const stepX = niceStep(d / 6);
  for (let x = 0; x <= d; x += stepX) ctx.fillText(x >= 1000 ? `${(x / 1000).toFixed(1)} km` : `${x} m`, X(x) - 10, H - 5);

  // terreno
  ctx.beginPath(); ctx.moveTo(X(0), Y(yMin));
  ground.forEach(([x, y]) => ctx.lineTo(X(x), Y(y)));
  ctx.lineTo(X(d), Y(yMin)); ctx.closePath();
  ctx.fillStyle = 'rgba(139, 94, 52, 0.55)'; ctx.fill();
  // nível da decolagem de referência
  ctx.setLineDash([4, 4]); ctx.strokeStyle = '#4caf50';
  ctx.beginPath(); ctx.moveTo(pad.l, Y(ref)); ctx.lineTo(W - pad.r, Y(ref)); ctx.stroke();
  ctx.setLineDash([]);
  // voo
  ctx.strokeStyle = '#ffe600'; ctx.lineWidth = 2;
  ctx.beginPath(); flight.forEach(([x, y], i) => (i ? ctx.lineTo(X(x), Y(y)) : ctx.moveTo(X(x), Y(y)))); ctx.stroke();
  ctx.fillStyle = '#ffe600';
  flight.forEach(([x, y]) => { ctx.beginPath(); ctx.arc(X(x), Y(y), 1.6, 0, 7); ctx.fill(); });
}

function niceStep(raw) {
  const p = 10 ** Math.floor(Math.log10(Math.max(raw, 1e-9)));
  for (const m of [1, 2, 5, 10]) if (raw <= m * p) return m * p;
  return 10 * p;
}
