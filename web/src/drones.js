// Drones compatíveis: os modelos com DJI Mobile SDK v5 (o mesmo do Mini 3 Pro).
//
// `products` são os nomes que o SDK informa ao app (ProductType); o app confere se o drone ligado é
// o da missão. `validated` = testado com o aparelho de verdade. Os demais são EXPERIMENTAIS: usam os
// dados de câmera publicados pelo fabricante e o app exige a Simulação de voo antes da 1ª missão.
//
// minInterval: segundos entre fotos. O app voa na velocidade que dá 2,2 s entre fotos, por
// isso nenhum modelo usa menos que isso, mesmo quando a câmera é mais rápida.
const base = { maxSpeed: 15, maxAltitude: 120, gimbalPitchMin: -90, gimbalPitchMax: 0, gimbalYaw: false, validated: false };

// Câmeras (sensor em mm, focal real em mm)
const CAM_1_1_3 = { sensorW: 9.65, sensorH: 7.24, focal: 6.72 }; // 1/1,3" · 24 mm equivalente
const CAM_4_3 = { sensorW: 17.3, sensorH: 13.0, focal: 12.29 }; // 4/3" · 24 mm equivalente
const CAM_1_2 = { sensorW: 6.4, sensorH: 4.8, focal: 4.5 }; // 1/2" · 24 mm equivalente
const R12 = { w: 4032, h: 3024, minInterval: 2.2 };
const one = (name, flightMin) => ({ standard: { name, flightMin } });

export const DRONES = {
  mini3pro: {
    ...base, ...CAM_1_1_3, id: 'mini3pro', name: 'DJI Mini 3 Pro', products: ['DJI_MINI_3_PRO'], validated: true,
    resolutions: { '12MP': { w: 4032, h: 3024, minInterval: 2.2 }, '48MP': { w: 8064, h: 6048, minInterval: 5.0 } },
    batteries: { standard: { name: 'Padrão (2453 mAh)', flightMin: 34 }, plus: { name: 'Plus (3850 mAh)', flightMin: 47 } },
  },
  mini3: {
    ...base, ...CAM_1_1_3, id: 'mini3', name: 'DJI Mini 3', products: ['DJI_MINI_3'],
    resolutions: { '12MP': { ...R12, w: 4000, h: 3000 } },
    batteries: { standard: { name: 'Padrão (2453 mAh)', flightMin: 38 }, plus: { name: 'Plus (3850 mAh)', flightMin: 51 } },
  },
  mini4pro: {
    ...base, ...CAM_1_1_3, id: 'mini4pro', name: 'DJI Mini 4 Pro', products: ['DJI_MINI_4_PRO'],
    resolutions: { '12MP': R12, '48MP': { w: 8064, h: 6048, minInterval: 5.0 } },
    batteries: { standard: { name: 'Padrão (2590 mAh)', flightMin: 34 }, plus: { name: 'Plus (3850 mAh)', flightMin: 45 } },
  },
  mavic3e: {
    ...base, ...CAM_4_3, id: 'mavic3e', name: 'DJI Mavic 3 Enterprise / Multiespectral (3E, 3M)', products: ['DJI_MAVIC_3_ENTERPRISE_SERIES'],
    resolutions: { '20MP': { w: 5280, h: 3956, minInterval: 2.2 } }, batteries: one('Padrão', 43),
  },
  mavic3t: {
    ...base, ...CAM_1_2, id: 'mavic3t', name: 'DJI Mavic 3 Thermal (3T), câmera grande-angular', products: ['DJI_MAVIC_3_ENTERPRISE_SERIES'],
    resolutions: { '12MP': { ...R12, w: 4000, h: 3000 } }, batteries: one('Padrão', 43),
  },
  matrice4e: {
    ...base, ...CAM_4_3, id: 'matrice4e', name: 'DJI Matrice 4E / 4D, câmera grande-angular', products: ['DJI_MATRICE_4_SERIES', 'DJI_MATRICE_4D_SERIES'],
    resolutions: { '20MP': { w: 5280, h: 3956, minInterval: 2.2 } }, batteries: one('Padrão', 45),
  },
  matrice4t: {
    ...base, ...CAM_1_1_3, id: 'matrice4t', name: 'DJI Matrice 4T / 4TD, câmera grande-angular', products: ['DJI_MATRICE_4_SERIES', 'DJI_MATRICE_4D_SERIES'],
    resolutions: { '12MP': R12 }, batteries: one('Padrão', 45),
  },
  m30: {
    ...base, ...CAM_1_2, id: 'm30', name: 'DJI Matrice 30 / 30T, câmera grande-angular', products: ['M30_SERIES'],
    resolutions: { '12MP': { ...R12, w: 4000, h: 3000 } }, batteries: one('TB30', 38),
  },
  m300_h20: {
    ...base, sensorW: 6.17, sensorH: 4.55, focal: 4.5, id: 'm300_h20', name: 'DJI Matrice 300 / 350 com Zenmuse H20 / H20T', products: ['M300_RTK', 'M350_RTK'],
    resolutions: { '12MP': { ...R12, w: 4056, h: 3040 } }, batteries: one('TB60 / TB65', 40),
  },
  m300_p1: {
    ...base, sensorW: 35.9, sensorH: 24.0, focal: 35, id: 'm300_p1', name: 'DJI Matrice 300 / 350 / 400 com Zenmuse P1 (35 mm)', products: ['M300_RTK', 'M350_RTK', 'DJI_MATRICE_400'],
    resolutions: { '45MP': { w: 8192, h: 5460, minInterval: 2.2 } }, batteries: one('TB60 / TB65 / TB100', 40),
  },
};

// Tempo de voo real em missão ÷ tempo de catálogo. Medido no Mini 3 Pro em 3 voos: 21 a 25 min por
// bateria cheia, contra 34 de catálogo.
export const REAL_ENDURANCE = 0.65;

export const DEFAULT_DRONE = 'mini3pro';
export const droneFor = (id) => DRONES[id] || DRONES[DEFAULT_DRONE];

/** Resolução válida para o drone (ao trocar de modelo, a anterior pode não existir). */
export const validResolution = (drone, res) => (drone.resolutions[res] ? res : Object.keys(drone.resolutions)[0]);
