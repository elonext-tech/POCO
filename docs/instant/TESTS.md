# Relatório de testes do Instant Response

Gerado por `tools/report/neural_tests.py` a partir do registro. **Nenhuma suíte rodou em aparelho POCO físico.** Teste pulado não conta como aprovado.

| Suíte | Ambiente | Aprovados | Falhas | Pulados | Commit | Evidência |
|---|---|---|---|---|---|---|
| instant-android-unit | computador | 24 | 0 | 0 | `38c3d81` | `reports/instant/tests/android-unit.txt` |
| instant-core-unit | computador | 153 | 0 | 0 | `fce5a83` | `reports/instant/tests/core-unit-3.txt` |
| instant-dataset | computador | 60 | 0 | 0 | `38c3d81` | `reports/instant/tests/dataset.txt` |
| instant-docs | computador | 1 | 0 | 0 | `38c3d81` | `docs/instant/COMPATIBILITY.md` |
| instant-homologation-tools | computador | 34 | 0 | 0 | `38c3d81` | `reports/instant/tests/homologation.txt` |
| instant-instrumented-api27 | emulador Android | 9 | 0 | 0 | `38c3d81` | `reports/instant/instrumented/a27-38c3d81/instrumentation.txt` |
| instant-instrumented-api30 | emulador Android | 9 | 0 | 0 | `38c3d81` | `reports/instant/instrumented/a30-38c3d81/instrumentation.txt` |
| instant-instrumented-api36 | emulador Android | 9 | 0 | 0 | `38c3d81` | `reports/instant/instrumented/a36d-38c3d81/instrumentation.txt` |
| instant-lint | computador | 1 | 0 | 0 | `38c3d81` | `reports/instant/tests/lint.txt` |
| instant-policy | computador | 8 | 0 | 0 | `38c3d81` | `reports/instant/tests/policy.txt` |
| instant-regression-core | computador | 321 | 0 | 0 | `2db26bc` | `reports/instant/tests/core-regression.txt` |
| instant-regression-engine | computador | 231 | 0 | 0 | `2db26bc` | `reports/instant/tests/engine-regression.txt` |
| instant-regression-neural | computador | 181 | 0 | 0 | `38c3d81` | `reports/instant/tests/neural-regression.txt` |
| instant-rehearsal | emulador Android | 46 | 6 | 0 | `38c3d81` | `reports/instant/instrumented/a27-38c3d81/summary.json` |
| instant-sample-r8 | emulador Android | 2 | 0 | 0 | `38c3d81` | `reports/instant/instrumented/a30-38c3d81/summary.json` |
| instant-supply-chain | computador | 1 | 0 | 0 | `38c3d81` | `reports/instant/vulnerabilities.json` |

## Por classe

### instant-android-unit

| Classe | Aprovados | Falhas | Pulados |
|---|---|---|---|
| AndroidActionExecutorTest | 21 | 0 | 0 |
| AndroidAppCatalogTest | 3 | 0 | 0 |

### instant-core-unit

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

## Como repetir

```bash
./gradlew :instant-core:test :instant:testDebugUnitTest :instant:lintRelease -Ppoco.instant.report=build/instant
python3 tools/homologation/instant_physical.py --rehearsal   # emulador ligado
```

Os conjuntos de avaliação de linguagem ficam em `tests/instant/` e foram escritos por quem não viu a implementação.
