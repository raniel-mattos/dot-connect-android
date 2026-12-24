# Dot Connect — integração assistida por provedor externo
Data de referência: 24/12/2026. Substitui a proposta de estabelecer transporte próprio no MVP; o documento DESIGN.md permanece opção futura, não requisito para este fluxo.

## Decisão
O usuário continua conversando pelo aplicativo oficial ChatGPT. Nosso APK é **uma ponte de orientação/handoff**, não uma implementação de acesso remoto ou cliente da Dot. Para a transmissão e os gestos, o usuário escolhe explicitamente uma sessão assistida de TeamViewer QuickSupport (primeira opção) ou RustDesk (alternativa), a partir do computador Windows autorizado. Pode também usar a ferramenta externa diretamente, sem instalar nosso APK: o aplicativo de ponte apenas centraliza instruções, abertura dos links oficiais e encerramento seguro.

Não existe API Dot para receber diretamente a mídia de um APK ou um suporte remoto que tenhamos verificado. A cadeia prática é:

Android próprio [QuickSupport/RustDesk, consentimento local] ⇄ provedor externo pela internet ⇄ Windows próprio [cliente oficial do provedor, janela visível] ⇄ Dot, SE os controles da sessão Windows do ChatGPT realmente oferecerem observação da janela e entrada permitida.

O último elo exige teste real. Se a Dot não tiver acesso a essa janela, se a janela remota aparecer preta ou se o Windows não estiver alcançável, o aplicativo não corrige essa limitação. O usuário pode conduzir a sessão manualmente e pedir orientação no ChatGPT.

## Provedor e consentimento
| Critério | TeamViewer QuickSupport | RustDesk |
|---|---|---|
| Receber suporte Android | QuickSupport, **não** Host; usuário aceita conexão e diálogo do sistema | Cliente oficial; Start Service e autorização do usuário, confirmação local de conexão |
| Controle de toque | OEM compatível; pode exigir add-on oficial dedicado ou universal, habilitado localmente; pode ser somente visualização | Serviço Input Control de acessibilidade do próprio RustDesk quando suportado, habilitado pelo titular; pode ser somente visualização |
| Windows | TeamViewer Remote cliente oficial do lado prestador de suporte | RustDesk desktop cliente oficial |
| Internet | Sessão pela infraestrutura do fornecedor; não necessita USB/mesma LAN | Servidores padrão do fornecedor ou instalação self-hosted conscientemente escolhida e administrada pelo usuário; não necessita USB |
| Negócio/preço | Termos/licença e eventuais restrições de uso pessoal/comercial do fornecedor devem ser conferidos antes de usar em trabalho | Termos, infraestrutura padrão e eventual login/licença dependem do fornecedor e versão |
| Confiança | Privacidade e processamento da sessão conforme fornecedor, não conforme o APK | Privacidade e processamento da sessão conforme fornecedor, especialmente se usar relay público |

Não instalar automaticamente; não assumir preço grátis nem conceder permissões em nome do usuário. Não encaminhar segredo/ID/PIN/Senha ou link de sessão via ChatGPT/Slack, QR próprio, clipboard ou logs do APK. O titular insere dados de conexão no cliente do provedor (Windows/Android) usando a própria interface. Evitar senha permanente/Easy Access/Host/serviço de boot. Sem compartilhamento de tela fora da solicitação explícita, transferência de arquivos, clipboard compartilhado, áudio, gravação, reinício ou elevação de privilégios. Desabilitar permissões extras no provedor quando houver opção; se não for possível limitar, manter somente visualização ou não iniciar.

## Módulo Android — UX e contrato de handoff
1. Tela inicial escura, explicação de que o controle é externo. Dois botões "TeamViewer QuickSupport" e "RustDesk"; "Sem preferência/Como testar" não inicia nada automaticamente.
2. Ao tocar num provedor, exibir confirmação local com nome do provedor, destino (computador próprio autorizado), finalidade/escopo (visualização primeiro), o que a ferramenta pode observar e o que o usuário precisa aprovar. Mostrar "Abrir site oficial" e "Voltar", sem campo de ID/PIN, senha, código, OTP nem importação de links.
3. Abrir somente URL pública, fixa, HTTPS, sem query/fragmento/identificadores. Não usar deep link privado não documentado, esquema customizado, acesso a outros pacotes, envio de Intent extras, WebView com JavaScript/bridge ou captura de clipboard. Caso não haja navegador, apresentar instrução de acesso manual, sem alternativa automática. Não preciso de permissão INTERNET para delegar a abertura da URL ao navegador externo.
4. O usuário decide se instala pelo site/loja oficial, abre o aplicativo do provedor, autoriza projeção e posteriormente controle de toque, quando compatível. A nossa ponte não invoca MediaProjection nem tem AccessibilityService para esse fluxo: o provedor gerencia a sessão. O botão "Já abri o provedor" significa **apenas** abertura/manual, jamais conexão confirmada. Não coletar status do app externo. A ponte não deve observar a janela Android nem tentar reconhecer automaticamente aprovação.
5. Depois do retorno, mostrar checklist de encerramento: parar conexão no provedor, parar compartilhamento da tela pelo indicador Android, fechar serviço e revogar Input Control se foi habilitado, fechar a sessão Windows. O botão "Finalizei" é declaração manual do usuário, não revogação técnica. Se o app retorna de sessão externa, não reinicia nem reabre coisas automaticamente.
6. Estado lógico visual: Idle → Chosen → Confirmed → OfficialSiteOpened → UserReportedInProvider → UserReportedEnded. Nenhuma mudança de estado libera acesso, nenhum token gerado/local, nenhuma automação/serviço permanente. Sem persistir histórico de sessão; pode guardar somente preferência cosmética de provedor, se solicitado.

Pseudocódigo Android Java (não implementa a conexão; URLs verificadas no site oficial):
```java
enum Provider {
    QUICKSUPPORT("https://www.teamviewer.com/en-us/download/android/"),
    RUSTDESK("https://rustdesk.com/docs/en/client/android/");
    final String url;
    Provider(String url) { this.url = url; }
}
// Chamar somente após usuário clicar explicitamente em "Abrir site oficial"
void openOfficialSite(Provider p) {
    try {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(p.url))
            .addCategory(Intent.CATEGORY_BROWSABLE));
    } catch (ActivityNotFoundException e) {
        // Exibir instrução neutra de abrir o site oficial manualmente.
    }
}
```
IDs de apps não inferidos; nenhuma URL contém segredo; ações limitadas a um enum allowlist. O provedor controla login e conexão, nunca o nosso app. Para abrir app instalado diretamente no futuro, validar identificador oficial e assinatura/distribuição, abrir apenas sua tela inicial com confirmação; nunca colar código/pedido remoto automaticamente.

## Roteiro de teste real sem USB (com autorização)
1. No Windows, o usuário verifica que o computador está online, acordado e no cliente desktop conectado ao ChatGPT/Dot. Abre/instala o cliente oficial do provedor escolhido, aceita licença e autentica pessoalmente. No Android, instala/abre QuickSupport pelo site/loja oficial (ou RustDesk pelo canal oficial), usando só Wi-Fi inicialmente e só leitura.
2. O titular abre sessão assistida no cliente Windows e usa os dados mostrados **diretamente nas interfaces do provedor**, não envia credenciais por conversa. No Android aceita solicitação verificando a identidade do prestador, confirma diálogo de captura do SO; se houver add-on de fabricante e desejar controle, autoriza manualmente. Manter ambas as telas visíveis. Não usar app financeiro, senha, mensagens, documentos privados, pagamentos, permissões de conta ou campos de autenticação durante teste.
3. Usuário abre uma tela de teste neutra (Calculadora ou outro app sem dados). Verifica visualmente que o Windows mostra a tela Android. Caso não, parar e testar compatibilidade com OEM/versões; **não** contornar FLAG_SECURE, lock screen ou mensagens pretas. Se autorizado controle, Windows executa um toque de teste explícito e reversível (ex.: 2 + 3 na Calculadora). A Dot só replica se ferramenta legítima de controle da janela Windows estiver disponível e houver autorização; não usar ADB, shell de injeção, hooks, APIs de acessibilidade ad hoc, transferência de credenciais ou emulador de gestos fora das APIs autorizadas. A Dot lê estado visível via UI, não inspeciona código do app remoto nem extrai dados do provedor.
4. Encerrar e verificar que a visualização/input cessaram, sem acesso ainda permitido. Repetir em **dados móveis reais** com Wi-Fi Android desligado; Windows pode permanecer em sua rede fixa. Verificar novamente aceitação local, imagem, toque permitido e stop. Internet em ambas as pontas é necessária, mas rede móvel pode ter CGNAT, latência, relay, consumo elevado ou bloqueio. Nenhuma promessa de "qualquer lugar" sem esse teste. Não tentar modificar firewall/roteador ou desativar mecanismos de segurança para recuperar conexão.
5. Testes negativos: recusar conexão no Android; encerrar manualmente durante visualização; bloquear tela; desconectar rede; tentar conectar depois sem novo aceite; verificar que não há acesso invisível nem retomada automática. Se provider não permite cumprir estes critérios, escolher outro, restringir a visualização ou abandonar.

## Critério de conclusão
Ponte pode ser declarada pronta quando links oficiais, confirmação, estados declarativos e instruções de encerramento forem testados no Android. **Espelhamento/controle da Dot só pode ser declarado após teste integrado no Windows real** (imagem observável, ação inofensiva e encerramento comprovados). Se a integração falhar, reportar exatamente qual elo falhou. Não pressupor que App ChatGPT em Android possa controlar Windows, que exista endpoint da Dot no APK, ou que acesso ao computador Windows permita inerentemente manusear toda janela do telefone. Não tratar a assistência de terceiros como integração oficial ChatGPT.

## Referências públicas dos fabricantes
- [TeamViewer: suporte assistido Android](https://www.teamviewer.com/en/global/support/knowledge-base/teamviewer-classic/mobile/android/remote-control-an-android-device-via-attended-access/)
- [TeamViewer: add-on universal (compatibilidade)](https://www.teamviewer.com/en/global/support/knowledge-base/teamviewer-classic/mobile/android/universal-add-on-for-android/)
- [TeamViewer: QuickSupport somente recebe assistência](https://www.teamviewer.com/en-us/solutions/use-cases/quicksupport/)
- [TeamViewer: download Windows](https://www.teamviewer.com/en-us/download/windows/)
- [RustDesk: documentação oficial Android](https://rustdesk.com/docs/en/client/android/)
- [RustDesk: documentação de clientes](https://rustdesk.com/docs/en/client/)
- [RustDesk: riscos de golpes e distribuição](https://www.rustdesk.com/blog/rustdesk-and-remote-access-scams/)
- [Android: intents e ausência de app](https://developer.android.com/training/package-visibility/use-cases)

**Status deste trabalho:** somente projeto e pesquisa. Nenhum download, instalação, sessão ou acesso de terceiro foi iniciado.
