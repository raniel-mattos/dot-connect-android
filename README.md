# Dot Connect — Android/PC

> **Fonte integrada em `main`: APK 0.4.3 (versionCode 9) e visualizador desktop 0.5.0** · Java · MediaProjection · MediaCodec AVC/H.264 · piloto privado, sem release pública de binários.

Aplicativo independente para visualizar consensualmente a tela do próprio telefone. **Não é produto oficial da OpenAI ou do ChatGPT. Não integra o Dot diretamente nem oferece acesso desassistido. O APK é somente visualização, sem gravação/entrada; o desktop 0.5 oferece controle de ponteiro local separado, com scrcpy autorizado.**


## Histórico das versões integradas

Os PRs [#1–#10](https://github.com/raniel-mattos/dot-connect-android/pulls?q=is%3Apr+is%3Amerged) foram integrados a `main`, preservando o histórico dos commits. A fonte é pública; os APKs assinados de teste e pacotes privados não constituem publicação de release nem estão anexados ao repositório.

| Versão | Alteração | Estado da validação |
| --- | --- | --- |
| 0.1.0 | Protótipo Android de captura consentida local. | Prévia local testada pelo proprietário. |
| 0.2.0 | Visualizador privado, TLS pinado e atualização sobre a instalação anterior. [#1](https://github.com/raniel-mattos/dot-connect-android/pull/1) | Piloto assinado com certificado original; verificação técnica. |
| 0.3.0 | QR offline, pareamento e descoberta de rede. [#2](https://github.com/raniel-mattos/dot-connect-android/pull/2) | Pareamento e vídeo físicos confirmados; houve travamento após uso, motivando a correção seguinte. |
| 0.3.1 | Estabilidade de captura e diagnóstico local. [#3](https://github.com/raniel-mattos/dot-connect-android/pull/3) | Captura em segundo plano continuou funcionando; houve falha ao encerrar. |
| 0.3.2 | Encerramento ordenado e assíncrono. [#4](https://github.com/raniel-mattos/dot-connect-android/pull/4) | Encerrar normal confirmado fisicamente. |
| Visualizador 0.3.1 | IPv4 automático no Windows, sem bloquear interface. [#5](https://github.com/raniel-mattos/dot-connect-android/pull/5) | Descoberta de endereço confirmada no PC. |
| 0.4.0 | H.264 hardware, protocolo DCV2. [#6](https://github.com/raniel-mattos/dot-connect-android/pull/6) | Vídeo real, encoder hardware informado e atraso subjetivo inferior a 1 s; não é medição instrumental. |
| 0.4.1 | Rotação, proporção, maximização, barra compacta e atalhos. [#7](https://github.com/raniel-mattos/dot-connect-android/pull/7) | Retrato↔paisagem, imagem completa e encerramento confirmados; nitidez considerada insuficiente. |
| 0.4.2 | DCV3 e duração negociada explicitamente. [#8](https://github.com/raniel-mattos/dot-connect-android/pull/8) | Encerramento sem sessão ativa em segundo plano e média relatada de 9 fps (anteriormente 6); teste físico superior a 15 min ainda não comprovado. |
| 0.4.3 | Nitidez 720/960/1080, adaptação de recursos e duração sem limite visivelmente pré-selecionada. [#9](https://github.com/raniel-mattos/dot-connect-android/pull/9) | Testes automatizados e piloto privado assinado; sem confirmação física dos três perfis, qualidade, latência ou temperatura. |
| Desktop 0.5.0 | Modo separado de controle humano local via scrcpy 5.2 já autorizado; APK permanece 0.4.3. [#10](https://github.com/raniel-mattos/dot-connect-android/pull/10) | 41 testes Python e homologação parcial da janela de controle, rotação, controle manual e ausência de áudio. A tentativa de comando direto do Dot no jogo não produziu movimento. |

### Próximas versões em investigação (não implementadas)

- **Fase 0.4.4 — ponte de ações do Dot:** não há interface de invocação direta confirmada para este assistente e este telefone. Plugins MCP locais podem ser usados em ambientes desktop compatíveis; isso não comprova integração com um Dot pessoal por celular. O protocolo interno do scrcpy não é API pública estável. Esta proposta acrescenta apenas a ponte CLI de estado, tela cheia e parada no desktop 0.5.1, descrita abaixo; não é a implementação Android de entrada geral.
- **Android 0.4.5 — controle sem Depuração sem fio:** em estudo. MediaProjection apenas captura; a automação global por Accessibility não garante exclusão de telas de credenciais ou permissões. Não há serviço de acessibilidade, ADB arbitrário, API pública de controle ou acesso desassistido implementado. Não confundir pesquisa com release.
- Melhorias de FPS da captura do APK permanecem propostas; o limite de 15/20 fps do controle local desktop é uma configuração do scrcpy, não uma medida de FPS real e não altera o alvo inicial H.264 do APK.

## Visualizador desktop 0.5: controle manual local separado (sem mudança no APK)

O APK 0.4.3 permanece **somente visualização** por MediaProjection e DCV3. O visualizador 0.5 mantém o modo H.264 existente e oferece um botão separado **Controle local**. Ele abre o scrcpy 5.2 oficial já instalado no Windows, em janela independente intitulada Dot Connect — Controle local, sem simular incorporação à mesma área de vídeo. O proprietário confirmou previamente funcionamento do scrcpy por ADB sem fio no Infinix X6852. O proprietário também confirmou abertura do controle local integrado, rotação, controle manual e ausência de áudio. Uma tentativa de movimentação no jogo mediante comando do Dot não produziu movimento: não há integração direta confirmada.

- Somente após clique explícito, verifica o ZIP oficial e todos os arquivos extraídos do motor local; verifica versão/opções/ADB usando comandos informativos. Consulta somente os serviços oficiais read-only `host:version` e `host:devices-l` (equivalente a adb devices -l) do servidor ADB **já ativo** em loopback 127.0.0.1:5037. Rejeita ausência ou versão incompatível sem iniciar/reiniciar o daemon; nova checagem antes de lançar. O wrapper não executa pareamento, connect/tcpip/USB/root, shell arbitrário ou instalação de apps. O motor scrcpy oficial usa internamente ADB para lançar seu próprio componente temporário. Aceita apenas endpoint IPv4 RFC1918:porta válido, estado `device` e modelo Infinix X6852. Ignora aliases mDNS/USB, estados não autorizados e endpoints públicos; nenhuma seleção automática. O proprietário seleciona exatamente o aparelho conhecido e confirma o aviso. O endereço escolhido não é gravado.
- Resolução máxima 720/960/1080 e FPS máximo 15/20 são escolhas explícitas para **controle local**, distintas da nitidez do APK. H.264 e bitrate alvo limitado; valores máximos não garantem capacidade/desempenho do hardware. Executa exclusivamente argv fixo validado (`shell=False`), caminho absoluto verificado e serial selecionado, sem comandos arbitrários, áudio, gravação ou sincronização automática de clipboard. Controle por ponteiro; teclado do PC opcional (SDK oficial) por escolha explícita, desmarcado inicialmente; gamepad desabilitado. O scrcpy original ainda possui atalhos manuais e arrastar/soltar arquivos: **não usar**. O wrapper não oferece tais funções nem pode bloquear universalmente diálogos sensíveis, atalhos do motor ou outras aplicações. Não abra senhas, OTP, pagamentos ou dados de clientes; atos sensíveis ficam com o proprietário no aparelho.
- Não é acesso externo, sessão Dot permanente, nem API de controle remoto. Nenhum relay/servidor público ou provedor de suporte. A autorização ADB é ampla e controlada pelo Android; encerre a janela e revogue/esqueça o PC/desative Depuração sem fio quando terminar. Desconectar/encerrar o subprocesso não revoga a confiança. O visualizador não altera a configuração do Android nem gerencia pareamentos. Define ADB_MDNS_AUTO_CONNECT=0 para seus processos filhos. Isso não muda o daemon já existente, que pode gerir suas próprias conexões; não se promete impedir eventual comportamento interno do motor se o daemon cair entre a verificação e o lançamento.
- Modos exclusivos dentro do visualizador; recusa início se outro processo scrcpy estiver aberto no instante da verificação. Nenhum processo alheio é encerrado. Encerrar/fechar janela espera confirmação do processo próprio (cancelamento antes de lançamento, terminate/wait limitado e fallback de kill somente do handle próprio). Falha mantém controle bloqueado até confirmação; nenhuma reconexão automática. Não mata o daemon ADB, não lê chaves/arquivos do telefone, não captura/loga saídas sensíveis. A verificação de processo não é sandbox global do Windows; não execute outro scrcpy simultaneamente.
- Para usar, veja INICIAR.txt e DEPENDENCIAS.txt. A preparação do motor é manual, com ZIP oficial SHA-256 fixado; não há downloads no launcher. Requer Python/arquitetura já compatível. Modo H.264 continua funcionando sem o motor externo instalado. Não utiliza RustDesk/TeamViewer.

Testes mock de subprocess/GUI verificam consentimento, seleção, caminho/hash, argumentos, cancelamento/stop próprio, ausência de auto/injeção, daemon ausente/incompatível, teclado opcional e exclusividade; nenhum teste automatizado opera o telefone real. APK permanece 0.4.3/code9, nenhuma nova assinatura é necessária.

## v0.4.3: vídeo H.264, rotação, nitidez e duração explícita

- MediaProjection alimenta diretamente a Surface do MediaCodec; nenhum ImageReader, Bitmap, PNG, JPEG, extração de pixels ou reencode CPU no pipeline do telefone. Seleciona somente encoder AVC Surface, Baseline e identificado via CodecInfo como hardware (API29+). Se indisponível/incompatível, encerra com diagnóstico, sem simular hardware.
- Alvo inicial 15fps, CBR quando suportado. Nitidez ajustável no telefone antes ou durante a sessão: Fluido 720 (até 1,5 Mb/s), Equilibrado 960 padrão (até 2,5 Mb/s), Nítido 1080 (até 3,5 Mb/s), todos limites do lado maior e bitrate alvo, respeitando dimensões nativas, alinhamento e capacidades reportadas do encoder. Se não suportar, tenta tamanho/FPS menores; sem upscale ou encoder CPU. Redução/recuperação de bitrate conforme descarte e capacidade. Se pressão sustentada de fila/ACK/descartes, reduz tier (2 amostras e espera mínima 12 s), recupera um tier somente após pelo menos 6 amostras estáveis e 30 s, sem exceder escolha local; sem recuperação automática na ausência de quadros recentes. Status térmico moderado limita a 960, severo a 720, crítico encerra/não inicia. Se a informação térmica estiver indisponível, limita a 960 e indica isso no telefone. Troca de resolução usa o mesmo mecanismo de rotação/época, sem novo VirtualDisplay. Não é garantia de FPS real nem de consumo físico.
- Protocolo DCV3: QR local v3 inclui modo 0 (15 min) ou 1 (sem limite); magic + token único de 256 bits + byte de modo dentro do TLS pinado. O PC deve aceitar exatamente o modo selecionado localmente, antes de liberar streaming; modo inválido/divergente ou versão anterior é rejeitado. registros com tipo, tamanho u32, PTS u64 relativo e ACK. CONFIG SPS/PPS, IDR, delta e heartbeat; framing AVC explícito via avcC ou detecção única inequívoca, ambiguidade rejeitada; DCV1/PNG e DCV2 são incompatíveis e rejeitados. Atualize APK **e** visualizador juntos.
- Android mantém no máximo 3 unidades AVC pendentes/1 MiB e descarta pendências antigas (>350ms), inclusive rechecagem após ACK de CONFIG antes de KEY, ou sob congestionamento, aguarda IDR com SPS/PPS e solicita sync frame. Nunca tenta decodificar delta órfão. PC decodifica H.264 via PyAV/FFmpeg em memória, ACK após processamento, último quadro RGB/PPM no Tk (fila 1). Sem arquivo de vídeo, histórico de imagens ou transmissão externa.
- Consentimento Android por sessão, notificação foreground persistente, tela interativa e desbloqueada, geração atual e prazo monotônico (15 min quando selecionado, ou sem prazo total se expressamente autorizado) reavaliados antes de enfileirar/transferir e escrever. Stop revoga imediatamente, fecha TCP bruto; bytes já escritos não podem ser recuperados. Codec/Surface/VirtualDisplay e TLS encerram nos threads donos, projeção somente após confirmação da captura, falha mantém STOPPING. Atalhos aguardam encerramento. Sem novas permissões ou controle remoto.
- Diagnóstico opcional local permanece (desligado por padrão), e métricas agregadas de encoder escolhido, quadros/fila/descartes/ACK/bitrate; não contém imagens/credenciais e não mede latência tela-a-tela.

- Na rotação, Android 14+ utiliza `MediaProjection.Callback.onCapturedContentResize`; Android 13 e anteriores observam alterações da tela padrão com DisplayListener. O thread proprietário destaca a Surface, libera o encoder anterior, configura outro hardware compatível e usa `VirtualDisplay.resize` + `setSurface` no mesmo display; nunca cria um segundo VirtualDisplay. Uma época de vídeo invalida GOP/config antigos imediatamente; o stream precisa de novo SPS/PPS + IDR e PTS monotônico. Registros já iniciados no TCP podem terminar, não podem ser retirados; o novo CONFIG invalida a imagem antiga do viewer.
- O visualizador acompanha a proporção decodificada, aumenta/reduz a imagem para caber na janela (sem recortar barras pretas), permite maximizar ou F11/Esc; a barra compacta mantém Encerrar visível e esconde pareamento enquanto conectado. Resolução de origem permanece limitada ao hardware.
- Atalhos: ChatGPT, Gmail, Proton Mail. Nenhum provedor externo ou captura de credenciais. No APK e no modo H.264 não há controle remoto, ADB, root, texto, clipboard ou comandos remotos. `AccessibilityService.dispatchGesture` age globalmente e não permite garantir exclusão de outras aplicações/diálogos; não foi implementado. O controle local scrcpy separado no desktop tem as limitações explicitadas acima.

- Duração sem limite é a opção pré-selecionada e visível no PC na v0.4.3, não é uma autorização automática nem sessão salva. A cada novo pareamento, o usuário precisa clicar “Gerar QR · Sem limite” (ou selecionar 15 min) no PC e confirmar explicitamente “Autorizar sem limite” no telefone, além do diálogo Android. A entrada manual também pede confirmação explícita após a seleção. Em entrada manual, a caixa de duração no telefone deve coincidir com a escolha no PC. QR continua 5 min/uso único, nenhuma reconexão automática; ambos os indicadores mostram a política selecionada e Encerrar permanece disponível. Bloqueio/desligamento da tela, revogação MediaProjection, ausência de notificação, desconexão ou ausência de ACK encerram imediatamente da mesma forma; não há captura após revogação. Limite PTS de 901.000.000 µs no modo finito; modo prolongado usa inteiro seguro de 53 bits (~285 anos, não é limite prático de duração). Operações de rede continuam com timeouts curtos. Encerrar pelo PC ou telefone destrói a sessão; novo QR exige novas escolhas.

## Visualizador PC v0.5: modo de visualização DCV3

Python CPython 3.12+ x64 regular, Tkinter e OpenSSL (Git for Windows path suportado). PyAV 19.1.0 original oficial, wheel ABI3 pinado; o decoder verifica SHA256 antes de extrair/importar a dependência nativa em diretório temporário, sem conteúdo de tela. qrcode 8.2 pinado. Não baixa nada ao parear. Não expõe porta pública nem inicia sessão automaticamente.

1. Extraia o ZIP do visualizador. Instale a dependência PyAV oficial no diretório vendor conforme INICIAR.txt; não instale no Python global. Abra ABRIR_VISUALIZADOR.bat.
2. Confira IPv4 privada detectada automaticamente. Confira a opção sem limite pré-selecionada e clique Gerar QR · Sem limite (QR válido por 5 min); desmarque para 15 min. Confirme o modo no telefone.
3. Instale APK 0.4.3 sobre a versão anterior (não desinstale). Escaneie QR v3 no telefone, autorize câmera e depois diálogo MediaProjection.
4. Teste somente tela pública sem dados sensíveis. Encerre no telefone ou PC; confirme que visualização e indicador somem. Teste lock, revogação, desconexão, app em segundo plano e tela estática.

**Use visualizador 0.5 e APK 0.4.3** para visualização e nitidez. DCV3 mantém compatibilidade com APK 0.4.2; rejeita v0.4.1/DCV2 e anteriores. O modo local de controle manual não depende de nova versão do APK.

## Build e dependências

SDK Android API33, minSdk26, build-tools33.0.2; vídeo hardware verificado requer API29+. Pacote br.com.dotconnect, versionCode 9, versão 0.4.3. Build padrão não assinada. O script produz build não assinado por padrão. Atualizações privadas foram assinadas com a chave original e certificado conferido; nenhum APK, chave ou senha é mantido neste repositório. Merge de fonte não publica binários.

```bash
bash fetch-deps.sh
bash fetch-video-deps.sh --windows
ANDROID_HOME=/caminho/sdk bash build.sh
python3 qa/check_static.py
python3 -m unittest discover -s companion -v
python3 companion/benchmark_h264.py
```

Dependências oficiais: ZXing 3.5.3 (Apache-2.0, licença/NOTICE no APK); qrcode 8.2 (BSD); PyAV 19.1.0 (BSD; wheels originais incluem bibliotecas FFmpeg e suas licenças upstream). URLs/SHA256 fixados nos scripts. Não publique binários de dependências no GitHub. A instalação privada deve usar a distribuição original PyPI.

## Validação factual e limites

- Ambiente físico relatado pelo proprietário: Infinix Note 40 5G (modelo X6852), Android 15/XOS 15.1.2 e PC Windows. As versões do sistema foram informadas pelo usuário; não houve validação instrumental em toda a linha de aparelhos Android.
- Versão 0.4: diagnóstico exibido pelo aplicativo e relatado pelo proprietário: encoder C2 MTK AVCEncoder, 340×720, alvo 15 fps, 1.991 quadros codificados, 1.819 enviados e 172 descartados, média 6 fps, fila média 65 ms e envio/ACK médio 55 ms. Atraso percebido inferior a 1 s; não é medida de latência ponta a ponta. Em 0.4.2, foi relatada média de 9 fps e Encerrar sem atividade em segundo plano. Não se comprovou 15 ou 20 fps sustentados.
- Benchmark **sintético** H.264 no Linux: 120 quadros 400×720, mediana decode+PPM 1,336 ms, p95 4,429 ms e pico RSS delta ~7,5 MiB. Não mede telefone, Wi-Fi, consumo, temperatura nem latência tela a tela. Testes sintéticos de mudança de dimensões 454×960→1080×510 não comprovam desempenho físico.
- Versão 0.4.2: prazo superior a 15 min foi exercitado em testes de protocolo/PTS sintético, não em uma sessão física longa. Versão 0.4.3: piloto privado assinado e auditado, mas a melhora de nitidez/responsividade não foi confirmada pelo usuário. Desktop 0.5: testes de controle via subprocess mock e UI mock não operam um aparelho real; o proprietário confirmou funcionamento manual parcial, não controle direto do Dot.
- O CI de #10 valida manifesto, 41 testes Python (inclui decoder AVC/TLS reais com material sintético, mocks de ADB/controle/GUI), testes Java de estados, autorização, duração, nitidez, descarte/época AVC e QR interoperável. [CI do head aprovado #10](https://github.com/raniel-mattos/dot-connect-android/actions/runs/51711933410). [Plano de testes histórico](qa/TEST_PLAN.md) e [resultados históricos](qa/RESULTS.md) não substituem homologação de versões posteriores.
- Pendente: comparar fisicamente os três perfis de qualidade, estabilidade/térmica/latência, duração superior a 15 minutos, encerramento e revogação, controle humano completo no desktop e uma interface oficial suportada para comando direto do Dot. Não se prometerá automação de outros aplicativos com permissões não verificadas.
- Se o decoder nativo travar, feche o visualizador Windows; não se pode garantir retorno de biblioteca nativa bloqueada. Se usar o modo scrcpy, revogue a confiança ADB no próprio telefone depois de terminar, conforme descrito acima. Piloto pessoal e privado; não há servidor público de acesso nem release automática.

## Referências de integração

- [Computadores e apps no Dot](https://learn.chatgpt.com/docs/dots/computers-and-apps) e [MCP em ambientes compatíveis](https://learn.chatgpt.com/docs/extend/mcp).
- [MediaProjection no Android](https://developer.android.com/media/grow/media-projection), [AccessibilityService](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService) e [Computer Control no Android](https://developer.android.com/ai/computer-control).
- [scrcpy oficial](https://github.com/Genymobile/scrcpy), [protocolo interno de desenvolvimento](https://github.com/Genymobile/scrcpy/blob/master/doc/develop.md) e [modo OTG](https://github.com/Genymobile/scrcpy/blob/master/doc/otg.md).


## Fase 0.4.4 — ponte de comandos local (visualizador 0.5.1, proposta em revisão)

O APK Android permanece 0.4.3 (código 9); não há atualização Android nesta etapa.
O desktop acrescenta uma interface de comandos **limitada ao próprio visualizador**, sem cliques na janela e sem API privada do ChatGPT. Somente após estar com uma sessão de vídeo ou controle local ativa, o proprietário pode autorizar a ponte na barra do visualizador, por até 15 minutos. A autorização da ponte é independente da duração do vídeo e encerra-se automaticamente ao expirar, ao parar ou ao trocar de sessão. Ela não abre nem reinicia sessões.

No PC conectado, dentro da pasta do visualizador, o ponto de entrada previsto é:

```powershell
python bridge_cli.py status
python bridge_cli.py fullscreen on
python bridge_cli.py fullscreen off
python bridge_cli.py stop
```

A tela cheia só altera o visor H.264. O comando de parada **solicita** o encerramento pela mesma rotina do botão Encerrar; não afirma que o telefone já concluiu o teardown. Na modalidade de controle manual do scrcpy, apenas consulta de estado e parada estão disponíveis. O usuário pode revogar a ponte a qualquer momento no próprio visualizador; expirar a ponte não interrompe o vídeo autorizado.

O canal usa somente loopback, até 256 requisições por autorização, prazo por requisição de 2 segundos e capacidade aleatória efêmera, não a rede do celular. O protocolo local v2 autentica pedido e resposta com HMAC-SHA256 em domínios distintos, vinculados à versão, instância, nonce, comando, valor e resultado. A capacidade nunca é transmitida no socket. Um descritor antigo apontando para outro processo na porta reutilizada não permite a esse processo forjar sucesso; descritores v1 são recusados. No Windows a capacidade é protegida pela conta local (DPAPI); não é autenticação exclusiva do Dot. Processos da mesma conta Windows que tenham acesso à capacidade podem chamar os comandos permitidos; não habilite a ponte em PC compartilhado ou comprometido. Nunca compartilhe o descritor de autorização. Após encerramento normal ele é removido. Uma interrupção abrupta pode deixar o arquivo criptografado vencido; a nova autorização falha fechada. Confirme primeiro que nenhum visualizador continua aberto, depois remova apenas `%LOCALAPPDATA%\DotConnect\bridge-capability.dpapi` e reabra o visualizador. A ponte não restaura autorização automaticamente. O comando CLI não transporta tela, PIN, dados de pareamento, credenciais ou texto de aplicativos. Não permite toque, digitação, shell, ADB, downloads, controle de outros apps nem execução arbitrária.

Não existe interface nativa de registro desse comando na sessão de voz de um Dot pessoal confirmada. A alternativa é invocação local por uma tarefa autorizada no PC conectado, se a capacidade de execução estiver disponível. Não foi validado controle de jogo, navegação Android ou ação real por voz; isso exige uma integração documentada e autorização explícita, e não é apresentado como funcional nesta fase. Os recursos de controle manual scrcpy e visualização H.264 permanecem separados. Nenhum serviço externo, relay, captura oculta, ou mudança de permissões Android foi acrescentado.

Referências: [computadores e apps do Dot](https://learn.chatgpt.com/docs/dots/computers-and-apps), [MCP personalizado no ChatGPT](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt), [protocolo interno scrcpy](https://github.com/Genymobile/scrcpy/blob/master/doc/develop.md).

Validação desta proposta: 57 testes Python no Linux (56 aprovados e um teste DPAPI exclusivo do Windows ignorado), manifesto inalterado; no PC Windows, 16 testes isolados aprovaram DPAPI, descritor sem capacidade em texto claro, CLI real sobre loopback, resposta forjada por endpoint falso com capacidade antiga, MAC refletido no domínio incorreto, resposta alterada, replay, expiração e revogação, e o handler real do visualizador com Tk simulado. O teste Windows não abriu o visualizador instalado, não operou o telefone/ADB nem validou a chamada por voz do Dot. Nenhuma homologação física desta fase foi realizada.
