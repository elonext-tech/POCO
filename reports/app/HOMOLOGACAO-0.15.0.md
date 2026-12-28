# ELONEXT 0.15.0 (1500): voz, segundo plano e segurança

De 28/12/2026. **Nada aqui é homologação física.** Cada resultado diz onde foi medido: computador com gravações de pessoas, computador com testes automáticos ou emulador. A versão ainda não rodou no POCO.

## Voz: antes e depois

Medido no computador com gravações reais de pessoas (Common Voice): 33 pedidos originais e as mesmas falas limpas, mais baixas ou com ruído somado. São as frases usadas no ajuste, então o número tende a ser otimista. A lista final, reservada, não foi tocada.

| Condição | 0.14.0 | 0.15.0 |
|---|---|---|
| gravação original | 21/33 | 32/33 |
| limpa | 21/33 | 32/33 |
| 20 dB mais baixa | 22/33 | 32/33 |
| 30 dB mais baixa | 19/33 | 31/33 |
| ruído leve (SNR 20 dB) | 24/33 | 31/33 |
| ruído moderado (SNR 10 dB) | 22/33 | 30/33 |
| ruído forte (SNR 5 dB) | 22/33 | 29/33 |
| ruído igual à voz (SNR 0 dB) | 16/33 | 22/33 |

- **De onde vem o ganho:** quase todo de entender o que foi dito, e não de ouvir melhor no ruído. Contando só se a fala deu o mesmo resultado que o texto, o ruído ficou como estava (30 → 30 em 10 dB, 30 → 29 em 5 dB). O que melhorou no ouvir foi a fala muito baixa (24 → 31).
- **Palavras erradas:** 8,5% → 7,8% nas 164 gravações originais.
- **Ação não pedida:** 1 aviso, "Qual é nome dessa música?", que mostra a música tocando. É o que a pessoa pediu.
- **Fala comum, sem ser pedido:** 111 frases, nenhuma ação e nenhuma pergunta à toa.
- **Conversa sem chamar o nome:** 505 s de áudio, nenhuma resposta indevida, 75% do áudio passou pelo reconhecedor.
- **Metas de 95% e 90%:** **não comprovadas.** Nenhuma gravação humana disponível diz "Elonext"; a prova é o "Teste de voz" no POCO.

## Erros corrigidos

| Erro | Correção |
|---|---|
| Fala baixa ou distante cortada no começo | meio segundo guardado antes da fala e ganho que sobe mais rápido |
| Frase curta mal reconhecida virava "não sei" | segunda escuta com silêncio em volta; depois, comparação pelo som com os pedidos conhecidos |
| Palpite errado podia virar ação | parecido, mas não igual: pergunta "Você quis dizer…?" e só age com "sim" |
| "Aumenta em 25%" punha o volume em 25% | soma ao volume atual |
| "Lê meus SMS", "manda um SMS… dizendo", "liga o GPS" e "liga o BT" não eram entendidos | entendidos; os interruptores abrem o painel, porque o Android não deixa o app ligá-los |
| "Pula essa", "para com isso", "manda um zap pra…" iam para a conversa | viram o pedido certo; "pula" numa tarefa aberta continua pulando a etapa |
| O microfone usava o modo de ligação mesmo sem resposta falada | modo de reconhecimento; o de ligação só com fala ligada, por causa do eco |
| A escuta morria com o processo e não voltava | volta ao abrir o app; no reinício do celular, volta sozinha ou oferece por aviso silencioso |
| Conversa de fundo era reconhecida até o fim | para depois de seis palavras sem o nome |

## Segundo plano

| Verificação | Onde | Resultado |
|---|---|---|
| Robô 3D para fora da tela | emulador API 36 | aprovado: em 8 s com o app aberto, 276 unidades de CPU; em 15 s depois de sair, 3 |
| Aviso para religar depois do reinício (transmissão simulada) | emulador API 36 | aprovado: "A escuta foi interrompida / Toque para voltar a ouvir." |
| Retomada ao abrir o app | emulador API 36 | parcial: o Android autorizou o serviço; a escuta não começou porque o APK de emulador não tem a biblioteca de voz para x86_64 |
| Tela "Teste de voz" | emulador API 36 | abre completa; a leitura exige microfone |
| Tela apagada ou bloqueada, jogos, bateria, RAM e temperatura | — | **não medido**: só no POCO |

Limite do Android 14 em diante: um app em segundo plano não pode abrir o microfone sozinho. A exceção é ser o assistente padrão. Por isso, para a escuta voltar sem toque depois de reiniciar, o ELONEXT precisa estar escolhido em Assistente padrão.

## Tempo

No computador, do texto reconhecido até a resposta: mediana de 7 ms, 95% em até 14 ms, o primeiro pedido em 272 ms (288 pedidos medidos depois do aquecimento). Isso não inclui abrir o aplicativo. No emulador, a 0.14.0 passava de 500 ms. A meta de 500 ms no POCO está **sem medição**; o roteiro (LT) e a tela Voz mostram o tempo real.

## Motores avaliados

| Motor | Decisão |
|---|---|
| Silero VAD e sherpa-onnx com Parakeet TDT v3 | mantidos: são os que estão em uso e os números acima são deles |
| Parakeet ajustado para português do Brasil | recusado: dados de treino sem uso comercial e frases inventadas em ruído |
| LiteRT | não trocado: não medi vantagem para voz. No pilar 02 ele segue para outros modelos |

## Testes

| Comando ou ensaio | Resultado |
|---|---|
| `:assistant:intelligence-core:test` | 1.036 testes, 0 falhas, 19 pulados |
| `:app:testDebugUnitTest :app:lintDebug` | 36 testes, 0 falhas; lint passou |
| `tests/policy` e `tests/orchestration` | 29 e 43 passaram |
| `python3 -m orchestration validate` | registro válido |
| Voz sintética chamando "Elonext" e pedindo | 112 de 120 pedidos certos; 4 chamadas não reconhecidas. A 0.14.0 dava 115 e 2 numa rodada só. As vozes mudam a cada rodada |
| Gravações humanas | tabela acima |
| Emulador API 36 | tabela de segundo plano, com a compilação anterior aos últimos ajustes de voz e siglas |

Dois erros desta própria rodada foram achados pelos testes e corrigidos: "Pula essa?" com interrogação tinha deixado de funcionar, e o atalho que economiza processamento descartava 4 de 120 chamadas em que o nome saía torto; sobrou 1.

"Elonext" ainda pode ser ouvido como "É honesto,". Não aceitei essa forma, porque é uma frase real e o app responderia sem ser chamado. "Jarvis" e "IT" também funcionam, e o nome pode ser trocado em Voz.

## Ferramentas

| Ferramenta | Situação |
|---|---|
| gitleaks, semgrep (regras oficiais), mobsfscan | instaladas só na sessão, fora do repositório, e usadas |
| Android Lint, emulador API 36, ADB | já existiam; usados |
| Context7, Code Review e plugins de segurança do Claude | já disponíveis; não foram necessários |
| GitHub | pela API do `gh`, já ligada; não instalei um segundo conector |
| Maestro | não instalado: o download oficial foi recusado pela rede da sessão (403) |
| MobSF (servidor) | não instalado; usei o mobsfscan, do mesmo projeto |
| Perfetto, Macrobenchmark | sem medição: desempenho de emulador não vale como de POCO |
| LeakCanary | não incluído: o APK de teste é o mesmo que vai ao celular e ganharia código de depuração |
| Firebase | não instalado: exige o projeto do proprietário e a autorização do NEXUS |

Skills do AI-LABS lidas: `mobile-secure-storage`, `secrets-management`, `android-signing`, `memory-leak-profiling` e `security-audit`. Segurança: [SEGURANCA.md](../../docs/app/SEGURANCA.md).

## Pendente no POCO X8 Pro

1. Instalar por cima da 0.14.0 ou da 0.13.2 (mesma chave de teste), com o Play Protect ligado.
2. Rodar `ELONEXT-Teste-Automatico-0.15.0.bat` no notebook e devolver o `ENVIAR-elonext-auto-*.zip`.
3. No celular, em Voz › Teste de voz, ler as 24 frases em silêncio, com ruído e a dois metros. É a única prova das metas de 95% e 90%, e do nome "Elonext" dito por uma pessoa.
4. Escuta com a tela apagada, bloqueada e durante um jogo; interromper uma resposta falada; bateria e temperatura em uma hora de escuta.
5. Assinatura oficial, revisão independente e integração com o NEXUS dependem do proprietário.
