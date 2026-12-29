# Voz e segundo plano: causa raiz, 29/12/2026

Base `bf8b6ac` (0.17.0), branch `claude/intelligent-wright-0x9t47`. **Tudo aqui rodou num computador. Nada foi provado no POCO.** A última instalação confirmada no celular é a 0.13.2.

## Causas

| Sintoma | Causa encontrada | Correção | Prova |
|---|---|---|---|
| Pedido some ou perde o começo | A linha que lê o microfone também reconhecia a fala. Enquanto o Parakeet trabalhava, ninguém lia; passados 4 s de memória, o áudio novo se perdia | `AudioPipe`: ler e reconhecer em linhas separadas, com fila limitada e contagem do que se perdeu | Pedido dito durante 8 s de reconhecimento: **4/16 → 15/16** |
| "IT" não acorda | O reconhecedor escreve "Aeti", "Haiti", "A te" | Aceita a grafia errada só quando vem antes de um pedido completo | "ai ti" **12 → 19 de 25**; "i tê" **3 → 15 de 25** |
| Não se sabia por que a escuta parou | O motivo do encerramento e o histórico de falhas se perdiam com o processo | `ProcessEnd` lê do Android o motivo; os últimos diagnósticos ficam guardados e somem com o histórico | Testes do núcleo e do aplicativo |
| Volume baixo | **Não é a causa principal.** De -12 a -20 dB, 8 de 8; a -30 dB, 6 a 7 de 8 | Nenhuma | Microfone aberto simulado, igual antes e depois |

## Antes e depois, mesmas gravações

| Medida | Antes | Depois |
|---|---|---|
| Voz humana, comandos certos | 32/33 | 32/33 |
| Palavras erradas | 7,8% | 7,8% |
| Ruído de 20, 10, 5 e 0 dB | 31, 30, 29 e 22 de 33 | iguais |
| Chamadas falsas em 1,40 h de fala alheia | 0 | 0 |
| Respostas indevidas em 505 s de conversa | 0 | 0 |
| Comandos falados, voz sintética | 110/120 | 112/120 |
| Fala alheia sem pedido que virou pedido, voz sintética | 4 | 5 |
| Elonext, Jarvis | 20 e 24 de 25 | 19 e 23 de 25 |
| Nexus, Assistente, Ei Elo | 22, 25 e 9 de 25 | 25, 25 e 9 de 25 |

- A correção da fila não muda a precisão de uma fala isolada, só a de pedidos seguidos.
- A regra do "IT" foi ajustada na mesma lista em que foi medida, com voz sintética. O número real sai no aparelho.
- As vozes sintéticas variam até 3 em 25 entre rodadas.
- Tempo de reconhecimento não entra: neste computador ele varia mais que a diferença. Bateria e memória no celular: **não medidas**.

**Palavra recomendada: "Elonext" ou "Assistente".** "IT" é curta e continua a mais fraca das quatro principais. "Ei Elo" não serve (9 de 25). A lista se escolhe em Ajustes, Voz e fala.

## Tecnologias pedidas

| Tecnologia | Uso | Decisão |
|---|---|---|
| VoiceInteractionService e ROLE_ASSISTANT | O aplicativo já pode ser o assistente padrão | Mantido. Falta provar no HyperOS |
| AudioRecord | Um único dono do microfone, em serviço de primeiro plano | Mantido, com a fila nova |
| WebRTC APM | Não usado: o cancelamento de eco é o do Android | Não incluir sem prova de eco no aparelho |
| Silero VAD | Em uso | Mantido |
| Sherpa, reconhecimento contínuo e por palavra-chave | Classes na biblioteca, sem uso | Sem modelo pt-BR medido e melhor que o atual |
| Whisper | Reserva, pelo Sherpa | Whisper.cpp seria um segundo motor igual |
| SpeechRecognizer | Só na ausência da voz própria | Não serve para escuta contínua |
| WorkManager | Não usado | Certo: não mantém microfone aberto |

Limites do Android: depois de "Forçar parada", nada volta sozinho. Após reiniciar o celular, a escuta só volta sozinha se o ELONEXT for o assistente padrão; sem isso, aparece um aviso para tocar.

## Outras correções da auditoria

- "Apagar cadastro" de voz, "Apagar" aprendizado e "Remover" plugin agiam no primeiro toque; agora pedem confirmação.
- P2, P3 e "Compartilhar imagem" ganharam teste próprio (`OtherAppsTest`); sem as proteções, ele falha.
- Endereços internos do Android fechados a outros aplicativos: 8 componentes abertos, todos conferidos.

## Testes desta revisão

| Conjunto | Resultado |
|---|---|
| Núcleo | 1.107 testes, 0 falhas, 22 pulados |
| Aplicativo | 47, 0 falhas; lint 0 erros, 32 avisos |
| Voz, bateria, temperatura, memória, segurança, ONNX, contrato e sincronização | 0 falhas |
| Regras do repositório | homologação 53, resposta 60, catálogo 25, orquestração 43 |
| Voz com modelos reais, no computador | 7 conjuntos, 0 falhas |
| `scripts/verify.sh`, 41 passos | **Não passou inteiro.** `testes`, `matriz` e `neural-benchmark`: documentos gerados desatualizados, iguais na base `bf8b6ac`. `nativo-arm`: faltava o qemu; instalado e repetido, 18 de 18 executados passaram e `asan-ubsan` foi **pulado** por falta do clang. Nenhuma falha vem desta mudança |
| Emulador Android | **não executado**: esta máquina não tem aceleração |
| Celular | **não executado** |

APK de teste (chave de depuração, não é entrega): 29.055.967 bytes, SHA-256 `43067b4db8ee2003cb534312442cfe789ecabfbf0edb30a22d2ce5104f660340`. Não há APK oficial novo: a chave está só com o proprietário.

## Achado fora desta tarefa

O SBOM e as licenças do pilar 07 (`reports/voice/`) citam ONNX Runtime 1.32.0; o projeto usa 1.28.0. Não alterei: o arquivo é do outro agente. Rodar `tools/security/supply_chain.py --voice` corrige.

## O que decide no POCO

`tools/homologation/app_physical.ps1`, 30 itens. Os novos: distância, tela apagada, motivo do encerramento e acionamento falso. A meta só fecha com gravação feita no aparelho.
