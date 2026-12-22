# App Android Leo Pilot — plano e decisões

Alvo: **Poco F5 (Android 15)** + **RC-N1** + **DJI Mini 3 Pro**, usando o **DJI Mobile SDK v5** (`com.dji:dji-sdk-v5-aircraft`, Maven Central, versão 5.21+).

## Como a missão roda

O Mini 3 Pro não aceita missão de waypoints armazenada no drone pelo SDK. Por isso o app pilota o drone pelo **Virtual Stick**: a cerca de 10 vezes por segundo, ele envia velocidade horizontal, velocidade vertical e rumo, seguindo os waypoints do arquivo. É o mesmo princípio do Litchi Pilot. Consequências:

- O controle da missão fica no celular. Se o sinal do rádio cair, o celular deixa de comandar o drone.
- Por isso, **ao iniciar cada voo o app pergunta o que o drone faz se perder o sinal**: voltar para casa (RTH, recomendado), pairar ou pousar. O app grava essa escolha no drone antes de decolar. Continuar a missão sem sinal não é possível nesse modo.

## Funções

| Função | Como |
|---|---|
| Sincronização | Login Google (mesmo projeto do site, escopo `drive.file`), lista e baixa as missões da pasta **Leo Pilot** sozinho ao abrir o app; envia o registro do voo de volta |
| Mapa | Mapa do Google com a rota planejada, a posição do drone e o ponto de casa; mapa offline (OpenStreetMap e satélite) baixado antes do voo |
| Decolagem real | O ponto de casa gravado pelo drone define o solo de referência; as altitudes são recalculadas com o terreno embutido na missão |
| Vídeo ao vivo | Transmissão da câmera em tela cheia ou em miniatura (como no DJI Fly) |
| Realidade aumentada | A malha planejada, os próximos waypoints e a direção são desenhados sobre o vídeo, a partir da posição GPS, da altitude, do rumo do drone, da inclinação do gimbal e do campo de visão da câmera |
| Pausar / manual | Botão de pausa no app e o botão Pausa/RTH do RC-N1. Mexer nos sticks durante a missão sai do automático na hora. O waypoint atual fica salvo para **retomar** depois |
| Bateria | Ao atingir o limite, pausa, salva o ponto e volta para casa na hora (automático, com aviso). O RTH de bateria baixa do próprio drone continua ativo como segunda camada |
| Troca de bateria | Retoma do último waypoint salvo e registra no histórico: hora, waypoint, posição e % de bateria de cada troca |
| Fotos | Disparo por tempo, distância ou parada, conforme o plano; registro (CSV) com as posições em SIRGAS 2000 / UTM para o Agisoft Metashape |
| Obstáculos | Ver abaixo |

## Obstáculos — limitação do Mini 3 Pro

O Mini 3 Pro tem sensores frontais, traseiros e inferiores, mas o SDK v5 oferece acesso limitado aos dados de percepção desse modelo. O app vai:

1. Tentar ler a distância de obstáculos (`PerceptionManager` / `KeyManager`). Se o dado vier, o app apita, para o drone e pergunta: **cancelar o voo** ou **assumir o manual** para contornar e depois **retomar do próximo waypoint**.
2. Se o dado não vier, usar uma proteção baseada no terreno: comparar a altitude real com o perfil planejado e parar o drone se a folga cair abaixo do mínimo.

Isso será testado com o drone real antes de ser considerado confiável.

## Instalar e configurar

### 1. Chave da DJI (sem ela o app não conversa com o drone)
1. Crie uma conta em https://developer.dji.com e abra **Developer Center → Apps → Create App**.
2. Preencha: tipo **Mobile SDK**, nome `Leo Pilot`, pacote `com.leopilot.app`, categoria e descrição livres.
3. Ative a app pelo e-mail que a DJI envia e copie a **App Key**.
4. No GitHub: **Settings → Secrets and variables → Actions → New repository secret**:
   - **Name:** `DJI_API_KEY`
   - **Secret:** a App Key
5. Rode de novo **Actions → App Android (APK) → Run workflow**.

### 2. Login do Google Drive no celular
No projeto `leo-pilot` do Google Cloud: **Credenciais → Criar credenciais → ID do cliente OAuth → Android**, com:
- **Nome do pacote:** `com.leopilot.app`
- **Impressão digital SHA-1:** `83:03:07:5E:1E:55:D9:F9:4C:C9:A7:F5:FC:4D:11:A4:E0:B7:46:4D`

O app não precisa de nenhum código ou segredo além disso: o Google reconhece o app pelo pacote e pela assinatura.

> A assinatura (`android/app/leopilot.keystore`, senha `leopilot`) está no repositório para que todo APK compilado tenha o mesmo SHA-1. É uma chave de uso pessoal; não use para publicar na Play Store.

### 3. Instalar no Poco F5
1. No celular, abra https://github.com/0xLeonardoCosta/Leo-Pilot/releases/tag/app-latest e baixe o **LeoPilot.apk**.
2. Permita **instalar apps de fontes desconhecidas** para o navegador e instale.
3. Abra o Leo Pilot, aceite a localização, toque em **Conectar Google Drive**.
4. Conecte o RC-N1 no celular pelo cabo; o Android pergunta se deseja abrir o Leo Pilot — marque "sempre".

## Primeiros testes (nesta ordem)

1. **Simulador, sem hélices:** em ⚙ Configurações de segurança, ligue **Simulador DJI**. Abra uma missão e inicie. O drone "voa" por dentro (motores podem girar — por isso sem hélices). Confira no mapa se o desenho seguido bate com a rota e se a seta da RA aponta certo.
2. **Campo aberto, baixo e curto:** uma missão pequena de área a 40–50 m, sem árvores altas por perto. Fique com os dedos nos sticks: qualquer movimento deles devolve o controle na hora.
3. **Missão real.**

O app confere a todo momento se o drone se move na direção comandada. Se não bater (por exemplo, um eixo do SDK invertido), ele para e avisa. Isso protege o primeiro voo contra um erro que só aparece com o drone de verdade.

## Planejador dentro do app

Na tela inicial, **Planejar** abre o mesmo planejador do site dentro do app (o lápis ao lado de
cada missão abre direto nela). Tudo funciona igual: criar, editar, renomear, duplicar, excluir e
exportar. Diferenças:

- Sem PIN e sem login do Google no planejador: ele usa o Google Drive já conectado no app.
- Ao salvar, a missão fica no celular na hora (dá para voar sem internet) e vai ao Drive.
- Exportações (KML, GeoJSON, CSV UTM, .json) vão para **Downloads/LeoPilot**.
- Se a rota de uma missão mudar, o checkpoint antigo dela é descartado (o histórico e as fotos ficam).
- O planejador precisa de internet para o mapa e o terreno; sem rede, abre a última cópia guardada.

## Formato das fotos

Nas missões de foto o app põe a câmera em **JPEG** (o DNG tem ~25 MB por foto e enche o cartão).
Ao terminar a missão, volta o formato que estava antes.

## Outros drones

`drone/DroneSupport.kt` confere se o drone ligado é o da missão e exige a Simulação de voo aprovada nos modelos ainda não testados. A câmera (sensor e focal) vem na missão, em `plan.drone`; os perfis ficam em `web/src/drones.js`.

## Assinatura

O APK distribuído é a versão *release*. O certificado privado fica nos segredos `KEYSTORE_BASE64` e `KEYSTORE_PASSWORD` do GitHub Actions.
