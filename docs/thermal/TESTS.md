# Relatório de testes do Thermal Control

Gerado por `tools/report/neural_tests.py` a partir do registro. **Nenhuma suíte rodou em aparelho POCO físico.** Teste pulado não conta como aprovado.

| Suíte | Ambiente | Aprovados | Falhas | Pulados | Commit | Evidência |
|---|---|---|---|---|---|---|
| thermal-android-unit | computador | 32 | 0 | 0 | `c5582d6` | `reports/thermal/tests/android-unit.txt` |
| thermal-core-unit | computador | 192 | 0 | 0 | `c5582d6` | `reports/thermal/tests/core-unit.txt` |
| thermal-homologation-tool | computador | 39 | 0 | 0 | `c5582d6` | `reports/thermal/tests/regressao.txt` |
| thermal-instrumented-api27 | emulador Android | 4 | 0 | 0 | `c5582d6` | `reports/thermal/instrumented/api27/instrumentacao.txt` |
| thermal-instrumented-api30 | emulador Android | 4 | 0 | 0 | `00bbc61` | `reports/thermal/instrumented/api30/instrumentacao.txt` |
| thermal-instrumented-api36 | emulador Android | 4 | 0 | 0 | `c5582d6` | `reports/thermal/instrumented/api36/instrumentacao.txt` |
| thermal-policy | computador | 10 | 0 | 0 | `c5582d6` | `reports/thermal/tests/regressao.txt` |
| thermal-regression-core | computador | 321 | 0 | 0 | `c5582d6` | `reports/thermal/tests/regressao.txt` |
| thermal-regression-engine | computador | 231 | 0 | 0 | `c5582d6` | `reports/thermal/tests/regressao.txt` |
| thermal-regression-instant | computador | 24 | 0 | 0 | `c5582d6` | `reports/thermal/tests/regressao.txt` |
| thermal-regression-instant-core | computador | 153 | 0 | 0 | `c5582d6` | `reports/thermal/tests/regressao.txt` |
| thermal-regression-neural | computador | 32 | 0 | 0 | `c5582d6` | `reports/thermal/tests/regressao.txt` |
| thermal-regression-neural-core | computador | 158 | 0 | 0 | `c5582d6` | `reports/thermal/tests/regressao.txt` |

## Por classe

### thermal-android-unit

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidThermalPlatformTest | 32 | 0 | 0 |

### thermal-core-unit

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

### thermal-regression-core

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

### thermal-regression-engine

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidProvidersTest | 231 | 0 | 0 |

### thermal-regression-instant

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidActionExecutorTest | 21 | 0 | 0 |
| AndroidAppCatalogTest | 3 | 0 | 0 |

### thermal-regression-instant-core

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

### thermal-regression-neural

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AuditCompiledBackendTest | 4 | 0 | 0 |
| BatteryEnergyTest | 3 | 0 | 0 |
| FileCalibrationStoreTest | 3 | 0 | 0 |
| NeuralAndroidTest | 22 | 0 | 0 |

### thermal-regression-neural-core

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

## Como repetir

```bash
./gradlew :thermal-core:test :thermal:testDebugUnitTest :thermal:lintRelease -Ppoco.thermal.report=build/thermal
./gradlew :thermal:connectedDebugAndroidTest -Ppoco.emulator=true   # emulador ligado
python3 tools/homologation/thermal_physical.py --rehearsal --seconds 30
```

Os vinte cenários obrigatórios ficam em `thermal-core/src/test/.../thermal/scenario/` e foram escritos sem acesso à implementação.
