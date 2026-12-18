# Configuração do Google (mapa, terreno e Google Drive)

Tudo fica num único projeto do Google Cloud. O mesmo projeto vai servir ao app Android depois, e é isso que permite que o site e o celular enxerguem a mesma pasta do Drive.

## 1. Criar o projeto

1. Acesse https://console.cloud.google.com/ e crie um projeto chamado `Leo Pilot`.
2. Em **Faturamento**, vincule um cartão. O Google exige isso para as APIs de mapa, mas o uso pessoal fica dentro da cota gratuita mensal.

## 2. Ativar as APIs

Em **APIs e serviços → Biblioteca**, ative:

| API | Para quê |
|---|---|
| Map Tiles API | Imagem de satélite e mapa no planejador |
| Maps JavaScript API | Necessária para o terreno do Google (opcional) |
| Elevation API | Terreno do Google (opcional; o padrão é o SRTM aberto) |
| Google Drive API | Sincronização das missões |

## 3. Chave da API (mapa)

1. **APIs e serviços → Credenciais → Criar credenciais → Chave de API**.
2. Em **Restrições de aplicativo**, escolha **Referenciadores HTTP** e adicione:
   - `https://0xleonardocosta.github.io/*`
   - `http://localhost:5173/*` (só se for rodar localmente)
3. Em **Restrições de API**, marque as três APIs de mapa acima.
4. Cole a chave no planejador em ⚙ **Configurações → Chave da API do Google**.

A chave fica salva só no seu navegador. Ela não vai para o repositório.

## 4. Login do Google Drive (OAuth)

1. **APIs e serviços → Tela de consentimento OAuth**: tipo **Externo**, nome `Leo Pilot`, seu e-mail como suporte. Em **Usuários de teste**, adicione o seu e-mail.
2. Escopo: `.../auth/drive.file`. Com ele, o app só vê os arquivos que ele mesmo criou, e não o resto do seu Drive.
3. **Credenciais → Criar credenciais → ID do cliente OAuth → Aplicativo da Web**:
   - **Origens JavaScript autorizadas:** `https://0xleonardocosta.github.io` (e `http://localhost:5173` se for usar localmente).
4. Copie o **Client ID** (termina em `.apps.googleusercontent.com`) e cole em ⚙ **Configurações → OAuth Client ID**.
5. Na lista de voos, toque em **Conectar**. A partir daí:
   - toda alteração é salva no navegador na hora;
   - cada alteração é enviada para a pasta **Leo Pilot** do seu Drive cerca de 3 segundos depois;
   - ao abrir o site, o primeiro clique reconecta o Drive sozinho.

> Enquanto o app estiver em modo "teste" na tela de consentimento, o Google pede login de novo a cada 7 dias. Para uso só seu, isso é normal.

## 5. App Android (próxima fase)

No mesmo projeto, crie também um **ID do cliente OAuth → Android** com o pacote `com.leopilot.app` e a impressão SHA-1 do certificado do app. O passo a passo vem junto com o app.
