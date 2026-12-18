// Acompanhamento do terreno no planejamento.
//
// Para cada trecho reto do voo, amostra o terreno a cada `step` metros e calcula a altitude
// desejada (solo + altura acima do solo). Depois simplifica esse perfil com Douglas-Peucker:
// mantém só os pontos necessários para que a linha reta entre waypoints nunca se afaste mais do
// que `threshold` metros da altitude desejada. É o "Limite de Mudança do Terreno" do Litchi.

/**
 * @param a, b    extremos do trecho em XY (m)
 * @param groundAt (xy) => elevação do solo (m)
 * @returns [{ xy, ground, t }] pontos a manter, incluindo a e b (t = fração 0..1)
 */
export function densifyLeg(a, b, groundAt, agl, threshold, step = 10) {
  const len = Math.hypot(b[0] - a[0], b[1] - a[1]);
  const n = Math.max(1, Math.ceil(len / step));
  const pts = [];
  for (let i = 0; i <= n; i++) {
    const t = i / n;
    const xy = [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
    const ground = groundAt(xy);
    pts.push({ xy, ground, t, s: t * len, alt: ground + agl });
  }
  if (!(threshold > 0)) return [pts[0], pts[pts.length - 1]];
  const keep = new Uint8Array(pts.length);
  keep[0] = keep[pts.length - 1] = 1;
  const stack = [[0, pts.length - 1]];
  while (stack.length) {
    const [i0, i1] = stack.pop();
    if (i1 - i0 < 2) continue;
    const p0 = pts[i0], p1 = pts[i1];
    let worst = -1, worstErr = threshold;
    for (let i = i0 + 1; i < i1; i++) {
      const r = (pts[i].s - p0.s) / (p1.s - p0.s);
      const err = Math.abs(p0.alt + (p1.alt - p0.alt) * r - pts[i].alt);
      if (err > worstErr) { worstErr = err; worst = i; }
    }
    if (worst > 0) {
      keep[worst] = 1;
      stack.push([i0, worst], [worst, i1]);
    }
  }
  return pts.filter((_, i) => keep[i]);
}
