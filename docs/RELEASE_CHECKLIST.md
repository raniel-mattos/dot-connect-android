# Dot Connect 0.1.0 — checklist de entrega experimental

**Estado:** demonstração Android local, não produto remoto pronto. Não contém integração operacional privada do Dot, transporte de tela ou controle remoto. Não afirmar teste físico ou emulador sem registro real. Não instalar, publicar ou criar chave de produção nesta etapa.

## 1. Proveniência e build
- [ ] SDK oficial Google: Android API 33 e Build Tools 33.0.2; registrar `java -version`, versão do pacote command-line tools, `source.properties` e `sdkmanager --list_installed`. https://developer.android.com/tools/sdkmanager
- [ ] Confirmar download completo, origem oficial, SHA256 do arquivo comparado com valor oficial quando disponível e integridade ZIP. Hash local não prova autenticidade. Sem download SDK em paralelo.
- [ ] Executar `ANDROID_HOME=/caminho/sdk ./build.sh`. Registrar ferramentas, data, logs e saída. Não substituir cadeia oficial por ferramentas não verificadas.
- [ ] APK experimental usa chave debug local, não chave de publicação. Não compartilhar `build/debug.jks`, senhas de produção, credenciais, chaves API ou tokens; updates Android exigem assinatura compatível. Não declarar assinatura release de produção.

## 2. Verificação do artefato efetivamente produzido
Na raiz após build:

```bash
BT="$ANDROID_HOME/build-tools/33.0.2"
APK=build/dot-connect.apk
"$BT/apksigner" verify --verbose --print-certs "$APK"
"$BT/zipalign" -c 4 "$APK"
"$BT/aapt" dump badging "$APK"
"$BT/aapt" dump permissions "$APK"
"$BT/aapt" dump xmltree "$APK" AndroidManifest.xml
unzip -t "$APK"
sha256sum "$APK"
```
- [ ] Registrar saídas reais e SHA256 do APK entregue; confirmar `br.com.dotconnect`, versão 0.1.0, minSdk 26, targetSdk 33, launcher e classes.dex.
- [ ] Manifesto efetivo: FOREGROUND_SERVICE/POST_NOTIFICATIONS; service MediaProjection não exportado, stopWithTask=true, Activity launcher exportada; backup e cleartext desativados. Sem INTERNET, acessibilidade, microfone, armazenamento, SMS, contatos, ADB nem permissões extras não justificadas.
- [ ] APK não contém arquivos autenticação, credenciais, chaves privadas, tokens, dumps, logs ou dados pessoais. Revisar fontes por segredos e `unzip -l`.

## 3. ZIP fonte
- [ ] Montar ZIP por allowlist: README.md, build.sh, app/src/, connection/, release/RELEASE_CHECKLIST.md, relatórios QA relevantes. Excluir build/, SDK, APK, .jks/.keystore/.pem, .env*, caches, binários e dados pessoais. Não incluir artefatos de sessão.
- [ ] Executar `unzip -t`, revisar caminhos, calcular SHA256 do ZIP. Entregar APK e ZIP separados e indicar assinatura experimental. Não chamar build determinístico sem comparar resultados independentes.

## 4. Critérios de teste físico (pendentes até evidência)
- [ ] Android 13+ Infinix/XOS: instalar via autorização de fontes desconhecidas somente para o aplicativo que abre APK; não desativar Play Protect. Confirmar abertura, versão, tema escuro/legibilidade.
- [ ] Negar notificações e cancelar consentimento MediaProjection: captura não inicia. Autorizar ambas: indicador SO e notificação, preview só em RAM; encerrar no app/notificação e apagar quadro.
- [ ] Bloqueio de tela, remover tarefa, revogar consentimento, timeout e desativar notificações encerram sessão; reabrir não reinicia silenciosamente. Testar start/stop, rotação e configuração XOS. Atalhos abrem serviços oficiais externos, sem receber senha.
- [ ] Verificar ausência de exposição por logs/arquivos/rede. Não usar telas sensíveis. Teste local não prova fluxo remoto.

## 5. Bloqueios para produto
- [ ] Fluxo remoto inexistente neste MVP: não demonstrado PC/Android/Dot trocando comandos/imagem. Fase futura só após pareamento verificável, transporte autenticado HTTPS/VPN, revogação e controle local explícitos; testes Wi-Fi sem USB e dados móveis separados, PC habilitado/desbloqueado, testes negativos e revisão de segurança.
- [ ] Atalhos a serviços oficiais não equivalem a integração Dot; consentimento/OAuth, escopo, plano e autenticação oficiais são trabalho separado, sem reutilizar sessões/conectores privados. Não há coleta de senhas nem scraping.

Documentação: https://developer.android.com/tools/apksigner ; https://developer.android.com/tools/zipalign ; https://developer.android.com/tools/aapt2 ; https://developer.android.com/studio/publish/app-signing ; https://developer.android.com/media/grow/media-projection
