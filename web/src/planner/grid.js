// Geração da grade de linhas paralelas ("vai e vem") sobre um polígono, em metros (XY local).
// x = leste, y = norte. Orientação = rumo das linhas (0° = norte, sentido horário).

const DEG = Math.PI / 180;

export function dirVectors(orientationDeg) {
  const b = orientationDeg * DEG;
  const u = [Math.sin(b), Math.cos(b)]; // ao longo das linhas
  const v = [Math.cos(b), -Math.sin(b)]; // perpendicular (à direita)
  return { u, v };
}

const dot = (p, q) => p[0] * q[0] + p[1] * q[1];

/** Orientação (0–179°) que minimiza a largura do polígono, ou seja, o menor número de linhas. */
export function bestOrientation(polyXY) {
  let best = 0, bestW = Infinity;
  for (let a = 0; a < 180; a += 1) {
    const { v } = dirVectors(a);
    let mn = Infinity, mx = -Infinity;
    for (const p of polyXY) { const t = dot(p, v); mn = Math.min(mn, t); mx = Math.max(mx, t); }
    if (mx - mn < bestW - 1e-6) { bestW = mx - mn; best = a; }
  }
  return best;
}

/**
 * Linhas de varredura. Retorna [[a, b], ...] em XY já em ordem de voo (serpentina).
 * @param entry 0–3: qual canto inicia (combinação de primeira/última linha e lado).
 */
export function sweepLines(polyXY, orientationDeg, spacing, entry = 0) {
  if (polyXY.length < 3 || !(spacing > 0)) return [];
  const { u, v } = dirVectors(orientationDeg);
  let mn = Infinity, mx = -Infinity;
  for (const p of polyXY) { const t = dot(p, v); mn = Math.min(mn, t); mx = Math.max(mx, t); }
  const width = mx - mn;
  const n = Math.max(1, Math.ceil(width / spacing - 1e-9));
  const first = mn + (width - (n - 1) * spacing) / 2;
  const lines = [];
  for (let k = 0; k < n; k++) {
    const t = first + k * spacing;
    const ss = [];
    for (let i = 0; i < polyXY.length; i++) {
      const p = polyXY[i], q = polyXY[(i + 1) % polyXY.length];
      const tp = dot(p, v), tq = dot(q, v);
      if ((tp - t) * (tq - t) > 0 || tp === tq) continue;
      const r = (t - tp) / (tq - tp);
      const x = [p[0] + (q[0] - p[0]) * r, p[1] + (q[1] - p[1]) * r];
      ss.push(dot(x, u));
    }
    if (ss.length < 2) continue;
    const s0 = Math.min(...ss), s1 = Math.max(...ss);
    const at = (s) => [u[0] * s + v[0] * t, u[1] * s + v[1] * t];
    lines.push([at(s0), at(s1)]);
  }
  return serpentine(lines, entry);
}

export function serpentine(lines, entry = 0) {
  let ls = lines.slice();
  if (entry & 2) ls.reverse();
  const flipFirst = !!(entry & 1);
  return ls.map((l, i) => ((i % 2 === 1) !== flipFirst ? [l[1], l[0]] : [l[0], l[1]]));
}

/** Escolhe a entrada (0–3) cujo primeiro ponto fica mais perto de `refXY`. */
export function bestEntry(polyXY, orientationDeg, spacing, refXY) {
  let best = 0, bestD = Infinity;
  for (let e = 0; e < 4; e++) {
    const ls = sweepLines(polyXY, orientationDeg, spacing, e);
    if (!ls.length) continue;
    const p = ls[0][0];
    const d = Math.hypot(p[0] - refXY[0], p[1] - refXY[1]);
    if (d < bestD) { bestD = d; best = e; }
  }
  return best;
}
