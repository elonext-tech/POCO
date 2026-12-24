# Auditoria independente do pilar 06, commit 37e60e0 (escopo B e segurança)

**Limite desta auditoria:** eu não tinha terminal e não reexecutei nenhum teste. "Aprovado" significa comprovado por leitura do código e do teste.
- XML já existentes em `build/`, produzidos por quem executou às 03:09 UTC, pouco antes do commit, com 0 falha e 0 pulado: Queue 15, Critical 8, TaskEnergy 9, Race 7, AndroidBatteryPlatform 54.
- **Não há XML de `BatteryControllerTest`, `GovernorTest`, `MeterTest`, `SensingTest` nem `PillarIntegrationTest`.** A última execução do núcleo parece ter sido só dos cenários. BG-001 segue não comprovado: rode a suíte inteira.

## 1. Achados
Caminhos relativos a `battery-core/src/main/kotlin/com/elonext/poco/battery/`, salvo indicação.

| Id | Gravidade | Onde | Passos que provocam | Correção sugerida |
|---|---|---|---|---|
| E1 | **grave** | `governor/EnergyScheduler.kt:90-96, 136-142` | (a) `submit("x", BATTERY_OK, heavy=true)` com 50%. A carga cai a 3%. `changed()` só cancela quem usa `CHARGING`, e o agendador nunca registra em `critical`: o trabalho pesado segue até o fim no crítico e não aparece em `critical.running()`. (b) Leitura NORMAL de 40 s atrás, carga real 3%. `submit` não relê (prazo de 60 s) e aprova. `start()` chama `begin()`, que relê e vira CRITICAL, e `job.start()` roda assim mesmo. Viola BI-23.3. | Registrar todo trabalho `heavy` no `CriticalBatteryGuard`. Depois de `begin()`, conferir `blocked` de novo antes de `job.start()` e devolver à fila se não puder. |
| E2 | médio | `BatteryController.kt:242` | Leitura NORMAL de 40 s, carga real 3%, `heavy("m") { chamada nativa bloqueante }`. `begin()` relê, vira CRITICAL e cancela `work`, mas `block()` é chamado sem conferir o cancelamento. Roda até a primeira suspensão, ou inteiro. O teste `leitura velha…` usa 5 min e não pega a janela de até 60 s. | `currentCoroutineContext().ensureActive()` entre `begin` e `block()`; marcar `started` só depois, para devolver `Refused`. |
| E3 | médio | `BatteryController.kt:359-373`; `battery/…/AndroidBatteryPlatform.kt:154-159` | Fila presa. (a) 60%, carregador fraco: 60→59 vira `PLUGGED_DRAINING` e o trabalho em curso é cancelado. Outro `CHARGING` fica na fila. Sem carga de IA, a bateria sobe até 100%, mas não há atividade, evento nem `RECOVERY_MS` (só vale em CHARGING/FULL e nível não NORMAL). Nunca relê. (b) Trabalho adiado por `bucket` RARE ou `backgroundRestricted`: a pessoa abre o app e a classe muda, mas nenhuma ação do filtro avisa isso. Só volta se outra chamada reler. O teste `aparelho dormindo ou aplicativo restrito… solta depois` passa porque o fake emite um evento que o ouvinte real não recebe para esses dois casos. | Com fila não vazia, agendar releitura lenta. Refazer o teste sem `emit()` para bucket e restrição. |
| E4 | médio | `BatteryController.kt:300, 313-317, 200-204` | Aparelho em Doze, trabalho `BATTERY_OK` na fila ("Aparelho dormindo"). `stop()` troca `conditions` por `PowerConditions()`, `backgroundHold` some, `scheduler.changed()` chama `pump()` e o trabalho **começa** com o aparelho dormindo. Em `close()`, que chama `stop()` antes de `scheduler.close()`, ele pode começar e ser cortado no meio. O teste de encerramento só tem `CHARGING` na fila. | Em `close()`, fechar o agendador antes de `stop()`. Parado, não soltar a fila, ou manter a última restrição. |
| E5 | médio | `EnergyScheduler.kt:90-94, 139` | Trabalho perdido sem ter rodado. `submit` devolve `Deferred` ("Roda depois, sem novo pedido"). Cabo com mau contato: liga, `pump` prepara, `begin()` relê já fora da tomada, `changed()` cancela o Job ainda não iniciado. O bloco nunca executa e o id some de `pending`, `running` e `failures`. Só sobe `interruptedCount`, sem dizer qual. | Se o bloco não começou, devolver ao início da fila. Expor os ids interrompidos. |
| E6 | médio | `meter/TaskEnergyLedger.kt:48-55`; `BatteryController.kt:277-280` | Energia na tarefa errada. Três medições de `resumo` na GPU enquanto `scheduler` ou `heavy()` roda outro trabalho pesado sem `ledger`. O controlador conhece essa atividade, mas o registro só marca cruzamento entre medições. As três entram na mediana inflada e `order()` põe a CPU na frente. Fere BI-09.2 e 15.2. | Levar ao `MeterPoint` a existência de outra atividade do controlador durante a medição e marcar `SHARED`. |
| E7 | médio | `governor/AcceleratorEnergyGovernor.kt:15-19, 23`; `TaskEnergyLedger.kt:64-67, 105` | Motor promovido sem prova. (a) Contador com degrau de 10 mAh, tarefas de 30 s com consumo real igual: CPU lê 20, 20, 10 e GPU lê 10, 10, 20. Medianas 20 e 10, GPU promovida. A folga de 10% não cobre um degrau, e resultado zero é descartado, o que enviesa. (b) GPU medida em NORMAL com geração inteira; CPU medida em LOW com geração a 75% por `tune()`. De volta ao NORMAL, a CPU sobe por ter feito menos trabalho. | Exigir vários degraus por lado, como faz `ConsumptionMeter`, ou somar energia e unidades. Guardar nível/ajuste e só comparar iguais. |
| E8 | médio | `tools/homologation/battery_physical.py:47-55, 74, 94-96` | (a) Celular ARM de outra marca: `identify` devolve `None`, `conclusions` não confere e dá PASS em BI-02.4, "aparelho **POCO** real". O próprio teste espera PASS sem o campo `device`. (b) PASS compara só porcentagem e tomada; tensão, estado e contador não são conferidos com o `dumpsys`. (c) Rodada 1 passa; a 2 falha e retorna 1; o `summary.json` antigo, com PASS, permanece (`neural_physical.py:249` apaga, este não). | Exigir `device` identificado; conferir estado, tensão e contador; apagar o resumo no início. |
| E9 | baixo | `EnergyScheduler.kt:123-130` | `cancel(id)` num bloco que responde com `IOException` ao cancelamento: entra em `failures()` como falha. O teste só cobre `awaitCancellation`. | Se o Job já foi cancelado, não contar como falha. |
| E10 | baixo | `TaskEnergyLedger.kt:69-84` | `platform.sample()` lança exceção no `finish`: `point()` devolve a leitura anterior (até 10 min). Duração e energia cobrem só parte da tarefa, divididas por todas as unidades. A plataforma Android atual engole a exceção; o contrato permite o caso. | Leitura não renovada vira `NO_COUNTER`. |
| E11 | baixo | `benchmark/BatteryBenchmark.kt:38, 43` | `run()` sem `start()`: `refresh()` não faz nada e o custo de reler sai perto de zero. `cycle` também ignora recusa e a mede como admissão. As duas chamadas atuais iniciam antes. | Exigir controlador iniciado e admissão concedida. |
| E12 | baixo | `docs/battery/INTEGRATION.md:36` | O texto diz que `begin(HEAVY)` traz cancelamento no crítico. O código não faz isso; só `heavy()` ou `critical.register()`. Quem seguir o documento fica sem proteção. | Corrigir ao concluir os documentos. |
| S1 | baixo | `battery_physical.py:80, 84` | HyperOS sem "Instalar via USB": `check=True` lança `CalledProcessError`, cujo traceback traz `adb -s <número de série>`. O mesmo ocorre no `TimeoutExpired` de 120 s, que ainda pula a desinstalação do pacote. Só aparece no terminal; não é gravado no relatório. | Capturar o erro com mensagem fixa e desinstalar em `finally`. |
| S2 | baixo | `battery_physical.py:82` | O roteiro diz que em aparelho físico "só lê", mas `logcat -c` apaga o log do aparelho e um pacote é instalado e removido. Não muda bateria nem configuração. | Filtrar por horário em vez de limpar, ou declarar. |

O item E8(a) também existe em `memory_physical.py:44-52` (fora do escopo; avisar o responsável).

**Sem travamento encontrado:** `EnergyScheduler` lê só o campo volátil `shared`. `begin()`, `cancel()`, avisos e publicação rodam fora das travas, e a recursão `start→begin→evaluate→changed→pump` é limitada a 2 trabalhos simultâneos.

## 2. Veredito por componente

| Componente | Veredito | Comprovação por critério |
|---|---|---|
| BI-09 | **reprovado** (E6) | 09.1 KDoc de `TaskEnergy` e `energia de uma tarefa confere…`. 09.2 `tarefas simultaneas sao marcadas…` cobre só medições entre si. 09.3 `registro tem tamanho fixo…`, `identificador com texto livre e recusado…`. 09.4 bloqueado |
| BI-14 | aprovado | 14.1 a 14.4 `ajuste de inferencia so reduz…` (800 sementes) e `inferencia e reduzida so no que o motor aceita e com aviso` |
| BI-15 | **reprovado** (E6, E7) | 15.1 `limites declarados pioram…`, `motor so sobe…`. 15.2 e 15.3 têm teste, mas só com contador perfeito e mesmo nível. 15.4 bloqueado |
| BI-16 | **reprovado** (E3, E4, E5) | 16.1 `carga que sobe sem aviso…` não cobre E3. 16.2 `na fila, item do carregador…`. 16.3 `cancelar antes e depois…`. 16.4 `falha de um nao derruba…` (ressalva E9) |
| BI-17 | aprovado com ressalva (E5) | 17.1 e 17.2 `janela de carga responde…`, `previsao antiga…`. 17.3 `condicoes chegam ao agendador do Android` (não confere o tipo de rede) e BatteryPolicyTest. 17.4 `perder o carregador interrompe…`, `carregador fraco…` |
| BI-18 | aprovado | 18.1 a 18.3 `despertares coincidem e nunca ficam mais curtos…`. 18.4 BatteryPolicyTest `…holds_wakelocks…` |
| BI-19 | aprovado | 19.1, 19.2, 19.4 `voz, visao e rede pioram…`. 19.3 BatteryPolicyTest |
| BI-20 | aprovado | 20.1, 20.2, 20.4 `voz, visao e rede…`, `contratos de voz visao e rede`. 20.3 BatteryPolicyTest |
| BI-21 | aprovado | 21.1 a 21.3 `contratos de voz visao e rede`. 21.4 BatteryPolicyTest e leitura do código |
| BI-23 | **reprovado** (E1, E2) | 23.1 `cancelamento e pedido uma unica vez`. 23.2 `tarefa que nao para…`. 23.3 `nenhuma tarefa pesada nova…` cobre só `heavy()` com nível já crítico. 23.4 `tarefa interrompida so devolve…` |
| BI-24 | aprovado com ressalva (E11) | 24.1 ferramenta conferida, publicação pendente. 24.2 `historico de niveis tem tamanho fixo`, `diagnostico nao leva nome…`. 24.3 o mesmo e `identificador com texto livre…`. 24.4 bloqueado |
| BI-25 | **reprovado por ora** | 25.1 depende dos dois pareceres. 25.2 pasta `scenario/` existe; autoria não conferida por mim. 25.3 `RaceScenariosTest` (7 testes, 25 a 200 rodadas). 25.4 aberto até corrigir E1 a E8 |

**Testes que faltam:** pesado do agendador no crítico; `submit` e `heavy` com leitura de menos de 60 s e bateria já crítica; `stop()` e `close()` com fila retida por Doze; saída silenciosa de `PLUGGED_DRAINING` e de RARE; medição cruzada com `heavy` ou `scheduler`; contador em degraus; aparelho que não é POCO no roteiro.

## 3. Vereditos

**Segurança (BG-006): aprovado com ressalva.** Nenhum achado grave.
- O manifesto de release mesclado não tem permissão nem componente. O módulo não tem manifesto próprio; `ACCESS_NETWORK_STATE` já vem do pilar 01.
- O receptor usa `RECEIVER_NOT_EXPORTED` na API 33+ e só avisos do sistema; um aviso falso apenas causaria releitura.
- Não há log, rede, disco, reflexão, bloqueio de sono nem mudança de configuração no código de produção.
- O diagnóstico leva só contagens e textos fixos, e as falhas guardam só o tipo da exceção.
- A simulação por `dumpsys` e `settings` só roda se o aparelho for detectado como virtual.
- `vulnerabilities.json` (24/12/2026) traz `runtime` vazio e avisos só em ferramentas de desenvolvimento. Não reexecutei a consulta.
- Restam S1 e S2, baixos.

**Meu escopo: REPROVADO nesta rodada (1 de 2).** Um achado grave (E1) e sete médios (E2 a E8). Para nova conferência: corrigir E1 a E8 com teste que falhe antes da correção, e entregar a saída completa de `:battery-core:test` e `:battery:testDebugUnitTest`. Os critérios físicos BI-09.4, 15.4 e 24.4 seguem bloqueados por falta de aparelho.
