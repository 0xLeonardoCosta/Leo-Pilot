# Formato da missão (`*.leopilot.json`, versão 1)

Arquivo gerado pelo planejador web e lido pelo app Android. Fica na pasta **Leo Pilot** do Google Drive.

```jsonc
{
  "format": "leo-pilot-mission",
  "version": 1,
  "id": "uuid", "name": "Mártir Reto - 18-12", "type": "area | crosshatch | oblique | linear | waypoint",
  "createdAt": "ISO-8601", "updatedAt": "ISO-8601",
  "settings": { /* tudo o que foi configurado no site (ver web/src/mission.js → DEFAULT_SETTINGS) */ },
  "geometry": { "polygon": [[lat, lon], ...], "polyline": [...], "waypoints": [...], "takeoff": [lat, lon] },
  "plan": {
    "crs": { "name": "SIRGAS 2000 / UTM 22S", "epsg": 31982, "zone": 22, "south": true },
    "refTakeoff": { "lat": -1.36, "lon": -48.34, "ground": 18.1 },
    "capture": { "gsd": 2.49, "lineSpacing": 30.2, "photoSpacing": 15.1, "speed": 7.3, "interval": 2.07, ... },
    "safety": { "maxGround": 27.3, "minGround": 12.6, "rthAltitudeRef": 90, "maxAltitudeRef": 79.2 },
    "stats": { "time": 3425, "distance": 24324, "area": 657681, "waypoints": 306, "photos": 1501, "batteries": 3 },
    "stages": [
      {
        "name": "Etapa 1",
        "segments": [
          {
            "name": "Grade", "heading": 309, "gimbal": -90,
            "photo": { "trigger": "auto | distance | stop", "distance": 15.1, "interval": 2.07, "resolution": "12MP" },
            "waypoints": [
              { "lat": 0, "lon": 0, "ground": 18.1, "agl": 70, "alt": 70.0, "kind": "start | terrain | line-end | line-start | user",
                "heading": 309, "gimbal": -90, "speed": 7.3, "photo": true, "curve": 0, "actions": [] }
            ]
          }
        ]
      }
    ]
  },
  "terrain": { "source": "terrarium | google", "south": 0, "west": 0, "dLat": 0, "dLon": 0, "rows": 0, "cols": 0,
               "encoding": "int16-dm-base64-le", "data": "..." },
  "flightLog": [ /* preenchido pelo app depois do voo: trocas de bateria, pausas, fotos */ ]
}
```

## Altitudes

- `ground`: elevação do solo no waypoint, em metros acima do nível do mar (geoide EGM96), lida do modelo de terreno.
- `agl`: altura desejada acima do solo.
- `alt`: altitude relativa ao **ponto de decolagem de referência** do planejamento.

O drone mede a altitude em relação ao ponto onde decolou, pelo barômetro. Como a decolagem real quase nunca é exatamente no ponto de referência, **o app recalcula no campo**:

```
solo_decolagem = terrain.sample(lat_real, lon_real)      // grade embutida, funciona offline
alt_drone      = ground + agl − solo_decolagem            // modo "acima do solo"
alt_drone      = alt                                      // modo "acima do ponto de decolagem"
```

Se a decolagem real ficar fora da grade (folga de 1,5 km em volta da missão), o app avisa e pede confirmação.

## Terreno embutido

A grade tem passo de 15 m (SRTM) ou 30 m (Google). Os valores ficam em decímetros, como inteiros de 16 bits little-endian codificados em base64, com a linha 0 no sul. A interpolação é bilinear.

## Etapas

Cada **etapa** é um trecho pensado para ser voado sem parar: na passagem cruzada, cada direção; no oblíquo, cada passada. Entre etapas, o app sempre para e pergunta se você quer trocar a bateria. Mesmo dentro de uma etapa, o app pausa quando a bateria chega no limite, salva o waypoint e registra a troca no `flightLog`.
