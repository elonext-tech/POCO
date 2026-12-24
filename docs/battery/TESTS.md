# Relatório de testes do Battery Intelligence

Gerado por `tools/report/neural_tests.py` a partir do registro. **Nenhuma suíte rodou em aparelho POCO físico.** Teste pulado não conta como aprovado.

| Suíte | Ambiente | Aprovados | Falhas | Pulados | Commit | Evidência |
|---|---|---|---|---|---|---|
| battery-android-unit | computador | 60 | 0 | 0 | `b8c79bb` | `reports/battery/tests/android-unit.txt` |
| battery-core-unit | computador | 188 | 0 | 0 | `b8c79bb` | `reports/battery/tests/core-unit.txt` |
| battery-homologation-script | computador | 49 | 0 | 0 | `b8c79bb` | `reports/battery/tests/python.txt` |
| battery-instrumented-api27 | emulador Android | 7 | 0 | 0 | `b8c79bb` | `reports/battery/instrumented/api27/instrumentacao.txt` |
| battery-instrumented-api30 | emulador Android | 7 | 0 | 0 | `b8c79bb` | `reports/battery/instrumented/api30/instrumentacao.txt` |
| battery-instrumented-api36 | emulador Android | 7 | 0 | 0 | `b8c79bb` | `reports/battery/instrumented/api36/instrumentacao.txt` |
| battery-policy | computador | 15 | 0 | 0 | `b8c79bb` | `reports/battery/tests/python.txt` |
| battery-regression-core | computador | 321 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |
| battery-regression-engine | computador | 231 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |
| battery-regression-instant | computador | 24 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |
| battery-regression-instant-core | computador | 153 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |
| battery-regression-memory | computador | 100 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |
| battery-regression-memory-core | computador | 237 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |
| battery-regression-neural | computador | 32 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |
| battery-regression-neural-core | computador | 158 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |
| battery-regression-thermal | computador | 32 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |
| battery-regression-thermal-core | computador | 192 | 0 | 0 | `37e60e0` | `reports/battery/tests/regressao.txt` |

`battery-policy` e `battery-homologation-script` são as suítes inteiras do projeto; do pilar 06 são 3 testes na primeira e 6 na segunda.

## Por classe

### battery-android-unit

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidBatteryPlatformTest | 60 | 0 | 0 |

### battery-core-unit

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| BatteryControllerTest | 17 | 0 | 0 |
| PillarIntegrationTest | 8 | 0 | 0 |
| FirstAuditTest | 16 | 0 | 0 |
| SecondAuditTest | 8 | 0 | 0 |
| GovernorTest | 10 | 0 | 0 |
| MeterTest | 7 | 0 | 0 |
| BatteryPropertiesTest | 7 | 0 | 0 |
| ChargerScenariosTest | 11 | 0 | 0 |
| CriticalScenariosTest | 8 | 0 | 0 |
| HostScenariosTest | 10 | 0 | 0 |
| LevelScenariosTest | 16 | 0 | 0 |
| MeterScenariosTest | 13 | 0 | 0 |
| QueueScenariosTest | 15 | 0 | 0 |
| RaceScenariosTest | 7 | 0 | 0 |
| ReadingScenariosTest | 13 | 0 | 0 |
| RestrictionScenariosTest | 6 | 0 | 0 |
| TaskEnergyScenariosTest | 9 | 0 | 0 |
| SensingTest | 7 | 0 | 0 |

### battery-regression-core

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

### battery-regression-engine

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidProvidersTest | 231 | 0 | 0 |

### battery-regression-instant

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidActionExecutorTest | 21 | 0 | 0 |
| AndroidAppCatalogTest | 3 | 0 | 0 |

### battery-regression-instant-core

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

### battery-regression-memory

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidMemoryPlatformTest | 80 | 0 | 0 |
| FileStateStoreTest | 20 | 0 | 0 |

### battery-regression-memory-core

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

### battery-regression-neural

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AuditCompiledBackendTest | 4 | 0 | 0 |
| BatteryEnergyTest | 3 | 0 | 0 |
| FileCalibrationStoreTest | 3 | 0 | 0 |
| NeuralAndroidTest | 22 | 0 | 0 |

### battery-regression-neural-core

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

### battery-regression-thermal

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidThermalPlatformTest | 32 | 0 | 0 |

### battery-regression-thermal-core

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
./gradlew :battery-core:test :battery:testDebugUnitTest :battery:lintRelease -Ppoco.battery.report=build/battery
./gradlew :battery:connectedDebugAndroidTest -Ppoco.emulator=true   # emulador ligado
python3 tools/homologation/battery_physical.py --rehearsal
```

Os cenários obrigatórios ficam em `battery-core/src/test/.../battery/scenario/` e foram escritos por quem não implementou.

## Homologação física

`python3 tools/homologation/battery_physical.py` com o aparelho POCO ligado por ADB, uma vez por família (C, M, X e F). Ele cobre a leitura (BI-02.4) e registra o custo. O resto é manual, por ADB sem fio e fora da tomada, com o resultado salvo em `reports/battery/physical/<aparelho>/`:

- BI-06.4: carregador original, porta USB de computador e carregador fraco com carga de IA; conferir a fase em cada um.
- BI-07.4: 30 min fora da tomada com brilho fixo; comparar o consumo com `dumpsys batterystats`.
- BI-08.4: descarga de ao menos 20 pontos; a faixa estimada precisa conter o tempo real.
- BI-09.4 e BI-15.4: três medições de 5 min por modelo e motor, em ordem alternada, com a tela no mesmo brilho.
- BI-13.4: `dumpsys deviceidle force-idle` e aplicativo restrito no HyperOS; o segundo plano precisa esperar e voltar.
- BI-24.4: uma hora em repouso com e sem o pilar ativo, comparando `dumpsys batterystats` do pacote.
