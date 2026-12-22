# Leo Pilot

Planejamento e execução de voos de mapeamento com drones DJI, grátis (beta):

- **[Planejador web](https://0xleonardocosta.github.io/Leo-Pilot/)** (`web/`): desenha a missão sobre a imagem de satélite, calcula a grade, o GSD, a velocidade e a altitude acompanhando o terreno.
- **[App Android](https://github.com/0xLeonardoCosta/Leo-Pilot/releases/tag/app-latest)** (`android/`): executa a missão com vídeo ao vivo, pausa, checkpoint, controle manual e caixa-preta.

Quem entra com o Google guarda os voos no próprio Google Drive. Não há servidor do Leo Pilot: ninguém mais recebe os dados ([privacidade](https://0xleonardocosta.github.io/Leo-Pilot/privacidade.html)).

## Drones

Os modelos com DJI Mobile SDK v5: Mini 3, **Mini 3 Pro**, Mini 4 Pro, Mavic 3 Enterprise, Matrice 4, Matrice 4D, Matrice 30, Matrice 300, 350 e 400. Só o Mini 3 Pro foi testado com o aparelho; nos outros, o app exige passar na Simulação de voo antes da primeira missão.

## Planejador web

Tipos de voo: mapeamento de área, passagem cruzada (opção de dividir em 2 etapas), smart oblíquo (5 passadas), mapeamento linear (corredor) e waypoints livres.

Configurações (as mesmas do Litchi Hub): modo de altitude (acima da decolagem / acima do solo), altitude, limite de mudança do terreno, GSD, modo de captura, resolução, captura por tempo/distância/parada, velocidade, ação final, orientação, ponto de entrada, altura da superfície, sobreposições frontal e lateral, margem da grade, trajetória reta/curva, direção bloqueada/seguindo a rota, bateria e reserva.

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

Configuração do Google (login do Drive): [docs/configuracao-google.md](docs/configuracao-google.md).

Planejamento do app Android e limitações do Mini 3 Pro: [docs/app-android.md](docs/app-android.md).
