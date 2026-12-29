# Segurança do aplicativo

Revisão de 28/12/2026, até a 0.16.0. Feita por quem escreveu o código: uma auditoria independente continua pendente.

## Achados do NEXUS sobre o aplicativo (0.16.0)

| Achado | Decisão | Prova |
|---|---|---|
| P1: R8 desligado | **mantido desligado.** Encolher o código não protege segredo, e não há segredo no APK. Ligar o R8 muda reflexão, JNI e serialização de um app que ainda não rodou inteiro no POCO: o risco é maior que o ganho. Rever depois da homologação física | — |
| P2: outro app podia pôr texto na conversa por `ShareEntry` | corrigido: o texto aparece e só entra com "Usar" | emulador, em `reports/app/HOMOLOGACAO-0.16.0.md`, e `OtherAppsTest` |
| P3: a ponte contava os modelos instalados a app não aprovado | corrigido: `health()`, `status()` e `contract()` só dizem que falta aprovação | `OtherAppsTest`: aplicativo não aprovado recebe só o protocolo; identidade ambígua é recusada |

Na integração com o NEXUS: credencial do aparelho cifrada no Keystore e fora do backup, só HTTPS, sem redirecionamento, resposta com tamanho limitado e nada recebido vira ação. Detalhes: [NEXUS.md](NEXUS.md).

## Corrigido na 0.15.0

| Achado | Risco | Correção | Prova |
|---|---|---|---|
| A tela principal usava `singleTask` com a afinidade padrão | outro app podia se colocar na mesma tarefa e imitar a tela (sequestro de tarefa) | `taskAffinity=""` | regra em `tests/policy`; abrir, sair e voltar no emulador API 36 |
| "Compartilhar imagem" aceitava qualquer endereço, inclusive `file:` | um app podia apontar para um arquivo interno do ELONEXT | só `content:` de outro aplicativo | `OtherAppsTest`: `file:`, `http:` e endereço do próprio ELONEXT são recusados |
| A busca por credenciais no Git não conhecia Groq, OpenRouter nem Supabase | uma chave desses serviços passaria | formatos acrescentados à regra | `tests/policy` |

## Conferido, sem mudança

| Item | Situação |
|---|---|
| Chaves privadas no APK | nenhuma: gitleaks no conteúdo extraído, mais busca por Groq, Gemini, OpenRouter, JWT e `service_role` |
| Chaves no histórico do Git | 580 avisos do gitleaks em 219 commits, todos em `registry/`, `dashboard/` e `PILLAR_01_ACCEPTANCE.md`. São hashes e nomes de evidência; nenhum em `app/` ou `assistant/` |
| Android Keystore | memória sensível e rosto cifrados com AES-GCM; o IV é gerado pelo Keystore a cada gravação. Na cópia com senha, sal e nonce são aleatórios |
| HTTPS | sem HTTPS, só endereço numérico da rede da casa, escolhido pelo proprietário (`HomeAddress`). A central usa chave fixada (`PinnedTls`) |
| Componentes exportados | oito, com lista travada em `tests/policy`. A ponte confere pacote e certificado e depende da aprovação do proprietário; `TestEntry` só existe no APK de teste e exige DUMP |
| Intenções maliciosas | uma rotina só roda com a chave da nossa notificação; o pedido de conexão só abre a tela, sem conceder nada |
| Permissões | as 15 de antes, travadas em `tests/policy` |
| Backup do Android | desligado (`allowBackup=false`) |
| Registros do sistema | trazem identificador, rota e tempo, sem texto de pedido nem de resposta. O que vai à auditoria passa pelo `Redactor` |
| Texto de páginas e documentos | entra marcado como dado, sem poder abrir turno nem virar instrução (`InjectionGuard`, `SafetyAndRecoveryTest`) |
| Ferramentas por aplicativo | cada cliente da ponte só usa o que o proprietário marcou |
| Ações sensíveis | ligação, mensagem, evento e exclusão pedem "confirmo"; pagamento é recusado |
| MD5 no código | só confere a soma que o próprio formato ZIM traz; a confiança vem do SHA-256 |

O semgrep deu 23 avisos e o mobsfscan, 2 erros. Os 2 erros são o sequestro de tarefa, corrigido. Os demais foram conferidos um a um: caem nos itens da tabela, em expressões regulares fixas do código, nas que o próprio usuário digita (com trava contra travamento) ou no motor de conversa, que o app inicia de dentro do próprio APK.

## Não ativado, à espera do proprietário

| Item | Por que ainda não |
|---|---|
| App Check | preparado e só em medição: [APP_CHECK.md](APP_CHECK.md). O login com Google acontece na página da central, sem Firebase no APK |
| Play Integrity | só vale com um servidor que confira a resposta. Num APK instalado fora da Play, `appRecognitionVerdict` tende a vir como não reconhecido: exigir esse sinal bloquearia o APK legítimo. Começar só observando |
| Chaves de Groq, Gemini, OpenRouter e Supabase | ficam no servidor do NEXUS; o app recebe só a credencial do próprio aparelho |
| Chave oficial de assinatura | está só com o proprietário; o APK de teste usa a chave de teste |

Por decisão, o app não bloqueia aparelho com root, captura de tela nem emulador: isso impediria a homologação e não protege segredo nenhum, porque não há segredo no APK.
