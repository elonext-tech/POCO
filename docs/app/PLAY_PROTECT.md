# Bloqueio do Play Protect: causa e correção

**Estado: corrigido.** A 0.13.2 foi instalada no POCO em 28/12/2026 com a verificação ligada (`reports/app/POCO-2026-12-28.md`). As versões seguintes, com sobreposição, atualização pelo aplicativo, brilho e Não perturbe, ainda não foram instaladas no celular.

## Causa

A 0.13.0 passou a declarar dois serviços no manifesto: leitura de notificações (`BIND_NOTIFICATION_LISTENER_SERVICE`) e acessibilidade (`BIND_ACCESSIBILITY_SERVICE`). A proteção contra fraude do Play Protect considera de alto risco o aplicativo instalado por arquivo que use SMS, leitura de notificações ou acessibilidade. O aviso visto no celular, sobre dados sensíveis, roubo de identidade e fraude financeira, é o texto dessa proteção.

Basta declarar: estar desligado no Android não muda o resultado. Por isso não é falso positivo, e a correção é no aplicativo.

`READ_SMS` e `RECEIVE_SMS` nunca foram pedidas. As mensagens SMS abrem prontas e quem envia é o dono.

`INSTALL_FAILED_USER_RESTRICTED` só diz que o celular recusou. No HyperOS o mesmo código aparece quando o pedido "Instalar via USB" expira ou é negado. O roteiro 0.13.2 pergunta qual aviso apareceu e grava a resposta.

## O que mudou na 0.13.2

- Os dois serviços saíram do manifesto e do código do APK.
- O APK de teste deixou de ser depurável.
- `PlayProtectTest` falha se um acesso bloqueado voltar, e o kit se recusa a empacotar um APK assim.
- Quem pede uma função retirada ouve que esta versão não faz isso e qual é o caminho.

| Função | 0.13.2 | No lugar |
|---|---|---|
| "Quem me mandou mensagem", resumo dos avisos | retirada | abrir o aplicativo de mensagens |
| Responder pela notificação | retirada | "manda no WhatsApp dizendo…": texto pronto, o dono envia |
| "Que música é essa" | retirada | abrir o tocador; tocar, pausar e pular continuam |
| Clicar, rolar e escrever em outros aplicativos | retirada | abrir o aplicativo ou "procura… no YouTube" |
| Ler o que está na tela | continua | captura do Android, com autorização a cada uso |

O código retirado está em `app/src/restrito` e só entra com `-PelonextRestrito=true`.

## Permissões que ficam

Nenhuma é obrigatória para começar.

| Permissão | Para quê | Quando pede |
|---|---|---|
| `RECORD_AUDIO` | voz | no primeiro uso da voz |
| `CAMERA` | "olha isso" | no pedido |
| `READ_CALENDAR` | compromissos, só leitura | na primeira pergunta |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | rotinas por lugar, raio de 150 m; nunca em segundo plano | ao salvar um lugar |
| `POST_NOTIFICATIONS` | lembretes e escuta ligada | em Lembretes |
| `POST_PROMOTED_NOTIFICATIONS` | a escuta ligada no topo da tela (Android 16 ou mais novo) | normal, sem pedido; a pessoa desliga em Ghost One |
| `SYSTEM_ALERT_WINDOW` | cápsula animada GHOST ONE sobre outros aplicativos (0.18.2, a pedido do proprietário) | só se o dono ligar nas configurações; desliga em GHOST ONE |
| `PACKAGE_USAGE_STATS` | saber se um jogo está aberto | só se o dono ligar nas configurações |
| `WRITE_SETTINGS` | mudar só o brilho, quando o dono pede (0.19.0, a pedido do proprietário) | só se o dono ligar nas configurações; sem ela, abro o painel |
| `ACCESS_NOTIFICATION_POLICY` | ligar e desligar o Não perturbe; não lê notificações (0.19.0, a pedido do proprietário) | só se o dono ligar nas configurações; sem ela, abro o painel |
| `REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION` | atualizar o próprio ELONEXT (0.18.2) | só se o dono ligar "Permitir desta fonte" |
| `INTERNET`, `ACCESS_NETWORK_STATE` | baixar modelos escolhidos | não pergunta |
| `FOREGROUND_SERVICE` e tipos microfone e captura de tela | escuta ligada e captura pedida | com notificação visível |
| `RECEIVE_BOOT_COMPLETED`, `SET_ALARM`, `USE_BIOMETRIC` | lembretes após reiniciar, alarme, trava de telas | não pergunta |

Contatos, chamadas, SMS e lista completa de aplicativos: não são pedidos.

**Risco aberto da sobreposição.** O bloqueio de 28/12 foi atribuído à leitura de notificações e à acessibilidade, que continuam fora. A sobreposição é outra permissão sensível: não há prova, no celular, de como o Play Protect reage a ela. Se bloquear, retire a permissão do `AndroidManifest.xml`: a cápsula some e o aviso compacto do Android volta sozinho. No Android 15 ou mais novo, com APK instalado fora da loja, a chave pode aparecer cinza até a pessoa abrir as informações do aplicativo › três pontos › Permitir configurações restritas.

## Auditoria de 29/12/2026: dá para recuperar as funções retiradas?

| Função retirada | Decisão na 0.19.0 | Motivo |
|---|---|---|
| Leitura de notificações | continua fora do APK oficial; na edição restrita ganhou contar, importantes, última mensagem de alguém e abrir | declarar o serviço é o gatilho do bloqueio em instalação por arquivo |
| Responder pela notificação | continua fora; no lugar, a conversa do contato abre no WhatsApp com o texto | depende da leitura de notificações |
| Toque na tela | continua fora; no lugar, endereços públicos dos aplicativos abrem busca, perfil e conversa | gatilho do bloqueio; e a política da Play proíbe acessibilidade que inicia, planeja e executa sozinha |
| Voltar para a tela inicial | funciona sem acessibilidade | é uma tela comum do Android |

Os serviços da edição restrita seguem com `isAccessibilityTool="false"`: o ELONEXT não é uma ferramenta para pessoas com deficiência e não pode dizer que é.

**Caminhos oficiais para as funções retiradas voltarem**, todos com decisão do proprietário: conta de desenvolvedor verificada e distribuição pela Google Play, com aviso destacado e declaração do uso; ou contestação do aviso do Play Protect pelo [formulário](https://support.google.com/googleplay/android-developer/contact/protectappeals?hl=en). Nenhum garante aprovação. Para a contestação são necessários: APK assinado com a chave oficial e seu SHA-256, print e texto exato do aviso, a tabela de permissões acima, a política de privacidade publicada e a explicação do uso de cada serviço. Hoje não há aviso a contestar: a versão oficial não declara os dois serviços.

## Resto da auditoria

- **Serviços:** os exportados exigem permissão do Android ou conferem quem chama (`BridgeService`). Os demais são internos.
- **Código:** nada é baixado para executar. Os downloads são modelos, conferidos por SHA-256. O motor de linguagem é um executável que já vem no APK.
- **Dependências:** nenhuma acrescenta permissão perigosa além das listadas; `voice`, fora do APK, só pede microfone.
- **Assinatura:** o APK de teste usa chave de depuração, esquema v2. Serve para teste e identifica um desenvolvedor desconhecido: o Play Protect ainda pode pedir para **verificar** o aplicativo. É uma análise normal.
- **targetSdk 35:** aceito para instalar por arquivo. A Google Play exige 36 em aplicativos novos e atualizações desde 31/08/2026.

## Se o Play Protect bloquear de novo

Não desative a proteção nem force a instalação. Grave o aviso pelo roteiro. Só com a 0.13.2 bloqueada sem declarar acesso restrito faz sentido contestar: o caminho está na [orientação do Google para desenvolvedores](https://developers.google.com/android/play-protect/warning-dev-guidance).

## Teste interno da Google Play

É o caminho mais estável para distribuir. Depende do proprietário:

1. conta no Play Console com identidade verificada;
2. assinatura com a chave dele, que não está nesta máquina;
3. targetSdk 36 e pacote AAB, ainda não feitos;
4. formulário de segurança dos dados e política de privacidade;
5. ordem expressa, porque a regra do projeto não permite release durante os pilares.

A versão que vai para lá também deve sair sem acessibilidade: a política da Play não permite usar essa API em agentes que decidem e agem sozinhos. A leitura de notificações precisaria de declaração e análise próprias.

No Brasil, desde 30/09/2026 há verificação de desenvolvedor para lojas participantes. Instalação por ADB está fora dessa exigência.

## Fontes, consultadas em 28/12/2026

- [Orientação para avisos do Play Protect](https://developers.google.com/android/play-protect/warning-dev-guidance), [permissões sensíveis](https://support.google.com/googleplay/android-developer/answer/16558241), [acessibilidade](https://support.google.com/googleplay/android-developer/answer/10964491) e [nível de API](https://support.google.com/googleplay/android-developer/answer/11926878): lidas pelo resumo da busca; as páginas não abriram nesta rede.
- [Verificação de desenvolvedor](https://developer.android.com/developer-verification): página aberta.
- [Piloto no Brasil, 2024](https://tiinside.com.br/26/06/2024/google-inicia-piloto-de-novo-play-protect-contra-fraudes-no-brasil/) e [Google Brasil](https://blog.google/intl/pt-br/produtos/android-chrome-play/android-protegendo-os-brasileiros-contra-roubo-de-celular-e-fraude/): resumo da busca.
