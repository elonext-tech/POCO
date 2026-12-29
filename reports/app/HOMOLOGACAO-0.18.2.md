# Homologação da 0.18.2

29/12/2026. Nada desta versão foi instalado em aparelho físico ainda: a última prova no POCO é a da 0.13.2.

## Situação de cada recurso

| Recurso | Situação | Base |
|---|---|---|
| Comandos nativos (abrir, mídia, volume, lanterna, alarme) | Pronto | Testes do núcleo e roteiro da 0.13.2 no POCO |
| Agenda, notas, tarefas e lembretes | Pronto | Testes do núcleo e roteiro da 0.13.2 no POCO |
| Memória e aprendizado | Pronto | Testes do núcleo |
| Central NEXUS | Pronto | Homologação real da central |
| Gerenciador de atualizações | Beta | Testes automáticos; o ciclo com a chave oficial espera a primeira versão publicada |
| Assistente de voz, TITAN e NOVA | Beta | Reconhecedor compacto medido em computador |
| Palavra de ativação e segundo plano | Beta | Depende de cada fabricante; sem prova física nesta versão |
| Robô e GHOST ONE | Beta | Emulador; falta a gravação no POCO |
| Visão e pesquisa online | Beta | Emulador e testes do núcleo |
| Automações por horário, lugar e bateria | Beta | Testes do núcleo |
| Ler notificações e a música de outros aplicativos | Indisponível | Exige `NotificationListenerService` |
| Responder dentro da notificação de outro aplicativo | Indisponível | Exige o mesmo serviço |
| Tocar, rolar e escrever em outros aplicativos | Indisponível | Exige `AccessibilityService` |

## O que saiu por causa do Play Protect e o que ocupa o lugar

O Play Protect bloqueou no POCO o arquivo que declarava os serviços de notificações e de acessibilidade. Eles continuam no código, só na edição `restrito`, e não são contornados. No lugar, com recursos oficiais:

| Pedido | Agora |
|---|---|
| "Responde a Ana dizendo já vou" | Mensagem pronta no WhatsApp; a pessoa escolhe a conversa e envia |
| Mensagem recebida | Selecionar o texto e tocar em "Perguntar ao ELONEXT", ou compartilhar |
| "Fecha o aplicativo" | Volta para a tela inicial |
| "Abre o YouTube e clica em..." | Abre o aplicativo e avisa que o toque é da pessoa |
| Pedir sem abrir o aplicativo | Campo "Escrever" na notificação da escuta, só com o celular desbloqueado |

A atualização pelo aplicativo usa `REQUEST_INSTALL_PACKAGES`. A reação do Play Protect a essa permissão precisa ser conferida no POCO antes da promoção para Estável.

## Verificações

Ver a seção de testes do CHECKPOINT. O assinador passou num Windows do Actions com chave de teste (execução 52497279275).
