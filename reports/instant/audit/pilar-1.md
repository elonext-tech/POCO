# PARECER DO PILAR 03, INSTANT RESPONSE: REPROVADO COMO ESTÁ (parte de software)

**Método:** só leitura. Esta sessão não tinha terminal: nenhum teste, hash, git diff ou script foi reexecutado. "CUMPRE" quer dizer que o código e o teste, lidos, correspondem ao título; falta a saída verde da suíte. Ponta do branch lida: `5133242`.
**Contagem:** 74 critérios não físicos: 48 CUMPRE, 20 PARCIAL, 6 NÃO CUMPRE. Mais 5 físicos bloqueados.

## 1. Critérios

**CUMPRE (por leitura)**

| Critérios | Teste |
|---|---|
| IR-001.1, .2, .3 | InstantEngineTest, AuditTest (B8) |
| IR-002.1, .3 | FastIntentEngineTest, InstantEngineTest |
| IR-003.1, .2, .3 | LanguageNormalizerTest, FastIntentEngineTest |
| IR-004.2; IR-005.1, .2 | NamesTest, InstantEngineTest; FastIntentEngineTest, DecisionTest, EvaluationTest |
| IR-006.2, .3 | CommandRegistryTest, InstantEngineTest, AuditTest (M3) |
| IR-007.1, .2 | AppResolverTest, AndroidAppCatalogTest |
| IR-008.2, .3; IR-010.1, .3, .4 | AndroidActionExecutorTest (parte instrumentada não vista) |
| IR-012.1 a .3; IR-013.1, .2 | QuickUtilitiesTest, AuditTest (M4, N1); DeepLinksTest |
| IR-014.1, .2 | FastIntentEngineTest |
| IR-015.1 a .3 | InstantEngineTest, MemoryTest, AuditTest (B6) |
| IR-016.1, .2; IR-017.1 a .3 | DecisionTest, InstantEngineTest, AuditTest (M2, N2, N3, N6) |
| IR-018.1, .2; IR-019.1, .3 | PrioritySchedulerTest, MemoryTest, DecisionTest, InstantEngineTest |
| IR-021.1 a .3; IR-022.1, .4 | InstantEngineTest |
| IR-023.1, .2; IR-025.2, .3 | InstantEngineTest (especialistas são substitutos de teste) |

**NÃO CUMPRE**

| Id | Motivo |
|---|---|
| IR-002.4 | Conjunto 5 sem medição vista; o 4 deu 97,67% |
| IR-017.4 | Depende do conjunto 5; o contador tem lacuna (A5) |
| IR-004.3 | Nenhuma consulta pública registrada |
| IR-009.2 | Wi-Fi/Bluetooth abrem a tela, mas o resultado não diz que falta a pessoa (A1) |
| IR-020.2 | Sem medição publicada; a partida "fria" não é fria (A4) |
| IR-024.3 | Sem medição publicada; despacho só cobre volume e utilidades (A3) |

**PARCIAL**

| Id | Motivo |
|---|---|
| IR-001.4 | Regressão não prova código intacto; falta conferir o diff dos pilares 01 e 02 |
| IR-002.2 | Sem acaso ou relógio no código; nenhum teste repete o texto e compara |
| IR-004.1 | "config" existe (LanguageNormalizer.kt:13), sem caso nas suítes Kotlin |
| IR-006.1 | Seis `util.*` sem respostas; teste não confere todos os campos |
| IR-007.3 | Manifesto testado; "não guarda a lista" sem teste, e ela fica em memória |
| IR-008.1 | Desativado é detectado; a resposta própria não é testada |
| IR-009.1 | Código oficial; intents de câmera e Bluetooth não conferidos em teste |
| IR-009.3 | Recurso ausente testado; `UNSUPPORTED_VERSION` sem teste nem comando que o use |
| IR-010.2 | No Android só mídia e notificação; chamada, alarme e isolamento sem teste |
| IR-011.1 | PLAY, PREVIOUS e todo o caminho de MediaSession sem teste |
| IR-011.2 | PLAY sem sessão responde "Mandei tocar." (A2) |
| IR-018.3 | Prova ausência de leitura e observador, não de threads ou temporizadores |
| IR-019.2 | Só mudança de aplicativo testada; apelido e catálogo com cache cheio não |
| IR-020.1 | `lazy` correto; teste não mede arquivo do catálogo nem threads |
| IR-020.3 | 127 KB em size.json, de `52fbdf5`, não da ponta; não reexecutado |
| IR-022.2 | "Abrindo" testado; a frase "aberto" nunca é conferida |
| IR-022.3 | Nenhum teste percorre os comandos implementados |
| IR-024.1 | Não há etapa de confirmação; resolução de aplicativo não é medida (A3) |
| IR-024.2 | Despacho inclui a espera da tela aberta (A3) |
| IR-025.1 | Teste não confere erros, recusas, compatibilidade nem fallbacks |

**Bloqueados (aparelho físico):** IR-008.4, IR-009.4, IR-011.3, IR-024.4, IR-025.4.

**Gates**

| Gate | Veredito | Motivo |
|---|---|---|
| IG-001 | PARCIAL | Hash e não repetição testados; conjunto 5 sem revisão de rótulos por terceiro |
| IG-002 | não verificado | SBOM e vulnerabilidades existem; não os abri |
| IG-003, IG-004 | não verificado | Nenhuma evidência instrumentada em `reports/instant/` |
| IG-005 | NÃO CUMPRE | "Comprovado" contém só `@@COMPROVADO@@` |
| IG-006 | PARCIAL | Última auditoria: sem crítica nem alta, mas veredito REPROVADO e sem nova rodada |
| IG-007 | não verificado | Nenhuma saída de regressão vista |
| IG-008 | pendente | Este parecer não aprova |
| IG-009 | NÃO CUMPRE | TESTS.md sem linhas, BENCHMARK.md sem números |
| IG-010, IG-011 | bloqueados | Físico e aprovação dos pilares 01 e 02 |

## 2. Achados

Prefixos: CORE = /home/user/POCO/instant-core/src/main/kotlin/com/elonext/poco/instant/ ; AND = /home/user/POCO/instant/src/main/kotlin/com/elonext/poco/instant/android/

- **A1 (alta). "Desliga o Bluetooth" pode voltar como DONE.** `NEEDS_USER` e `OPENED_SYSTEM_SCREEN` existem no contrato, mas nenhum código do pilar os produz. AND`DeviceActions.kt:61-82` devolve CONFIRMED ou DISPATCHED, e a frase é "O Bluetooth na tela." (`commands.json:186`, `215`). Correção: devolver NEEDS_USER para ligar/desligar Wi-Fi e Bluetooth, com frase que diga o que falta, e testar. Discador e mensagem já avisam no texto.
- **A2 (média). PLAY sem nada para tocar não informa motivo.** AND`MediaControl.kt:43,54`; AndroidActionExecutorTest.kt:231 deixa PLAY de fora. Correção: se o som não começar no prazo, devolver NO_MEDIA_SESSION ou dizer que nada começou.
- **A3 (média). O benchmark não mede o que o critério pede.** CORE`InstantResult.kt:21` não tem etapa de confirmação. AND`ScreenStarter.kt:68` espera até 1,5 s dentro de DISPATCH, contra o KDoc de CORE`benchmark/InstantBenchmark.kt:25` ("sem o tempo do aplicativo aberto"). A lista em `/home/user/POCO/instant-sample/src/with/kotlin/com/elonext/poco/instant/sample/InstantActivity.kt:137` não abre aplicativo, logo RESOLUTION não tem amostra. InstantBenchmark não tem teste unitário. Correção: separar despacho de confirmação, incluir abertura de aplicativo e testar.
- **A4 (média). Partida "fria" medida com tudo aquecido.** InstantActivity.kt:53 chama `warmUp()` antes de `measure()`. Correção: medir em processo novo, sem `warmUp`, ou mudar o nome.
- **A5 (média). O contador de execução indevida tem ponto cego.** `/home/user/POCO/instant-core/src/test/kotlin/com/elonext/poco/instant/EvaluationTest.kt:64` ignora todo `context.*`: uma frase negativa lida como "repete" não contaria. Mede só o interpretador, não o motor. Correção: contar `context.*` e passar negativos e sensíveis pelo InstantEngine com executor falso.
- **A6 (média). O conjunto 5 não está no EvaluationTest lido**, e a linha 104 ainda chama o 4 de "Inédito", embora o README diga que ele passou ao desenvolvimento. Correção: acrescentar o 5, preservar a primeira medição e corrigir o comentário.
- **A7 (média). Documentos inacabados.** `/home/user/POCO/docs/instant/COMPATIBILITY.md:31`, `TESTS.md:5-8`, `BENCHMARK.md`. O `--check` de `instant_compat.py` parece cobrir só o bloco "previsto"; fazer falhar em `@@...@@`.
- **A8 (média). lote03.json marca TESTED antes da prova** em IR-002.4, IR-017.4, IR-020.2, IR-024.3, IG-003, IG-004, IG-005 e IG-007. Não aplicar assim. IR-004.3 falta no lote.
- **A9 (baixa).** `/home/user/POCO/docs/instant/SECURITY.md:37` diz que "WhatsApp" abre o Business se só ele existir. Pelo `aliases.json:2-3`, abrir o aplicativo responde "não está instalado"; só a mensagem cai no Business (AND`LinkOpener.kt:17`). O AppResolverTest usa dicionário diferente do real.
- **A10 (baixa).** Diagnóstico pedido em segundo plano lista telas e links como não atendidos (CORE`InstantEngine.kt:495` com AND`AndroidActionExecutor.kt:34`): confunde estado momentâneo com compatibilidade.
- **A11 (baixa).** `dependencies` do catálogo nunca é lido. `InstantErrorCode.TIMEOUT` nunca é emitido. `mute` devolve 0 fixo, não o valor lido (AND`AudioControl.kt:85`). "A tela na tela." (`commands.json:282`) não é português natural.

**Auditoria de segurança anterior:** há correção no código e teste para N1, N2, N3, N6 e N8. N4, N5 e N7 estão tratados no código; para a corrida N4 e a falha de voz N7 não vi teste. Falta a nova rodada, inclusive de `intent/` e `language/`.

**NG-005 (pilar 02):** a separação entre previsto e comprovado continua, e o defeito aberto está declarado com franqueza. Mas `/home/user/POCO/docs/neural/COMPATIBILITY.md:38` afirma demais (**média**): diz que a API 30 foi repetida em `807f116`. A evidência é `a30-8637655` (docs/neural/TESTS.md:12), e essa pasta só tem `instrumentation.txt`, sem o pacote minificado. APIs 27 e 36 em `807f116` têm "OK (10 tests)". Correção: citar o commit real da API 30 e tirar a afirmação do minificado, ou repetir. **NG-005: PARCIAL até corrigir o texto.**

## 3. Não verificado

- Execução de qualquer suíte Gradle ou Python, lint, R8 e `scripts/verify.sh`; não achei resultados XML em `build/`.
- Emulador (APIs 27, 30, 36), ensaio do pacote minificado e conjunto 5.
- SHA-256 dos conjuntos e se o congelamento veio antes da medição.
- Diff contra os pilares 01 e 02; diferença entre `8637655` e `807f116`.
- Nomes de pacote em fonte pública; conteúdo do SBOM e das vulnerabilidades.
- Interior de FastIntentEngine, PhraseMatcher, PhraseGraph, ConceptReader, ValueParser, Calculator e DeepLinks: avaliados pelos testes, não linha a linha.
- Nada em POCO físico.

## 4. Veredito

**REPROVADO** para o que é software. A base é boa: segurança, confirmação, negação, duplicidade e contexto têm testes que exercitam o comportamento. Impedem a aprovação:
1. A1 (IR-009.2) e IR-004.3.
2. Primeira medição do conjunto 5 com 98% ou mais e zero execução indevida, com A5 corrigido.
3. A3 e A4 corrigidos e medição de emulador publicada.
4. IG-003, IG-004 e IG-007 com saída real; IG-005 e IG-009 preenchidos.
5. Nova rodada de segurança (IG-006).
6. Testes que faltam nos PARCIAIS, ou limitação registrada e aceita pelo responsável.

Mesmo corrigido, o pilar segue sem gate: faltam os 5 critérios físicos, IG-010 e IG-011.
