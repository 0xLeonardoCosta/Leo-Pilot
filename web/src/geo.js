// Geometria: projeção local (metros), áreas, offsets e SIRGAS 2000 / UTM.
import proj4 from 'proj4';

const R = 6378137; // raio equatorial WGS84/GRS80 (m)
const DEG = Math.PI / 180;

/** Projeção local equiretangular centrada em (lat0, lon0). Precisa o bastante para áreas de poucos km. */
export function localFrame(lat0, lon0) {
  const k = Math.cos(lat0 * DEG);
  return {
    lat0, lon0,
    toXY: ([lat, lon]) => [(lon - lon0) * DEG * R * k, (lat - lat0) * DEG * R],
    toLL: ([x, y]) => [lat0 + y / R / DEG, lon0 + x / (R * k) / DEG],
  };
}

export function frameFor(points) {
  let la = 0, lo = 0;
  for (const [a, b] of points) { la += a; lo += b; }
  return localFrame(la / points.length, lo / points.length);
}

export function distanceM(a, b) {
  const dLat = (b[0] - a[0]) * DEG, dLon = (b[1] - a[1]) * DEG;
  const s = Math.sin(dLat / 2) ** 2 + Math.cos(a[0] * DEG) * Math.cos(b[0] * DEG) * Math.sin(dLon / 2) ** 2;
  return 2 * R * Math.asin(Math.sqrt(s));
}

/** Rumo (0 = norte, sentido horário) de a para b, em graus. */
export function bearingDeg(a, b) {
  const y = Math.sin((b[1] - a[1]) * DEG) * Math.cos(b[0] * DEG);
  const x = Math.cos(a[0] * DEG) * Math.sin(b[0] * DEG) - Math.sin(a[0] * DEG) * Math.cos(b[0] * DEG) * Math.cos((b[1] - a[1]) * DEG);
  return (Math.atan2(y, x) / DEG + 360) % 360;
}

export function polygonAreaXY(pts) {
  let s = 0;
  for (let i = 0; i < pts.length; i++) {
    const [x1, y1] = pts[i], [x2, y2] = pts[(i + 1) % pts.length];
    s += x1 * y2 - x2 * y1;
  }
  return s / 2; // positivo = anti-horário
}

export function polygonAreaM2(latlngs) {
  if (latlngs.length < 3) return 0;
  const f = frameFor(latlngs);
  return Math.abs(polygonAreaXY(latlngs.map(f.toXY)));
}

export function pathLengthM(latlngs) {
  let d = 0;
  for (let i = 1; i < latlngs.length; i++) d += distanceM(latlngs[i - 1], latlngs[i]);
  return d;
}

/** Desloca um polígono (em XY) para fora por `d` metros (junções em esquadria, limitadas). */
export function offsetPolygonXY(pts, d) {
  if (!d) return pts.slice();
  const ccw = polygonAreaXY(pts) > 0;
  const n = pts.length, out = [];
  for (let i = 0; i < n; i++) {
    const p0 = pts[(i - 1 + n) % n], p1 = pts[i], p2 = pts[(i + 1) % n];
    const n1 = outwardNormal(p0, p1, ccw), n2 = outwardNormal(p1, p2, ccw);
    let bx = n1[0] + n2[0], by = n1[1] + n2[1];
    const bl = Math.hypot(bx, by);
    if (bl < 1e-9) { out.push([p1[0] + n1[0] * d, p1[1] + n1[1] * d]); continue; }
    bx /= bl; by /= bl;
    const cos = bx * n1[0] + by * n1[1];
    const m = Math.min(d / Math.max(cos, 1e-6), Math.abs(d) * 4);
    out.push([p1[0] + bx * m, p1[1] + by * m]);
  }
  return out;
}

function outwardNormal(a, b, ccw) {
  const dx = b[0] - a[0], dy = b[1] - a[1], l = Math.hypot(dx, dy) || 1;
  // Para polígono anti-horário, a normal externa fica à direita do sentido de percurso.
  return ccw ? [dy / l, -dx / l] : [-dy / l, dx / l];
}

/** Desloca uma polilinha (XY) lateralmente por `d` metros (positivo = à esquerda). */
export function offsetPolylineXY(pts, d) {
  const n = pts.length, out = [];
  for (let i = 0; i < n; i++) {
    const a = pts[Math.max(i - 1, 0)], b = pts[i], c = pts[Math.min(i + 1, n - 1)];
    const n1 = leftNormal(i === 0 ? b : a, i === 0 ? c : b);
    const n2 = leftNormal(i === n - 1 ? a : b, i === n - 1 ? b : c);
    let bx = n1[0] + n2[0], by = n1[1] + n2[1];
    const bl = Math.hypot(bx, by) || 1;
    bx /= bl; by /= bl;
    const cos = Math.max(bx * n1[0] + by * n1[1], 0.25);
    out.push([b[0] + bx * d / cos, b[1] + by * d / cos]);
  }
  return out;
}

function leftNormal(a, b) {
  const dx = b[0] - a[0], dy = b[1] - a[1], l = Math.hypot(dx, dy) || 1;
  return [-dy / l, dx / l];
}

// ---------- SIRGAS 2000 / UTM ----------

/** Zona UTM e código EPSG SIRGAS 2000 correspondente para um ponto. */
export function sirgasUtmFor(lat, lon) {
  const zone = Math.min(60, Math.floor((lon + 180) / 6) + 1);
  const south = lat < 0;
  // EPSG SIRGAS 2000 / UTM: 17N–22N = 31971–31976; 17S–25S = 31977–31985.
  let epsg = null;
  if (south && zone >= 17 && zone <= 25) epsg = 31960 + zone;
  if (!south && zone >= 17 && zone <= 22) epsg = 31954 + zone;
  return {
    zone, south, epsg,
    name: `SIRGAS 2000 / UTM ${zone}${south ? 'S' : 'N'}`,
    proj: `+proj=utm +zone=${zone}${south ? ' +south' : ''} +ellps=GRS80 +towgs84=0,0,0,0,0,0,0 +units=m +no_defs`,
  };
}

export function toUtm(crs, lat, lon) {
  const [e, n] = proj4('EPSG:4326', crs.proj, [lon, lat]);
  return [e, n];
}
