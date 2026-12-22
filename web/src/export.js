// Exportação: missão Leo Pilot (JSON lido pelo app), KML, GeoJSON e CSV em SIRGAS 2000 / UTM.
import { sirgasUtmFor, toUtm } from './geo.js';
import { isNative, native } from './drive.js';

export const FORMAT = 'leo-pilot-mission';
export const FORMAT_VERSION = 1;

/** Documento completo da missão, com o plano e a grade de terreno para o app usar offline. */
export function missionDocument(mission, plan, grid) {
  return {
    format: FORMAT,
    version: FORMAT_VERSION,
    id: mission.id,
    name: mission.name,
    type: mission.type,
    createdAt: mission.createdAt,
    updatedAt: mission.updatedAt,
    settings: plan.settings,
    geometry: mission.geometry,
    plan: {
      crs: plan.crs,
      refTakeoff: plan.refTakeoff,
      capture: plan.capture,
      drone: plan.drone,
      safety: plan.safety,
      stats: plan.stats,
      stages: plan.stages,
    },
    terrain: grid ? grid.toJSON() : null,
    // histórico enviado pelo app (trocas de bateria, pausas); preservado nas edições do site
    flightLog: mission.flightLog || [],
  };
}

const allWaypoints = (plan) => plan.stages.flatMap((st, si) => st.segments.flatMap((sg, gi) => sg.waypoints.map((w) => ({ ...w, stage: si + 1, segment: gi + 1, segName: sg.name }))));

export function geojson(mission, plan) {
  const features = [];
  const g = mission.geometry;
  if (g.polygon?.length) features.push({ type: 'Feature', properties: { role: 'area', name: mission.name }, geometry: { type: 'Polygon', coordinates: [[...g.polygon, g.polygon[0]].map(([la, lo]) => [lo, la])] } });
  if (g.polyline?.length) features.push({ type: 'Feature', properties: { role: 'axis' }, geometry: { type: 'LineString', coordinates: g.polyline.map(([la, lo]) => [lo, la]) } });
  plan.stages.forEach((st, si) => st.segments.forEach((sg) => {
    features.push({ type: 'Feature', properties: { role: 'route', stage: si + 1, segment: sg.name }, geometry: { type: 'LineString', coordinates: sg.waypoints.map((w) => [w.lon, w.lat, w.alt]) } });
  }));
  allWaypoints(plan).forEach((w, i) => features.push({ type: 'Feature', properties: { role: 'waypoint', index: i + 1, stage: w.stage, kind: w.kind, ground: w.ground, agl: w.agl, alt_rel: w.alt, heading: w.heading, gimbal: w.gimbal }, geometry: { type: 'Point', coordinates: [w.lon, w.lat, w.alt] } }));
  return { type: 'FeatureCollection', name: mission.name, features };
}

export function kml(mission, plan) {
  const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;');
  const g = mission.geometry;
  let body = '';
  if (g.polygon?.length) {
    body += `<Placemark><name>Área</name><styleUrl>#area</styleUrl><Polygon><outerBoundaryIs><LinearRing><coordinates>${[...g.polygon, g.polygon[0]].map(([la, lo]) => `${lo},${la},0`).join(' ')}</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>`;
  }
  plan.stages.forEach((st, si) => st.segments.forEach((sg) => {
    // altitude absoluta (acima do nível do mar) = solo + AGL
    body += `<Placemark><name>${esc(st.name)} — ${esc(sg.name)}</name><styleUrl>#route</styleUrl><LineString><altitudeMode>absolute</altitudeMode><coordinates>${sg.waypoints.map((w) => `${w.lon},${w.lat},${(w.ground + w.agl).toFixed(1)}`).join(' ')}</coordinates></LineString></Placemark>`;
  }));
  return `<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>${esc(mission.name)}</name>
<Style id="area"><LineStyle><color>ffff5555</color><width>2</width></LineStyle><PolyStyle><color>40ff5555</color></PolyStyle></Style>
<Style id="route"><LineStyle><color>ff00ffff</color><width>2</width></LineStyle></Style>
${body}</Document></kml>`;
}

/** Waypoints em SIRGAS 2000 / UTM (zona detectada automaticamente). */
export function utmCsv(plan) {
  const lat0 = plan.refTakeoff.lat, lon0 = plan.refTakeoff.lon;
  const crs = sirgasUtmFor(lat0, lon0);
  const rows = [`# ${crs.name} (EPSG:${crs.epsg ?? '?'}) — altitudes ortométricas (geoide EGM96)`, 'id,etapa,segmento,tipo,E,N,solo_m,altura_solo_m,alt_voo_m,alt_rel_decolagem_m,rumo,gimbal'];
  allWaypoints(plan).forEach((w, i) => {
    const [e, n] = toUtm(crs, w.lat, w.lon);
    rows.push([i + 1, w.stage, `"${w.segName}"`, w.kind, e.toFixed(3), n.toFixed(3), w.ground.toFixed(2), w.agl.toFixed(2), (w.ground + w.agl).toFixed(2), w.alt.toFixed(2), w.heading, w.gimbal].join(','));
  });
  return rows.join('\n');
}

export function download(filename, text, mime = 'text/plain') {
  // no app: salva em Downloads do celular (o WebView não baixa blobs)
  if (isNative) return native('saveFile', filename, text, mime);
  const blob = new Blob([text], { type: `${mime};charset=utf-8` });
  const a = Object.assign(document.createElement('a'), { href: URL.createObjectURL(blob), download: filename });
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}

export const safeName = (s) => (s || 'missao').normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/[^\w.-]+/g, '_').slice(0, 80);
