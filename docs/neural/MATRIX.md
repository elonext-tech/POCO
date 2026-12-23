# Matriz dos componentes

Gerada por `python3 tools/report/matrix.py` a partir do registro. Não edite à mão.

Implementação e homologação são contagens separadas. Um critério que exige aparelho físico só conta com evidência do aparelho.

| Componente | Responsável | Depende de | Implementação | Homologação | Estado |
|---|---|---|---|---|---|
| NE-001 Neural Core | poco-master | 010, 011, 012, 015, 017, 018, 019, 020, 023 | 4/4 | 0/4 | Em validação |
| NE-002 Hardware Detector | poco-master | nenhum | 3/3 | 0/3 | Em validação |
| NE-003 CPU Engine | ai-solution-architect | 011, 013 | 2/3 | 0/3 | Em implementação |
| NE-004 ARM Optimization | mobile-engineer | 002, 003 | 2/3 | 0/3 | Em implementação |
| NE-005 XNNPACK Engine | mobile-engineer | 010 | 0/5 | 0/5 | Não iniciado |
| NE-006 GPU Engine | mobile-engineer | 010, 021 | 2/4 | 0/4 | Em implementação |
| NE-007 Qualcomm Engine | mobile-engineer | 010, 016 | 2/4 | 0/4 | Em implementação |
| NE-008 MediaTek Engine | mobile-engineer | 010, 016 | 1/3 | 0/3 | Em implementação |
| NE-009 Legacy Compatibility | mobile-engineer | 003, 005 | 0/4 | 0/4 | Não iniciado |
| NE-010 Backend Registry | poco-master | nenhum | 3/3 | 0/3 | Em validação |
| NE-011 Tensor Manager | ai-solution-architect | nenhum | 4/4 | 0/4 | Em validação |
| NE-012 Model Loader | poco-master | 013, 024 | 3/3 | 0/3 | Em validação |
| NE-013 Model Validator | ai-solution-architect | nenhum | 3/3 | 0/3 | Em validação |
| NE-014 Quantization Engine | ai-solution-architect | 003, 021 | 3/3 | 0/3 | Em validação |
| NE-015 Intelligent Router | poco-master | 002, 010, 014, 023 | 3/3 | 0/3 | Em validação |
| NE-016 Execution Verifier | mobile-engineer | 010 | 3/4 | 0/4 | Em implementação |
| NE-017 Session Manager | poco-master | 012 | 3/3 | 0/3 | Em validação |
| NE-018 Thread Scheduler | poco-master | 023 | 3/3 | 0/3 | Em validação |
| NE-019 Timeout & Cancellation | poco-master | 017, 018 | 3/3 | 0/3 | Em validação |
| NE-020 Fallback Engine | poco-master | 010, 015, 021 | 3/3 | 0/3 | Em validação |
| NE-021 Precision Validator | ai-solution-architect | 011 | 3/3 | 0/3 | Em validação |
| NE-022 Benchmark Engine | poco-master | 016, 017 | 3/4 | 0/4 | Em implementação |
| NE-023 Resource Budget | poco-master | 002 | 3/3 | 0/3 | Em validação |
| NE-024 Secure Model Manager | poco-master | nenhum | 4/4 | 0/4 | Em validação |
| NE-025 Neural Diagnostics | poco-master | 002, 010, 016 | 3/3 | 0/3 | Em validação |
| PG Portões do pilar |  | nenhum | 1/10 | 0/10 | Em implementação |

## NE-001 Neural Core

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-001.1 Toda inferência passa por uma única interface pública, com entradas, saídas e estado padronizados | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::NeuralEngineTest` | nenhum |
| NE-001.2 Falhas previstas voltam como erro tipado com código estável; nenhuma exceção escapa para o chamador | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/contracts/Errors.kt` | `neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-001.3 Uma inferência completa, do modelo verificado ao resultado, é comprovada em teste de integração com modelo real | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/reference/ReferenceCpuBackend.kt`<br>`models/catalog.json` | `neural-core-unit::NeuralEngineTest` | nenhum |
| NE-001.4 Toda execução passa pela admissão de recursos do POCO Engine; pedido recusado não executa | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/benchmark/NeuralBenchmark.kt` | `neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |

## NE-002 Hardware Detector

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-002.1 O retrato de hardware vem do POCO Engine e cobre arquitetura, CPU, GPU, RAM, Android, drivers e aceleradores | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/hardware/NeuralHardware.kt` | `neural-android-unit::NeuralAndroidTest` | nenhum |
| NE-002.2 O nome comercial, o modelo e o codename não influenciam nenhuma decisão do Neural Engine | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/hardware/NeuralHardware.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/budget/NeuralBudget.kt` | `neural-core-unit::BudgetTest` | nenhum |
| NE-002.3 Informação ausente permanece desconhecida e leva à escolha conservadora | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/hardware/NeuralHardware.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/budget/NeuralBudget.kt` | `neural-core-unit::BudgetTest`<br>`neural-core-unit::NeuralEngineTest`<br>`neural-android-unit::NeuralAndroidTest` | nenhum |

## NE-003 CPU Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-003.1 Um modelo real executa por inteiro só com CPU, sem biblioteca nativa, GPU ou NPU | Não iniciado | nenhum | nenhum | nenhum |
| NE-003.2 A saída da CPU de referência coincide com a do runtime oficial dentro da tolerância declarada de cada modelo | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/reference/ReferenceCpuBackend.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/precision/PrecisionValidator.kt` | `neural-core-unit::ReferenceCpuBackendTest`<br>`neural-core-unit::AuditNumericTest` | nenhum |
| NE-003.3 A CPU de referência é sempre a última opção e nunca é desativada | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/routing/Router.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::RouterTest`<br>`neural-core-unit::NeuralEngineTest` | nenhum |

## NE-004 ARM Optimization

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-004.1 A rotina escolhida exige que o recurso esteja comprovado pelo POCO Engine; sem prova usa a rotina básica | Em validação | `neural/src/main/kotlin/com/elonext/poco/neural/android/NativeDotKernel.kt` | `neural-android-unit::NeuralAndroidTest` | nenhum |
| NE-004.2 Rotinas NEON, DOTPROD e I8MM produzem resultado idêntico ao da rotina básica em código ARM executado | Em validação | `neural/src/main/kotlin/com/elonext/poco/neural/android/NativeDotKernel.kt` | `neural-native-arm` | nenhum |
| NE-004.3 Ganho de tempo das rotinas ARM medido em aparelho POCO físico | Não iniciado | nenhum | nenhum | nenhum |

## NE-005 XNNPACK Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-005.1 O XNNPACK executa modelos reais e há prova de que os operadores foram delegados a ele | Não iniciado | nenhum | nenhum | nenhum |
| NE-005.2 O resultado com XNNPACK equivale ao da referência dentro da tolerância do modelo | Não iniciado | nenhum | nenhum | nenhum |
| NE-005.3 Existe medição antes e depois do XNNPACK, no mesmo ambiente, com o ambiente identificado | Não iniciado | nenhum | nenhum | nenhum |
| NE-005.4 O pacote contém uma única cópia do runtime e do XNNPACK | Não iniciado | nenhum | nenhum | nenhum |
| NE-005.5 Ganho do XNNPACK medido em aparelho POCO físico | Não iniciado | nenhum | nenhum | nenhum |

## NE-006 GPU Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-006.1 A GPU só é ativada para um modelo depois de validação numérica bem-sucedida neste aparelho | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/routing/Router.kt`<br>`neural/src/main/kotlin/com/elonext/poco/neural/android/LiteRtGpuBackend.kt` | `neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::RouterTest` | nenhum |
| NE-006.2 Falha, ausência ou queda anterior do driver leva à CPU sem encerrar o aplicativo | Não iniciado | nenhum | nenhum | nenhum |
| NE-006.3 A GPU só passa à frente da CPU quando a medição deste aparelho mostra que ela é mais rápida | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/routing/Router.kt` | `neural-core-unit::RouterTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-006.4 Modelo real executado na GPU de um aparelho POCO físico | Não iniciado | nenhum | nenhum | nenhum |

## NE-007 Qualcomm Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-007.1 A integração usa somente o mecanismo oficial publicado, em módulo opcional | Em validação | `neural/src/main/kotlin/com/elonext/poco/neural/android/NpuBackends.kt`<br>`neural/build.gradle.kts` | `neural-android-unit::NeuralAndroidTest` | nenhum |
| NE-007.2 Runtime e hardware são detectados separadamente, e a ausência de cada um é informada com o motivo | Não iniciado | nenhum | nenhum | nenhum |
| NE-007.3 Nenhum resultado declara uso da NPU Qualcomm sem a comprovação devolvida pelo runtime | Em validação | `neural/src/main/kotlin/com/elonext/poco/neural/android/NpuBackends.kt`<br>`neural/src/main/kotlin/com/elonext/poco/neural/android/CompiledModels.kt` | `neural-android-unit::NeuralAndroidTest` | nenhum |
| NE-007.4 Modelo real executado na NPU Qualcomm de um aparelho POCO físico | Não iniciado | nenhum | nenhum | nenhum |

## NE-008 MediaTek Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-008.1 A integração usa somente o mecanismo oficial publicado, em módulo opcional e sem API privada | Em validação | `neural/src/main/kotlin/com/elonext/poco/neural/android/NpuBackends.kt`<br>`neural/build.gradle.kts` | `neural-android-unit::NeuralAndroidTest` | nenhum |
| NE-008.2 Sem runtime disponível a limitação é registrada e a execução continua na CPU | Não iniciado | nenhum | nenhum | nenhum |
| NE-008.3 Modelo real executado no acelerador MediaTek de um aparelho POCO físico | Não iniciado | nenhum | nenhum | nenhum |

## NE-009 Legacy Compatibility

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-009.1 O engine executa um modelo real no Android 8.1 (API 27) sem nenhum acelerador | Não iniciado | nenhum | nenhum | nenhum |
| NE-009.2 Nenhuma API acima da mínima é chamada sem verificação de versão | Não iniciado | nenhum | nenhum | nenhum |
| NE-009.3 O funcionamento não depende de NNAPI | Não iniciado | nenhum | nenhum | nenhum |
| NE-009.4 Execução comprovada em aparelho POCO físico de geração antiga | Não iniciado | nenhum | nenhum | nenhum |

## NE-010 Backend Registry

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-010.1 O registro informa disponibilidade, versão, operações, prioridade, estado, consumo, compatibilidade e falhas recentes de cada backend | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/backend/BackendRegistry.kt` | `neural-core-unit::NeuralEngineTest` | nenhum |
| NE-010.2 Um backend novo entra sem alteração no código do engine | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/backend/BackendRegistry.kt` | `neural-core-unit::NeuralEngineTest` | nenhum |
| NE-010.3 Consumo sem medição aparece como desconhecido, nunca como estimativa apresentada como medida | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/backend/BackendRegistry.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/benchmark/NeuralBenchmark.kt` | `neural-core-unit::NeuralBenchmarkTest`<br>`neural-core-unit::NeuralEngineTest` | nenhum |

## NE-011 Tensor Manager

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-011.1 Dimensões, tipos, tamanhos e limites são validados antes de qualquer execução | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/tensor/TensorManager.kt` | `neural-core-unit::TensorTest`<br>`neural-core-unit::TensorSpecTest` | nenhum |
| NE-011.2 Conversões entre tipos seguem a quantização declarada e têm erro máximo testado | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/tensor/TensorConversions.kt` | `neural-core-unit::TensorTest` | nenhum |
| NE-011.3 Buffers são reutilizados e liberados; sob pressão de memória as reservas são devolvidas | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/tensor/TensorManager.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::TensorTest`<br>`neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-011.4 Entradas inválidas são recusadas com erro tipado, sem corrupção nem queda | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/tensor/TensorManager.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::TensorTest`<br>`neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::AuditFuzzTest` | nenhum |

## NE-012 Model Loader

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-012.1 Nenhum modelo é carregado na inicialização; o carregamento ocorre na primeira utilização | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/store/ModelLoader.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::NeuralEngineTest` | nenhum |
| NE-012.2 Modelos podem ser lidos de fora do APK, do armazenamento privado do aplicativo | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/store/SecureModelStore.kt` | `neural-core-unit::SecureModelStoreTest` | nenhum |
| NE-012.3 Descarregar durante o uso não invalida a execução em curso e libera a memória ao final | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/session/SessionManager.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/store/ModelLoader.kt` | `neural-core-unit::SessionManagerTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |

## NE-013 Model Validator

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-013.1 Formato, versão, dimensões, operações e compatibilidade são verificados antes de abrir o modelo | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/model/ModelValidator.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/model/TfliteParser.kt` | `neural-core-unit::ModelFilesTest` | nenhum |
| NE-013.2 Modelos corrompidos, truncados ou adulterados são recusados sem queda, inclusive sob mutação aleatória | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/model/TfliteParser.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/model/ModelValidator.kt` | `neural-core-unit::ModelFilesTest`<br>`neural-core-unit::AuditFuzzTest` | nenhum |
| NE-013.3 Operação não suportada por um backend é informada pelo nome e leva a outro backend | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/backend/BackendRegistry.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/routing/Router.kt` | `neural-core-unit::ModelFilesTest`<br>`neural-core-unit::RouterTest` | nenhum |

## NE-014 Quantization Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-014.1 Modelos reais em INT8, INT4 e FP16 executam e são comparados ao FLOAT32 de origem | Em validação | `models/catalog.json`<br>`tools/models/build_models.py`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/reference/ReferenceCpuBackend.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/quantization/QuantizationAnalyzer.kt` | `neural-core-unit::ReferenceCpuBackendTest`<br>`neural-core-unit::HostReport` | nenhum |
| NE-014.2 Redução de tamanho e impacto na qualidade são medidos e registrados para cada variante | Em validação | `models/catalog.json`<br>`tools/models/build_models.py`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/quantization/QuantizationAnalyzer.kt` | `neural-core-unit::ModelFilesTest`<br>`neural-core-unit::HostReport` | nenhum |
| NE-014.3 Uma variante que excede a perda aceita é recusada, e a precisão usada consta do resultado | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/routing/Router.kt` | `neural-core-unit::RouterTest`<br>`neural-core-unit::NeuralEngineTest` | nenhum |

## NE-015 Intelligent Router

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-015.1 A decisão considera tarefa, compatibilidade, memória, estado térmico, consumo e latência medida, e informa o motivo | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/routing/Router.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::RouterTest`<br>`neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-015.2 Entre variantes que atendem à tarefa, a menor suficiente é escolhida | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/routing/Router.kt` | `neural-core-unit::RouterTest` | nenhum |
| NE-015.3 Medições parciais ou de outro ambiente não alteram a ordem | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/routing/Router.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/backend/BackendRegistry.kt` | `neural-core-unit::RouterTest`<br>`neural-core-unit::NeuralEngineTest` | nenhum |

## NE-016 Execution Verifier

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-016.1 O resultado separa o hardware solicitado do efetivo e cita a fonte da prova | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/contracts/Backends.kt` | `neural-core-unit::NeuralEngineTest`<br>`neural-android-unit::NeuralAndroidTest` | nenhum |
| NE-016.2 Execução híbrida e volta para a CPU são identificadas como tais | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/contracts/Backends.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/diagnostics/NeuralDiagnostics.kt`<br>`neural/src/main/kotlin/com/elonext/poco/neural/android/CompiledModels.kt` | `neural-core-unit::NeuralEngineTest` | nenhum |
| NE-016.3 Sem prova por operação o resultado declara que ela não está disponível, sem supor | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/contracts/Backends.kt`<br>`neural/src/main/kotlin/com/elonext/poco/neural/android/CompiledModels.kt` | `neural-android-unit::NeuralAndroidTest` | nenhum |
| NE-016.4 Hardware efetivo comprovado em aparelho POCO físico com acelerador | Não iniciado | nenhum | nenhum | nenhum |

## NE-017 Session Manager

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-017.1 Pedidos simultâneos ao mesmo modelo causam uma única carga | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/session/SessionManager.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/store/ModelLoader.kt` | `neural-core-unit::SessionManagerTest`<br>`neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-017.2 Sessões são reutilizadas e liberadas por inatividade e por pressão de memória | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/session/SessionManager.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/store/ModelLoader.kt` | `neural-core-unit::SessionManagerTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-017.3 Uso repetido e simultâneo não deixa sessões abertas nem mistura resultados | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/session/SessionManager.kt` | `neural-core-unit::SessionManagerTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |

## NE-018 Thread Scheduler

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-018.1 A concorrência nunca passa do limite configurado nem do limite do POCO Engine | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/scheduling/InferenceScheduler.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::SchedulerTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-018.2 Pedidos de prioridade maior saem da fila antes dos de prioridade menor | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/scheduling/InferenceScheduler.kt` | `neural-core-unit::SchedulerTest` | nenhum |
| NE-018.3 A fila tem tamanho máximo e recusa o excedente com erro tipado | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/scheduling/InferenceScheduler.kt` | `neural-core-unit::SchedulerTest` | nenhum |

## NE-019 Timeout & Cancellation

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-019.1 Tempo limite configurável encerra a espera e devolve erro tipado | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/scheduling/InferenceScheduler.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::SchedulerTest`<br>`neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::AuditStoreTest` | nenhum |
| NE-019.2 O cancelamento pelo chamador interrompe a inferência ou descarta a sessão afetada | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/scheduling/InferenceScheduler.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/session/SessionManager.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::SchedulerTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-019.3 Depois de tempo esgotado ou cancelamento, a execução seguinte funciona e nenhuma thread fica órfã | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/scheduling/InferenceScheduler.kt` | `neural-core-unit::SchedulerTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |

## NE-020 Fallback Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-020.1 Falha em um backend leva ao próximo compatível até a CPU de referência | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-020.2 Cada backend é tentado no máximo uma vez por pedido, e falhas repetidas o suspendem | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/backend/BackendRegistry.kt` | `neural-core-unit::NeuralEngineTest` | nenhum |
| NE-020.3 O resultado informa todas as tentativas e seus motivos | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::NeuralEngineTest` | nenhum |

## NE-021 Precision Validator

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-021.1 Cada modelo declara a tolerância e traz conjunto de referência gerado pelo runtime oficial | Em validação | `models/catalog.json`<br>`tools/models/build_models.py`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/model/ReferenceSets.kt` | `neural-core-unit::ReferenceCpuBackendTest`<br>`neural-core-unit::ModelFilesTest` | nenhum |
| NE-021.2 Erro absoluto, erro médio e concordância são calculados contra a referência | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/precision/PrecisionValidator.kt` | `neural-core-unit::TensorTest` | nenhum |
| NE-021.3 Backend com resultado fora da tolerância, NaN ou infinito é recusado para o modelo | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/precision/PrecisionValidator.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::NeuralEngineTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |

## NE-022 Benchmark Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-022.1 Mede latência inicial, após aquecimento, P50, P95, carga, inferências por segundo, pico de RAM, estabilidade e liberação | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/benchmark/NeuralBenchmark.kt` | `neural-core-unit::NeuralBenchmarkTest` | nenhum |
| NE-022.2 Todo resultado traz o ambiente, e computador, emulador e aparelho físico nunca são misturados | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/benchmark/NeuralBenchmark.kt` | `neural-core-unit::NeuralBenchmarkTest`<br>`neural-core-unit::HostReport` | nenhum |
| NE-022.3 O que o ambiente não permite medir, inclusive consumo, aparece como indisponível | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/benchmark/NeuralBenchmark.kt` | `neural-core-unit::NeuralBenchmarkTest` | nenhum |
| NE-022.4 Relatório de desempenho obtido em aparelho POCO físico | Não iniciado | nenhum | nenhum | nenhum |

## NE-023 Resource Budget

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-023.1 O orçamento nunca excede a política do POCO Engine e acompanha suas mudanças | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/budget/NeuralBudget.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::BudgetTest`<br>`neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-023.2 Os contratos de temperatura, memória e bateria só podem restringir o orçamento, e nenhum outro pilar é implementado | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/budget/NeuralBudget.kt` | `neural-core-unit::BudgetTest` | nenhum |
| NE-023.3 Os perfis C, M, X e F são definidos por capacidades reais, não pelo nome da linha | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/budget/NeuralBudget.kt` | `neural-core-unit::BudgetTest` | nenhum |

## NE-024 Secure Model Manager

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-024.1 SHA-256 e tamanho são conferidos antes de cada carga, e a divergência recusa o modelo | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/store/ModelRepository.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/store/SecureModelStore.kt` | `neural-core-unit::SecureModelStoreTest` | nenhum |
| NE-024.2 Procedência, versão e licença são obrigatórias, e o catálogo de modelos é autenticado por assinatura | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/store/ModelRepository.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/store/SecureModelStore.kt` | `neural-core-unit::SecureModelStoreTest` | nenhum |
| NE-024.3 Conteúdo executável, caminho fora do diretório e retorno a versão anterior são recusados | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/store/ModelRepository.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/store/SecureModelStore.kt` | `neural-core-unit::SecureModelStoreTest`<br>`neural-core-unit::AuditStoreTest` | nenhum |
| NE-024.4 Os modelos ficam no armazenamento privado, com gravação atômica e sem segredos no repositório | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/store/SecureModelStore.kt` | `neural-core-unit::SecureModelStoreTest`<br>`neural-core-unit::AuditStoreTest` | nenhum |

## NE-025 Neural Diagnostics

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NE-025.1 O diagnóstico reúne hardware, engine escolhido, hardware efetivo, latência, memória, falhas, recuperações e versões dos modelos | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/diagnostics/NeuralDiagnostics.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt` | `neural-core-unit::NeuralEngineTest` | nenhum |
| NE-025.2 Entradas, saídas, gravações, conversas e dados pessoais não são registrados | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/diagnostics/NeuralDiagnostics.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/NeuralEngine.kt`<br>`neural-core/src/main/kotlin/com/elonext/poco/neural/backend/BackendRegistry.kt` | `neural-core-unit::AuditConcurrencyTest` | nenhum |
| NE-025.3 O histórico tem tamanho máximo e pode ser apagado | Em validação | `neural-core/src/main/kotlin/com/elonext/poco/neural/diagnostics/NeuralDiagnostics.kt` | `neural-core-unit::NeuralEngineTest` | nenhum |

## PG Portões do pilar

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| NG-001 Existe uma única cópia de cada runtime, e modelos pesados e aceleradores ficam fora do pacote básico | Não iniciado | nenhum | nenhum | nenhum |
| NG-002 SBOM, licenças e vulnerabilidades das dependências conferidos | Em validação | `tools/security/supply_chain.py` | `neural-supply-chain` | nenhum |
| NG-003 A execução instrumentada passa no Android 8.1 e em versão atual, com páginas de 4 KB e de 16 KB | Não iniciado | nenhum | nenhum | nenhum |
| NG-004 O pacote minificado com R8 executa um modelo real | Não iniciado | nenhum | nenhum | nenhum |
| NG-005 Matriz de compatibilidade das famílias C, M, X e F publicada, separando comprovado de previsto | Não iniciado | nenhum | nenhum | nenhum |
| NG-006 Auditoria de segurança do Neural Engine sem achado grave aberto | Não iniciado | nenhum | nenhum | nenhum |
| NG-007 Revisão independente do pilar aprovada | Não iniciado | nenhum | nenhum | nenhum |
| NG-008 Os documentos obrigatórios estão completos | Não iniciado | nenhum | nenhum | nenhum |
| NG-009 Homologação física em ao menos um aparelho de cada família C, M, X e F | Não iniciado | nenhum | nenhum | nenhum |
| NG-010 Pilar 01 aprovado, com homologação física concluída | Não iniciado | nenhum | nenhum | nenhum |
