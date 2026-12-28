# Segurança do aplicativo

Revisão de 28/12/2026 sobre a 0.15.0. Feita por quem escreveu o código: uma auditoria independente continua pendente.

## Corrigido nesta versão

| Achado | Risco | Correção | Prova |
|---|---|---|---|
| A tela principal usava `singleTask` com a afinidade padrão | outro app podia se colocar na mesma tarefa e imitar a tela (sequestro de tarefa) | `taskAffinity=""` | regra em `tests/policy`; abrir, sair e voltar no emulador API 36 |
| "Compartilhar imagem" aceitava qualquer endereço, inclusive `file:` | um app podia apontar para um arquivo interno do ELONEXT | só `content:` de outro aplicativo | compila e passa no lint; **sem teste automático próprio** |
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
| Firebase Authentication e App Check | exigem o projeto Firebase do proprietário e a integração com o NEXUS, que ele ainda não autorizou. Hoje o app não tem conta nem servidor próprio |
| Play Integrity | só vale com um servidor que confira a resposta. Num APK instalado fora da Play, `appRecognitionVerdict` tende a vir como não reconhecido: exigir esse sinal bloquearia o APK legítimo. Começar só observando |
| Chaves de Groq, Gemini, OpenRouter e Supabase | ficam no servidor do NEXUS; o app deve receber só um acesso curto e revogável |
| Chave oficial de assinatura | está só com o proprietário; o APK de teste usa a chave de teste |

Por decisão, o app não bloqueia aparelho com root, captura de tela nem emulador: isso impediria a homologação e não protege segredo nenhum, porque não há segredo no APK.
