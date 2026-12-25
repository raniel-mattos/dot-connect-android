# Dot Connect — Android/PC

> Protótipo v0.4.2 (em revisão) · Java · MediaProjection · MediaCodec hardware AVC/H.264 · visualizador privado

Aplicativo independente para visualizar consensualmente a tela do próprio telefone. **Não é produto oficial da OpenAI ou do ChatGPT. Não integra o Dot diretamente, não controla toques, não grava tela e não é acesso desassistido.**

## v0.4.2: vídeo H.264 contínuo, rotação e duração explícita

- MediaProjection alimenta diretamente a Surface do MediaCodec; nenhum ImageReader, Bitmap, PNG, JPEG, extração de pixels ou reencode CPU no pipeline do telefone. Seleciona somente encoder AVC Surface, Baseline e identificado via CodecInfo como hardware (API29+). Se indisponível/incompatível, encerra com diagnóstico, sem simular hardware.
- Alvo inicial 15fps, lado maior até 720, CBR quando suportado; tamanho/FPS inicial ajustado à capacidade reportada do codec. Redução/recuperação progressiva do bitrate conforme descarte, se o encoder aceitar atualização; a resolução passa a acompanhar a orientação do conteúdo, mantendo o mesmo consentimento e o mesmo VirtualDisplay. Não é garantia de FPS real.
- Protocolo DCV3: QR local v3 inclui modo 0 (15 min) ou 1 (sem limite); magic + token único de 256 bits + byte de modo dentro do TLS pinado. O PC deve aceitar exatamente o modo selecionado localmente, antes de liberar streaming; modo inválido/divergente ou versão anterior é rejeitado. registros com tipo, tamanho u32, PTS u64 relativo e ACK. CONFIG SPS/PPS, IDR, delta e heartbeat; framing AVC explícito via avcC ou detecção única inequívoca, ambiguidade rejeitada; DCV1/PNG e DCV2 são incompatíveis e rejeitados. Atualize APK **e** visualizador juntos.
- Android mantém no máximo 3 unidades AVC pendentes/1 MiB e descarta pendências antigas (>350ms), inclusive rechecagem após ACK de CONFIG antes de KEY, ou sob congestionamento, aguarda IDR com SPS/PPS e solicita sync frame. Nunca tenta decodificar delta órfão. PC decodifica H.264 via PyAV/FFmpeg em memória, ACK após processamento, último quadro RGB/PPM no Tk (fila 1). Sem arquivo de vídeo, histórico de imagens ou transmissão externa.
- Consentimento Android por sessão, notificação foreground persistente, tela interativa e desbloqueada, geração atual e prazo monotônico (15 min por padrão, ou sem prazo total se expressamente autorizado) reavaliados antes de enfileirar/transferir e escrever. Stop revoga imediatamente, fecha TCP bruto; bytes já escritos não podem ser recuperados. Codec/Surface/VirtualDisplay e TLS encerram nos threads donos, projeção somente após confirmação da captura, falha mantém STOPPING. Atalhos aguardam encerramento. Sem novas permissões ou controle remoto.
- Diagnóstico opcional local permanece (desligado por padrão), e métricas agregadas de encoder escolhido, quadros/fila/descartes/ACK/bitrate; não contém imagens/credenciais e não mede latência tela-a-tela.

- Na rotação, Android 14+ utiliza `MediaProjection.Callback.onCapturedContentResize`; Android 13 e anteriores observam alterações da tela padrão com DisplayListener. O thread proprietário destaca a Surface, libera o encoder anterior, configura outro hardware compatível e usa `VirtualDisplay.resize` + `setSurface` no mesmo display; nunca cria um segundo VirtualDisplay. Uma época de vídeo invalida GOP/config antigos imediatamente; o stream precisa de novo SPS/PPS + IDR e PTS monotônico. Registros já iniciados no TCP podem terminar, não podem ser retirados; o novo CONFIG invalida a imagem antiga do viewer.
- O visualizador acompanha a proporção decodificada, aumenta/reduz a imagem para caber na janela (sem recortar barras pretas), permite maximizar ou F11/Esc; a barra compacta mantém Encerrar visível e esconde pareamento enquanto conectado. Resolução de origem permanece limitada ao hardware.
- Atalhos: ChatGPT, Gmail, Proton Mail. Nenhum provedor externo ou captura de credenciais. Não há controle remoto do Android: `AccessibilityService.dispatchGesture` age globalmente e não permite garantir a exclusão de outras aplicações, diálogos de permissão ou credenciais; o piloto preserva apenas visualização consentida. Não há ADB, root, texto, clipboard ou comandos remotos.

- Duração sem limite não é modo padrão e não é salva. A cada novo pareamento, o PC precisa marcar a opção e o usuário no telefone confirmar explicitamente “Autorizar sem limite” além do diálogo Android. Em entrada manual, a caixa de duração no telefone deve coincidir com a escolha no PC. QR continua 5 min/uso único, nenhuma reconexão automática; ambos os indicadores mostram a política selecionada e Encerrar permanece disponível. Bloqueio/desligamento da tela, revogação MediaProjection, ausência de notificação, desconexão ou ausência de ACK encerram imediatamente da mesma forma; não há captura após revogação. Limite PTS de 901.000.000 µs no modo finito; modo prolongado usa inteiro seguro de 53 bits (~285 anos, não é limite prático de duração). Operações de rede continuam com timeouts curtos. Encerrar pelo PC ou telefone destrói a sessão; novo QR exige novas escolhas.

## Visualizador PC v0.4.2

Python CPython 3.12+ x64 regular, Tkinter e OpenSSL (Git for Windows path suportado). PyAV 19.1.0 original oficial, wheel ABI3 pinado; o decoder verifica SHA256 antes de extrair/importar a dependência nativa em diretório temporário, sem conteúdo de tela. qrcode 8.2 pinado. Não baixa nada ao parear. Não expõe porta pública nem inicia sessão automaticamente.

1. Extraia o ZIP do visualizador. Instale a dependência PyAV oficial no diretório vendor conforme INICIAR.txt; não instale no Python global. Abra ABRIR_VISUALIZADOR.bat.
2. Confira IPv4 privada detectada automaticamente. Clique Gerar QR (5 min), com 15 min por padrão. Para autorizar sessão prolongada, marque a opção no PC e confirme no telefone.
3. Instale APK 0.4.2 sobre a versão anterior (não desinstale). Escaneie QR v3 no telefone, autorize câmera e depois diálogo MediaProjection.
4. Teste somente tela pública sem dados sensíveis. Encerre no telefone ou PC; confirme que visualização e indicador somem. Teste lock, revogação, desconexão, app em segundo plano e tela estática.

**Atualize APK e visualizador juntos para 0.4.2.** O protocolo DCV3 rejeita versões anteriores, inclusive v0.4.1/DCV2.

## Build e dependências

SDK Android API33, minSdk26, build-tools33.0.2; vídeo hardware verificado requer API29+. Pacote br.com.dotconnect, versionCode 8, versão 0.4.2. Build padrão não assinada. Use a chave original para atualizar o APK, com verificação do certificado antes da publicação privada. Nunca copie chave ou senha.

```bash
bash fetch-deps.sh
bash fetch-video-deps.sh --windows
ANDROID_HOME=/caminho/sdk bash build.sh
python3 qa/check_static.py
python3 -m unittest discover -s companion -v
python3 companion/benchmark_h264.py
```

Dependências oficiais: ZXing 3.5.3 (Apache-2.0, licença/NOTICE no APK); qrcode 8.2 (BSD); PyAV 19.1.0 (BSD; wheels originais incluem bibliotecas FFmpeg e suas licenças upstream). URLs/SHA256 fixados nos scripts. Não publique binários de dependências no GitHub. A instalação privada deve usar a distribuição original PyPI.

## Validação factual

- **v0.3.2 anterior:** proprietário confirmou pareamento, visualização durante mudança de aplicativos e Encerrar normal no Infinix após correção (#4). Viewer PC 0.3.1 confirmou IPv4 automático no Windows (#5). Não são testes físicos da v0.4.
- **v0.4 física:** proprietário confirmou vídeo quase instantâneo (estimativa subjetiva inferior a 1 segundo) e encerramento pelo PC com telefone sem sessão ativa. Diagnóstico informado pelo proprietário: encoder C2 MTK AVCEncoder, 340×720, alvo 15 fps, 1.991 quadros codificados, 1.819 enviados e 172 descartados, média 6 fps, fila média 65 ms e envio/ACK médio 55 ms (métricas locais relatadas, não medição de latência fim a fim). Reportou barras em paisagem e excesso de controles; correção motivou v0.4.1. EOF durante vídeo encerra de modo fail-closed e passa a indicar “Conexão encerrada pelo PC ou rede”; não diferencia parada intencional de desconexão de rede. **v0.4.1:** build não assinado e testes Java/Python; AVC real sintético gerado por libx264 e decodificado pelo PyAV no ambiente Linux. Benchmark CPU sintético (120 quadros 400×720) mediana decode+PPM 1,336 ms, p95 4,429 ms, pico RSS delta ~7,5 MiB. Esses números não medem telefone, Wi-Fi, temperatura, consumo ou latência tela-a-tela.
- Se o decoder nativo travar, encerre/force fechamento do visualizador no Windows; não se pode garantir retorno de uma biblioteca nativa bloqueada. Use apenas piloto privado com peer de confiança.
- v0.4.1 foi auditada e entregue privadamente; v0.4.2: testes de negociação, QR e duração (inclusive PTS >15 min sintético, não sessão física longa). Pendente v0.4.2: auditoria independente, assinatura/implantação privada, teste prolongado (>15 min), teste de rotação física (retrato→paisagem→retrato), fit/maximização Windows, CPU/RAM/temperatura e regressão de stop/lock/desconexão. Não afirmar melhoria física até medição.

[Correção de encerramento v0.3.2 (#4)](https://github.com/raniel-mattos/dot-connect-android/pull/4) · [Descoberta IPv4 viewer (#5)](https://github.com/raniel-mattos/dot-connect-android/pull/5)
