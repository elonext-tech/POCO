# Auditoria independente do Neural Engine

Quatro rodadas, da mais recente para a mais antiga. As anteriores foram mantidas sem alteração e descrevem o código da época.

# Quarta rodada: evidências de computador e prova do XNNPACK

**Commit conferido:** `face1e5`, sobre a diferença desde `49e2673`. **Parecer sobre o código: APPROVED.** Nenhum achado crítico, alto ou médio aberto. A aprovação do pilar (NG-007) continua dependendo da conferência das rodadas do emulador.

Executado aqui em `face1e5`, só em computador: 137 testes de `neural-core` e 21 de `neural`, todos aprovados; mais 2 testes novos de auditoria, também aprovados; lint de `neural` com 0 erros e nenhum `NewApi`; montagem do APK minificado, sem executá-lo. O emulador não foi usado.

## Pontos contestados

**1. Prova em 10 de 10 aberturas: a troca é legítima, não um teste afrouxado.** NE-005.1 pede prova de que os operadores foram delegados, e a delegação depende do modelo e do runtime, não da abertura. A linha do log é o meio de leitura, e perdê-la não muda a execução. A exigência que importa ficou: sem a linha não há afirmação, e cada modelo real precisa ser provado. NE-005.2 também se mantém, porque a sessão provada é a mesma comparada com a referência. Duas ressalvas:

- `assertProvenOrNotClaimed` quase não acrescenta nada, porque o próprio `Placement` já impede a combinação errada. Quem sustenta a regra são os testes de computador `xnnpackWithoutRuntimeReportIsNotClaimed` e `delegationIsReadOnlyFromOwnProcessThreadAndInterval`.
- A igualdade ao reabrir cobre só o primeiro modelo.

**2. Ausência de delegação sem XNNPACK: prova fraca sozinha.** O controle mostra que o canal funciona logo depois, não que a linha anterior deixou de existir. Basta um par favorável para o teste passar. Não invalida o código, que pede `setUseXNNPACK(false)` pela opção oficial.

**3. Desistência após 8 aberturas: correta.** Os 2 testes novos confirmam a contagem, o reinício depois de uma prova e o limite com 4 threads. A corrida no contador só permite as aberturas já em curso. Depois da desistência a instância declara "sem prova" até o processo reiniciar, o que está documentado.

**4. Linhas próprias com `nanoTime`: corretas.** Ficam fora do intervalo lido, não servem de prova e não contêm dado pessoal. A explicação da junção de linhas pelo logd combina com a execução arquivada, mas só a taxa das novas rodadas a confirma.

**5. Relatórios:** T1, T2 e T3 corrigidos. Os três `--check` passam e estão no `verify.sh`.

## Achados desta rodada

| Id | Severidade | Onde | Falha |
|---|---|---|---|
| V1 | baixa | registro, suíte `neural-native-arm` | O registro diz 19 aprovados; `native-arm.json` tem 23 resultados, todos aprovados |
| V2 | baixa | `reports/neural/tests/android-unit.txt` e `lint.txt` | São de `d87df31`; o código de `neural` mudou depois, em `823435b` e `62a772d`. Os testes e o lint passaram aqui em `face1e5`, mas os arquivos e o registro precisam ser refeitos |
| V3 | baixa | `tools/report/neural_tests.py` | A frase "nenhuma suíte rodou em aparelho POCO físico" é fixa e ficará errada após a homologação, como era em T2 |
| V4 | baixa | `NeuralDeviceTest`, `builtinKernelsRunEveryRealModelWithoutDelegate` | Um único par decide. Exigir vários pares alternados, com o controle provado em pelo menos 3 e nenhuma delegação do outro lado |

## O que a conferência final vai exigir das rodadas do emulador

- Os 6 modelos com prova e dentro da tolerância em cada rodada, com o número da abertura.
- A mesma delegação por modelo entre as versões do Android. Na execução arquivada do Android 11 foram 9 de 9, 21 de 21, 8 de 9, 6 de 9, 4 de 4 e 3 de 4 nós.
- A taxa de prova ao reabrir, registrada como limitação.
- Para o item 2, o log arquivado sem nenhuma linha de delegação durante as aberturas sem XNNPACK. Isso dispensa mudar o teste agora.

## Critérios confirmados com evidência de computador

Confirmo como verificados em `face1e5`, já com execução minha dos testes que os sustentam:

**Os 67 que o registro traz como testados:** NE-001.1, NE-001.2, NE-001.3, NE-001.4, NE-002.1, NE-002.2, NE-002.3, NE-003.2, NE-003.3, NE-004.1, NE-004.2, NE-006.1, NE-006.3, NE-007.1, NE-007.3, NE-008.1, NE-010.1, NE-010.2, NE-010.3, NE-011.1, NE-011.2, NE-011.3, NE-011.4, NE-012.1, NE-012.2, NE-012.3, NE-013.1, NE-013.2, NE-013.3, NE-014.1, NE-014.2, NE-014.3, NE-015.1, NE-015.2, NE-015.3, NE-016.1, NE-016.2, NE-016.3, NE-017.1, NE-017.2, NE-017.3, NE-018.1, NE-018.2, NE-018.3, NE-019.1, NE-019.2, NE-019.3, NE-020.1, NE-020.2, NE-020.3, NE-021.1, NE-021.2, NE-021.3, NE-022.1, NE-022.2, NE-022.3, NE-023.1, NE-023.2, NE-023.3, NE-024.1, NE-024.2, NE-024.3, NE-024.4, NE-025.1, NE-025.2, NE-025.3, NG-002.

- **NE-004.2:** a prova é ARM emulado por QEMU. Foi lida, não reexecutada; `engine`, `core` e `tools/native` não mudaram desde `a66079d`. A ponte `NativeDotKernel` não rodou em ARM.
- **NE-006.1, NE-006.3 e NE-016.2:** confirmados como regra do engine, com motores simulados. GPU real continua em NE-006.4.
- **NG-002:** os 33 componentes de execução travados em `neural` constam do SBOM, e nenhuma vulnerabilidade de execução foi registrada. A consulta à base não foi repetida.

**Mais 5, que o registro ainda traz como não iniciados e precisam antes de implementação e evidência registradas:**

| Critério | Evidência |
|---|---|
| NE-005.4, NG-001 | APK minificado de `neural-sample`: por ABI, uma `libLiteRt.so`, uma `liblitert_jni.so` e uma `libpoco_engine.so`, sem biblioteca de acelerador. O XNNPACK fica dentro de `libLiteRt.so` |
| NE-009.2 | Lint de `neural` com dependências: 0 erros e nenhum `NewApi` |
| NE-009.3 | Leitura: nenhuma chamada ou dependência de NNAPI em `neural` e `neural-core` |
| NG-006 | Nenhum achado crítico ou alto aberto nesta auditoria |

**Total confirmado: 72 de 95.** Ficam de fora os 10 de aparelho físico e os 13 restantes, que aguardam o emulador ou a conferência final: NE-003.1, NE-005.1, NE-005.2, NE-005.3, NE-006.2, NE-007.2, NE-008.2, NE-009.1, NG-003, NG-004, NG-005, NG-007 e NG-008.

# Terceira rodada: conferência das correções

**Parecer sobre o código: APPROVED.** R1 a R9 estão corrigidos e nenhum achado crítico, alto ou médio está aberto. A aprovação vale para o código em `49e2673`; as evidências do emulador ficam para a conferência final.

- **Escopo:** diferença de `0c89391` a `49e2673`.
- **Ambiente:** JVM em computador e Robolectric. O código instrumentado foi lido, não executado.
- **Testes:** os 137 de `neural-core` passaram em 4 execuções completas seguidas, e os 21 de `neural` passaram em uma. Dos 137, 3 são novos desta rodada: vários catálogos pendentes, reparo só pelo mesmo catálogo e 50.000 rotas sorteadas.

## Pontos contestados

| Mudança | Conclusão |
|---|---|
| `catalog.previous-<versão>` | Correta. Com três catálogos pendentes e arquivos fora de ordem, cada modelo atendeu na versão mais nova que abre, sem sobra no diretório |
| Reparo com payload idêntico | Correta. Outra versão, outro conteúdo ou repetição sobre um catálogo íntegro continuam recusados |
| Energia por SHA-256 do modelo | Correta |
| Consumo só reordena quem já podia estar à frente | Correta em todas as rotas sorteadas, com a referência sempre por último |
| `NeuralError.type` | Correta. O histórico guarda código e classe da exceção, sem texto recebido |
| `measure` e `calibrate` | Corretas: erro sempre tipado, e a CPU é validada sem vaga custosa |
| `SchedulerTest` | Correta. Espera a thread retirar o primeiro pedido |
| `BudgetTest` | Útil: confere os tetos em todas as combinações do teste |
| Prova do XNNPACK pelo log | Correta por leitura: exige processo, thread, intervalo e texto do delegado; sem linha, declara "sem prova" |
| `NativeDotKernel` | Correta: sem rotina ARM, usa a básica sem passar pelo JNI |

## Achados desta rodada, só por leitura

| Id | Severidade | Onde | Falha |
|---|---|---|---|
| T1 | baixa | `LiteRtCpuBackend.kt`, `open`; `DelegateLog.kt` | Em aparelho com o log desativado, toda abertura de sessão cria o interpretador duas vezes, chama `logcat` seis vezes e espera 200 ms. Sugestão: depois da primeira falha, não repetir no mesmo processo |
| T2 | baixa | `tools/report/neural_benchmark.py` | O rótulo usa `PHYSICAL`, mas o ambiente se chama `PHYSICAL_DEVICE`. A frase "nenhum número foi medido em um aparelho POCO" é fixa e ficará errada após a homologação |
| T3 | baixa | `scripts/verify.sh` | Não executa `neural_benchmark.py --check`; o documento pode ficar defasado das medições. Hoje ele confere |

Nenhum impede a aprovação do código.

## Critérios em `49e2673`

- **Passaram a atendidos:** NE-001.2, NE-006.3, NE-015.1, NE-024.4 e NE-025.2.
- **Dependem do emulador:** NE-005.1, NE-005.2, NE-005.3, NE-009.1, NG-003, NG-004, NG-005, NG-007 e NG-008.
- **NG-007:** aprovado quanto ao código; fecha com a conferência final.
- **NG-008:** 13 dos 14 documentos existem. Faltam `docs/neural/TESTS.md` e a parte comprovada de `COMPATIBILITY.md`.
- **Dependem de aparelho POCO físico:** os mesmos 10 da primeira rodada.

**Total de 95:** 76 atendidos, 9 dependentes do emulador e 10 dependentes de aparelho.

# Segunda rodada

**Parecer: aprovação condicionada.** Os achados altos e médios da primeira rodada foram corrigidos, com a ressalva do A3 descrita em R2. Não há achado crítico nem alto aberto. A aprovação final depende de corrigir os médios R1 a R3 e de arquivar as evidências do emulador.

- Código: diferença de `eb46c77` a `0c89391` em `neural-core`, `neural` e `neural-sample`, mais releitura completa do engine, da fila, das sessões, do roteador, do registro e do cofre.
- Ambiente: JVM em computador, Robolectric e inspeção do APK `neural-sample` minificado, sem executá-lo. Nada aqui descreve o desempenho de um POCO.

## Testes

- **Primeira rodada:** os 33 testes passam, sem alteração.
- **Segunda rodada:** 13 testes novos em `AuditEngineRound2Test` e `AuditStoreRound2Test`; 4 passam e 9 falham, um para cada linha da tabela de achados, com exceção de R2, que tem dois, e de R8, só por leitura.
- **Repetição:** as suítes de fila, sessões, engine e cofre rodaram mais 6 vezes, com 9 falhas em cada uma.
- **Demais testes:** todos os outros de `neural-core` e `neural` passam.

## Achados novos

| Id | Severidade | Onde | Falha | Teste |
|---|---|---|---|---|
| R1 | média | `SecureModelStore.kt`, `installCatalog` | Dois catálogos seguidos, antes dos arquivos, atualizando modelos diferentes: `catalog.previous` é trocado pelo intermediário e o primeiro modelo some, com o arquivo apagado | `dois catalogos seguidos...` |
| R2 | média | `SecureModelStore.kt`, `installCatalog` | `catalog.floor` é gravado antes do catálogo. Se a gravação falhar no meio, ou se `catalog.signed` se danificar, a mesma versão é recusada. Só uma versão ainda mais nova resolve | `instalacao interrompida...`, `catalogo danificado...` |
| R3 | média | `BackendRegistry.kt`, `facts` e `record` | As latências antigas valem mais que a calibração nova. Um acelerador que ficou lento sai da rota, deixa de ser medido e não volta nem recalibrando, até o processo reiniciar | `calibracao nova substitui...` |
| R4 | baixa | `NeuralEngine.kt`, `measure`; `BackendRegistry.kt`, `recordEnergy` | O consumo é guardado por motor, não por modelo: o de um modelo pequeno decide a rota de um grande | `consumo medido em um modelo...` |
| R5 | baixa | `NeuralEngine.kt`, `measure` | Motor inexistente lança `NoSuchElementException` e falha de ligação lança `NoSuchMethodError`, em vez de `NeuralException` | `measure so lanca erro tipado` |
| R6 | baixa | `SecureModelStore.kt`, `remove` | Remover um modelo apaga o arquivo de outro com o mesmo conteúdo | `remover um modelo...` |
| R7 | baixa | `NeuralEngine.kt`, `calibrate` | Sem vaga custosa, a calibração devolve lista vazia sem motivo e nem a CPU é validada | `calibrar sem vaga custosa...` |
| R8 | baixa | `Router.kt`, `order` | Em economia de bateria, a ordem por consumo pode pôr à frente um acelerador mais lento que a CPU, o que contraria o texto de NE-006.3. Corrigir ou registrar a exceção no critério | só leitura |
| R9 | baixa | `BackendRegistry.kt`, `withoutText` | Um `modelId` sem espaços terminado em `Error` passa pelo filtro e fica no diagnóstico | `nome recebido do chamador...` |

## Mudanças contestadas

| Mudança | Conclusão |
|---|---|
| Vagas (`Seat`, `Seats`) | Correta. Com trabalho preso, cancelamento e prazos curtos, o limite de 2 não foi ultrapassado e todas as vagas voltaram |
| Trabalho preso ocupa a vaga | Aceita. Com limite 1, um motor que nunca para deixa o engine sem responder até o processo reiniciar; está documentado, exceto a necessidade de reiniciar |
| Cofre por SHA-256 | Correta quanto a trava e atomicidade de cada arquivo; faltam R1, R2 e R6 |
| Calibração só reprova por defeito ou medição | Correta |
| Referência sempre por último, com aviso | Correta em `0c89391` |
| Acelerador mais lento que a referência sai da rota | Correta, com R3 e R8 |
| `NeuralEngine.measure` | Passa pela admissão; faltam R4 e R5 |
| Buffers de conversão reutilizados | Correta: nenhum buffer em uso no fim do estresse |
| `cpuShare` e contagem de híbridas | Aceita. O runtime não distingue "parte" de "todo" o modelo na CPU, e o texto do `detail` diz isso |
| `withoutText()` | Correta, exceto R9 |

## Testes alterados por quem corrigiu

Nenhum foi enfraquecido.

- **SchedulerTest:** verifica a regra nova, com vagas e threads exatas; no encerramento, o código esperado ficou mais preciso.
- **RouterTest:** em `0c89391` voltou a exigir que a referência nunca saia da rota.
- **SecureModelStoreTest:** os modelos passaram a ter conteúdos diferentes, o que deixou sem teste o caso de conteúdo igual (R6).
- **SessionManagerTest:** mudou só a forma de passar um argumento.

A falha intermitente da primeira rodada em `SchedulerTest`, "fila cheia recusa...", é do próprio teste, pela leitura. Ele espera `running + queued`, então envia o terceiro pedido antes de a thread retirar o primeiro da fila. Falta esperar `running == 1` depois do primeiro envio.

## Itens aceitos sem correção

- **Temporário no cache após queda:** de acordo. Contém só o modelo, e o limite está documentado.
- **Abertura lenta de acelerador (B4):** de acordo, porque a CPU atende. Falta documentar que uma abertura acima de metade do prazo se repete a cada processo e mantém o acelerador fora de uso.

## Critérios em `0c89391`

Mudaram em relação à primeira rodada:

| Critério | Situação | Evidência ou o que falta |
|---|---|---|
| 001.4, 018.1, 023.1 | atendido | Vagas por motor; testes de limite e de estresse |
| 002.1 | atendido | `NeuralAndroidTest`, com o retrato real do POCO Engine em Robolectric |
| 004.2 | atendido | `reports/neural/native-arm.json`: rotinas em ARM emulado. A ponte `NativeDotKernel` não foi executada em ARM |
| 005.4, NG-001 | atendido | APK minificado com uma `libLiteRt.so` por ABI e sem biblioteca de acelerador |
| 009.2 | atendido | Lint de `neural`, incluindo dependências: 0 erros, nenhum `NewApi` |
| 011.3, 012.3, 017.1, 017.2, 019.1, 019.2, 020.1 | atendido | Testes da primeira rodada e os novos de estresse |
| 016.2, 021.3, 024.3 | atendido | `NeuralEngineTest`, `NeuralAndroidTest`, `AuditStoreTest` |
| NG-006 | atendido | Nenhum achado crítico ou alto aberto |
| 001.2 | parcial | R5 |
| 006.3 | parcial | R8 |
| 015.1 | parcial | R3 e R4 |
| 024.4 | parcial | R1 e R2. Era atendido na primeira rodada |
| 025.2 | parcial | R9 |
| NG-007 | parcial | Correção de R1 a R3 |
| NG-008 | não verificado | A lista dos 14 documentos não foi localizada nesta auditoria |
| 005.1, 005.2, 005.3, 009.1, NG-003, NG-004, NG-005 | depende do emulador | Arquivar a execução. O APK minificado foi montado, mas não executado aqui |

**Total de 95:** 71 atendidos, 7 parciais ou não verificados, 7 dependentes do emulador e 10 dependentes de aparelho POCO físico (os mesmos da primeira rodada). NE-003.3 continua atendido.

# Primeira rodada

**Parecer: reprovado nesta rodada.** Nenhum achado crítico. Seis achados altos abertos, todos reproduzidos por teste.

- Código lido: todo o `src/main` de `neural-core` e `neural` no commit `78f9aaa`.
- Os mesmos testes foram executados sobre uma cópia da integração `eb46c77`: as mesmas falhas permanecem.
- Ambiente: JVM em computador e Robolectric. Nenhum emulador nem aparelho foi usado. Nada aqui descreve o desempenho de um POCO.
- Quem auditou não escreveu código de produção e não corrigiu nada.

## Testes da auditoria

33 testes: 11 passam e 22 falham. Cada falha corresponde a um achado abaixo.

| Arquivo | Testes | Falham |
|---|---:|---:|
| `neural-core/.../audit/AuditConcurrencyTest.kt` | 16 | 13 |
| `neural-core/.../audit/AuditStoreTest.kt` | 9 | 8 |
| `neural-core/.../audit/AuditFuzzTest.kt` | 5 | 0 |
| `neural-core/.../audit/AuditNumericTest.kt` | 1 | 0 |
| `neural/.../android/AuditCompiledBackendTest.kt` | 2 | 1 |

Reproduzir: `./gradlew :neural-core:test --tests '*audit*'` e `./gradlew :neural:testDebugUnitTest --tests '*Audit*'`.

O que resistiu:

- **Leitor TFLite:** 30.000 mutações e 30.000 arquivos aleatórios, só erro tipado; 5.511 grafos mutados executados sem acesso fora dos limites.
- **Catálogo e referências:** 6.000 e 12.000 mutações, só erro tipado.
- **Seis modelos reais:** dentro da tolerância, classe igual em 24 de 24 casos, com leitura própria do gabarito.
- **Estresse da fila e do engine:** sem thread, sessão ou admissão perdida.

`SchedulerTest`, "fila cheia recusa com erro tipado e volta a aceitar", já existente, falhou em 1 de 3 execuções completas no commit `78f9aaa` (o terceiro pedido recebeu QUEUE_FULL). A causa não foi isolada; o achado A1 é a suspeita, não uma conclusão.

## Achados altos

| Id | Onde | Falha | Teste |
|---|---|---|---|
| A1 | `InferenceScheduler.kt:95` | Com uma thread ociosa, dois pedidos seguidos geram um só aviso e nenhuma thread nova. O segundo espera o primeiro terminar, mesmo com vagas livres. 135 a 157 de 200 rodadas | `pedidos em rajada...` |
| A2 | `SecureModelStore.kt:44, 58` | `installModel` lê o fluxo da rede com a trava que `manifests()` usa. Durante o download toda inferência para, sem respeitar o prazo | `instalacao lenta...` |
| A3 | `SecureModelStore.kt:30, 74`; `ModelRepository.kt:145` | Com a chave trocada ou `catalog.signed` danificado, a instalação de um catálogo novo e válido é recusada para sempre, e os modelos embutidos também ficam inacessíveis | `troca da chave...`, `catalogo instalado danificado...` |
| A4 | `NeuralEngine.kt:185-186` | A vaga custosa só é pedida se o acelerador for o primeiro da ordem. Se a CPU falha, a GPU executa sem admissão custosa e passa do limite do POCO Engine | `acelerador usado como alternativa...` |
| A5 | `NeuralEngine.kt:208`; `InferenceScheduler.kt:127-131` | Depois do prazo, o trabalho que não parou continua no hardware, mas deixa de contar. Com limite 1 houve 2 execuções simultâneas | `trabalho que nao parou...` |
| A6 | `NeuralEngine.kt:311-317` | Fechar o engine ou esgotar o prazo durante a calibração grava reprovação de precisão. O motor saudável fica recusado, também após reiniciar, até nova calibração ou atualização do sistema | `fechar durante a calibracao...`, `prazo esgotado na calibracao...` |

## Achados médios

| Id | Onde | Falha | Teste |
|---|---|---|---|
| M1 | `InferenceScheduler.kt:37-40`; `NeuralEngine.kt:258, 273` | A ação de cancelar roda fora da trava. Atrasada, ela interrompe o pedido seguinte, de outro chamador, na mesma sessão. Janela estreita | `cancelamento atrasado...` |
| M2 | `SecureModelStore.kt:58-60`; `ModelRepository.kt:143-150` | Catálogo novo antes do arquivo novo: o cofre anuncia a versão nova sobre o arquivo antigo, e ela encobre a embutida. O modelo que funcionava passa a falhar | `catalogo novo sem o arquivo novo...` |
| M3 | `Router.kt:77-80` | A comparação de latência ignora a CPU de referência. Sem CPU otimizada, uma GPU 400 vezes mais lenta passou à frente | `acelerador mais lento...` |
| M4 | `ModelLoader.kt:24-34`; `SessionManager.kt:101, 132` | Modelo carregado sem sessão (entrada inválida, abertura com falha, cancelamento) não sai com `unload`, `trim` nem inatividade | `modelo carregado sem sessao...` |
| M5 | `NeuralEngine.kt:157-159`; `BackendRegistry.kt:103` | Exceção em `unsupported()` de um motor falha o pedido inteiro sem chegar à CPU; `LinkageError` escapa de `run` | `consulta de operadores...`, `erro de ligacao...` |
| M6 | `NeuralEngine.kt:171`; `SecureModelStore.kt:74-81` | Cada `run` lê o disco, confere ECDSA e interpreta JSON na thread de quem chama, possivelmente a principal | `run nao le o catalogo...` |
| M7 | `NeuralEngine.kt:198-204, 255` | Pressão de memória entre obter o modelo e abrir a sessão deixa a sessão com um modelo órfão; o pedido seguinte carrega outra cópia | `modelo nao e lido duas vezes...` |
| M8 | `SecureModelStore.kt:33-36` | O retorno a versão anterior passa se o modelo sair do catálogo por uma edição; a mesma versão com outro SHA-256 também é aceita. Exige catálogo assinado | `versao anterior...`, `mesma versao...` |
| M9 | `NeuralEngine.kt:175`; `BackendRegistry.kt:176`; `Router.kt:40` | O diagnóstico guarda texto livre: mensagem de exceção do motor, `task` e `modelId` recebidos | `diagnostico nao guarda texto livre...` |
| M10 | `NeuralEngine.kt:353-354` | Reduzir o orçamento de memória não alcança as sessões ociosas, nem com `refresh()` | `reducao do orcamento...` |
| M11 | `NeuralEngine.kt:265` | O engine nunca usa a reserva do `TensorManager`: cada inferência aloca buffers diretos novos | só leitura |
| M12 | `Router.kt:103` | A CPU de referência reprovada na calibração continua devolvendo resultado, sem aviso no relatório | só leitura |

## Achados baixos

| Id | Onde | Falha | Verificação |
|---|---|---|---|
| B1 | `CompiledModels.kt:76-78` | Com aceleração parcial, o marcador de queda é gravado e sincronizado em toda inferência (21 vezes em 20) | teste `partialAcceleration...` |
| B2 | `ModelRepository.kt:55` | `references` pode se chamar `catalog.signed`, e dois modelos podem dividir o mesmo arquivo. Exige catálogo assinado | teste `nome reservado...` |
| B3 | `ReferenceCpuBackend.kt:63`; `CompiledModels.kt:122` | Cancelamento entre dois casos da validação se perde; o temporário do modelo fica no cache se o processo cair na abertura | só leitura |
| B4 | `NeuralEngine.kt:226, 243` | Na primeira abertura, um acelerador que demore mais da metade do prazo para compilar é contado como falha | só leitura |
| B5 | `NeuralEngine.kt:292-324` | Uma calibração aprovada não reabre um motor suspenso (`CircuitBreaker.reset` não é chamado) | só leitura |

## Segredos, privacidade e segundo plano

- **Manifesto:** nenhum componente ou permissão. Os do LiteRT 2.5.0 trazem só bibliotecas opcionais e o recurso opcional de NPU.
- **Busca em código e modelos:** nenhum segredo, endereço de telemetria, serviço, tarefa agendada ou acesso à rede.
- **consumer-rules:** mantém todo `org.tensorflow.lite`; amplo, sem risco de segurança.
- **Dependências de produção:** LiteRT e sua API, além dos módulos do projeto e do Kotlin. SBOM e vulnerabilidades da integração foram lidos, não gerados de novo.
- **Android 8.1:** o bytecode cita métodos de `ByteBuffer` ausentes nesse sistema, mas o D8 com API mínima 27 os troca pelos existentes. Conferido no dex de `neural-core`.

## Critérios

Avaliados sobre a integração `eb46c77`: 85 critérios de componente e 10 gates.

**Atendidos (53):** 001.1, 001.3, 002.2, 002.3, 003.1, 003.2, 003.3, 004.1, 006.1, 006.2, 007.1, 007.2, 007.3, 008.1, 008.2, 009.3, 010.1, 010.2, 010.3, 011.1, 011.2, 011.4, 012.1, 012.2, 013.1, 013.2, 013.3, 014.1, 014.2, 014.3, 015.2, 015.3, 016.1, 016.3, 017.3, 018.2, 018.3, 019.3, 020.2, 020.3, 021.1, 021.2, 022.1, 022.2, 022.3, 023.2, 023.3, 024.1, 024.2, 024.4, 025.1, 025.3 e NG-002.

| Grupo atendido | Evidência |
|---|---|
| 001, 010, 020, 025 | `NeuralEngineTest`, `NeuralBenchmarkTest` |
| 002, 015, 023 | `RouterTest`; 015.3 também em `NeuralEngineTest` |
| 003, 013, 014, 021 | `ReferenceCpuBackendTest`, `ModelFilesTest`, `HostReport`, `AuditNumericTest`, `AuditFuzzTest` |
| 004, 006, 007, 008, 016 | `NeuralAndroidTest`, `NeuralEngineTest`, com motores simulados |
| 009.3 | Leitura: nenhuma chamada ou dependência de NNAPI |
| 011, 012, 024 | `TensorTest`, `SecureModelStoreTest`, `NeuralEngineTest` |
| 017, 018, 019 | `SessionManagerTest`, `SchedulerTest`, testes de estresse da auditoria |
| 022 | `NeuralBenchmarkTest`; medições de computador |
| NG-002 | `reports/neural/sbom.cdx.json`, `vulnerabilities.json` e licenças, lidos e não reexecutados |

**Parciais ou não atendidos (32):**

| Critério | Situação | O que falta |
|---|---|---|
| 001.2 | parcial | M5: nenhum erro escapar de `run` |
| 001.4 | parcial | A4; `NeuralBenchmark.measure` também executa sem admissão |
| 002.1 | parcial | Teste de `NeuralHardware.from` com um retrato real do POCO Engine |
| 004.2 | parcial | A igualdade em ARM emulado é do pilar 01, commit `056d2c9`; `NativeDotKernel` não foi executado em ARM |
| 005.1, 005.2 | parcial | Existe teste instrumentado; falta a saída da execução arquivada |
| 005.3 | não atendido | Medição com e sem XNNPACK; só há medição da CPU de referência |
| 005.4 | parcial | Há uma cópia no AAR; falta conferir o APK final |
| 006.3 | parcial | M3 |
| 009.1 | parcial | Execução no Android 8.1 arquivada |
| 009.2 | parcial | Lint de API reexecutado e arquivado |
| 011.3 | parcial | M4 e M11 |
| 012.3 | parcial | M4 |
| 015.1 | parcial | M3; nenhum código de produção registra consumo medido |
| 016.2 | parcial | Execução parcial aparece como "sem prova", não como híbrida, e não há teste de híbrida |
| 017.1 | parcial | M7 |
| 017.2 | parcial | M4 e M10 |
| 018.1 | não atendido | A5 |
| 019.1 | parcial | A2: o prazo não cobre a leitura do catálogo |
| 019.2 | parcial | M1 e B3 |
| 020.1 | parcial | M5 |
| 021.3 | parcial | A6 e M12 |
| 023.1 | parcial | A4, A5 e M10 |
| 024.3 | parcial | M8 |
| 025.2 | parcial | M9 |
| NG-001 | parcial | Conferência do APK final |
| NG-003 | não comprovado | Execução instrumentada nas versões e tamanhos de página exigidos |
| NG-004 | não comprovado | `neural-sample` existe; falta a execução do pacote minificado |
| NG-005 | parcial | A parte "comprovado" da matriz está vazia |
| NG-006 | não atendido | Achados altos abertos |
| NG-007 | não atendido | Este parecer é de reprovação |
| NG-008 | não verificado | A lista dos 14 documentos não foi conferida |

**Dependem de aparelho POCO físico (10):** 004.3, 005.5, 006.4, 007.4, 008.3, 009.4, 016.4, 022.4, NG-009 e NG-010.
