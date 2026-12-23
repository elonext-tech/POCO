# Auditoria independente do pilar 03, Instant Response (2ª rodada)

Commit auditado: `6fe45fa`, em 23/12/2026. Quem audita não escreveu o código e nada alterou nele, nos testes ou no registro.

## Veredito geral: NÃO APROVADO

| Veredito | Critérios |
|---|---|
| CUMPRE | 73 |
| PENDENTE_REGISTRO | 7 |
| NAO_CUMPRE | 3 |
| FISICO | 7 |

- **O que reprova:** a acurácia inédita ficou abaixo de 98% (IR-002.4) e seis comandos de utilidades não registram respostas (IR-006.1). IG-008 não cumpre por consequência.
- **Lacunas da auditoria anterior:** IR-017.4, IR-004.3 e IR-009.2 foram fechadas. IR-020.2 e IR-024.3 têm o código corrigido e aguardam a medição. IR-002.4 continua aberta. Dos PARCIAIS, só IR-006.1 segue sem prova.

## Método

- Leitura do código, dos testes e dos resultados já gravados. Não rodei o Gradle nem emuladores.
- `instant-core`: 145 testes aprovados, nenhuma falha, gravados às 15:03 neste código. `neural-core`: `RuntimePreparationTest` 12 de 12, `NeuralEngineTest` 20 de 20 e `AuditConcurrencyTest` 16 de 16, às 15:01, depois da última edição do engine.
- `:instant`: 24 testes aprovados, nenhuma falha, gravados às 15:07, depois do commit.
- Executei as classes compiladas do interpretador com 54 frases minhas, sem o motor completo.
- Os testes Android citados rodam no computador com Robolectric, não em aparelho.

## Critérios

| Id | Veredito | Prova ou falta |
|---|---|---|
| IR-001.1 | CUMPRE | InstantEngineTest: `resultado traz tempo por etapa`; erros tipados em toda a suíte |
| IR-001.2 | CUMPRE | InstantEngineTest: `os comandos obrigatorios chegam a acao certa`, com executor falso |
| IR-001.3 | CUMPRE | AuditTest B8 e N7; InstantEngineTest: `cancelamento de quem chama e repassado` |
| IR-001.4 | CUMPRE | instant-core só depende de :core, e :instant de :engine; core e engine não mudaram desde `1eee92f`. Ressalva: o Neural Engine mudou nesta branch pelo BUG-0001, defeito do próprio pilar 02 |
| IR-002.1 | CUMPRE | EvaluationTest exige zero erro nos obrigatórios; InstantEngineTest |
| IR-002.2 | CUMPRE | CriteriaTest IR-002_2: 20 repetições e dois motores |
| IR-002.3 | CUMPRE | InstantEngineTest: `entrada hostil nao executa nada`; FastIntentEngineTest: `orações repetidas têm custo limitado` |
| IR-002.4 | NAO_CUMPRE | 92,02% no conjunto 6 e 95,13% no 7, contra 98%. EvaluationTest.kt: `setimo conjunto nao piora` exige só 95,1. Falta uma medição inédita de 98% |
| IR-003.1 | CUMPRE | LanguageNormalizerTest: acentos, abreviações, trecho original |
| IR-003.2 | CUMPRE | LanguageNormalizerTest: `números falados`; FastIntentEngineTest: `tempo alarme e telefone` |
| IR-003.3 | CUMPRE | LanguageNormalizerTest e FastIntentEngineTest: `negação nunca executa` |
| IR-004.1 | CUMPRE | CriteriaTest IR-004_1 (Zap, FF, Insta, YT, config) e NamesTest (whats, efe efe) |
| IR-004.2 | CUMPRE | InstantEngineTest: `comando e apelido novos entram sem reconstruir o nucleo` |
| IR-004.3 | CUMPRE | packages.md; baixei de novo três das quatro listas: mesmos SHA-256, e os 54 pacotes estão em duas ou mais |
| IR-005.1 | CUMPRE | FastIntentEngineTest: `erro de escrita corrige comando simples e nunca cria nem disfarça um protegido` |
| IR-005.2 | CUMPRE | DecisionTest: `texto parecido nunca basta para o que e sensivel`; EvaluationTest |
| IR-006.1 | NAO_CUMPRE | commands.json: os seis `util.*` não registram respostas (40 de 46 têm). Nenhum teste confere todos os campos. A auditoria anterior já apontava isto |
| IR-006.2 | CUMPRE | CommandRegistryTest e InstantEngineTest: comando novo executado |
| IR-006.3 | CUMPRE | CommandRegistryTest: `pacote inválido é recusado com motivo`, `link de mensagem nunca é simples`; AuditTest M3 |
| IR-007.1 | CUMPRE | AppResolverTest: variantes, ausente e escolha |
| IR-007.2 | CUMPRE | AndroidAppCatalogTest: quatro avisos do sistema; AppResolverTest: `lista fica em memoria ate o aviso` |
| IR-007.3 | CUMPRE | AndroidActionExecutorTest: manifesto; nenhum código do pilar grava em disco. Ressalva: a lista fica em memória, como SECURITY.md declara |
| IR-008.1 | CUMPRE | CriteriaTest IR-008_1; InstantEngineTest: `varias opcoes sao perguntadas` |
| IR-008.2 | CUMPRE | AndroidActionExecutorTest: enviado sem prova e confirmado quando a tela sai da frente |
| IR-008.3 | CUMPRE | AndroidActionExecutorTest: `em segundo plano nada e iniciado nem fingido` |
| IR-008.4 | FISICO | exige POCO com HyperOS |
| IR-009.1 | CUMPRE | AndroidActionExecutorTest: `telas relogio e discador usam os pedidos publicos` e lanterna; Configurações lida em DeviceActions.kt |
| IR-009.2 | CUMPRE | AndroidActionExecutorTest: NEEDS_USER com OPENED_SYSTEM_SCREEN; CriteriaTest IR-009_2: a frase diz que falta a pessoa |
| IR-009.3 | CUMPRE | CriteriaTest IR-009_3 (versão); AndroidActionExecutorTest: `lanterna sem hardware`, `ninguem atende o pedido` |
| IR-009.4 | FISICO | exige POCO |
| IR-010.1 | CUMPRE | AndroidActionExecutorTest: `volume usa o intervalo real e devolve o valor lido`, `silenciar e reativar` |
| IR-010.2 | CUMPRE | AndroidActionExecutorTest: `cada fluxo muda sozinho`, os quatro fluxos |
| IR-010.3 | CUMPRE | AndroidActionExecutorTest: `volume fixo`, `nao perturbe protege as notificacoes` |
| IR-010.4 | CUMPRE | AndroidActionExecutorTest: valor lido. Ressalva: ao silenciar, AudioControl.kt:86 devolve 0 fixo, depois de ler que o fluxo está mudo |
| IR-011.1 | CUMPRE | AndroidActionExecutorTest: teclas oficiais dos quatro comandos. Ressalva: o caminho com MediaSession só foi lido, não tem teste |
| IR-011.2 | CUMPRE | AndroidActionExecutorTest: `midia sem nada tocando`, agora com PLAY |
| IR-011.3 | FISICO | exige reprodutor real em POCO |
| IR-012.1 | CUMPRE | QuickUtilitiesTest: contas, conversões, datas |
| IR-012.2 | CUMPRE | QuickUtilitiesTest: `conta impossivel ou codigo vira recusa` |
| IR-012.3 | CUMPRE | QuickUtilitiesTest; AuditTest M4 e N1 |
| IR-013.1 | CUMPRE | DeepLinksTest: destinos e codificação |
| IR-013.2 | CUMPRE | DeepLinksTest: `links perigosos ou desconhecidos` |
| IR-014.1 | CUMPRE | FastIntentEngineTest: `tempo alarme e telefone`, `busca contas conversões e datas` |
| IR-014.2 | CUMPRE | FastIntentEngineTest: `valor faltando ou fora da faixa nunca é corrigido em silêncio` |
| IR-015.1 | CUMPRE | InstantEngineTest: `contexto resolve o outro o mais e o repete` |
| IR-015.2 | CUMPRE | MemoryTest e InstantEngineTest: prazo e `forget` |
| IR-015.3 | CUMPRE | InstantEngineTest: a mensagem confirmada não é repetida |
| IR-016.1 | CUMPRE | DecisionTest: `tres faixas de certeza`; AuditTest N6 |
| IR-016.2 | CUMPRE | DecisionTest: autorização por categoria, separada da confiança |
| IR-017.1 | CUMPRE | InstantEngineTest: comandos simples executam direto |
| IR-017.2 | CUMPRE | DecisionTest: `confirmacao vale uma vez so`; InstantEngineTest |
| IR-017.3 | CUMPRE | DecisionTest (quatro comandos proibidos) e InstantEngineTest |
| IR-017.4 | CUMPRE | Primeira medição dos conjuntos 6 e 7: zero execução em negativos e sensíveis. O contador agora inclui `context.*` e o EvaluationTest passa os sete conjuntos pelo motor. Ressalva: a linguagem mudou depois da medição do 7 |
| IR-018.1 | CUMPRE | PrioritySchedulerTest; InstantEngineTest: `respeita a admissao do poco engine` |
| IR-018.2 | CUMPRE | PrioritySchedulerTest e InstantEngineTest: `cancelar interrompe a acao em curso` |
| IR-018.3 | CUMPRE | CriteriaTest: sem thread própria depois do uso; a leitura não achou temporizador nem laço periódico |
| IR-019.1 | CUMPRE | MemoryTest, DecisionTest (limites) e InstantEngineTest (`cached`) |
| IR-019.2 | CUMPRE | InstantEngineTest (aplicativo) e CriteriaTest IR-019_2 (apelido). Ressalva: o nome do teste cita catálogo, mas ele só troca apelido; o catálogo usa a mesma função `replace`, que limpa o cache |
| IR-019.3 | CUMPRE | InstantEngineTest: `cache some quando o aplicativo muda e nao guarda texto livre nem sensivel` |
| IR-020.1 | CUMPRE | CriteriaTest IR-020_1 e InstantEngineTest: `criar o motor nao le nem registra nada` |
| IR-020.2 | PENDENTE_REGISTRO | falta a medição fria e quente do emulador em BENCHMARK.md, com o ambiente identificado; o código que não aquece antes está certo |
| IR-020.3 | CUMPRE | size.json de `6fe45fa`: 516.487 contra 388.098 bytes, 125 KB a mais com R8. O arquivo ainda não está em commit, e BENCHMARK.md mostra 124 KB |
| IR-021.1 | CUMPRE | InstantEngineTest: 20 pedidos simultâneos, uma execução |
| IR-021.2 | CUMPRE | InstantEngineTest: `o mesmo pedido executa uma vez e a repeticao intencional executa de novo` |
| IR-021.3 | CUMPRE | mesmo teste do IR-021.2 |
| IR-022.1 | CUMPRE | InstantEngineTest e CriteriaTest: frases de sucesso, limite, erro e pergunta |
| IR-022.2 | CUMPRE | CriteriaTest IR-022_2: "Abrindo o WhatsApp." e "WhatsApp aberto." |
| IR-022.3 | CUMPRE | CriteriaTest IR-022_3: todos os comandos simples implementados; mensagem e contexto em InstantEngineTest |
| IR-022.4 | CUMPRE | SpeechOutput, usada em InstantEngineTest e no AuditTest N7 |
| IR-023.1 | CUMPRE | InstantEngineTest: `so o pedido complexo chega ao especialista` |
| IR-023.2 | CUMPRE | mesmo teste, com especialista ausente e com falha (substitutos de teste) |
| IR-024.1 | CUMPRE | CriteriaTest IR-024: seis etapas separadas; normalização e total em InstantBenchmark, todos com P50, P95 e P99 |
| IR-024.2 | CUMPRE | CriteriaTest IR-024: confirmação fora do despacho, ambiente identificado e não físico |
| IR-024.3 | PENDENTE_REGISTRO | falta a medição do emulador em BENCHMARK.md com P95 de reconhecimento e despacho até 100 ms e 300 ms |
| IR-024.4 | FISICO | exige POCO |
| IR-025.1 | CUMPRE | CriteriaTest IR-025_1. Ressalva: o fallback aparece no campo `handler`, mas nenhum teste exporta um pedido que foi ao especialista |
| IR-025.2 | CUMPRE | InstantEngineTest: `diagnostico nao contem o que o usuario disse` |
| IR-025.3 | CUMPRE | InstantEngineTest: exporta JSON e `forget` zera |
| IR-025.4 | FISICO | exige POCO |
| IG-001 | CUMPRE | sete arquivos com o SHA-256 travado em test_dataset.py, conferidos por mim; o 7 entrou em `d92fd66`, antes da medição em `3db3f47` |
| IG-002 | CUMPRE | SBOM, licenças e vulnerabilidades presentes, consulta de 23/12/2026: nenhuma em execução; as listadas são só de desenvolvimento. O pilar só acrescenta módulos do projeto e bibliotecas que ele já usava |
| IG-003 | PENDENTE_REGISTRO | a pasta a30-6fe45fa está vazia; faltam saídas aprovadas das APIs 27, 30 e 36 neste commit |
| IG-004 | PENDENTE_REGISTRO | falta o ensaio do pacote com R8 no emulador, com os comandos e os resultados |
| IG-005 | PENDENTE_REGISTRO | o previsto está publicado; em docs/instant/COMPATIBILITY.md:31 o comprovado ainda é `@@COMPROVADO@@` |
| IG-006 | CUMPRE | seguranca-4.md sem achado crítico ou alto; a mudança posterior não abriu nenhum (ver a seção de segurança) |
| IG-007 | PENDENTE_REGISTRO | faltam as regressões dos pilares 01 e 02 em `6fe45fa`; reports/instant/tests traz `3c00feb` e `807f116` |
| IG-008 | NAO_CUMPRE | esta revisão não aprova o pilar: IR-002.4 e IR-006.1 não cumprem |
| IG-009 | PENDENTE_REGISTRO | TESTS.md sem linhas, BENCHMARK.md sem tempos, COMPATIBILITY.md com marcador e MATRIX.md em 0/4; falta gerar de novo |
| IG-010 | FISICO | exige um aparelho de cada família C, M, X e F |
| IG-011 | FISICO | depende da homologação física dos pilares 01 e 02 |

## Segurança após a 4ª rodada

**Parecer: APROVADO COM RESSALVAS. Nenhum achado crítico ou alto aberto; IG-006 cumpre.**

| Achado | Estado | Prova |
|---|---|---|
| S1, média | Fechado | As seis frases do achado não são mais entendidas como comando. Teste: `condição com se nunca vira reflexivo` |
| S2, baixa | Fechado para as frases do achado | "faz isso depois" e "está cancelado" não executam. "abre a câmera, dá fim nas fotos" cai para certeza 0,70 e pergunta |
| S3, baixa | Fechado | "digo", "corrigindo" e "não por enquanto" não executam |
| S7, baixa | Fechado em parte | "a lanterna fica pra amanhã, liga" e "tem que esperar, liga" não executam. "a lanterna, sei lá, liga", citada no achado, ainda liga |

Continuam protegidos "a senha tá errada, mostra", "o antivírus tá chato, desliga" e "o zap tá lento, desinstala".

**Restos que encontrei, todos de baixa gravidade.** São frases vizinhas que ainda têm certeza alta e executariam comando simples:

- Adiamento: "liga a lanterna, faz mais tarde", "a lanterna fica pra mais tarde, liga", "a lanterna fica pra semana que vem, liga".
- Outro pedido ou cancelamento: "abre o zap, faz uma chamada", "abre o zap, tá suspenso", "abre a câmera, dá um fim nas fotos".
- Correção: "abre o zap, ops, o insta".
- "Se" reflexivo: "liga a lanterna, vai se mudar o tempo", porque `REFLEXIVES` aceita "mudar" e "trocar".

As listas `POSTPONING` e `RETRACTIONS` tratam palavras, não a ideia de adiar. O dano se limita a lanterna, volume, mídia, telas e aplicativos. É o mesmo risco de `docs/instant/SECURITY.md`, que segue pendente de aceite do proprietário.

A regra nova de "se der" está correta: "se der, abre o zap" abre, e "se der meia-noite, abre o zap" não.

## BUG-0001 após os achados

**Parecer: APROVADO COM RESSALVAS. A1, A2, A3 e A5 estão corrigidos. Não achei vaga presa; há um defeito novo, de baixa gravidade.**

| Achado | Estado | Prova |
|---|---|---|
| A1 | Corrigido | O fim do prazo é calculado antes de `submit`, em `run` e em `calibrate`. Teste: `fila nao estica a busca da prova` |
| A2 | Corrigido | `Seats.lend` devolve a vaga antes da espera, e `calibrate` não repete a carga. Testes: `quem espera a biblioteca nao faz o vizinho ser recusado` e `validar nao repete com a vaga uma carga que falhou` |
| A3 | Corrigido | `firstNotice` deixa só um pedido contar a falha. Teste: `uma carga que falha conta uma vez por mais que esperem por ela` |
| A5 | Corrigido | Uma exceção em `prove` vira "sem prova". Teste: `defeito na busca da prova nao descarta o resultado` |

**Vaga presa:** pela leitura, não. `lend` fecha a vaga, porque nenhum trabalho roda nela naquele ponto, e o `finally` de `execute` solta a que for retomada. O cancelamento durante a espera também libera o disjuntor.

**Defeito novo, N1, BAIXA** (`NeuralEngine.kt`, `Seats.take`): depois de ceder a vaga, o pedido espera outra até o fim do prazo inteiro, e não só pela parte daquele motor. Se for um acelerador e a vaga custosa sumir durante a carga (aparelho quente ou outro pilar), a espera consome o prazo e a CPU de referência não chega a ser tentada: o pedido termina em erro. Só vale para acelerador no primeiro uso, e a vaga não fica presa. Correção: limitar essa espera a `share()`. Achado por leitura, sem reprodução.

**Informativo:** se a primeira notícia de uma carga que falhou for para `calibrate`, ela não conta no disjuntor de `run`. O efeito é só uma tentativa a mais.

## Não verificado

- Emulador, pacote com R8 em execução e tempos: ainda não havia evidência deste commit.
- Qualquer aparelho POCO.
- Regressões dos pilares 01 e 02 em `6fe45fa`.
- A quarta lista pública de pacotes (UAD), que não baixei de novo.
- Caminho de `MediaSession`, sem teste, e LiteRT real, que os testes no computador não abrem.
- As 54 frases passaram só pelo interpretador; a decisão final do motor foi deduzida pela certeza (0,85 ou mais executa).
- Não existe medição independente da linguagem de `6fe45fa`: ela mudou depois do conjunto 7.
