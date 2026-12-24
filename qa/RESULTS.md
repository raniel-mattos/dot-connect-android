# QA — resultados observados

- Projeto Android e APK ainda não disponíveis na inspeção inicial; nenhuma execução pretendida.
- Revisão inicial da proposta de conexão `docs/ARQUITETURA_FUTURA.md`: arquitetura documentada (Tailscale privado e TLS, consentimento por sessão, expiração/stop/revogação; sem controle no MVP). Isto não comprova implementação.
- Testes físicos A01–A10 e E01–E09: **NÃO EXECUTADOS** (nenhum aparelho físico disponível no ambiente de teste).
- Não houve acesso a conta/dispositivo pessoal nem envio de informações.

## Revisão estática de fontes (MVP local, primeira versão)
Executado `python qa/check_static.py`, sem instalação:
- S01/S02 **PASSOU — fonte**: permissões FOREGROUND_SERVICE e POST_NOTIFICATIONS; nenhuma INTERNET, acessibilidade, áudio, boot ou permissões de coleta; Activity única launcher exportada, serviço privado tipo mediaProjection.
- S04 **PASSOU — fonte, somente protótipo local**: cleartext desabilitado; sem permissão de internet no manifesto, conexão remota explicitamente indisponível na UI. Não há transporte para testar TLS.
- S06 **revisão parcial — fonte**: sem gravação de frames em disco, sem logs de conteúdo, frame recente mantido em RAM, backup desabilitado, FLAG_SECURE na UI. Não verificado em runtime.
- S03/S05 **revisão parcial — fonte**: consentimento por sessão, notificação necessária, foreground antes da projeção, callback antes de virtual display, monitor de lock/notificação, encerramento por tela apagada/task removida e prazo 15min. Foram sinalizadas potenciais melhorias ao implementador (atalhos externos encerrando captura antes de abrir outros apps; negar nova ACTION_START enquanto serviço finaliza). Teste de sessão/stop não executado.
- S07 **BLOQUEADO**: APK não existia na hora da inspeção inicial. Script checará hash/ZIP; apksigner e aapt necessários para validação final.
- S08 **BLOQUEADO parcialmente**: targetSdk=33/minSdk=26; ferramenta API 33 e assinatura debug no build.sh. Não se trata de release pública/produção; requer teste físico e revisão API moderna antes de distribuição. Não declarar Android 14+ compatível com base na compilação.

## Verificação do APK efetivo — executada 24/12
- SHA256 `b3a6817d366d85566f1aac33f9767dc431c3b3109556ff173c362f7a2a81aa7d`; tamanho 20.984 bytes. Comandos de verificação em `verify_apk.sh`.
- S07 **PASSOU PARA PILOTO**: `apksigner verify --verbose --print-certs` verificou esquemas v2 e v3; 1 certificado `CN=Android Debug, O=Android, C=BR` SHA256 `3e25ba1fa6ecbb23ede6df46d7f133ac38b4f983738d866d203b3979ff3cd576`. Assinatura **debug, não release**. `zipalign -c 4` retornou exit 0; `unzip -t` sem erro, DEX e manifesto binário presentes; 7 arquivos, nenhuma chave privada pelo nome.
- S01/S02/S04 **PASSOU — APK efetivo**: pacote br.com.dotconnect 0.1.0; min26, target33. Somente FOREGROUND_SERVICE/POST_NOTIFICATIONS. `aapt dump xmltree` confirma allowBackup=false, usesCleartextTraffic=false; launcher exportado, serviço privado com stopWithTask e tipo mediaProjection. Sem INTERNET. Duas queries de pacotes para lançamento de QuickSupport/RustDesk (não são permissões).
- S03/S05/S06 **revisão estática, não runtime**: verificadas correções de stop antes de abrir atalhos e guard finishing; UI passou a alertar não compartilhar segredos. Atalhos de fornecedores exigem confirmação e verificam instalador informado pelo SO; isso é heurística de origem, não verificação criptográfica do fornecedor. A abertura de provedor externo não comprova que este funciona, tenha sido instalado ou conectado; a sessão externa é responsabilidade do provedor e deve ser encerrada nele. Nenhuma execução.
- S08 **parcial**: APK existente e assinado por chave debug; não verificado release público, cadeia de reprodutibilidade independente, nem target atual para Play. 
- A01–A10/E01–E09 **NÃO EXECUTADOS**. Nenhum aparelho/Windows remoto usado; ausência de transmissão nativa é projeto/fonte, não teste real. Não afirmar instalação, conexão, controle Dot ou integração Gmail/Proton.
