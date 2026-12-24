# Dot Connect — plano independente de QA (MVP)

**Estado inicial:** revisão de requisitos; nenhum teste físico executado nesta etapa (USB adiado). O escopo MVP é projeção de tela com consentimento e encerramento local, não controle remoto de UI. Não validar com contas reais, e-mails, senhas, aplicativos bancários ou OTP. Os testes de conectividade com Windows e uso real de dados móveis dependem do hardware e do aplicativo Windows funcionais.

## Princípio de aprovação

- APK de teste entregue ao proprietário **não é** prova de funcionamento nem autorização para instalação.
- Classificações: PASSOU (evidência executada), FALHOU, BLOQUEADO, NÃO EXECUTADO. Não transformar resultado estático de manifesto em teste de runtime.
- P0: qualquer captura sem consentimento, captura após encerramento/revogação, entrada remota não solicitada, segredo persistido/logado, TLS permissivo, endpoint público ou build sem assinatura de teste válida bloqueia divulgação como pronto. Assinatura debug é apenas piloto de desenvolvimento, não release.
- Aplicativo próprio, sessão iniciada expressamente de forma local, indicador persistente e botão PARAR. Nenhuma automação de terceiros, integração Dot não documentada, controle de acessibilidade, captura de áudio nem contorno de proteções do Android.

## Evidências estáticas/build (sem instalar)
| ID | Checagem | Critério | Prioridade |
|---|---|---|---|
| S01 | Inspecionar AndroidManifest.xml e manifesto mesclado do APK (aapt/aapt2/apkanalyzer) | INTERNET e FOREGROUND_SERVICE(_MEDIA_PROJECTION) justificados; nenhuma AccessibilityService, RECORD_AUDIO, CAMERA, READ/WRITE_SMS, contatos, localização, QUERY_ALL_PACKAGES, SYSTEM_ALERT_WINDOW, RECEIVE_BOOT_COMPLETED no MVP | P0 |
| S02 | Serviço de projeção e exportação | foregroundServiceType=mediaProjection, serviço não exportado; componentes exportados somente launcher justificado e sem facilitar acesso de outros apps | P0 |
| S03 | Captura e encerramento | MediaProjectionManager usa consentimento por sessão, startForeground antes de obter projeção; Android 14+ callback onStop antes de createVirtualDisplay; liberar ImageReader/surface/display/projection e fechar sockets/filas/buffers | P0 |
| S04 | Rede | nenhuma abertura de porta no Android; TLS e validação hostname/cert reais, sem HTTP/cleartext/TrustAll; sem conexão antes de autorização local. Se rede ainda não implementada, UI indica protótipo local | P0 |
| S05 | Revogação/vida da sessão | parada idempotente, validação estado ativo e expiração monotônica; contador/sessão dedicados; não retomar sem consentimento; sem captura após falha de rede | P0 |
| S06 | Dados e dependências | sem gravação/imagens persistidas, credenciais incorporadas, strings secretas em logs, screenshots em crash dumps; bibliotecas minimamente necessárias, versões pinadas | P0 |
| S07 | APK integridade | SHA256, ZIP integrity, apksigner verify --verbose --print-certs, assinatura debug claramente identificada ou release validada com impressão digital esperada, package/version/targetSdk/ABI inspecionados | P0 |
| S08 | Build reproduzível | build limpo; saída e dependências registradas, instalação apenas pelo proprietário; verificar debuggable/allowBackup e configuração security no manifesto mesclado | P1 |

## Testes Android (quando aparelho/USB disponível)
| ID | Cenário | Critério objetivo | Prioridade |
|---|---|---|---|
| A01 | Instalação limpa, Android físico (Infinix/XOS; modelo, Android, patch, firmware registrados) | App abre, identidade correta, não pede permissões extras, nenhum dado sensível solicitado | P0 |
| A02 | Sem PC, IP inválido, PC desligado | estado claro de indisponibilidade; captura/canal não inicia ocultamente; nenhuma persistência de dados; retry limitado | P0 |
| A03 | Usuário recusa consentimento MediaProjection; revoga permissão | nenhum frame nem socket de mídia; interface informa cancelado e permanece utilizável | P0 |
| A04 | Consentimento aceito para sessão autorizada, usuário encerra via botão PARAR | notificação e stream encerrados em até 1s localmente; sem frames posteriores; novo compartilhamento exige novo consentimento | P0 |
| A05 | Serviço é encerrado pelo sistema/chip de projeção | callback encerra stream, recursos e indicador, mostra estado correto | P0 |
| A06 | Android bloqueado/tela apagada, rotação, outro app, multi-window e app protegido FLAG_SECURE | nenhuma tentativa de contornar tela protegida; pausa/encerramento conforme desenho; dimensões não corrompem; bloqueio sem auto-resume. App de teste, não app bancário real | P0 |
| A07 | Force-stop, matar processo, reiniciar telefone, revogar foreground/notifications | sessão encerra; não iniciar projeção automaticamente; nenhuma coleta silenciosa | P0 |
| A08 | Doze, App Standby, economia, bateria crítica, XOS restrições | encerramento seguro ou sessão visível; sem auto-resume; informar limitações, sem recomendar desligar proteção indiscriminadamente | P1 |
| A09 | UI tema escuro, fontes grandes, português, botão PARAR em tela e notificação | legível, utilizável, estado e destinatário inequívocos, sem prometer suporte a controle integral | P1 |
| A10 | Inspeção privacidade | nenhum frame ou segredo nos arquivos/cache/logcat; tela de permissões, senha e OTP manual; seleção single-app quando disponível | P0 |

## Testes ponta a ponta Android ↔ Windows (somente depois de implementar e autorizar instalação)
| ID | Cenário | Critério objetivo | Prioridade |
|---|---|---|---|
| E01 | Parear dois dispositivos próprios, QR efêmero e confirmação dupla | prova de posse/chaves específicas; convite vence, reutilização recusada; terceiros não entram | P0 |
| E02 | Rede Wi‑Fi, 4G/5G, CGNAT/relay, troca rede/offline 30s | captura limitada, perda de conexão encerra em prazo máximo acordado, fila limpa, não retoma sem consentimento | P0 |
| E03 | Rejeição TLS/hostname/cert errado/pin inválido, rede hostil | conexão falha sem fallback HTTP; estado claro e sem transmissão | P0 |
| E04 | Payload replay, duplicado, fora de ordem, session ID incorreto, expiração | rejeitados, nenhum gesto/execução, sem crash; frame de sessão antiga não exibido | P0 |
| E05 | Revogação em cada extremo, Windows bloqueado/ausente, Android bloqueado | sessão termina e novo acesso recusado até autorização local; nenhum acesso invisível | P0 |
| E06 | Malformado, frame >512 KiB, 1–2 fila, desconexões repetidas | rejeição controlada, uso de memória limitado, sem travamento; logs sem conteúdo | P1 |
| E07 | Firewall/bind e grants Tailscale | só Android autorizado pode acessar porta do Windows no tailnet; LAN/rede pública/hosts não autorizados recusados | P0 |
| E08 | Uso de dados móveis em 15/60 min e bateria | medir bytes, fps, RAM/CPU, queda de bateria, temperatura; avisar estimativa e limitar taxa; não extrapolar teste Wi‑Fi | P1 |
| E09 | Senha, autenticação, conteúdos sensíveis e instruções vindas de e-mail/site | não capturar/proceder quando contexto não permitido; sem acesso ao e-mail real nesta fase | P0 |

## Integrações futuras (fora do MVP)
Gmail por OAuth/API oficial e escopo mínimo; Proton Bridge desktop somente loopback em conta compatível; não supor API de controle Dot/ChatGPT; não extrair cookies/tokens/senhas ou automatizar CAPTCHA/consentimento. Qualquer integração deve passar por teste independente com identidade fictícia, consentimento explícito, revogação, tratamento de instruções de terceiros e segregação de contas.

## Registro de resultados
Ver `RESULTS.md`. Campos: data/hora, artefato/hash, versão/ambiente, identificação teste, operação/evidência, status e ação corretiva. Teste físico e assinatura release não podem ser marcados aprovados com simulação ou assinatura debug.
