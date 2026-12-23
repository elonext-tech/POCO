# Relatório de testes do Smart RAM

Gerado por `tools/report/neural_tests.py` a partir do registro. **Nenhuma suíte rodou em aparelho POCO físico.** Teste pulado não conta como aprovado.

| Suíte | Ambiente | Aprovados | Falhas | Pulados | Commit | Evidência |
|---|---|---|---|---|---|---|
| memory-android-unit | computador | 100 | 0 | 0 | `d9fc609` | `reports/memory/tests/android-unit.txt` |
| memory-core-unit | computador | 237 | 0 | 0 | `d9fc609` | `reports/memory/tests/core-unit.txt` |
| memory-homologation-script | computador | 43 | 0 | 0 | `d9fc609` | `reports/memory/tests/python.txt` |
| memory-instrumented-api27 | emulador Android | 10 | 0 | 0 | `0243ea1` | `reports/memory/instrumented/api27/instrumentacao.txt` |
| memory-instrumented-api30 | emulador Android | 5 | 4 | 1 | `0243ea1` | `reports/memory/instrumented/api30/tentativa-reprovada.txt` |
| memory-instrumented-api36 | emulador Android | 10 | 0 | 0 | `0243ea1` | `reports/memory/instrumented/api36/instrumentacao.txt` |
| memory-policy | computador | 12 | 0 | 0 | `d9fc609` | `reports/memory/tests/python.txt` |
| memory-regression-core | computador | 321 | 0 | 0 | `d9fc609` | `reports/memory/tests/regressao.txt` |
| memory-regression-engine | computador | 231 | 0 | 0 | `d9fc609` | `reports/memory/tests/regressao.txt` |
| memory-regression-instant | computador | 24 | 0 | 0 | `d9fc609` | `reports/memory/tests/regressao.txt` |
| memory-regression-instant-core | computador | 153 | 0 | 0 | `d9fc609` | `reports/memory/tests/regressao.txt` |
| memory-regression-neural | computador | 32 | 0 | 0 | `d9fc609` | `reports/memory/tests/regressao.txt` |
| memory-regression-neural-core | computador | 158 | 0 | 0 | `d9fc609` | `reports/memory/tests/regressao.txt` |
| memory-regression-thermal | computador | 32 | 0 | 0 | `d9fc609` | `reports/memory/tests/regressao.txt` |
| memory-regression-thermal-core | computador | 192 | 0 | 0 | `d9fc609` | `reports/memory/tests/regressao.txt` |

## Por classe

### memory-android-unit

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidMemoryPlatformTest | 80 | 0 | 0 |
| FileStateStoreTest | 20 | 0 | 0 |

### memory-core-unit

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| MemoryControllerTest | 18 | 0 | 0 |
| MemoryHostTest | 5 | 0 | 0 |
| PillarIntegrationTest | 4 | 0 | 0 |
| ControlAuditTest | 14 | 0 | 0 |
| FifthControlAuditTest | 2 | 0 | 0 |
| FourthControlAuditTest | 3 | 0 | 0 |
| ResourcesAuditTest | 8 | 0 | 0 |
| SecondAuditTest | 4 | 0 | 0 |
| SecondControlAuditTest | 7 | 0 | 0 |
| SixthControlAuditTest | 1 | 0 | 0 |
| ThirdControlAuditTest | 2 | 0 | 0 |
| ModelCycleBenchmarkTest | 2 | 0 | 0 |
| CostAwareCacheTest | 7 | 0 | 0 |
| AllocationCoordinatorTest | 11 | 0 | 0 |
| MemoryBudgetTest | 4 | 0 | 0 |
| KvCacheManagerTest | 8 | 0 | 0 |
| MappedModelRepositoryTest | 5 | 0 | 0 |
| ModelPolicyTest | 6 | 0 | 0 |
| ModelRegistryTest | 4 | 0 | 0 |
| SmartModelLoaderTest | 19 | 0 | 0 |
| FuturePolicyTest | 5 | 0 | 0 |
| RamProfilesTest | 6 | 0 | 0 |
| ProcessRecoveryTest | 6 | 0 | 0 |
| NativeResourcesTest | 9 | 0 | 0 |
| ConcurrencyScenariosTest | 7 | 0 | 0 |
| ModelScenariosTest | 13 | 0 | 0 |
| PressureScenariosTest | 18 | 0 | 0 |
| ResourceScenariosTest | 12 | 0 | 0 |
| SensingTest | 19 | 0 | 0 |
| TensorPoolTest | 8 | 0 | 0 |

### memory-regression-core

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AbiAnalyzerTest | 3 | 0 | 0 |
| AdaptiveConfigurationTest | 10 | 0 | 0 |
| AndroidAnalyzerTest | 3 | 0 | 0 |
| AuditRegressionTest | 17 | 0 | 0 |
| BoundedBenchmarkTest | 4 | 0 | 0 |
| CapabilityRegistryTest | 6 | 0 | 0 |
| CatalogTest | 9 | 0 | 0 |
| CpuAnalyzerTest | 6 | 0 | 0 |
| DeviceDetectorTest | 16 | 0 | 0 |
| DiagnosticEngineTest | 7 | 0 | 0 |
| FactTest | 1 | 0 | 0 |
| FutureDeviceTest | 2 | 0 | 0 |
| GenericFallbackTest | 1 | 0 | 0 |
| GpuAnalyzerTest | 3 | 0 | 0 |
| HyperOsAdapterTest | 5 | 0 | 0 |
| MemoryAnalyzerTest | 7 | 0 | 0 |
| MiuiAdapterTest | 2 | 0 | 0 |
| NeuralProfileTest | 4 | 0 | 0 |
| PermissionTest | 3 | 0 | 0 |
| PocoEngineTest | 33 | 0 | 0 |
| ProviderContractTest | 3 | 0 | 0 |
| RealCatalogModelTest | 109 | 0 | 0 |
| RealCatalogTest | 6 | 0 | 0 |
| ResourcePolicyTest | 8 | 0 | 0 |
| RuntimeExecutorTest | 5 | 0 | 0 |
| RuntimeSelectorTest | 7 | 0 | 0 |
| SafeFallbackTest | 11 | 0 | 0 |
| SchemaMigrationsTest | 2 | 0 | 0 |
| SignedCatalogUpdateTest | 4 | 0 | 0 |
| SnapshotCodecTest | 6 | 0 | 0 |
| SocDetectorTest | 8 | 0 | 0 |
| StorageAnalyzerTest | 4 | 0 | 0 |
| SystemStateTest | 2 | 0 | 0 |
| ValidationEngineTest | 4 | 0 | 0 |

### memory-regression-engine

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidProvidersTest | 231 | 0 | 0 |

### memory-regression-instant

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidActionExecutorTest | 21 | 0 | 0 |
| AndroidAppCatalogTest | 3 | 0 | 0 |

### memory-regression-instant-core

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AuditTest | 19 | 0 | 0 |
| CriteriaTest | 12 | 0 | 0 |
| EvaluationTest | 11 | 0 | 0 |
| InstantEngineTest | 18 | 0 | 0 |
| AppResolverTest | 11 | 0 | 0 |
| DecisionTest | 5 | 0 | 0 |
| DeepLinksTest | 5 | 0 | 0 |
| FastIntentEngineTest | 43 | 0 | 0 |
| LanguageNormalizerTest | 7 | 0 | 0 |
| NamesTest | 4 | 0 | 0 |
| MemoryTest | 3 | 0 | 0 |
| CommandRegistryTest | 7 | 0 | 0 |
| PrioritySchedulerTest | 4 | 0 | 0 |
| QuickUtilitiesTest | 4 | 0 | 0 |

### memory-regression-neural

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AuditCompiledBackendTest | 4 | 0 | 0 |
| BatteryEnergyTest | 3 | 0 | 0 |
| FileCalibrationStoreTest | 3 | 0 | 0 |
| NeuralAndroidTest | 22 | 0 | 0 |

### memory-regression-neural-core

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| BudgetTest | 5 | 0 | 0 |
| HostReport | 1 | 0 | 0 |
| ModelFilesTest | 8 | 0 | 0 |
| NeuralBenchmarkTest | 8 | 0 | 0 |
| NeuralEngineTest | 20 | 0 | 0 |
| ReferenceCpuBackendTest | 11 | 0 | 0 |
| RouterTest | 9 | 0 | 0 |
| RuntimePreparationTest | 16 | 0 | 0 |
| SchedulerTest | 10 | 0 | 0 |
| SecureModelStoreTest | 7 | 0 | 0 |
| SessionManagerTest | 6 | 0 | 0 |
| TensorSpecTest | 1 | 0 | 0 |
| TensorTest | 9 | 0 | 0 |
| AuditConcurrencyTest | 16 | 0 | 0 |
| AuditEngineRound2Test | 9 | 0 | 0 |
| AuditFuzzTest | 5 | 0 | 0 |
| AuditNumericTest | 1 | 0 | 0 |
| AuditStoreRound2Test | 7 | 0 | 0 |
| AuditStoreTest | 9 | 0 | 0 |

### memory-regression-thermal

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidThermalPlatformTest | 32 | 0 | 0 |

### memory-regression-thermal-core

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AuditRegressionTest | 17 | 0 | 0 |
| NeuralIntegrationTest | 2 | 0 | 0 |
| ThermalControllerTest | 8 | 0 | 0 |
| ThermalHostTest | 5 | 0 | 0 |
| AcceleratorGovernorTest | 5 | 0 | 0 |
| BackgroundWorkGovernorTest | 8 | 0 | 0 |
| CooldownManagerTest | 7 | 0 | 0 |
| CpuGovernorTest | 5 | 0 | 0 |
| EmergencyGuardTest | 6 | 0 | 0 |
| InferenceOptimizerTest | 5 | 0 | 0 |
| ResourceCoordinatorTest | 12 | 0 | 0 |
| ThermalBudgetGovernorTest | 7 | 0 | 0 |
| ThermalProfileTest | 6 | 0 | 0 |
| ThermalStateMachineTest | 8 | 0 | 0 |
| CompatibilityScenariosTest | 7 | 0 | 0 |
| SignalScenariosTest | 20 | 0 | 0 |
| ThermalPropertiesTest | 9 | 0 | 0 |
| WorkScenariosTest | 15 | 0 | 0 |
| AdaptiveSamplerTest | 5 | 0 | 0 |
| HeadroomGateTest | 3 | 0 | 0 |
| RiskClassifierTest | 10 | 0 | 0 |
| SensorReliabilityTest | 11 | 0 | 0 |
| TrendEstimatorTest | 11 | 0 | 0 |

## Como repetir

```bash
./gradlew :memory-core:test :memory:testDebugUnitTest :memory:lintRelease -Ppoco.memory.report=build/memory
./gradlew :memory:connectedDebugAndroidTest -Ppoco.emulator=true   # emulador ligado
python3 tools/homologation/memory_physical.py --rehearsal --cycles 20
```

Os cenários obrigatórios ficam em `memory-core/src/test/.../memory/scenario/` e foram escritos sem acesso à implementação.

## Homologação física

`python3 tools/homologation/memory_physical.py --cycles 200` com o aparelho POCO ligado por ADB, uma vez por família (C, M, X e F). Ele cobre a leitura (SR-02.4) e registra custo e ciclos. O resto é manual, com o resultado salvo em `reports/memory/physical/<aparelho>/`:

- SR-03.4: custo do monitor pelo Perfetto, 10 min em repouso e 10 min em uso.
- SR-05.4: comparar o perfil escolhido com a memória livre real em cada família.
- SR-07.4: `dumpsys activity exit-info` dos aplicativos abertos antes e depois da carga.
- SR-11.4: `dumpsys meminfo` e page faults de `/proc/<pid>/stat` com o modelo mapeado.
- SR-21.4: `dumpsys gfxinfo` de um jogo com e sem o modo jogo, 10 min cada.
- SR-23.4: abrir aplicativos até o sistema encerrar o processo, reabrir e conferir o motivo e a sugestão.
- SR-24.4: PSS e latência do comando rápido em cem ciclos, com `dumpsys meminfo` como leitura independente.
