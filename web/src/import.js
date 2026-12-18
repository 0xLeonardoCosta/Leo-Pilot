// Importação de área/eixo/waypoints a partir de KML ou GeoJSON.
// Retorna { polygon?, polyline?, points? } em [lat, lon].

export function parseGeoFile(name, text) {
  const lower = name.toLowerCase();
  if (lower.endsWith('.kml')) return parseKml(text);
  if (lower.endsWith('.geojson') || lower.endsWith('.json')) return parseGeoJson(JSON.parse(text));
  throw new Error('Formato não suportado. Use .kml ou .geojson (KMZ: extraia o .kml antes).');
}

function parseCoords(s) {
  return s.trim().split(/\s+/).map((t) => t.split(',').map(Number)).filter((c) => c.length >= 2 && c.every(Number.isFinite)).map(([lo, la]) => [la, lo]);
}

function dropClosing(ring) {
  if (ring.length > 1) {
    const a = ring[0], b = ring[ring.length - 1];
    if (a[0] === b[0] && a[1] === b[1]) return ring.slice(0, -1);
  }
  return ring;
}

export function parseKml(text) {
  const doc = new DOMParser().parseFromString(text, 'application/xml');
  const out = {};
  const poly = doc.querySelector('Polygon outerBoundaryIs coordinates, Polygon coordinates');
  if (poly) out.polygon = dropClosing(parseCoords(poly.textContent));
  const line = doc.querySelector('LineString coordinates');
  if (line) out.polyline = parseCoords(line.textContent);
  const pts = [...doc.querySelectorAll('Point coordinates')].map((n) => parseCoords(n.textContent)[0]).filter(Boolean);
  if (pts.length) out.points = pts;
  if (!out.polygon && !out.polyline && !out.points) throw new Error('Nenhuma geometria encontrada no KML.');
  return out;
}

export function parseGeoJson(j) {
  const feats = j.type === 'FeatureCollection' ? j.features : j.type === 'Feature' ? [j] : [{ geometry: j }];
  const out = {};
  for (const f of feats) {
    const g = f.geometry;
    if (!g) continue;
    const ll = (c) => [c[1], c[0]];
    if (!out.polygon && g.type === 'Polygon') out.polygon = dropClosing(g.coordinates[0].map(ll));
    if (!out.polygon && g.type === 'MultiPolygon') out.polygon = dropClosing(g.coordinates[0][0].map(ll));
    if (!out.polyline && g.type === 'LineString') out.polyline = g.coordinates.map(ll);
    if (g.type === 'Point') (out.points ||= []).push(ll(g.coordinates));
  }
  if (!out.polygon && !out.polyline && !out.points) throw new Error('Nenhuma geometria encontrada no GeoJSON.');
  return out;
}
