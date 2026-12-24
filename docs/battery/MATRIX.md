# Matriz dos componentes

Gerada por `python3 tools/report/matrix.py` a partir do registro. Não edite à mão.

Implementação e homologação são contagens separadas. Um critério que exige aparelho físico só conta com evidência do aparelho.

| Componente | Responsável | Depende de | Implementação | Homologação | Estado |
|---|---|---|---|---|---|
| BI-01 Battery Intelligence Core | poco-master | nenhum | 4/4 | 0/4 | Em validação |
| BI-02 Battery State Detection | mobile-engineer | 01 | 3/4 | 0/4 | Bloqueado |
| BI-03 Real-Time Battery Monitor | mobile-engineer | 02 | 4/4 | 0/4 | Em validação |
| BI-04 Battery Reading Reliability | mobile-engineer | 02 | 4/4 | 0/4 | Em validação |
| BI-05 Energy Level Intelligence | poco-master | 04 | 4/4 | 0/4 | Em validação |
| BI-06 Charging Intelligence | mobile-engineer | 04 | 3/4 | 0/4 | Bloqueado |
| BI-07 Consumption Meter | software-engineer | 04 | 3/4 | 0/4 | Bloqueado |
| BI-08 Autonomy Estimator | software-engineer | 07 | 3/4 | 0/4 | Bloqueado |
| BI-09 Task Energy Ledger | software-engineer | 07 | 3/4 | 0/4 | Bloqueado |
| BI-10 Adaptive Energy Profiles | poco-master | 05 | 4/4 | 0/4 | Em validação |
| BI-11 Dynamic Energy Budget | poco-master | 05, 10 | 4/4 | 0/4 | Em validação |
| BI-12 Power Save Integration | mobile-engineer | 03 | 4/4 | 0/4 | Em validação |
| BI-13 Doze & App Standby Awareness | mobile-engineer | 03 | 3/4 | 0/4 | Bloqueado |
| BI-14 Inference Energy Optimizer | software-engineer | 11 | 4/4 | 0/4 | Em validação |
| BI-15 Accelerator Energy Governor | software-engineer | 09, 11 | 3/4 | 0/4 | Bloqueado |
| BI-16 Background Energy Scheduler | software-engineer | 11 | 4/4 | 0/4 | Em validação |
| BI-17 Charging Window Planner | poco-master | 06, 16 | 4/4 | 0/4 | Em validação |
| BI-18 Wakeup Governor | software-engineer | 11 | 4/4 | 0/4 | Em validação |
| BI-19 Voice Energy Policy | poco-master | 11 | 4/4 | 0/4 | Em validação |
| BI-20 Vision Energy Policy | poco-master | 11 | 4/4 | 0/4 | Em validação |
| BI-21 Network Energy Policy | poco-master | 11 | 4/4 | 0/4 | Em validação |
| BI-22 Thermal & RAM Coordination | poco-master | 11 | 4/4 | 0/4 | Em validação |
| BI-23 Critical Battery Protection | poco-master | 05, 11 | 4/4 | 0/4 | Em validação |
| BI-24 Energy Benchmark & Diagnostics | poco-master | 01 | 3/4 | 0/4 | Bloqueado |
| BI-25 Independent Battery Validation | udp-testing | 01, 02, 03, 04, 05, 06, 07, 08, 09, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24 | 4/4 | 0/4 | Em validação |
| PG Portões do pilar |  | nenhum | 6/10 | 0/10 | Bloqueado |

## BI-01 Battery Intelligence Core

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-01.1 O núcleo compila e roda sem nenhuma classe do Android e só depende de contratos dos pilares anteriores | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Signals.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Limits.kt` | `battery-policy`<br>`battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/python.txt`<br>`reports/battery/tests/core-unit.txt` |
| BI-01.2 Um único controlador recebe leituras e avisos, decide o nível e publica um retrato imutável com ordem crescente | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Signals.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Limits.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::RaceScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-01.3 A mesma sequência de leituras, avisos e tempos produz sempre as mesmas decisões | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Signals.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Limits.kt` | `battery-core-unit::BatteryPropertiesTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-01.4 Nenhuma decisão amplia memória, vagas, motores, prioridades ou prazos permitidos pelo POCO Engine | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Signals.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Limits.kt` | `battery-core-unit::BatteryPropertiesTest`<br>`battery-core-unit::HostScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |

## BI-02 Battery State Detection

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-02.1 Porcentagem, estado de carga, fonte de energia, tensão e contador de carga são lidos sem permissão nenhuma | Em validação | `battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/BatteryCalls.kt` | `battery-android-unit::AndroidBatteryPlatformTest`<br>`battery-instrumented-api27`<br>`battery-policy` | `reports/battery/tests/android-unit.txt`<br>`reports/battery/instrumented/api27/instrumentacao.txt`<br>`reports/battery/tests/python.txt` |
| BI-02.2 Campo que o aparelho não informa fica vazio, nunca zero nem estimativa | Em validação | `battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/BatteryCalls.kt` | `battery-android-unit::AndroidBatteryPlatformTest`<br>`battery-core-unit::ReadingScenariosTest` | `reports/battery/tests/android-unit.txt`<br>`reports/battery/tests/core-unit.txt` |
| BI-02.3 Cada API só é chamada na versão do Android em que existe | Em validação | `battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/BatteryCalls.kt` | `battery-android-unit::AndroidBatteryPlatformTest` | `reports/battery/tests/android-unit.txt` |
| BI-02.4 As leituras foram conferidas em aparelho POCO real | Bloqueado: exige aparelho físico | `battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/BatteryCalls.kt` | `battery-android-unit::AndroidBatteryPlatformTest` | nenhum |

## BI-03 Real-Time Battery Monitor

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-03.1 Em repouso e com nível estável nada fica agendado e nenhuma leitura é feita | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::LevelScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-03.2 Com trabalho de IA em andamento a leitura é periódica e para quando ele termina | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::LevelScenariosTest`<br>`battery-core-unit::QueueScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-03.3 Parar ou encerrar remove todos os ouvintes e esperas, inclusive repetidas vezes | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::LevelScenariosTest`<br>`battery-core-unit::RaceScenariosTest`<br>`battery-android-unit::AndroidBatteryPlatformTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt`<br>`reports/battery/tests/android-unit.txt` |
| BI-03.4 Aparelho que recusa o ouvinte continua atendido, com a limitação registrada | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::LevelScenariosTest`<br>`battery-android-unit::AndroidBatteryPlatformTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt`<br>`reports/battery/tests/android-unit.txt` |

## BI-04 Battery Reading Reliability

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-04.1 Valor fora da faixa, atrasado, do futuro ou fora de ordem é descartado com o motivo registrado | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/ReadingReliability.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt` | `battery-core-unit::SensingTest`<br>`battery-core-unit::ReadingScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-04.2 Sinais que se contradizem são marcados e não melhoram o nível | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/ReadingReliability.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt` | `battery-core-unit::SensingTest`<br>`battery-core-unit::ReadingScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-04.3 Falta de leitura vira nível desconhecido, nunca bateria cheia | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/ReadingReliability.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt` | `battery-core-unit::ReadingScenariosTest`<br>`battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-04.4 A corrente instantânea é só informativa, porque unidade e sinal variam por fabricante | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/ReadingReliability.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt` | `battery-core-unit::ReadingScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |

## BI-05 Energy Level Intelligence

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-05.1 Os níveis normal, atenção, baixo, crítico e desconhecido saem de limites declarados e testados nas bordas | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelStateMachine.kt` | `battery-core-unit::SensingTest`<br>`battery-core-unit::LevelScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-05.2 A piora vale na hora; a melhora exige margem de carga e tempo contínuo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelStateMachine.kt` | `battery-core-unit::SensingTest`<br>`battery-core-unit::LevelScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-05.3 Oscilação em torno de um limite não faz o nível alternar | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelStateMachine.kt` | `battery-core-unit::LevelScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-05.4 Cada nível publicado informa os motivos | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelStateMachine.kt` | `battery-core-unit::LevelScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |

## BI-06 Charging Intelligence

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-06.1 Carregando, cheia, na tomada sem carregar e fora da tomada são estados distintos | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/ChargeAnalyzer.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt` | `battery-core-unit::SensingTest`<br>`battery-core-unit::ChargerScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-06.2 Na tomada com a carga caindo o aparelho é tratado como fora da tomada | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/ChargeAnalyzer.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt` | `battery-core-unit::SensingTest`<br>`battery-core-unit::ChargerScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-06.3 Ligar o carregador alivia no máximo um nível e só depois de um tempo contínuo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/ChargeAnalyzer.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::ChargerScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-06.4 O estado de carga foi conferido em aparelho POCO com carregador real | Bloqueado: exige aparelho físico | `battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/ChargeAnalyzer.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt` | `battery-core-unit::ChargerScenariosTest` | nenhum |

## BI-07 Consumption Meter

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-07.1 O consumo sai do contador de carga e da tensão ou do contador de energia, nunca de estimativa por componente | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/ConsumptionMeter.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::MeterScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-07.2 A medição recomeça ao ligar ou desligar o carregador e não mistura os dois períodos | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/ConsumptionMeter.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::MeterScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-07.3 Sem janela ou variação suficiente, ou no emulador, o consumo fica vazio com o motivo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/ConsumptionMeter.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::MeterScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-07.4 O consumo foi medido em aparelho POCO fora da tomada | Bloqueado: exige aparelho físico | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/ConsumptionMeter.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::MeterScenariosTest` | nenhum |

## BI-08 Autonomy Estimator

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-08.1 A estimativa traz faixa mínima e máxima, a fonte e a confiança | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/ConsumptionMeter.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::MeterScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-08.2 Sem dados suficientes ou carregando não há estimativa | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/ConsumptionMeter.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::MeterScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-08.3 Autonomia curta comprovada pode elevar o cuidado, nunca reduzi-lo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/ConsumptionMeter.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt` | `battery-core-unit::SensingTest`<br>`battery-core-unit::MeterScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-08.4 A estimativa foi comparada com uma descarga real em aparelho POCO | Bloqueado: exige aparelho físico | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/ConsumptionMeter.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/sensing/LevelClassifier.kt` | `battery-core-unit::MeterScenariosTest` | nenhum |

## BI-09 Task Energy Ledger

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-09.1 O valor é declarado como consumo do aparelho inteiro durante a tarefa | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/TaskEnergyLedger.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-09.2 Tarefas simultâneas são marcadas e não entram na média de nenhuma | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/TaskEnergyLedger.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-09.3 O registro tem tamanho fixo, fica só na memória e não guarda texto do pedido | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/TaskEnergyLedger.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-09.4 A energia por tarefa foi medida em aparelho POCO | Bloqueado: exige aparelho físico | `battery-core/src/main/kotlin/com/elonext/poco/battery/meter/TaskEnergyLedger.kt` | `battery-core-unit::MeterTest`<br>`battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | nenhum |

## BI-10 Adaptive Energy Profiles

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-10.1 O perfil sai de capacidade estimada, núcleos e memória informados, nunca do nome ou da marca | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyProfiles.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::LevelScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-10.2 Sem dado suficiente vale o perfil mais cauteloso | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyProfiles.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-10.3 Todo perfil declara que ainda não foi calibrado em aparelho | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyProfiles.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-10.4 Em qualquer perfil, nível pior nunca permite mais que nível melhor | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyProfiles.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |

## BI-11 Dynamic Energy Budget

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-11.1 Os limites de vagas, trabalho pesado, threads, memória, motores e prioridades mudam com o nível | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyBudget.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::HostScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-11.2 O Neural Engine recebe o limite pelo encaixe já existente do pilar 06, sem mudar o código dele | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyBudget.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt` | `battery-core-unit::PillarIntegrationTest`<br>`battery-core-unit::HostScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-11.3 Quem pede trabalho recebe recusa com motivo quando o limite não permite | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyBudget.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt` | `battery-core-unit::HostScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-11.4 A vaga é devolvida em sucesso, erro e cancelamento | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyBudget.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt` | `battery-core-unit::HostScenariosTest`<br>`battery-core-unit::PillarIntegrationTest`<br>`battery-core-unit::RaceScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |

## BI-12 Power Save Integration

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-12.1 Economia de bateria ligada leva ao menos ao nível baixo, com qualquer carga | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::RestrictionScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-12.2 Ligar e desligar a economia é percebido por evento | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::RestrictionScenariosTest`<br>`battery-android-unit::AndroidBatteryPlatformTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt`<br>`reports/battery/tests/android-unit.txt` |
| BI-12.3 O aplicativo nunca liga, desliga nem pede para contornar a economia | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt` | `battery-policy`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/python.txt`<br>`reports/battery/tests/core-unit.txt` |
| BI-12.4 A dispensa de otimização é só lida, nunca solicitada | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt` | `battery-android-unit::AndroidBatteryPlatformTest`<br>`battery-policy`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/android-unit.txt`<br>`reports/battery/tests/python.txt`<br>`reports/battery/tests/core-unit.txt` |

## BI-13 Doze & App Standby Awareness

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-13.1 Sono profundo, sono leve, classe de uso e restrição de segundo plano são lidos quando existem | Em validação | `battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Signals.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt` | `battery-android-unit::AndroidBatteryPlatformTest`<br>`battery-instrumented-api27`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/android-unit.txt`<br>`reports/battery/instrumented/api27/instrumentacao.txt`<br>`reports/battery/tests/core-unit.txt` |
| BI-13.2 Com o aparelho dormindo ou o aplicativo restrito, o segundo plano espera | Em validação | `battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Signals.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::RestrictionScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-13.3 Pedido da pessoa em primeiro plano não é barrado por esses estados | Em validação | `battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Signals.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt` | `battery-core-unit::RestrictionScenariosTest`<br>`battery-core-unit::HostScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-13.4 O comportamento sob HyperOS foi conferido em aparelho POCO | Bloqueado: exige aparelho físico | `battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/contracts/Signals.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt` | `battery-core-unit::RestrictionScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | nenhum |

## BI-14 Inference Energy Optimizer

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-14.1 Threads, lote, contexto, geração e tamanho de modelo são só reduzidos, conforme o nível | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyOptimizer.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-14.2 Só o que o motor aceita é ajustado, e parâmetro ausente continua ausente | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyOptimizer.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-14.3 Toda redução é informada com o valor anterior e o novo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyOptimizer.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-14.4 Redução que pode mudar a resposta obriga a avisar a pessoa | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyOptimizer.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |

## BI-15 Accelerator Energy Governor

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-15.1 Em nível baixo ou crítico os aceleradores ficam fora | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/AcceleratorEnergyGovernor.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::HostScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-15.2 Nenhum motor é dito mais econômico sem medição suficiente no próprio aparelho | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/AcceleratorEnergyGovernor.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-15.3 Com medição comparável, o motor permitido de menor energia vem primeiro, e nenhum motor é acrescentado | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/AcceleratorEnergyGovernor.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-15.4 A comparação de energia entre motores foi medida em aparelho POCO | Bloqueado: exige aparelho físico | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/AcceleratorEnergyGovernor.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt` | `battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | nenhum |

## BI-16 Background Energy Scheduler

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-16.1 Trabalho adiado entra em fila com limite e volta sozinho quando a condição é atendida | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt` | `battery-core-unit::QueueScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-16.2 Trabalho que espera o carregador não segura o que pode rodar antes | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt` | `battery-core-unit::QueueScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-16.3 Trabalho cancelado antes ou depois de começar não deixa resíduo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt` | `battery-core-unit::QueueScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-16.4 Falha de um trabalho não derruba os demais e fica registrada sem conteúdo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt` | `battery-core-unit::QueueScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |

## BI-17 Charging Window Planner

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-17.1 Um trabalho longo só cabe na janela com carga efetiva e tempo restante suficiente ou bateria cheia | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/ChargingWindow.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/BatteryIntelligenceFactory.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::ChargerScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-17.2 Sem previsão do Android a resposta é desconhecido, não sim | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/ChargingWindow.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/BatteryIntelligenceFactory.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::ChargerScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-17.3 As condições para o agendador do Android são geradas sem criar serviço nem agendar nada sozinho | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/ChargingWindow.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/BatteryIntelligenceFactory.kt` | `battery-core-unit::ChargerScenariosTest`<br>`battery-android-unit::AndroidBatteryPlatformTest`<br>`battery-policy`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt`<br>`reports/battery/tests/android-unit.txt`<br>`reports/battery/tests/python.txt` |
| BI-17.4 Perder o carregador no meio pede a interrupção do trabalho que dependia dele | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/ChargingWindow.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyScheduler.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/BatteryIntelligenceFactory.kt` | `battery-core-unit::QueueScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |

## BI-18 Wakeup Governor

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-18.1 Consumidores com intervalos diferentes passam a coincidir em um mesmo instante | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/WakeupGovernor.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-18.2 O intervalo concedido nunca é menor que o pedido nem que o mínimo do nível | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/WakeupGovernor.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-18.3 O número de despertares por hora antes e depois é informado | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/WakeupGovernor.kt` | `battery-core-unit::GovernorTest` | `reports/battery/tests/core-unit.txt` |
| BI-18.4 Nenhum bloqueio de sono é adquirido pelo pilar | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/WakeupGovernor.kt` | `battery-policy` | `reports/battery/tests/python.txt` |

## BI-19 Voice Energy Policy

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-19.1 Cada nível define se a escuta contínua é permitida e com que ciclo de atividade | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/VoiceEnergyPolicy.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-19.2 Comando de voz iniciado pela pessoa continua aceito em qualquer nível | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/VoiceEnergyPolicy.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-19.3 O contrato não abre microfone nem depende de permissão | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/VoiceEnergyPolicy.kt` | `battery-policy` | `reports/battery/tests/python.txt` |
| BI-19.4 Os limites pioram ou se mantêm conforme o nível piora | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/VoiceEnergyPolicy.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |

## BI-20 Vision Energy Policy

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-20.1 Cada nível define quadros por segundo, resolução e se o uso contínuo é permitido | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/VisionEnergyPolicy.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-20.2 Captura única pedida pela pessoa continua aceita fora do nível crítico | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/VisionEnergyPolicy.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-20.3 O contrato não abre câmera nem captura tela | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/VisionEnergyPolicy.kt` | `battery-policy` | `reports/battery/tests/python.txt` |
| BI-20.4 Os limites pioram ou se mantêm conforme o nível piora | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/VisionEnergyPolicy.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |

## BI-21 Network Energy Policy

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-21.1 Pedido da pessoa segue imediato; segundo plano é agrupado ou adiado conforme nível e tipo de rede | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/NetworkEnergyPolicy.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-21.2 Rede tarifada ou desconhecida não recebe transferência grande de segundo plano | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/NetworkEnergyPolicy.kt` | `battery-core-unit::GovernorTest` | `reports/battery/tests/core-unit.txt` |
| BI-21.3 Sem rede a resposta é adiar, não falhar em silêncio | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/NetworkEnergyPolicy.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::BatteryPropertiesTest` | `reports/battery/tests/core-unit.txt` |
| BI-21.4 O pilar não abre conexão nem envia dado algum | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/policy/NetworkEnergyPolicy.kt` | `battery-policy` | `reports/battery/tests/python.txt` |

## BI-22 Thermal & RAM Coordination

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-22.1 Bateria, temperatura e memória atuam juntas e vale sempre o limite mais restritivo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyBudget.kt` | `battery-core-unit::PillarIntegrationTest`<br>`battery-core-unit::HostScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-22.2 A ordem de encaixe está definida e pedir o hospedeiro duas vezes devolve o mesmo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyBudget.kt` | `battery-core-unit::PillarIntegrationTest`<br>`battery-core-unit::HostScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-22.3 Comandos rápidos do pilar 03 continuam em qualquer nível | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyBudget.kt` | `battery-core-unit::PillarIntegrationTest`<br>`battery-core-unit::HostScenariosTest`<br>`battery-core-unit::RaceScenariosTest` | `reports/battery/tests/core-unit.txt` |
| BI-22.4 Uma inferência real passa pelos cinco pilares e é recusada quando a bateria não permite | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/governor/EnergyBudget.kt` | `battery-core-unit::PillarIntegrationTest`<br>`battery-core-unit::HostScenariosTest` | `reports/battery/tests/core-unit.txt` |

## BI-23 Critical Battery Protection

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-23.1 Ao entrar no nível crítico as tarefas pesadas registradas recebem pedido de cancelamento uma única vez | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/CriticalBatteryGuard.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::CriticalScenariosTest`<br>`battery-core-unit::RaceScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-23.2 Tarefa que não para continua visível e uma falha ao cancelar não impede as demais | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/CriticalBatteryGuard.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt` | `battery-core-unit::GovernorTest`<br>`battery-core-unit::CriticalScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-23.3 Nenhuma tarefa pesada nova começa no nível crítico | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/CriticalBatteryGuard.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt` | `battery-core-unit::CriticalScenariosTest`<br>`battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-23.4 Ao recuperar, os limites voltam por etapas e nada interrompido recomeça sozinho | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/governor/CriticalBatteryGuard.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt` | `battery-core-unit::CriticalScenariosTest`<br>`battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |

## BI-24 Energy Benchmark & Diagnostics

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-24.1 O custo de decidir, admitir e reler foi medido e publicado com o ambiente | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/benchmark/BatteryBenchmark.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryDiagnostics.kt` | `battery-core-unit::PillarIntegrationTest`<br>`battery-instrumented-api30`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt`<br>`reports/battery/instrumented/api30/instrumentacao.txt`<br>`reports/battery/benchmark/host.json` |
| BI-24.2 O diagnóstico traz nível, motivos, limites, limitações e histórico com tamanho fixo | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/benchmark/BatteryBenchmark.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryDiagnostics.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-24.3 O diagnóstico não contém dado pessoal, texto de pedido nem identificador do aparelho | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/benchmark/BatteryBenchmark.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryDiagnostics.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::ReadingScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-24.4 O consumo do próprio pilar foi medido em aparelho POCO | Bloqueado: exige aparelho físico | `battery-core/src/main/kotlin/com/elonext/poco/battery/benchmark/BatteryBenchmark.kt`<br>`battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryDiagnostics.kt` | `battery-instrumented-api30`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | nenhum |

## BI-25 Independent Battery Validation

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BI-25.1 Quem revisou não implementou, e cada componente tem veredito próprio | Em validação | `battery-core/src/test/kotlin/com/elonext/poco/battery/scenario/Fakes.kt`<br>`battery-core/src/test/kotlin/com/elonext/poco/battery/scenario/RaceScenariosTest.kt` | `battery-core-unit::HostScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt`<br>`reports/battery/audit/auditoria-1-controle.md`<br>`reports/battery/audit/auditoria-4-controle.md`<br>`reports/battery/audit/auditoria-1-energia-e-seguranca.md`<br>`reports/battery/audit/auditoria-4-energia-e-seguranca.md` |
| BI-25.2 Os cenários obrigatórios têm teste escrito fora da implementação | Em validação | `battery-core/src/test/kotlin/com/elonext/poco/battery/scenario/Fakes.kt`<br>`battery-core/src/test/kotlin/com/elonext/poco/battery/scenario/RaceScenariosTest.kt` | `battery-core-unit::LevelScenariosTest`<br>`battery-core-unit::ChargerScenariosTest`<br>`battery-core-unit::ReadingScenariosTest`<br>`battery-core-unit::RestrictionScenariosTest`<br>`battery-core-unit::MeterScenariosTest`<br>`battery-core-unit::TaskEnergyScenariosTest`<br>`battery-core-unit::BatteryPropertiesTest`<br>`battery-core-unit::HostScenariosTest`<br>`battery-core-unit::QueueScenariosTest`<br>`battery-core-unit::CriticalScenariosTest`<br>`battery-core-unit::RaceScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-25.3 Corridas, falhas injetadas e cancelamentos foram exercitados de forma repetida | Em validação | `battery-core/src/test/kotlin/com/elonext/poco/battery/scenario/Fakes.kt`<br>`battery-core/src/test/kotlin/com/elonext/poco/battery/scenario/RaceScenariosTest.kt` | `battery-core-unit::RaceScenariosTest`<br>`battery-core-unit::CriticalScenariosTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt` |
| BI-25.4 Os achados graves e médios da revisão foram corrigidos e conferidos de novo | Em validação | `battery-core/src/test/kotlin/com/elonext/poco/battery/scenario/Fakes.kt`<br>`battery-core/src/test/kotlin/com/elonext/poco/battery/scenario/RaceScenariosTest.kt` | `battery-core-unit::BatteryControllerTest`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `reports/battery/tests/core-unit.txt`<br>`reports/battery/audit/auditoria-1-controle.md`<br>`reports/battery/audit/auditoria-4-controle.md`<br>`reports/battery/audit/auditoria-1-energia-e-seguranca.md`<br>`reports/battery/audit/auditoria-4-energia-e-seguranca.md` |

## PG Portões do pilar

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| BG-001 Todas as suítes do pilar passam sem falha nem teste pulado | Em validação | `battery-core/build.gradle.kts`<br>`battery/build.gradle.kts` | `battery-core-unit`<br>`battery-android-unit`<br>`battery-policy`<br>`battery-homologation-script`<br>`battery-instrumented-api27`<br>`battery-instrumented-api30`<br>`battery-instrumented-api36` | `reports/battery/tests/core-unit.txt`<br>`reports/battery/tests/android-unit.txt`<br>`reports/battery/tests/python.txt`<br>`reports/battery/instrumented/api27/instrumentacao.txt`<br>`reports/battery/instrumented/api30/instrumentacao.txt`<br>`reports/battery/instrumented/api36/instrumentacao.txt` |
| BG-002 A execução instrumentada passa no Android 8.1, 11 e 16 emulados | Em validação | `battery/src/androidTest/kotlin/com/elonext/poco/battery/android/BatteryDeviceTest.kt`<br>`battery/src/androidTest/kotlin/com/elonext/poco/battery/android/BatteryHomologationTest.kt` | `battery-instrumented-api27`<br>`battery-instrumented-api30`<br>`battery-instrumented-api36` | `reports/battery/instrumented/api27/instrumentacao.txt`<br>`reports/battery/instrumented/api30/instrumentacao.txt`<br>`reports/battery/instrumented/api36/instrumentacao.txt`<br>`reports/battery/instrumented/ambiente.md` |
| BG-003 Nenhuma permissão nova, dependência paga ou vulnerabilidade conhecida | Em validação | `battery-core/build.gradle.kts`<br>`battery/build.gradle.kts` | `battery-policy` | `reports/battery/vulnerabilities.json`<br>`reports/battery/sbom.cdx.json`<br>`reports/battery/THIRD_PARTY_LICENSES.md`<br>`reports/battery/tests/python.txt` |
| BG-004 O custo do Battery Intelligence está medido e documentado | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/benchmark/BatteryBenchmark.kt`<br>`docs/battery/BENCHMARK.md` | `battery-core-unit::PillarIntegrationTest` | `reports/battery/benchmark/host.json`<br>`docs/battery/BENCHMARK.md` |
| BG-005 Nenhum pilar anterior regrediu | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryHost.kt` | `battery-regression-core`<br>`battery-regression-engine`<br>`battery-regression-neural-core`<br>`battery-regression-neural`<br>`battery-regression-instant-core`<br>`battery-regression-instant`<br>`battery-regression-thermal-core`<br>`battery-regression-thermal`<br>`battery-regression-memory-core`<br>`battery-regression-memory` | `reports/battery/tests/regressao.txt` |
| BG-006 Auditoria de segurança do Battery Intelligence sem achado grave aberto | Em validação | `battery-core/src/main/kotlin/com/elonext/poco/battery/BatteryController.kt`<br>`battery/src/main/kotlin/com/elonext/poco/battery/android/AndroidBatteryPlatform.kt` | `battery-policy`<br>`battery-core-unit::FirstAuditTest`<br>`battery-core-unit::SecondAuditTest` | `docs/battery/SECURITY.md` |
| BG-007 Revisão independente do pilar aprovada | Não iniciado | nenhum | nenhum | nenhum |
| BG-008 Os documentos obrigatórios estão completos | Não iniciado | nenhum | nenhum | nenhum |
| BG-009 Homologação física em ao menos um aparelho de cada família C, M, X e F | Bloqueado: exige aparelho físico | nenhum | nenhum | nenhum |
| BG-010 Pilares 01 a 05 aprovados, com homologação física concluída | Bloqueado: exige aparelho físico | nenhum | nenhum | nenhum |
