# Dot Connect — Android

> Protótipo v0.3.2 (em revisão) · Java · MediaProjection · visualizador privado

Aplicativo independente de visualização consentida da tela do próprio telefone. **Não é um produto oficial da OpenAI ou do ChatGPT. Não integra o Dot/ChatGPT diretamente e não controla toques.** A v0.2 teve o visualizador iniciado em Windows e APK atualizado no Infinix; o pareamento manual foi reprovado pelo proprietário.

## v0.3.2: encerramento sem bloqueio da interface

Teste físico v0.3.1 confirmou captura estável enquanto outro aplicativo era usado, mas o encerramento apresentou falha Java (ApplicationExitInfo código 4). A classe/stack real da falha não foi obtida; não há causa comprovada. Este hotfix não muda FPS, resolução, protocolo ou controles.

- O botão Encerrar revoga imediatamente a sessão, invalida o quadro, aborta TCP bruto e solicita teardown assíncrono; não chama stopService diretamente.
- Reader/display encerram na thread de captura, wrapper TLS encerra na thread de transporte, e MediaProjection no main somente após confirmação bem-sucedida da captura; erro ou post não confirmado impede tocar a projeção. Nenhuma espera/join da rede na UI; serviço só sai do foreground e para após confirmação dos três recursos, sem repetir teardown no onDestroy.
- Falha de fechamento mantém STOPPING, impede novo compartilhamento; indicador/status explicam se encerramento não foi confirmado. Não é possível recuperar bytes já escritos.
- Diagnóstico local opcional (desligado por padrão): classe de exceção, data e no máximo três frames próprios sanitizados, sem mensagem, trace completo, imagens, credenciais ou envio. Usuário pode ativar e apagar pelo botão Diagnóstico.
- Testes automatizados da barreira de teardown e saneamento dos diagnósticos; homologação física de Encerrar ainda necessária.

## v0.3.1: estabilidade de captura

O proprietário confirmou instalação v0.3, pareamento QR e vários quadros de um aplicativo de teste, seguidos de travamento durante uso em segundo plano. Sem relatório de erro, a causa exata não foi determinada. Foi identificado risco concreto da versão anterior: o ImageReader podia ser fechado na thread principal enquanto uma Image/ByteBuffer nativa ainda estava em uso, inclusive durante envio de rede ([referência Android ImageReader](https://developer.android.com/reference/android/media/ImageReader#close())).

- Leitura/cópia/fechamento de Image em bloco sincronizado exclusivo, sem PNG/TLS no bloco; release de reader/display não ocorre durante leitura.
- Threads separadas para captura e transporte. O último quadro da sessão válida pode ser reenviado a cada segundo para evitar timeout em tela estática, sem nova captura nem persistência. Stop/revogação/bloqueio/limite invalidam quadro e fecham socket bruto imediatamente antes do TLS; a sessão valida estado ACTIVE, geração, tela interativa/desbloqueada, notificação e prazo monotônico antes de publicar, copiar, enviar e após compressão. Bytes já enviados não podem ser recuperados; protocolo inalterado.
- Permissão normal de foreground service mediaProjection explícita conforme [guia Android](https://developer.android.com/media/grow/media-projection), sem alterar target 33, sem consentimento automático. Minimizar/home mantém a sessão autorizada; remover a tarefa, bloquear ou revogar encerra.
- Diagnóstico opcional mostra apenas último motivo interno e, em API 30+, motivo/status/data de saída do próprio processo informado pelo Android. Sem trace, logs pessoais, envio ou dados capturados.
- Teste físico ainda necessário. Em caso de nova falha, abra Diagnóstico da última sessão e informe apenas tipo/código/status; não compartilhe relatório completo.

## v0.3.0: pareamento por QR local

- O PC detecta IPv4 privadas locais e prefere Wi-Fi quando a escolha é inequívoca. Havendo múltiplas redes, escolha no seletor ou informe IPv4 manualmente. RFC1918 não comprova isolamento ou mesma LAN.
- QR gerado no próprio visualizador, sem envio de IP, certificado ou código a site/API. O telefone usa a câmera somente no scanner privado, mediante permissão explícita. A câmera é liberada ao sair, cancelar, pausar ou obter QR; o quadro da câmera não é gravado nem transmitido.
- QR contém versão de protocolo, IPv4 privada, pin SHA-256 do certificado TLS e token aleatório de 256 bits. O telefone valida o formato, mostra o IP para confirmação e solicita a autorização MediaProjection separadamente. O código dura 5 minutos e é de uso único. Não compartilhe o QR nem fotografe códigos de terceiros. A autenticação TLS pinada permanece obrigatória.
- O token/QR são ocultados e invalidados ao autenticar, encerrar ou expirar. Dados manuais ficam ocultos por padrão; acesso explícito, sem clipboard automático. Sessão de tela dura no máximo 15 minutos e não há gravação ou controle remoto.
- Captura com notificação persistente e encerramento por ação do usuário, revogação, bloqueio, remoção da tarefa, perda de conexão/ACK ou timeout. Atalhos encerram a captura antes de abrir. Telas protegidas pelo Android permanecem protegidas; não mostre senhas, OTP, bancos ou dados sensíveis.

## Visualizador PC 0.3.1 (piloto)

Correção independente do APK 0.3.x: a descoberta de redes Windows anterior expirava em 5 segundos. A leitura de adaptadores agora usa JSON UTF-8, timeout de 25 segundos e thread separada da GUI. Uma consulta de rota UDP local sem envio de datagramas preenche provisoriamente o endereço; a detecção confirma Wi-Fi físico ou rede ativa, exclui virtuais conhecidas e permite seleção manual quando ambígua. Não se substitui um endereço digitado pelo usuário nem o IP de uma sessão em andamento. Nenhuma rede é configurada e nenhum pareamento é iniciado automaticamente.



Python 3.9+ com Tkinter e OpenSSL. O ZIP privado inclui a biblioteca QR offline e a instrução de execução. Se OpenSSL não estiver no PATH, o visualizador tenta o caminho padrão do Git for Windows. Não abra portas no roteador ou firewall público.

1. Extraia o ZIP no PC de confiança e execute `python viewer.py`.
2. Confira a rede detectada, clique **Gerar QR (5 min)**.
3. No telefone, atualize o APK por cima do anterior. Toque **Escanear QR do PC**, autorize a câmera e aponte apenas para o QR do próprio computador. Confira o IP, autorize o compartilhamento e depois o diálogo Android.
4. Abra conteúdo público não sensível para testar a visualização. Encerre no PC ou no telefone. Teste cancelar câmera, QR inválido, perda de Wi-Fi, bloqueio da tela e revogação.
5. Se a câmera estiver indisponível, use Pareamento manual e escolha Mostrar dados manuais no PC.

## Compilação e segurança

SDK Android API 33 (minSdk 26), build-tools 33.0.2. `bash fetch-deps.sh` baixa exclusivamente ZXing core 3.5.3 e qrcode 8.2 dos repositórios oficiais, confere SHA-256 dos arquivos pinados. A dependência ZXing é incorporada ao APK com licença e NOTICE; qrcode é distribuído no ZIP como wheel original com licença BSD incluída. Nenhuma dependência é baixada ao parear.

```bash
bash fetch-deps.sh
ANDROID_HOME=/caminho/sdk bash build.sh
python3 qa/check_static.py
python3 -m unittest discover -s companion -v
```

A build padrão é não assinada. Pacote `br.com.dotconnect`, versionCode 5, versão 0.3.2. Para atualização, use a chave original conforme build.sh; validação do certificado anterior é obrigatória. Não desinstale se falhar a assinatura. Não publique chave ou senha. A distribuição privada requer revisão e teste; nenhum acesso autônomo ou servidor público.

## Estado da validação

Build não assinado, manifesto, gate de sessão e de frames, teste concorrente de leitura/release com transporte bloqueado, parser de pareamento, gate de lifecycle scanner, seleção de rede, oito testes Python e QR real gerado pelo Python e decodificado pelo ZXing em JVM passaram. Teste físico de câmera, GUI Windows, atualização in-place e transmissão telefone→PC ainda pendentes. Não confunda teste do QR com teste em Infinix.

[Arquitetura inicial](docs/ARQUITETURA_FUTURA.md) · [Suporte assistido externo](docs/INTEGRACAO_ASSISTIDA.md) · [QA histórico v0.1](qa/RESULTS.md)
