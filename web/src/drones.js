// Especificações dos drones suportados.
// Mini 3 Pro: sensor 1/1.3" (9,65 × 7,24 mm), focal real 6,72 mm.
export const DRONES = {
  mini3pro: {
    id: 'mini3pro',
    name: 'DJI Mini 3 Pro',
    sensorW: 9.65, // mm (lado maior da foto)
    sensorH: 7.24, // mm
    focal: 6.72, // mm
    resolutions: {
      '12MP': { w: 4032, h: 3024, minInterval: 2.05 }, // s entre fotos (modo temporizado)
      '48MP': { w: 8064, h: 6048, minInterval: 5.0 },
    },
    maxSpeed: 15, // m/s em missão
    maxAltitude: 120, // m (limite ANAC/DECEA para operação aberta)
    gimbalPitchMin: -90,
    gimbalPitchMax: 0,
    gimbalYaw: false, // o gimbal do Mini 3 Pro não gira para os lados
    batteries: {
      standard: { name: 'Padrão (2453 mAh)', flightMin: 34 },
      plus: { name: 'Plus (3850 mAh)', flightMin: 47 },
    },
  },
};

export const DEFAULT_DRONE = 'mini3pro';
