// Cálculos fotogramétricos: GSD, pegada da foto, espaçamentos e velocidade.
//
// Convenção: a foto é tirada com o lado maior (sensorW) perpendicular à linha de voo,
// como no Litchi. Assim a pegada ao longo da linha usa sensorH.

/** GSD em cm/pixel para uma altura acima da superfície fotografada. */
export function gsdCm(drone, res, heightM) {
  const r = drone.resolutions[res];
  return (drone.sensorW * heightM * 100) / (drone.focal * r.w);
}

/** Altura (m) que produz um GSD (cm/px). */
export function heightForGsd(drone, res, gsd) {
  const r = drone.resolutions[res];
  return (gsd * drone.focal * r.w) / (drone.sensorW * 100);
}

/** Pegada da foto no solo (m): across = perpendicular à linha, along = ao longo da linha. */
export function footprint(drone, heightM) {
  return {
    across: (drone.sensorW * heightM) / drone.focal,
    along: (drone.sensorH * heightM) / drone.focal,
  };
}

/**
 * Espaçamento entre linhas e entre fotos, intervalo e velocidade máxima.
 * @param s configurações: { altitude, surfaceHeight, frontOverlap, sideOverlap, resolution }
 */
export function captureGeometry(drone, s) {
  const h = Math.max(1, s.altitude - (s.surfaceHeight || 0));
  const fp = footprint(drone, h);
  const lineSpacing = fp.across * (1 - s.sideOverlap / 100);
  const photoSpacing = fp.along * (1 - s.frontOverlap / 100);
  const minInterval = drone.resolutions[s.resolution].minInterval;
  const maxSpeedForPhotos = photoSpacing / minInterval;
  const maxSpeed = Math.floor(Math.min(drone.maxSpeed, maxSpeedForPhotos) * 10) / 10;
  return {
    height: h,
    gsd: gsdCm(drone, s.resolution, h),
    footprint: fp,
    lineSpacing,
    photoSpacing,
    minInterval,
    maxSpeed,
  };
}
