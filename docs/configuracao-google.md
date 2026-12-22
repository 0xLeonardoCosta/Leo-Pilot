# Configuração do Google (só para quem mantém o Leo Pilot)

Quem usa o Leo Pilot não precisa configurar nada: entra com a conta Google. O projeto no Google Cloud é um só, para o site e o app, e serve apenas ao login e ao Google Drive. O mapa e o relevo não usam o Google.

1. **APIs:** só a **Google Drive API** precisa estar ativa.
2. **Tela de consentimento:** tipo **Externo**, publicada (**Em produção**). Única permissão: `https://www.googleapis.com/auth/drive.file` (não sensível: só os arquivos criados pelo Leo Pilot).
   Páginas: `privacidade.html` e `termos.html` do site.
3. **Client ID → Aplicativo da Web:** em *Origens JavaScript autorizadas*, só o endereço do site (`https://0xleonardocosta.github.io`). O ID é público e vai em `web/src/config.js`.
4. **Client ID → Android:** pacote `com.leopilot.app` e o SHA-1 do certificado que assina o app.
