# Reconhecimento de voz: motores comparados, 29/12/2026

Versão 0.18.3, a partir da 0.18.2. **Tudo aqui rodou num computador. Nada foi provado no POCO.** A última instalação confirmada no celular é a 0.13.2.

## Resultado

Nenhum motor novo entrou: nenhum ouviu melhor que o que já vem no APK. O ganho veio de usar melhor o próprio sherpa-onnx, que aceita uma lista de nomes junto com o áudio.

| Motor pedido | Decisão | Motivo |
|---|---|---|
| sherpa-onnx (Parakeet v3 compacto) | **Mantido e melhorado** | Menos erros em todas as comparações |
| Silero VAD | **Mantido** | Continua separando fala de silêncio |
| Vosk 0.3 português pequeno | Recusado | 38% de palavras erradas nas frases, contra 8%; "Zap" e "FF" não existem no vocabulário dele |
| whisper.cpp (base, pequeno e grande turbo) | Recusado | Mais erros e lento demais para uma conversa |
| Detector de palavra-chave do sherpa-onnx | Recusado | Não há modelo em português; o de inglês, com as grafias aproximadas, acordou no máximo 3 de 20 "Elonext", 4 de 40 "IT" e nenhum "Jarvis", com voz sintética |
| SpeechRecognizer do Android | Mantido como reserva | Só entra se a voz do ELONEXT não estiver disponível. **Não medido:** depende do celular |

## Mesmas gravações, palavras erradas

774 clipes: vozes humanas do Common Voice em português do Brasil, com e sem ruído, e 150 falas sintéticas. O alvo é o aplicativo ou o nome escrito certo.

| Conjunto | Clipes | 0.18.2 | Com nomes | Vosk | Vosk com lista fechada |
|---|---|---|---|---|---|
| Comandos, voz humana | 33 | 16,4% | 16,4% | 45,5% | 67,3% |
| Frases, voz humana | 131 | 8,1% | 8,1% | 38,3% | 89,3% |
| Nome de aplicativo, voz humana | 113 | 12,1%, alvo 106 | **10,1%, alvo 110** | 41,9%, alvo 46 | 85,2%, alvo 49 |
| Nome de pessoa, voz humana | 116 | 15,0%, alvo 95 | **14,3%, alvo 102** | 45,0%, alvo 66 | 78,4%, alvo 80 |
| Ruído de 20, 10, 5 e 0 dB | 33 cada | 20,9 / 22,7 / 27,3 / 32,7% | 20,0 / 20,9 / 22,7 / 35,5% | 44,5 / 57,3 / 65,5 / 72,7% | 65,5 / 70,0 / 72,7 / 79,1% |
| "FF", voz sintética | 30 | alvo 21 | **alvo 29** | alvo 0 | alvo 0 |
| "IT", voz sintética | 30 | alvo 5 | **alvo 13** | alvo 0 | alvo 0 |
| "Zap", voz sintética | 30 | alvo 24 | **alvo 28** | alvo 0 | alvo 0 |
| Nomes incomuns, voz sintética | 60 | alvo 20 | **alvo 34** | alvo 22 | alvo 29 |

A coluna "Com nomes" ouve sempre com a lista. Assim ela também inventa nomes: 21 clipes em vez de 7. Por isso o aplicativo só usa a lista na última segunda escuta.

O whisper.cpp ficou lento demais para ouvir os 774 clipes. Nos mesmos clipes que cada um conseguiu ouvir:

| Motor | Clipes | Palavras erradas | 0.18.2 nos mesmos clipes | Tempo por segundo de áudio |
|---|---|---|---|---|
| Whisper base | 152 | 46,1% | 19,5% | cerca de 1 s |
| Whisper pequeno | 70 | 30,1% | 18,5% | 3,5 s ou mais |
| Whisper grande turbo | 5 | amostra pequena demais | - | 14 s |
| 0.18.2 | 774 | - | - | 0,1 s |

**Segunda opinião também não compensa.** Dos 62 alvos que o motor atual erra mesmo com nomes, o Vosk acerta 2. O Whisper base não acerta nenhum dos 11 que ouviu, nem o pequeno dos 4.

## O que mudou no aplicativo

1. **Primeira leitura** compara mais de uma hipótese em vez de uma. Palavras erradas com ruído de 0, 5 e 10 dB: 32,7 → 30,0%, 27,3 → 23,6% e 22,7 → 20,9%. Sem ruído, igual. Custa cerca de 1,7 vez o tempo (0,17 s por segundo de áudio neste computador).
2. **Mesmo áudio de novo, com nomes**, quando o pedido não é entendido ou quando um nome é quase o que foi ensinado. Vale só se formar um pedido conhecido e soar como a primeira leitura. Senão o ELONEXT pergunta.
3. **Lista de nomes**: nome do assistente, aplicativos instalados, apelidos ("Zap", "FF", "Insta") e pessoas ensinadas ("lembre que minha irmã se chama Kauane"). Fica no celular. Os contatos do Android não são lidos.
4. "Zapsap" passa a ser entendido como WhatsApp.

Não mudou: um único dono do microfone, detector leve em espera, reconhecedor carregado sob demanda e solto quando ocioso, regras de bateria, memória e temperatura, vozes TITAN e NOVA, GHOST ONE, telas, memória, permissões e tamanho do APK (mais 100 KB). Nada é baixado depois da instalação.

## Do áudio à ação, fluxo completo do aplicativo

Mesma versão, com e sem a segunda escuta com nomes. "Mesmo resultado" é o aplicativo decidir o mesmo que decidiria com a frase escrita certa.

| Conjunto | Clipes | Sem nomes | Com nomes | Ação não pedida, sem / com |
|---|---|---|---|---|
| Comandos e frases, voz humana | 164 | 154 | 153 | 1 / 1 |
| Aplicativos, voz humana | 113 | 107 | **108** | 1 / 1 |
| Nomes de pessoas, voz humana | 116 | 112 | 112 | 0 / 0 |
| "FF", voz sintética | 30 | **26** | 25 | 0 / 0 |
| "IT", voz sintética | 30 | 22 | **24** | 3 / 3 |
| "Zap", voz sintética | 30 | 29 | **30** | 0 / 0 |
| Nomes incomuns, voz sintética, ensinados | 60 | 19 | **35** | 0 / 0 |
| Voz humana baixa (-20 e -30 dB) | 66 | 63 | 63 | 0 / 0 |
| Ruído de 20, 10 e 5 dB, voz humana | 99 | 88 | 88 | 0 / 0 |
| Ruído de 0 dB, voz humana | 33 | 20 | 20 | 0 / 0 |

O ganho de verdade está nos nomes ensinados. No resto a diferença é de um ou dois clipes, para cima e para baixo.

- **Chamadas falsas:** 1,40 h de fala alheia, 0 com nomes e 0 sem nomes.
- **Conversa sem chamar:** 505 s, nenhuma resposta indevida. O trabalho do reconhecedor sobe de 75% para 80% do áudio.
- As 3 ações não pedidas em "IT" sintético são a câmera aberta em "E T, abre a câmera".

## Limites

- Não há gravação humana de "IT" nem de "FF" no material livre disponível. Os números dessas duas palavras são de voz sintética.
- "Zap" em voz humana: só 3 clipes, todos já certos na 0.18.2.
- Tempo, memória, bateria e temperatura no POCO: **não medidos**. Falta também a prova com o microfone real, sotaques do dia a dia e distância.
