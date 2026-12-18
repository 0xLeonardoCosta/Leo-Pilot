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

## O que você precisa criar

1. Conta em https://developer.dji.com → **Create App**:
   - tipo **Mobile SDK**;
   - nome `Leo Pilot`;
   - pacote `com.leopilot.app`.

   Guarde a **App Key**.
2. No projeto `Leo Pilot` do Google Cloud: **ID do cliente OAuth → Android**, com o pacote `com.leopilot.app` e o SHA-1 do certificado de assinatura (fornecido junto com o primeiro APK).

O APK é compilado pelo GitHub Actions. Você baixa e instala no Poco F5 sem precisar de Android Studio.
