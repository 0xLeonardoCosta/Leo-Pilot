import { describe, it, expect } from 'vitest';
import { DRONES } from '../src/drones.js';
import { captureGeometry, gsdCm, heightForGsd } from '../src/camera.js';
import { sirgasUtmFor, toUtm, offsetPolygonXY, polygonAreaXY } from '../src/geo.js';
import { sweepLines, bestOrientation } from '../src/planner/grid.js';
import { densifyLeg } from '../src/terrainFollow.js';
import { ElevationGrid } from '../src/terrain.js';
import { buildPlan } from '../src/mission.js';

const mini = DRONES.mini3pro;

describe('câmera', () => {
  it('bate com os números do Litchi (100 m, 12 MP, 80/70%)', () => {
    expect(gsdCm(mini, '12MP', 100)).toBeCloseTo(3.56, 2);
    const c = captureGeometry(mini, { altitude: 100, surfaceHeight: 0, frontOverlap: 80, sideOverlap: 70, resolution: '12MP' });
    expect(c.maxSpeed).toBeCloseTo(9.7, 1); // Litchi: 10,5 (2,05 s entre fotos); o app usa 2,2 s
    expect(c.photoSpacing / 2.05).toBeCloseTo(10.5, 1);
    expect(c.lineSpacing).toBeCloseTo(43.1, 0);
  });
  it('GSD ↔ altura', () => {
    expect(heightForGsd(mini, '12MP', gsdCm(mini, '12MP', 73))).toBeCloseTo(73, 6);
  });
});

describe('SIRGAS 2000', () => {
  it('Belém/Benevides → 22S (EPSG:31982)', () => {
    const c = sirgasUtmFor(-1.33, -48.39);
    expect(c.epsg).toBe(31982);
    const [e, n] = toUtm(c, -1.33, -48.39);
    expect(e).toBeGreaterThan(780000); expect(e).toBeLessThan(800000);
    expect(n).toBeGreaterThan(9850000);
  });
  it('Boa Vista → 20N (EPSG:31974)', () => expect(sirgasUtmFor(2.82, -60.67).epsg).toBe(31974));
  it('Manaus → 20S (EPSG:31980)', () => expect(sirgasUtmFor(-3.1, -60.02).epsg).toBe(31980));
});

describe('grade', () => {
  const sq = [[0, 0], [400, 0], [400, 200], [0, 200]];
  it('orientação automática segue o lado maior', () => {
    expect(bestOrientation(sq) % 180).toBe(90); // linhas leste-oeste
  });
  it('número de linhas e serpentina', () => {
    const ls = sweepLines(sq, 90, 50);
    expect(ls.length).toBe(4);
    expect(ls[0][1][0]).toBeCloseTo(ls[1][0][0], 6); // fim de uma = começo da outra no mesmo lado
  });
  it('margem aumenta a área', () => {
    expect(Math.abs(polygonAreaXY(offsetPolygonXY(sq, 10)))).toBeCloseTo(420 * 220, 0);
  });
});

describe('acompanhamento do terreno', () => {
  it('terreno plano = só os extremos', () => {
    expect(densifyLeg([0, 0], [1000, 0], () => 10, 70, 1).length).toBe(2);
  });
  it('morro gera waypoints e erro ≤ limite', () => {
    const ground = ([x]) => 20 * Math.sin(x / 150);
    const pts = densifyLeg([0, 0], [1000, 0], ground, 70, 1, 5);
    expect(pts.length).toBeGreaterThan(5);
    for (let x = 0; x <= 1000; x += 5) {
      const i = pts.findIndex((p) => p.s >= x);
      if (i <= 0) continue;
      const p0 = pts[i - 1], p1 = pts[i], r = (x - p0.s) / (p1.s - p0.s);
      expect(Math.abs(p0.alt + (p1.alt - p0.alt) * r - (ground([x]) + 70))).toBeLessThanOrEqual(1.01);
    }
  });
});

describe('grade de elevação', () => {
  it('ida e volta JSON e interpolação', () => {
    const g = new ElevationGrid({ south: -1, west: -48, dLat: 0.001, dLon: 0.001, rows: 2, cols: 2, data: [0, 10, 20, 30], source: 't' });
    expect(g.sample(-0.9995, -47.9995)).toBeCloseTo(15, 6);
    const g2 = ElevationGrid.fromJSON(JSON.parse(JSON.stringify(g)));
    expect(g2.sample(-0.9995, -47.9995)).toBeCloseTo(15, 1);
  });
});

describe('missão', () => {
  const poly = [[-1.330, -48.400], [-1.330, -48.390], [-1.338, -48.390], [-1.338, -48.400]];
  // rampa: 0 m a oeste, 40 m a leste
  const grid = new ElevationGrid({ south: -1.35, west: -48.41, dLat: 0.01, dLon: 0.03, rows: 3, cols: 2, data: [0, 40, 0, 40, 0, 40], source: 't' });
  const base = { type: 'area', settings: { altitude: 70 }, geometry: { polygon: poly, takeoff: [-1.329, -48.401] } };

  it('área: AGL constante e altitudes relativas acompanham a rampa', () => {
    const p = buildPlan(base, grid);
    expect(p.error).toBeUndefined();
    const w = p.stages[0].segments[0].waypoints;
    for (const x of w) expect(x.agl).toBeCloseTo(70, 1);
    const alts = w.map((x) => x.alt);
    expect(Math.max(...alts) - Math.min(...alts)).toBeGreaterThan(10);
    expect(p.crs.epsg).toBe(31982);
    expect(p.stats.photos).toBeGreaterThan(10);
  });
  it('passagem cruzada dividida em 2 etapas', () => {
    const p = buildPlan({ ...base, type: 'crosshatch' }, grid);
    expect(p.stages.length).toBe(2);
  });
  it('oblíquo: 5 passadas, 4 inclinadas', () => {
    const p = buildPlan({ ...base, type: 'oblique' }, grid);
    expect(p.stages.length).toBe(5);
    expect(p.stages.slice(1).every((st) => st.segments[0].gimbal === -45)).toBe(true);
  });
  it('linear e waypoint', () => {
    const lin = buildPlan({ type: 'linear', settings: { corridorWidth: 100 }, geometry: { polyline: [[-1.33, -48.40], [-1.34, -48.39]] } }, grid);
    expect(lin.stages[0].segments[0].waypoints.length).toBeGreaterThan(3);
    const wp = buildPlan({ type: 'waypoint', settings: {}, geometry: { waypoints: [{ lat: -1.33, lon: -48.40, agl: 50 }, { lat: -1.33, lon: -48.39, agl: 90 }] } }, grid);
    const w = wp.stages[0].segments[0].waypoints;
    expect(w[0].agl).toBeCloseTo(50, 1);
    expect(w[w.length - 1].agl).toBeCloseTo(90, 1);
  });
  it('modo acima da decolagem: altitude constante', () => {
    const p = buildPlan({ ...base, settings: { altitude: 70, altitudeMode: 'takeoff' } }, grid);
    for (const x of p.stages[0].segments[0].waypoints) expect(x.alt).toBe(70);
  });
});

describe('voo de frente e tempo real', () => {
  const polygon = [[-1.330, -48.400], [-1.330, -48.398], [-1.332, -48.398], [-1.332, -48.400]];
  const mk = (type, settings) => buildPlan({ type, settings: { altitude: 30, frontOverlap: 80, ...settings }, geometry: { polygon, takeoff: [-1.330, -48.400] } }, null);
  const diff = (a, b) => Math.abs(((a - b + 540) % 360) - 180);

  it.each(['area', 'crosshatch'])('%s: o nariz aponta para o próximo waypoint, mesmo em missão antiga "bloqueada"', (type) => {
    const w = mk(type, { headingMode: 'locked' }).stages[0].segments[0].waypoints;
    for (let i = 0; i < w.length - 1; i++) {
      const b = (Math.atan2(w[i + 1].lon - w[i].lon, w[i + 1].lat - w[i].lat) * 180) / Math.PI;
      expect(diff(w[i].heading, b)).toBeLessThan(2);
    }
  });
  it('oblíquo: as passadas inclinadas continuam com rumo fixo', () => {
    const obl = mk('oblique', {}).stages.flatMap((s) => s.segments).filter((g) => g.gimbal > -85);
    expect(obl.length).toBe(4);
    for (const g of obl) expect(new Set(g.waypoints.map((w) => w.heading)).size).toBe(1);
  });
  it('velocidade pedida acima do limite das fotos é limitada também no plano', () => {
    const p = mk('area', { speed: 5 });
    expect(p.capture.speed).toBeCloseTo(p.capture.maxSpeed, 5);
    expect(p.stages[0].segments[0].waypoints[0].speed).toBeCloseTo(2.9, 1);
  });
});

