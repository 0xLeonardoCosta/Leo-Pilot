# Leo Pilot

Planejamento e execução de voos de mapeamento para o **DJI Mini 3 Pro** (controle RC-N1), sem depender de aplicativos de terceiros:

- **Planejador web** (`web/`), publicado no GitHub Pages: desenha a missão no mapa do Google, calcula a grade, o GSD, a velocidade e a altitude acompanhando o terreno, e sincroniza a missão com o Google Drive.
- **App Android** (`android/`, em construção): baixa a missão do Drive, executa no drone com vídeo ao vivo, pausa, retomada, controle manual e registro do voo.

## Planejador web

Tipos de voo: mapeamento de área, passagem cruzada (opção de dividir em 2 etapas), smart oblíquo (5 passadas), mapeamento linear (corredor) e waypoints livres.

Configurações (as mesmas do Litchi Hub): modo de altitude (acima da decolagem / acima do solo), altitude, limite de mudança do terreno, GSD, modo de captura, resolução (12/48 MP), captura por tempo/distância/parada, velocidade, ação final, orientação, ponto de entrada, altura da superfície, sobreposições frontal e lateral, margem da grade, trajetória reta/curva, direção bloqueada/seguindo a rota, bateria e reserva.

Exporta: missão Leo Pilot (`.leopilot.json`, lida pelo app), KML, GeoJSON e CSV de waypoints em **SIRGAS 2000 / UTM** (zona detectada automaticamente, ex.: 22S = EPSG:31982).

### Como funciona a altitude acima do solo

A correção é feita no planejamento. O site baixa o modelo de terreno da região, amostra o solo a cada 10 m ao longo de cada linha e insere waypoints onde o relevo muda mais do que o **limite de mudança do terreno** (algoritmo de Douglas-Peucker sobre o perfil). No campo, o app recalcula as altitudes a partir do **ponto real de decolagem**, usando o terreno que vai embutido no arquivo da missão. Detalhes em [docs/formato-missao.md](docs/formato-missao.md).

### Desenvolvimento

```bash
cd web
npm install
npm run dev      # servidor local
npm test         # testes dos cálculos
npm run build    # gera web/dist
```

Configuração do Google (chave do mapa e login do Drive): [docs/configuracao-google.md](docs/configuracao-google.md).

Planejamento do app Android e limitações do Mini 3 Pro: [docs/app-android.md](docs/app-android.md).
