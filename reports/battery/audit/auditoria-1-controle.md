# Auditoria do pilar 06, componentes BI-01 a 08, 10 a 13 e 22 (commit 37e60e0)

**Veredito: REPROVADO nesta rodada.** Há 6 achados médios e 3 baixos, nenhum grave.

**Limite da auditoria:** só tive ferramentas de leitura, sem terminal, e nenhum teste foi reexecutado. "Aprovado" abaixo quer dizer que o código e as asserções comprovam o critério por leitura. A execução continua **não comprovada**.

**Resultados em disco (`build/test-results`), que não servem de evidência do commit:**
- `HostScenariosTest` tem **1 falha em 10**: "soma do que foi admitido nunca passa dos limites…", com a mensagem `10%: 2 x 350 MB em 500` (24/12, 03:09:34 UTC). Pela ordem de modificação dos arquivos, `BatteryHost.kt` e `EnergyBudget.kt` mudaram depois dessa execução. Lendo o código atual, `within()` recusaria o segundo pedido de 350 MB, mas falta a execução que prove isso.
- As outras 10 suítes `scenario` (105 testes) e `AndroidBatteryPlatformTest` (54) estão sem falha nem pulo, também de antes do commit.
- Não há XML de `BatteryControllerTest`, `SensingTest`, `MeterTest`, `GovernorTest` nem `PillarIntegrationTest`.
- Não encontrei resultado da execução em emulador (`androidTest`).

## 1. Achados

Caminhos: `core/` = `battery-core/src/main/kotlin/com/elonext/poco/battery/`; `android/` = `battery/src/main/kotlin/com/elonext/poco/battery/android/`.

| Id | Gravidade | Arquivo:linha | Passos que provocam | Correção sugerida |
|---|---|---|---|---|
| C1 | médio | `core/sensing/LevelClassifier.kt:47`, `LevelStateMachine.kt:20-35` | **CRÍTICO melhora para BAIXO sem nenhuma leitura.** 1) 4%, nível CRÍTICO, economia ligada. 2) O aviso fixo falha e `sample()` devolve só o instante, sem porcentagem. 3) O classificador parte de UNKNOWN e a economia o eleva a LOW, então `raw` não é UNKNOWN e a máquina o trata como medição. 4) A espera começa e o timer relê; após 30 s o nível vira LOW: memória de 25 para 50%, vagas de 1 para 2, e `critical.register` volta a aceitar. O teste "porcentagem fora da faixa…" só cobre o caso sem economia. | Sem porcentagem confiável, a máquina só pode manter ou piorar. Testar 4% + economia + leitura vazia. |
| C2 | médio | `android/AndroidBatteryPlatform.kt:106-111, 185-193`; `core/BatteryController.kt:298` | **Falha ao ler a economia ou o sono vale como "desligado".** 1) 90%, economia ligada, nível BAIXO. 2) `isPowerSaveMode` lança RuntimeException; `ask` a engole e devolve null. 3) `conditions()` retorna um objeto com `powerSave=null`, que substitui o valor anterior. 4) Em 30 s vira ATENÇÃO, em 60 s NORMAL, com a economia ainda ligada. Com `deviceIdle` ou `bucket` null, a fila é solta na hora. O teste "falha ao ler as condicoes…" lança exceção em `conditions()`, o que a plataforma real não faz nesse caso. | Campo null que antes tinha valor mantém o anterior, com validade. Testar com null por campo. |
| C3 | médio | `core/BatteryController.kt:300, 200-204` | **`stop()` e `close()` soltam trabalho com o aparelho dormindo.** 1) 90%, `deviceIdle=true`; `submit("x", BATTERY_OK)` devolve Deferred "Aparelho dormindo". 2) `stop()` zera `conditions`. 3) O nível vira UNKNOWN, que permite BACKGROUND e 1 pesado. 4) `scheduler.changed()` esvazia a fila e "x" começa. Em `close()`, `stop()` roda antes de `scheduler.close()`: o trabalho começa e logo recebe cancelamento, mas um bloco sem suspensão pode ir até o fim. O teste "encerrar cancela…" não vê isso porque usa um item CHARGING. | Parado, o agendador segura tudo. Em `close()`, encerrar o agendador primeiro. |
| C4 | médio | `core/BatteryController.kt:331-336` | **O perfil alterna a cada ponto e o nível alterna junto, numa descarga contínua.** Capacidade real de 4450 mAh, 8 núcleos, 8 GB, trabalho em andamento. A estimativa é carga ÷ porcentagem inteira. Em 35,99%: 4575, STANDARD, NORMAL. Em 35,3%: 4488, COMPACT, ATENÇÃO. Em 34,99%: 4579, STANDARD, NORMAL após 30 s. Em 34,3%: 4489, COMPACT, ATENÇÃO. Vagas (3/2) e threads (4/2) também oscilam. Nenhum teste muda a carga com perfil automático e núcleos/memória informados. | Fixar o perfil após a primeira estimativa válida, ou só deixar piorar, ou exigir folga (por exemplo 5%) para subir. |
| C5 | médio | `core/BatteryController.kt:359-373` | **Espera que nunca começa.** (a) 60% na tomada; com trabalho cai a 59%, fase PLUGGED_DRAINING; `submit("treino", CHARGING)` fica adiado; o trabalho termina. Com nível NORMAL e essa fase, `schedule()` não agenda nada: a carga sobe a 100% e a fila só anda se o Android mandar outro aviso ou alguém pedir trabalho. (b) Item adiado por `bucket` RARE ou segundo plano restrito: `actions()` não escuta nenhum aviso dessas mudanças. (c) Com ouvinte recusado (BI-03.4), nem ligar o carregador solta a fila. O teste de restrição usa `lab.change`, que emite um aviso artificial. | Com fila pendente por condição sem aviso, manter uma releitura espaçada. Testar mudando o campo sem `emit()`. |
| C6 | médio | `core/BatteryController.kt:242` | **Bloco pesado começa com bateria crítica já detectada.** 1) Leitura de 6% com menos de 60 s, carregando, `maxHeavy` acima de 0; ou 50% com queda brusca. 2) `heavy()` não relê e registra a tarefa. 3) `begin()` relê, encontra CRÍTICO e chama `work.cancel()`. 4) `use { block() }` chama o bloco sem conferir o cancelamento: código nativo ou sem suspensão roda inteiro. Afeta BI-23.3, do outro auditor. | `ensureActive()` entre `begin()` e `block()`, e marcar `started` só depois. |
| C7 | baixo | `core/BatteryController.kt:286, 298` | **Condição antiga sobrescreve a nova.** 1) A thread A lê `deviceIdle=false` e é suspensa. 2) O aparelho dorme; a thread B lê `true` e publica. 3) A entra na trava e grava `false`, porque as condições não têm instante como a amostra tem. 4) A fila é solta. A releitura de 2 s corrige o estado, mas não o trabalho já iniciado. | Numerar as leituras ao iniciar e ignorar a mais antiga. |
| C8 | baixo | `core/BatteryController.kt:368` | **Releitura sem fim em repouso.** Na tomada, fase FULL, 100%, economia ligada: o nível fica BAIXO, estável, e há uma leitura por minuto enquanto durar. Os testes de repouso só cobrem fora da tomada. | Não usar `RECOVERY_MS` quando a causa é só a economia, que tem aviso próprio. |
| C9 | baixo | `core/sensing/LevelStateMachine.kt:27` | **Reinício após 30 s ignora a cautela.** CRÍTICO a 4%; `stop()`; 31 s; `start()` com 20% + FULL + AC (contraditório): vai direto a ATENÇÃO. Com 4% já carregando: vai direto a BAIXO, sem tempo contínuo. | Se `!settled` e a leitura for contraditória ou aliviada pelo carregador, não melhorar o nível anterior. |

**Procurado e não encontrado, por leitura:**
- Ciclo de travas: agendador, crítico e controlador só leem o estado `@Volatile` sob a própria trava, e os avisos saem fora dela.
- Vaga presa no `BatteryHost`: a sondagem devolve tudo em `finally`.
- Unidades (µAh, nWh, mV, ns/ms): conferidas.
- API em versão errada: 28, 31 e 33 protegidas; `minSdk` 27; o lint não traz `NewApi`.

## 2. Veredito por componente

| Componente | Veredito (por leitura) | Comprovação dos critérios não físicos |
|---|---|---|
| BI-01 | aprovado | 01.1 `test_core_has_no_android` e módulo JVM. 01.2 "coletor que chama o controlador nao trava e so ve ordem crescente", "a mesma sequencia da as mesmas decisoes…". 01.3 a mesma (150 sementes). 01.4 "a politica devolvida nunca amplia…", "controlador inteiro nunca amplia…". |
| BI-02 | aprovado; **02.4 bloqueado** | 02.1 "leitura traduz os campos…"; o manifesto mesclado de release não tem `uses-permission`. 02.2 "campo ausente fica vazio e nunca zero". 02.3 `FakeCalls.since` falha se a API não existe (SDK 27, 28, 30, 31, 33, 36). |
| BI-03 | aprovado com ressalva (C5, C8) | 03.1 "em repouso estavel nada fica agendado…" (só fora da tomada). 03.2 "com trabalho a leitura e periodica…"; vale só com `begin()`, `heavy()` ou agendador: usar só o `host` não gera leitura, como `INTEGRATION.md` avisa. 03.3 "iniciar, parar e encerrar disputando nunca deixa ouvinte". 03.4 "aparelho que recusa o ouvinte…" prova a admissão, não a fila. |
| BI-04 | aprovado com ressalva (C1, C9) | 04.1 "leitura do futuro, velha ou fora de ordem…". 04.2 "sinais contraditorios sao marcados…" (sem reinício); o teste da primeira leitura tem asserção condicional (`if CONTRADICTION in issues`), que pode não conferir nada. 04.3 "leituras defeituosas sorteadas…" (sem economia). 04.4 "corrente instantanea nao muda decisao nenhuma". |
| BI-05 | **reprovado** (C1, C4) | 05.1 "bordas de cada limite em todos os perfis". **05.2 falha em C1** (melhora sem margem de carga); os demais casos em "melhora exige margem…". **05.3 não vale com perfil automático (C4)**; o teste de oscilação usa perfil fixo. 05.4 "cada nivel publicado informa os motivos". |
| BI-06 | aprovado com ressalva (C5, C9); **06.4 bloqueado** | 06.1 "estados de carga distintos". 06.2 "na tomada com carga caindo…"; acima de 90% a queda não é detectada, por escolha comentada no código. 06.3 "ligar o carregador alivia um nivel so…". |
| BI-07 | aprovado; **07.4 bloqueado** | 07.1 "consumo confere com a conta feita a mao", "contador de energia tem preferencia…". 07.2 "trocar o carregador no meio recomeca…". 07.3 "emulador, janela curta e falta de contador…". |
| BI-08 | aprovado; **08.4 bloqueado** | 08.1 "autonomia contem o tempo real de uma descarga sintetica…". 08.2 "carregando ou sem dados nao ha autonomia". 08.3 "autonomia curta comprovada eleva…", "autonomia longa nunca reduz…". |
| BI-10 | aprovado com ressalva (C4) | 10.1 a 10.3 "perfil sai dos dados informados e nunca se diz calibrado", "perfil pelo porte…". 10.4 "limites declarados pioram com o nivel em todos os perfis". A fábrica que recebe `PocoEngine` não tem teste. |
| BI-11 | aprovado com ressalva (falha em disco, a reexecutar) | 11.1 "orcamento reduz por nivel…"; as threads só mudam por `tune()`, não pela política do hospedeiro. 11.2 "inferencia real passa pela pilha…"; não conferi o diff do pilar 02. 11.3 "recusa vem com motivo e nao prende vaga". 11.4 "vaga volta em sucesso, erro e cancelamento". |
| BI-12 | **reprovado** (C2) | **12.1 falha em C2**; caso sem falha em "economia de bateria leva ao menos ao nivel baixo…". 12.2 "economia de bateria vale por evento…" e filtro em "ouvinte recebe so avisos raros…"; nenhum teste instrumentado liga a economia. 12.3 e 12.4 `test_code_never_changes_power_settings…`. |
| BI-13 | **reprovado** (C2, C3, C5); **13.4 bloqueado** | 13.1 "economia sono e classe de uso sao so lidos". **13.2 falha em C3 e C2**; caso simples em "aparelho dormindo ou aplicativo restrito…". 13.3 "pedido da pessoa e comando rapido passam…". |
| BI-22 | aprovado | 22.1 "empilhado sobre os pilares 04 e 05 reais…". 22.2 "pedir o hospedeiro duas vezes devolve o mesmo". 22.3 "comando rapido passa em todos os niveis…", com pedido equivalente ao do `InstantEngine` (CRITICAL, leve), sem o pilar 03 real. 22.4 "inferencia real passa pelos cinco pilares…"; a base é o `ResourceGovernor` real, não o `PocoEngine`. |

## 3. Veredito do escopo

**REPROVADO.** BI-05, BI-12 e BI-13 têm critério obrigatório violado por sequência concreta. BI-01, 02, 07, 08 e 22 passam por leitura; BI-03, 04, 06, 10 e 11 passam com ressalva.

Para nova rodada:
1. Corrigir C1 a C6, cada um com teste que falhe no código atual.
2. Corrigir C7 a C9 ou registrar o aceite do responsável.
3. Rodar `./gradlew :battery-core:test :battery:testDebugUnitTest :battery:assembleRelease` e `python3 -m unittest` no commit corrigido e guardar a saída completa, com atenção a `HostScenariosTest`.
4. Manter BI-02.4, 06.4, 07.4, 08.4 e 13.4 bloqueados até haver aparelho POCO.
