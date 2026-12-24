# Dot Connect — Android

> **Protótipo de portfólio v0.1.0 | Java · Android SDK · MediaProjection**

Aplicativo Android independente para explorar compartilhamento de tela com consentimento explícito, gestão do ciclo de vida de sessões e integração assistida com ferramentas oficiais de suporte remoto. O objetivo é fornecer uma experiência segura de apoio remoto ao dono do aparelho, mantendo o aplicativo oficial de conversação como canal separado.

## Estado do projeto

- Implementado: interface escura, solicitação de autorização do sistema, notificação persistente, captura de preview local em memória, encerramento por ação local ou timeout, atalhos para provedores de suporte remoto.
- Verificado: compilação, integridade do APK, alinhamento, assinatura de desenvolvimento e inspeção das permissões.
- Pendente: teste em aparelho real, transporte autenticado próprio, conexão remota ponta a ponta e validação do controle por assistente através do Windows.

**Este não é um produto oficial do ChatGPT/OpenAI, nem uma implementação de controle remoto direto.** A transmissão e o controle de toque, quando compatíveis, dependem de um provedor externo de suporte assistido e do consentimento local. O aplicativo não coleta credenciais nem transmite quadros de tela.

## Tecnologias e arquitetura

- Java nativo, Android SDK API 33 (minSdk 26), sem bibliotecas de runtime externas.
- MediaProjection, serviço em primeiro plano (foreground service), notificação de sessão e callback de encerramento.
- Manifesto restrito, sem INTERNET, AccessibilityService ou acesso a arquivos; sem autorização automática.
- Processo de compilação documentado por ferramentas oficiais Android SDK (aapt2, D8, zipalign e apksigner), assinatura de teste gerada localmente.

A arquitetura futura com pareamento autenticado e rede privada está descrita em [docs/ARQUITETURA_FUTURA.md](docs/ARQUITETURA_FUTURA.md). O desenho de integração assistida está em [docs/INTEGRACAO_ASSISTIDA.md](docs/INTEGRACAO_ASSISTIDA.md). Os resultados de QA estão em [qa/RESULTS.md](qa/RESULTS.md).

## Privacidade e comportamento de segurança
- A ação Iniciar sessão local solicita MediaProjection ao Android em toda sessão; sem consentimento, não captura.
- Notificação foreground persistente com botão Encerrar. Permissão de notificações é necessária no Android 13, e desativá-la encerra a sessão.
- Encerramento ao bloquear/desligar tela, remover tarefa, após 15 minutos, ou por revogação do sistema. Serviço não reinicia por conta própria.
- Capturas ficam na RAM por até o tempo da sessão, apenas último quadro de preview, sem arquivo, backup, upload ou logging. Não há INTERNET, armazenamento, AccessibilityService, ADB, credenciais nem coleta de OTP no manifesto/app.
- `FLAG_SECURE` na tela de controle; demais superfícies protegidas pelo Android não são capturadas. Não tente contornar as proteções.

## Compilação
Depois de instalar Android SDK API 33 e build-tools 33.0.2, execute `./build.sh` com `ANDROID_HOME` apontando para o SDK. APK assinado com chave de teste em `build/dot-connect.apk`. Se o host tem somente Java Runtime, o script aceita `ECJ_JAR` apontando para o Eclipse ECJ 3.38.0 oficial. A detecção de provedor externo usa identificador do pacote e loja de origem declarada pelo Android; não é verificação criptográfica de assinatura do APK de terceiros. Em caso de dúvida, abra o endereço oficial em vez de confiar em instalação existente. Chave debug local não deve ser compartilhada. Não há necessidade de Android Studio/Gradle para este MVP.

## Roteiro de teste manual (Android 13; versões superiores não validadas)
1. Instale o APK e abra Dot Connect: status sem sessão.
2. Toque Iniciar, negue notificações: captura não inicia. Autorize e volte a tocar. Cancele diálogo de captura: status permanece inativo.
3. Inicie e autorize o diálogo Android. Verifique indicador do SO e notificação. Abra uma tela pública sem dados pessoais, retorne ao Dot Connect e use o botão de preview (tela Dot Connect usa FLAG_SECURE, quadros podem ficar pretos).
4. Toque Encerrar no app e, em outra sessão, na notificação; confirme que notificação e captura desapareceram.
5. Inicie nova sessão, bloqueie/desligue a tela; confirme captura encerrada e que desbloqueio não reinicia. Teste também remover tarefa e revogação do Android.
6. Verifique os atalhos ChatGPT/Gmail/Proton e QuickSupport/RustDesk, incluindo cancelamento do diálogo, fallback ao endereço oficial e encerramento da captura local antes de abrir um provedor; cada um deve abrir app/navegador externo; não há campos de login no Dot Connect.

## Verificação automatizada

```bash
# Inspecionar permissões e configuração do manifesto, sem instalar o app
python3 qa/check_static.py

# Quando o APK tiver sido compilado, verificar assinatura, alinhamento e manifesto binário
ANDROID_HOME=/caminho/do/sdk bash qa/verify_apk.sh build/dot-connect.apk
```

O workflow de análise estática executa apenas as verificações de fontes e manifesto; aprovação desse workflow não comprova compilação, instalação, conexão remota ou execução física em Android.

## Limitações
Não há teste em aparelho/emulador nesta etapa até disponibilidade de ambiente Android. Não se garante comportamento de versões futuras do XOS. Nenhuma API de integração privada do Dot foi pressuposta. A conexão remota dependerá de arquitetura de sessão autenticada, pareamento, criptografia e controles de revogação validada separadamente.
