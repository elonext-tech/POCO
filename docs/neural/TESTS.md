# Relatório de testes do Neural Engine

Gerado por `tools/report/neural_tests.py` a partir do registro. **Nenhuma suíte rodou em aparelho POCO físico.** Teste pulado não conta como aprovado.

| Suíte | Ambiente | Aprovados | Falhas | Pulados | Commit | Evidência |
|---|---|---|---|---|---|---|
| neural-android-unit | computador | 23 | 0 | 0 | `3cd743f` | `reports/neural/tests/android-unit.txt` |
| neural-core-unit | computador | 137 | 0 | 0 | `e9d9195` | `reports/neural/tests/core-unit.txt` |
| neural-docs | computador | 1 | 0 | 0 | `878556d` | `docs/neural/COMPATIBILITY.md` |
| neural-instrumented-api27 | emulador Android | 10 | 0 | 0 | `face1e5` | `reports/neural/instrumented/a27/instrumentation.txt` |
| neural-instrumented-api30 | emulador Android | 10 | 0 | 0 | `face1e5` | `reports/neural/instrumented/a30/instrumentation.txt` |
| neural-instrumented-api36 | emulador Android | 10 | 0 | 0 | `face1e5` | `reports/neural/instrumented/a36/instrumentation.txt` |
| neural-lint | computador | 1 | 0 | 0 | `3cd743f` | `reports/neural/tests/lint.txt` |
| neural-native-arm | ARM emulado (QEMU) | 19 | 0 | 0 | `a66079d` | `reports/neural/native-arm.json` |
| neural-sample-r8 | emulador Android | 6 | 0 | 0 | `16a2227` | `reports/neural/instrumented/a36/homologation.txt` |
| neural-supply-chain | computador | 1 | 0 | 0 | `e9d9195` | `reports/neural/vulnerabilities.json` |

`neural-native-arm` conta só as 19 verificações em ARM; o arquivo traz mais 4, feitas no próprio computador (x86_64).

## Por classe

### neural-android-unit

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AuditCompiledBackendTest | 4 | 0 | 0 |
| FileCalibrationStoreTest | 3 | 0 | 0 |
| NeuralAndroidTest | 16 | 0 | 0 |

### neural-core-unit

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| BudgetTest | 5 | 0 | 0 |
| HostReport | 1 | 0 | 0 |
| ModelFilesTest | 8 | 0 | 0 |
| NeuralBenchmarkTest | 4 | 0 | 0 |
| NeuralEngineTest | 20 | 0 | 0 |
| ReferenceCpuBackendTest | 11 | 0 | 0 |
| RouterTest | 9 | 0 | 0 |
| SchedulerTest | 9 | 0 | 0 |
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
./gradlew :neural-core:test :neural:testDebugUnitTest :neural:lintRelease
./gradlew :neural-sample:assembleCpuMinified -Ppoco.emulator=true   # pacote minificado para o emulador
```

Os testes `Audit*` foram escritos pela auditoria independente. Os achados e a situação de cada um estão em `reports/neural/audit/auditoria.md`.
