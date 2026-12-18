// Modelo de elevação: baixa o terreno da área da missão para uma grade regular (lat/lon)
// que é usada no planejamento e embutida no arquivo da missão (para o app usar offline).
//
// Fontes:
//  - 'terrarium': AWS Terrain Tiles (aberto, sem chave). No Brasil é o SRTM 30 m.
//  - 'google':    Google Maps Elevation (precisa de chave com a Maps JavaScript API ativa).
// Altitudes são ortométricas (acima do nível médio do mar, geoide EGM96).

const DEG = Math.PI / 180;

export class ElevationGrid {
  /** south/west = canto SW; dLat/dLon = passo em graus; data em metros (linha 0 = sul). */
  constructor({ south, west, dLat, dLon, rows, cols, data, source }) {
    Object.assign(this, { south, west, dLat, dLon, rows, cols, source });
    this.data = data instanceof Float32Array ? data : Float32Array.from(data);
  }

  contains(lat, lon) {
    const r = (lat - this.south) / this.dLat, c = (lon - this.west) / this.dLon;
    return r >= 0 && c >= 0 && r <= this.rows - 1 && c <= this.cols - 1;
  }

  /** Elevação por interpolação bilinear. Fora da grade usa a borda mais próxima. */
  sample(lat, lon) {
    let r = (lat - this.south) / this.dLat, c = (lon - this.west) / this.dLon;
    r = Math.min(Math.max(r, 0), this.rows - 1);
    c = Math.min(Math.max(c, 0), this.cols - 1);
    const r0 = Math.min(Math.floor(r), this.rows - 2), c0 = Math.min(Math.floor(c), this.cols - 2);
    const fr = r - r0, fc = c - c0;
    const g = (i, j) => this.data[i * this.cols + j];
    if (this.rows < 2 || this.cols < 2) return this.data[0];
    return (
      g(r0, c0) * (1 - fr) * (1 - fc) + g(r0, c0 + 1) * (1 - fr) * fc +
      g(r0 + 1, c0) * fr * (1 - fc) + g(r0 + 1, c0 + 1) * fr * fc
    );
  }

  /** Serialização compacta: Int16 em decímetros, base64. */
  toJSON() {
    const q = new Int16Array(this.data.length);
    for (let i = 0; i < q.length; i++) q[i] = Math.round(this.data[i] * 10);
    return {
      source: this.source, south: this.south, west: this.west, dLat: this.dLat, dLon: this.dLon,
      rows: this.rows, cols: this.cols, encoding: 'int16-dm-base64-le', data: bytesToB64(new Uint8Array(q.buffer)),
    };
  }

  static fromJSON(j) {
    const bytes = b64ToBytes(j.data);
    const q = new Int16Array(bytes.buffer, bytes.byteOffset, bytes.byteLength / 2);
    const data = new Float32Array(q.length);
    for (let i = 0; i < q.length; i++) data[i] = q[i] / 10;
    return new ElevationGrid({ ...j, data });
  }
}

function bytesToB64(u8) {
  let s = '';
  for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000));
  return btoa(s);
}
function b64ToBytes(b64) {
  const s = atob(b64), u8 = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) u8[i] = s.charCodeAt(i);
  return u8;
}

/** Caixa (lat/lon) dos pontos com folga em metros. */
export function bboxOf(points, bufferM = 0) {
  let s = 90, n = -90, w = 180, e = -180;
  for (const [la, lo] of points) { s = Math.min(s, la); n = Math.max(n, la); w = Math.min(w, lo); e = Math.max(e, lo); }
  const dLat = bufferM / 111320, dLon = bufferM / (111320 * Math.cos(((s + n) / 2) * DEG));
  return { south: s - dLat, north: n + dLat, west: w - dLon, east: e + dLon };
}

function gridShape(bbox, stepM) {
  const latMid = (bbox.south + bbox.north) / 2;
  const dLat = stepM / 111320, dLon = stepM / (111320 * Math.cos(latMid * DEG));
  const rows = Math.max(2, Math.ceil((bbox.north - bbox.south) / dLat) + 1);
  const cols = Math.max(2, Math.ceil((bbox.east - bbox.west) / dLon) + 1);
  return { south: bbox.south, west: bbox.west, dLat, dLon, rows, cols };
}

// ---------- Fonte: AWS Terrain Tiles (Terrarium) ----------

const TERRARIUM = 'https://s3.amazonaws.com/elevation-tiles-prod/terrarium';
const tileCache = new Map();

function lonToTileX(lon, z) { return ((lon + 180) / 360) * 2 ** z; }
function latToTileY(lat, z) {
  const r = lat * DEG;
  return ((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2) * 2 ** z;
}

async function loadTerrariumTile(z, x, y) {
  const key = `${z}/${x}/${y}`;
  if (!tileCache.has(key)) {
    tileCache.set(key, (async () => {
      const res = await fetch(`${TERRARIUM}/${key}.png`);
      if (!res.ok) throw new Error(`Falha ao baixar terreno ${key}: HTTP ${res.status}`);
      const bmp = await createImageBitmap(await res.blob());
      const cv = typeof OffscreenCanvas !== 'undefined' ? new OffscreenCanvas(256, 256) : Object.assign(document.createElement('canvas'), { width: 256, height: 256 });
      const ctx = cv.getContext('2d', { willReadFrequently: true });
      ctx.drawImage(bmp, 0, 0);
      const px = ctx.getImageData(0, 0, 256, 256).data;
      const elev = new Float32Array(256 * 256);
      for (let i = 0; i < elev.length; i++) elev[i] = px[i * 4] * 256 + px[i * 4 + 1] + px[i * 4 + 2] / 256 - 32768;
      return elev;
    })());
  }
  return tileCache.get(key);
}

export async function terrariumGrid(bbox, { stepM = 15, zoom = 14, onProgress } = {}) {
  const shape = gridShape(bbox, stepM);
  const x0 = Math.floor(lonToTileX(bbox.west, zoom)), x1 = Math.floor(lonToTileX(bbox.east, zoom));
  const y0 = Math.floor(latToTileY(bbox.north, zoom)), y1 = Math.floor(latToTileY(bbox.south, zoom));
  const tiles = new Map();
  const jobs = [];
  for (let x = x0; x <= x1; x++) for (let y = y0; y <= y1; y++) jobs.push([x, y]);
  let done = 0;
  await Promise.all(jobs.map(async ([x, y]) => {
    tiles.set(`${x}/${y}`, await loadTerrariumTile(zoom, x, y));
    onProgress?.(++done / jobs.length);
  }));
  const px = (x, y) => {
    // pixel global (inteiro), limitado aos tiles baixados
    const tx = Math.min(Math.max(Math.floor(x / 256), x0), x1), ty = Math.min(Math.max(Math.floor(y / 256), y0), y1);
    const lx = Math.min(Math.max(x - tx * 256, 0), 255), ly = Math.min(Math.max(y - ty * 256, 0), 255);
    return tiles.get(`${tx}/${ty}`)[ly * 256 + lx];
  };
  const data = new Float32Array(shape.rows * shape.cols);
  for (let r = 0; r < shape.rows; r++) {
    const lat = shape.south + r * shape.dLat;
    const gy = latToTileY(lat, zoom) * 256 - 0.5;
    for (let c = 0; c < shape.cols; c++) {
      const lon = shape.west + c * shape.dLon;
      const gx = lonToTileX(lon, zoom) * 256 - 0.5;
      const ix = Math.floor(gx), iy = Math.floor(gy), fx = gx - ix, fy = gy - iy;
      data[r * shape.cols + c] =
        px(ix, iy) * (1 - fx) * (1 - fy) + px(ix + 1, iy) * fx * (1 - fy) +
        px(ix, iy + 1) * (1 - fx) * fy + px(ix + 1, iy + 1) * fx * fy;
    }
  }
  return new ElevationGrid({ ...shape, data, source: 'terrarium' });
}

// ---------- Fonte: Google Maps Elevation (via Maps JavaScript API) ----------

export async function googleGrid(bbox, elevationService, { stepM = 30, onProgress } = {}) {
  const shape = gridShape(bbox, stepM);
  const locs = [];
  for (let r = 0; r < shape.rows; r++) for (let c = 0; c < shape.cols; c++) {
    locs.push({ lat: shape.south + r * shape.dLat, lng: shape.west + c * shape.dLon });
  }
  if (locs.length > 40000) throw new Error('Área grande demais para a elevação do Google (limite de 40 mil pontos). Use a fonte aberta.');
  const data = new Float32Array(locs.length);
  const BATCH = 512;
  for (let i = 0; i < locs.length; i += BATCH) {
    const { results } = await elevationService.getElevationForLocations({ locations: locs.slice(i, i + BATCH) });
    results.forEach((r, k) => { data[i + k] = r.elevation; });
    onProgress?.(Math.min(1, (i + BATCH) / locs.length));
  }
  return new ElevationGrid({ ...shape, data, source: 'google' });
}
