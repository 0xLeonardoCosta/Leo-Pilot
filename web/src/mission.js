// Montagem da missão: transforma a geometria + configurações em etapas, segmentos e waypoints
// com altitude acompanhando o terreno.
import { droneFor, validResolution, REAL_ENDURANCE } from './drones.js';
import { captureGeometry } from './camera.js';
import { frameFor, offsetPolygonXY, offsetPolylineXY, polygonAreaM2, sirgasUtmFor, distanceM, bearingDeg } from './geo.js';
import { sweepLines, bestOrientation, bestEntry } from './planner/grid.js';
import { densifyLeg } from './terrainFollow.js';

export const MISSION_TYPES = {
  area: { name: 'Mapeamento de área', icon: '▦' },
  crosshatch: { name: 'Passagem cruzada', icon: '▩' },
  oblique: { name: 'Smart oblíquo', icon: '◈' },
  linear: { name: 'Mapeamento linear', icon: '≋' },
  waypoint: { name: 'Waypoint', icon: '⟟' },
};

export const DEFAULT_SETTINGS = {
  droneModel: 'mini3pro',
  altitudeMode: 'agl', // 'agl' = acima do solo | 'takeoff' = acima do ponto de decolagem
  altitude: 70,
  terrainThreshold: 1,
  captureMode: 'photo', // 'photo' | 'video' | 'manual'
  resolution: '12MP',
  photoTrigger: 'auto', // 'auto' (por tempo) | 'distance' | 'stop' (para e fotografa)
  speed: null, // null = máximo possível para as fotos
  finalAction: 'rth', // 'rth' | 'hover' | 'land' | 'first'
  orientation: null, // null = automático (menos linhas)
  entry: 'auto', // 'auto' | 0..3
  surfaceHeight: 0,
  frontOverlap: 80,
  sideOverlap: 70,
  gridMargin: 0,
  trajectory: 'straight', // 'straight' | 'curved'
  headingMode: 'follow', // o drone aponta o nariz para onde voa
  gimbalPitch: -90,
  splitStages: true, // passagem cruzada / oblíquo: cada passada vira uma etapa
  obliquePitch: -45,
  corridorWidth: 60,
  battery: 'standard',
  batteryReservePct: 30,
  terrainSource: 'terrarium', // relevo aberto (AWS Terrain Tiles)
};

const TURN_PENALTY_S = 10; // fim de cada linha: duas paradas e dois giros de 90° (o drone voa de frente)
const CLIMB_SPEED = 5, DESCENT_SPEED = 3, TRANSIT_SPEED = 10;

/**
 * @param m missão { type, name, settings, geometry: { polygon?, polyline?, waypoints?, takeoff? } }
 * @param grid ElevationGrid (ou null: terreno plano a 0 m)
 */
export function buildPlan(m, grid) {
  const s = { ...DEFAULT_SETTINGS, ...m.settings };
  const drone = droneFor(s.droneModel);
  s.droneModel = drone.id;
  s.resolution = validResolution(drone, s.resolution);
  if (!drone.batteries[s.battery]) s.battery = 'standard';
  s.headingMode = 'follow'; // missões antigas podiam ter 'locked'
  s.terrainSource = 'terrarium'; // única fonte (missões antigas podiam ter 'google')
  const g = m.geometry || {};
  const shapePts = (m.type === 'linear' ? g.polyline : m.type === 'waypoint' ? (g.waypoints || []).map((w) => [w.lat, w.lon]) : g.polygon) || [];
  const minPts = m.type === 'linear' || m.type === 'waypoint' ? 2 : 3;
  if (shapePts.length < minPts) return { error: m.type === 'linear' ? 'Desenhe o eixo do corredor no mapa (pelo menos 2 pontos).' : m.type === 'waypoint' ? 'Adicione pelo menos 2 waypoints no mapa.' : 'Desenhe a área no mapa (pelo menos 3 pontos).' };

  const frame = frameFor(shapePts);
  const takeoff = g.takeoff || shapePts[0];
  const groundAtLL = (ll) => (grid ? grid.sample(ll[0], ll[1]) : 0);
  const groundAtXY = (xy) => groundAtLL(frame.toLL(xy));
  const refGround = groundAtLL(takeoff);
  const cap = captureGeometry(drone, s);
  const photosOn = s.captureMode === 'photo';
  // o app não passa da velocidade que garante a sobreposição; o plano usa a mesma, para o tempo bater
  const speedLimit = photosOn ? Math.max(1, Math.min(drone.maxSpeed, cap.maxSpeed)) : drone.maxSpeed;
  const speed = s.speed ? Math.min(s.speed, speedLimit) : Math.max(1, cap.maxSpeed);
  const threshold = s.altitudeMode === 'agl' ? s.terrainThreshold : 0;

  const stages = [];
  let gridOrientation = null;
  const mkSegment = (name, legs, opts) => buildSegment(name, legs, { ...opts, frame, groundAtXY, refGround, s, speed, threshold, cap, photosOn });

  if (m.type === 'area' || m.type === 'crosshatch' || m.type === 'oblique') {
    let polyXY = g.polygon.map(frame.toXY);
    polyXY = offsetPolygonXY(polyXY, s.gridMargin);
    const orientation = s.orientation ?? bestOrientation(polyXY);
    gridOrientation = orientation;
    const refXY = frame.toXY(takeoff);
    const entryFor = (poly, o) => (s.entry === 'auto' ? bestEntry(poly, o, cap.lineSpacing, refXY) : Number(s.entry));
    const gridLegs = (poly, o) => linesToLegs(sweepLines(poly, o, cap.lineSpacing, entryFor(poly, o)));

    if (m.type === 'area') {
      stages.push({ name: 'Etapa 1', segments: [mkSegment('Grade', gridLegs(polyXY, orientation), { heading: orientation, gimbal: s.gimbalPitch })] });
    } else if (m.type === 'crosshatch') {
      const o2 = (orientation + 90) % 360;
      const seg1 = mkSegment(`Passada 1 (${Math.round(orientation)}°)`, gridLegs(polyXY, orientation), { heading: orientation, gimbal: s.gimbalPitch });
      const seg2 = mkSegment(`Passada 2 (${Math.round(o2)}°)`, gridLegs(polyXY, o2), { heading: o2, gimbal: s.gimbalPitch });
      if (s.splitStages) stages.push({ name: 'Etapa 1', segments: [seg1] }, { name: 'Etapa 2', segments: [seg2] });
      else stages.push({ name: 'Etapa 1', segments: [seg1, seg2] });
    } else {
      // Smart oblíquo emulado: 1 passada nadir + 4 passadas com a câmera inclinada, cada uma
      // olhando para uma direção. O Mini 3 Pro não gira o gimbal, então o drone gira o corpo.
      const segs = [mkSegment('Nadir', gridLegs(polyXY, orientation), { heading: orientation, gimbal: -90 })];
      const pitch = Math.min(-20, Math.max(-80, s.obliquePitch));
      const reach = cap.height / Math.tan((-pitch * Math.PI) / 180); // distância horizontal até o centro da foto
      const polyOb = offsetPolygonXY(polyXY, reach);
      const dirs = ['Norte da grade', 'Leste da grade', 'Sul da grade', 'Oeste da grade'];
      for (let k = 0; k < 4; k++) {
        const look = (orientation + 90 * k) % 360;
        const lineO = (look + 90) % 360; // voa de lado, câmera olhando para `look`
        segs.push(mkSegment(`Oblíqua ${k + 1} — ${dirs[k]} (${Math.round(look)}°)`, gridLegs(polyOb, lineO), { heading: look, gimbal: pitch, forceLocked: true }));
      }
      if (s.splitStages) segs.forEach((sg, i) => stages.push({ name: `Etapa ${i + 1}`, segments: [sg] }));
      else stages.push({ name: 'Etapa 1', segments: segs });
    }
  } else if (m.type === 'linear') {
    const axis = g.polyline.map(frame.toXY);
    const n = Math.max(1, Math.ceil(s.corridorWidth / cap.lineSpacing - 1e-9));
    const legs = [];
    for (let k = 0; k < n; k++) {
      const off = (k - (n - 1) / 2) * cap.lineSpacing;
      let line = offsetPolylineXY(axis, off);
      if (k % 2 === 1) line = line.slice().reverse();
      if (k > 0) legs.push({ a: legs[legs.length - 1].b, b: line[0], photo: false, turn: true });
      for (let i = 1; i < line.length; i++) legs.push({ a: line[i - 1], b: line[i], photo: true });
    }
    stages.push({ name: 'Etapa 1', segments: [mkSegment('Corredor', legs, { heading: null, gimbal: s.gimbalPitch })] });
  } else if (m.type === 'waypoint') {
    const wps = g.waypoints;
    const legs = [];
    for (let i = 1; i < wps.length; i++) {
      legs.push({ a: frame.toXY([wps[i - 1].lat, wps[i - 1].lon]), b: frame.toXY([wps[i].lat, wps[i].lon]), photo: true, aglA: wps[i - 1].agl ?? s.altitude, aglB: wps[i].agl ?? s.altitude, userA: i - 1, userB: i });
    }
    stages.push({ name: 'Etapa 1', segments: [mkSegment('Rota', legs, { heading: null, gimbal: s.gimbalPitch, userWaypoints: wps })] });
  }

  // Estatísticas
  const allWps = stages.flatMap((st) => st.segments.flatMap((sg) => sg.waypoints));
  let flightDist = 0, flightTime = 0, photos = 0, maxGround = -Infinity, minGround = Infinity, maxAlt = -Infinity;
  for (const st of stages) for (const sg of st.segments) {
    flightDist += sg.stats.distance; flightTime += sg.stats.time; photos += sg.stats.photos;
  }
  for (const w of allWps) { maxGround = Math.max(maxGround, w.ground); minGround = Math.min(minGround, w.ground); maxAlt = Math.max(maxAlt, w.alt); }
  // Transporte decolagem → início de cada etapa → volta (cada etapa pode ser uma bateria)
  let transit = 0, transitTime = 0;
  for (const st of stages) {
    const w = st.segments.flatMap((sg) => sg.waypoints);
    if (!w.length) continue;
    const d1 = distanceM(takeoff, [w[0].lat, w[0].lon]), d2 = distanceM([w[w.length - 1].lat, w[w.length - 1].lon], takeoff);
    transit += d1 + d2;
    transitTime += (d1 + d2) / TRANSIT_SPEED + Math.max(0, w[0].alt) / CLIMB_SPEED + Math.max(0, w[w.length - 1].alt) / DESCENT_SPEED;
  }
  const area = m.type === 'linear' ? s.corridorWidth * g.polyline.reduce((acc, p, i) => (i ? acc + distanceM(g.polyline[i - 1], p) : 0), 0) : m.type === 'waypoint' ? 0 : polygonAreaM2(g.polygon);
  const battery = drone.batteries[s.battery];
  const usableMin = battery.flightMin * REAL_ENDURANCE * (1 - s.batteryReservePct / 100);
  const totalTime = flightTime + transitTime;
  const crs = sirgasUtmFor(frame.lat0, frame.lon0);

  return {
    settings: s,
    orientation: gridOrientation,
    capture: { ...cap, speed, interval: cap.photoSpacing / speed },
    // o app usa isto para a realidade aumentada, a sobreposição real e conferir o drone ligado
    drone: { id: drone.id, name: drone.name, products: drone.products, validated: drone.validated, sensorW: drone.sensorW, sensorH: drone.sensorH, focal: drone.focal },
    refTakeoff: { lat: takeoff[0], lon: takeoff[1], ground: refGround },
    crs: { name: crs.name, epsg: crs.epsg, zone: crs.zone, south: crs.south },
    stages,
    safety: {
      maxGround, minGround,
      // altitude de retorno sugerida acima do ponto de decolagem planejado; o app recalcula no campo
      rthAltitudeRef: Math.ceil(Math.max(maxAlt, maxGround - refGround + s.altitude) + 10),
      maxAltitudeRef: maxAlt,
      limitExceeded: allWps.some((w) => w.agl > drone.maxAltitude + 0.5),
    },
    stats: {
      time: totalTime,
      flightTime,
      distance: flightDist + transit,
      area,
      waypoints: allWps.length,
      photos: photosOn ? Math.round(photos) : 0,
      batteries: Math.max(1, Math.ceil(totalTime / 60 / usableMin)),
      usableMinPerBattery: usableMin,
    },
  };
}

function linesToLegs(lines) {
  const legs = [];
  lines.forEach(([a, b], i) => {
    if (i > 0) legs.push({ a: lines[i - 1][1], b: a, photo: false, turn: true });
    legs.push({ a, b, photo: true });
  });
  return legs;
}

function buildSegment(name, legs, o) {
  const { frame, groundAtXY, refGround, s, speed, threshold, cap, photosOn } = o;
  const locked = o.forceLocked; // só as passadas inclinadas do oblíquo; no resto o drone voa de frente
  const wps = [];
  let dist = 0, time = 0, photoDist = 0;
  const push = (xy, ground, agl, kind, extra = {}) => {
    const [lat, lon] = frame.toLL(xy);
    const alt = s.altitudeMode === 'agl' ? ground + agl - refGround : agl;
    wps.push({ lat, lon, ground: round2(ground), agl: round2(s.altitudeMode === 'agl' ? agl : alt + refGround - ground), alt: round2(alt), kind, gimbal: o.gimbal, speed, photo: false, ...extra });
  };
  legs.forEach((leg, i) => {
    const aglA = leg.aglA ?? s.altitude, aglB = leg.aglB ?? s.altitude;
    // altura variável (waypoints livres): interpola a AGL ao longo do trecho
    const pts = densifyLeg(leg.a, leg.b, (xy) => groundAtXY(xy), aglA, threshold, 10);
    if (aglA !== aglB && threshold > 0) {
      const dense = densifyLeg(leg.a, leg.b, (xy) => groundAtXY(xy) + (aglB - aglA) * (Math.hypot(xy[0] - leg.a[0], xy[1] - leg.a[1]) / (Math.hypot(leg.b[0] - leg.a[0], leg.b[1] - leg.a[1]) || 1)), aglA, threshold, 10);
      pts.splice(0, pts.length, ...dense.map((p) => ({ ...p, ground: groundAtXY(p.xy) })));
    }
    const legLen = Math.hypot(leg.b[0] - leg.a[0], leg.b[1] - leg.a[1]);
    pts.forEach((p, k) => {
      if (k === 0 && wps.length) {
        // primeiro ponto do trecho = último do anterior: só atualiza o flag de foto
        wps[wps.length - 1].photo = photosOn && leg.photo;
        return;
      }
      const isEnd = k === pts.length - 1;
      const agl = aglA + (aglB - aglA) * p.t;
      const kind = k === 0 ? 'start' : isEnd ? (leg.turn ? 'line-start' : 'line-end') : 'terrain';
      const extra = {};
      if (o.userWaypoints) {
        const u = isEnd ? o.userWaypoints[leg.userB] : k === 0 ? o.userWaypoints[leg.userA] : null;
        if (u) { extra.kind = 'user'; extra.actions = u.actions || []; if (u.gimbal != null) extra.gimbal = u.gimbal; if (u.heading != null) extra.headingUser = u.heading; }
      }
      push(p.xy, p.ground, agl, kind, extra);
      if (!isEnd) wps[wps.length - 1].photo = photosOn && leg.photo;
    });
    dist += legLen;
    time += legLen / speed;
    if (leg.photo) photoDist += legLen;
    if (leg.turn) time += TURN_PENALTY_S;
    // tempo de subida/descida acima do horizontal (aproximação)
    for (let k = 1; k < pts.length; k++) {
      const dz = (pts[k].ground - pts[k - 1].ground);
      const dh = Math.hypot(pts[k].xy[0] - pts[k - 1].xy[0], pts[k].xy[1] - pts[k - 1].xy[1]);
      time += Math.max(0, Math.abs(dz) / (dz > 0 ? CLIMB_SPEED : DESCENT_SPEED) - dh / speed);
    }
  });
  // Rumo do drone em cada waypoint
  for (let i = 0; i < wps.length; i++) {
    if (wps[i].headingUser != null) { wps[i].heading = wps[i].headingUser; delete wps[i].headingUser; continue; }
    if (locked && o.heading != null) wps[i].heading = round2(o.heading);
    else {
      const j = Math.min(i + 1, wps.length - 1), k0 = j === i ? i - 1 : i;
      wps[i].heading = round2(bearingDeg([wps[k0].lat, wps[k0].lon], [wps[j].lat, wps[j].lon]));
    }
  }
  if (s.trajectory === 'curved') wps.forEach((w) => { w.curve = w.kind === 'terrain' ? 0 : Math.min(cap.lineSpacing / 2, 20); });
  const photos = photosOn ? photoDist / cap.photoSpacing + legs.filter((l) => l.photo).length : 0;
  if (photosOn && s.photoTrigger === 'stop') time += photos * 2.5;
  return {
    name,
    heading: o.heading,
    gimbal: o.gimbal,
    photo: photosOn ? { trigger: s.photoTrigger, distance: round2(cap.photoSpacing), interval: round2(cap.photoSpacing / speed), resolution: s.resolution } : null,
    waypoints: wps,
    stats: { distance: dist, time, photos },
  };
}

const round2 = (x) => Math.round(x * 100) / 100;
