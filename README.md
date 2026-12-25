# Dot Connect — Android

> Protótipo v0.2.0 (em revisão) · Java · MediaProjection · visualizador privado

Aplicativo independente para compartilhar a tela do próprio telefone com consentimento explícito. **Não é um produto oficial do ChatGPT/OpenAI, não integra o Dot diretamente e não controla toques.** A v0.1.0 teve captura/prévia local testada pelo proprietário no Infinix Hot 40 NFC; a versão 0.2 ainda precisa de teste físico de atualização e transmissão.

## Novidades

- Tela inicial simplificada, escura, com captura local e compartilhamento remoto separados. Atalhos ChatGPT, Gmail e Proton Mail abrem o aplicativo instalado pelo identificador do pacote, se tiver origem declarada reconhecida (Google Play ou pré-instalado pelo sistema). Isso não autentica criptograficamente o editor. Se indisponível ou origem desconhecida, abrir site oficial exige escolha explícita. Todos os atalhos aguardam o encerramento verificável da captura antes de abrir. Não inicia busca automaticamente.
- Visualização contínua (aproximadamente 1 quadro/s, até 720 px) em um PC de confiança por uma rota IPv4 privada acessível, com conexão direta TLS 1.2/1.3 e certificado temporário conferido pelo telefone.
- Pareamento com código aleatório de 256 bits, uso único, janela de 2 minutos; nova autorização Android e pareamento para cada sessão.
- Sem servidor público, encaminhamento de portas, relay, armazenamento de quadros, acesso desassistido, teclado remoto, AccessibilityService ou ADB. Não funciona em redes distintas sem rota privada autorizada. RFC1918, por si só, não comprova mesma LAN nem isolamento: não faça port forwarding.
- Notificação persistente obrigatória com destino e botão Encerrar. Encerramento ao bloquear/desligar a tela, remover tarefa, revogar permissão, perder conexão/ACK ou passar 15 minutos.
- Telas protegidas pelo sistema permanecem protegidas. Nunca exponha senhas, OTP, conteúdo financeiro ou pessoal de terceiros durante a sessão.

## Visualizador PC

Instale Python 3 com Tkinter e OpenSSL disponível no PATH, usando fontes oficiais. Não abra portas no roteador nem exponha a uma rede pública.

1. Execute `python companion/viewer.py` no PC de confiança.
2. Informe o IPv4 privado **desse PC** que o telefone consegue alcançar pela rede IPv4 privada e clique Aguardar pareamento. Se o firewall impedir, não desative o firewall: só autorize o programa na rede privada, se desejado.
3. No telefone, escolha Compartilhar com PC. Digite o IP, a impressão SHA-256 e o código apresentados diretamente no visualizador; nunca aceite dados de terceiros. Confirme o diálogo de segurança e o diálogo Android.
4. Abra conteúdo público, não sensível, para ver a tela no PC. A tela de controle do Dot Connect é protegida e pode aparecer preta.
5. Encerre no telefone, notificação ou PC. Qualquer reconexão exige novo código e consentimento. Não há acesso remoto autônomo.

O visualizador recebe apenas imagens do telefone e devolve um byte de confirmação, sem mecanismo de controle. O certificado e a chave TLS temporária são gerados localmente pelo PC; ficam em diretório temporário durante a sessão, sem envio da chave. O visualizador mantém apenas o quadro mais recente em memória. Nenhum serviço inicia automaticamente.

## Compilar e atualizar

SDK Android API 33 (minSdk 26), build-tools 33.0.2, Java 8 compatível ou ECJ 3.38.0. Execute `ANDROID_HOME=/caminho/sdk bash build.sh`. Por padrão gera somente **APK não assinado** `build/aligned.apk`.

Para atualizar a instalação 0.1.0, mantenha o pacote `br.com.dotconnect` e aumente `versionCode` (2). Use a chave de assinatura original via `DOTCONNECT_KEYSTORE`, com senhas de assinatura em variáveis de ambiente `DOTCONNECT_KS_PASS` e `DOTCONNECT_KEY_PASS`; não coloque a chave ou senhas no repositório. O script recusa certificado não idêntico ao certificado público da versão anterior. Sem essa chave, não há atualização in-place; **não desinstale** para contornar uma assinatura incompatível. O APK assinado só deve ser distribuído após revisão/QA.

## Verificações

```bash
python3 qa/check_static.py
python3 -m unittest discover -s companion -v
ANDROID_HOME=/caminho/sdk bash qa/verify_apk.sh build/dot-connect.apk
```

Validação realizada em desenvolvimento: build não assinado API 33; manifesto mostra versionCode 2 e pacote preservado; testes de concorrência do gate de sessão e de quadro em voo entre sessões Java, além de seis testes Python (limites, token, EOF, endereços privados e protocolo TLS real com quadro sintético). Isso não substitui auditoria nem teste de instalação, GUI e conexão ponta a ponta em Infinix/XOS. Teste também os atalhos instalados e ausentes (sem busca automática), cancelamento, certificado/código incorretos, desconectar Wi-Fi, encerrar no PC/telefone, tela bloqueada, revogar notificação e proteção de conteúdo. A v0.1.0 permanece disponível até aprovação.

[Arquitetura inicial](docs/ARQUITETURA_FUTURA.md) · [Suporte assistido externo](docs/INTEGRACAO_ASSISTIDA.md) · [QA histórico v0.1](qa/RESULTS.md)
