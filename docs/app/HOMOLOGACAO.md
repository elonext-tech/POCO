# Homologação do aplicativo 0.13.0

> **0.13.2:** a instalação da 0.13.1 no POCO foi bloqueada pelo Play Protect. Leitura de notificações e toque na tela saíram do APK; as linhas abaixo sobre eles valem só para a 0.13.0. Os 30 testes físicos atuais estão em `tools/homologation/app_physical.ps1`. Veja [PLAY_PROTECT.md](PLAY_PROTECT.md).

Resultado real de cada cenário pedido. "Emulador" é Android 16 (API 36) x86_64 sem aceleração, sem modelos de IA: prova comportamento, não desempenho de POCO. "Teste" é teste automático no computador. Nada aqui foi visto em aparelho.

| Cenário | Resultado | Onde |
|---|---|---|
| Instalação | passou | emulador |
| Inicialização | passou, depois de corrigir uma queda ao abrir | emulador + `PocoRuntimeTest` |
| Primeiro acesso | passou: configuração em 5 passos, com "Pular tudo" | emulador |
| Concessão de permissões | passou: o microfone é pedido ao tocar em Falar | emulador |
| Reconhecimento de voz | **pendente** | a biblioteca de voz só existe para arm64 |
| Comandos naturais e informais | passou por texto: volume, lembrete, "abre o zap", "liga pro meu contato", "repete" | emulador + `MinimumCommandsTest`, `InstantWordsTest` |
| Abertura de aplicativos | passou com o Relógio; aplicativo ausente é informado | emulador |
| Respostas por voz | **pendente** | aparelho |
| Interrupção de resposta por voz | **pendente** | aparelho |
| Comandos consecutivos | passou por texto | emulador |
| Memória após reinicialização | passou após encerrar o processo e após atualizar | emulador |
| Inferência offline | **pendente** | o motor e os modelos rodam em arm64 |
| Falta de internet | passou: o app abre e atende em modo avião | emulador |
| Falta de memória | só por teste | `RuntimeVerdictTest` |
| Microfone ocupado | **pendente** | aparelho |
| Tela bloqueada | **pendente** | aparelho |
| Aplicativo minimizado | **pendente** com a escuta ligada | aparelho |
| Economia de bateria | passou com bateria simulada em 9% | emulador |
| Aquecimento | passou com estado térmico simulado 4: orçamento de 764 para 369 MB, geração bloqueada, aviso na tela inicial | emulador |
| Encerramento e recuperação de processo | passou: conversa, memória e "continua de onde paramos" | emulador |
| Cancelamento | passou: "cancela" descarta a ação que esperava confirmação | emulador |
| Revogação de permissões | passou com microfone e contatos | emulador |
| Uso com outros aplicativos | **pendente** | aparelho |
| Estabilidade durante jogos | **pendente** | aparelho |
| Atualização sem perda de dados | passou da 0.12.0 para a 0.13.0 com a mesma chave | emulador |
| Central de Permissões | passou: cada acesso mostra finalidade, estado e botão | emulador |
| Agenda | passou: pede a permissão na primeira pergunta; leu hoje e amanhã | emulador |
| Ler notificações | passou: mostrou quem escreveu, escondeu um código e não guardou o conteúdo no histórico | emulador |
| Responder notificação | só por teste; **pendente** com um mensageiro real | `PhoneWordsTest` |
| Tocar em outro aplicativo | passou: abriu o Relógio e foi para o cronômetro. Com uma permissão do Android na frente, parou sem tocar | emulador + `ScreenAgentTest` |
| Notas, listas e resumo do dia | passou por texto | emulador |
| Baixar só no Wi-Fi | **pendente** | aparelho |
| Outras marcas | **pendente**: só o Android padrão do emulador foi usado | aparelho |

## Roteiro no POCO X8 Pro

Com notebook Windows, `tools/homologation/app_physical.ps1` instala, mede e guarda as respostas de 30 itens num relatório (uso em [app/README.md](../../app/README.md)). Sem notebook, siga a tabela.

Instale como em [app/README.md](../../app/README.md) e baixe os modelos. Anote passou ou falhou, e o que apareceu na tela.

| # | Passo | Esperado |
|---|---|---|
| 1 | Abrir o app três vezes, fechando pelos recentes | abre sem cair; anotar o tempo até a tela inicial |
| 2 | Central › Diagnóstico | a linha "Aparelho reconhecido" mostra o modelo certo e "Perfil", "calor", "RAM" e "bateria" preenchidos |
| 3 | Ativar o assistente e dizer: "IT, abre FF", "Abre Free Fire", "Abre o Zap", "Abre WhatsApp" | cada aplicativo abre; anotar o texto reconhecido quando errar |
| 4 | "Liga para meu contato", depois "cancela" | pede confirmação e não liga |
| 5 | "Me lembra disso amanhã", "Repete", "Fala mais baixo", "Para" durante uma resposta | lembrete criado, resposta repetida, volume menor, fala interrompida |
| 6 | Modo avião e uma pergunta aberta | responde com o modelo local; anotar o tempo até a primeira palavra |
| 7 | Bloquear a tela com a escuta ligada e chamar pelo nome | responde, ou mostra notificação quando o HyperOS impedir |
| 8 | Abrir a câmera gravando vídeo e chamar o assistente | avisa que o microfone está ocupado e volta sozinho |
| 9 | Jogar Free Fire por 15 minutos com a escuta ligada | sem queda do jogo nem do app; a tela inicial mostra "Modo jogo"; anotar temperatura e bateria antes e depois |
| 10 | Economia de energia ligada | a tela inicial mostra "Modo econômico" |
| 11 | Desligar e ligar o celular; "continua de onde paramos" | mostra o último pedido; lembretes continuam marcados |
| 12 | Atualizar por cima da 0.11.0 com o APK assinado pela chave atual | instala sem pedir para remover; memórias e lembretes continuam |

O roteiro longo, com casos de voz, visão e rotinas, está em [assistant/docs/HOMOLOGACAO.md](../../assistant/docs/HOMOLOGACAO.md).

## Referência KOBI

O vídeo não pôde ser aberto daqui, e a busca não achou material público do KOBI. Nada sobre o interior dele é fato conhecido. O app segue os requisitos escritos pelo proprietário: chamada pelo nome, conversa que continua sem repetir o nome, resposta em partes, estado visível, ação em aplicativos e funcionamento local.
