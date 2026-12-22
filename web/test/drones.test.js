import { describe, it, expect } from 'vitest';
import { DRONES, droneFor, validResolution } from '../src/drones.js';
import { buildPlan } from '../src/mission.js';

const polygon = [[-1.330, -48.400], [-1.330, -48.398], [-1.332, -48.398], [-1.332, -48.400]];
const area = (settings) => ({ type: 'area', settings: { altitude: 60, ...settings }, geometry: { polygon, takeoff: [-1.330, -48.400] } });

describe('perfis de drone', () => {
  it.each(Object.values(DRONES))('$name: proporção do sensor bate com a da foto e gera plano', (d) => {
    for (const r of Object.values(d.resolutions)) expect(Math.abs(d.sensorW / d.sensorH - r.w / r.h)).toBeLessThan(0.03);
    expect(d.products.length).toBeGreaterThan(0);
    const p = buildPlan(area({ droneModel: d.id }), null);
    expect(p.error).toBeUndefined();
    expect(p.stats.photos).toBeGreaterThan(0);
    expect(p.drone.id).toBe(d.id);
    // nunca planeja fotos mais rápidas que o app consegue disparar
    expect(p.capture.photoSpacing / p.capture.speed).toBeGreaterThanOrEqual(2.04);
  });
  it('só o Mini 3 Pro está marcado como testado', () => {
    expect(Object.values(DRONES).filter((d) => d.validated).map((d) => d.id)).toEqual(['mini3pro']);
  });
  it('modelo desconhecido e resolução inexistente caem num valor válido', () => {
    expect(droneFor('xyz').id).toBe('mini3pro');
    expect(validResolution(DRONES.mavic3e, '12MP')).toBe('20MP');
    expect(buildPlan(area({ droneModel: 'mavic3e', resolution: '48MP' }), null).settings.resolution).toBe('20MP');
  });
  it('missão antiga com terreno do Google passa a usar o relevo aberto', () => {
    expect(buildPlan(area({ terrainSource: 'google' }), null).settings.terrainSource).toBe('terrarium');
  });
});
