# Relatório de testes

> Gerado por `tools/report/results.py`. Não edite à mão.

Última execução de cada conjunto: 6681 aprovados, 6 falhas, 0 pulados. **Nenhum teste foi executado em aparelho físico.**

| Conjunto | Ambiente | Aprovados | Falhas | Pulados | Comando |
|---|---|---|---|---|---|
| android-unit | computador | 231 | 0 | 0 | `./gradlew :engine:testDebugUnitTest` |
| battery-android-unit | computador | 60 | 0 | 0 | `./gradlew :battery:testDebugUnitTest` |
| battery-core-unit | computador | 188 | 0 | 0 | `./gradlew :battery-core:test` |
| battery-homologation-script | computador | 49 | 0 | 0 | `python3 -m unittest discover -s tests/homologation` |
| battery-instrumented-api27 | emulador Android x86_64 | 7 | 0 | 0 | `am instrument (BatteryDeviceTest, BatteryHomologationTest)` |
| battery-instrumented-api30 | emulador Android x86_64 | 7 | 0 | 0 | `am instrument (BatteryDeviceTest, BatteryHomologationTest)` |
| battery-instrumented-api36 | emulador Android x86_64 | 7 | 0 | 0 | `am instrument (BatteryDeviceTest, BatteryHomologationTest)` |
| battery-policy | computador | 15 | 0 | 0 | `python3 -m unittest discover -s tests/policy` |
| battery-regression-core | computador | 321 | 0 | 0 | `./gradlew :core:test` |
| battery-regression-engine | computador | 231 | 0 | 0 | `./gradlew :engine:testDebugUnitTest` |
| battery-regression-instant | computador | 24 | 0 | 0 | `./gradlew :instant:testDebugUnitTest` |
| battery-regression-instant-core | computador | 153 | 0 | 0 | `./gradlew :instant-core:test` |
| battery-regression-memory | computador | 100 | 0 | 0 | `./gradlew :memory:testDebugUnitTest` |
| battery-regression-memory-core | computador | 237 | 0 | 0 | `./gradlew :memory-core:test` |
| battery-regression-neural | computador | 32 | 0 | 0 | `./gradlew :neural:testDebugUnitTest` |
| battery-regression-neural-core | computador | 158 | 0 | 0 | `./gradlew :neural-core:test` |
| battery-regression-thermal | computador | 32 | 0 | 0 | `./gradlew :thermal:testDebugUnitTest` |
| battery-regression-thermal-core | computador | 192 | 0 | 0 | `./gradlew :thermal-core:test` |
| catalog | computador | 25 | 0 | 0 | `python3 -m unittest discover -s tests/catalog` |
| core-unit | computador | 321 | 0 | 0 | `./gradlew :core:test` |
| elf | computador | 2 | 0 | 0 | `python3 tools/native/check_elf.py engine/build/outputs/aar/engine-release.aar` |
| homologation | computador | 8 | 0 | 0 | `python3 -m unittest discover -s tests/homologation` |
| instant-android-unit | computador | 24 | 0 | 0 | `./gradlew :instant:testDebugUnitTest` |
| instant-core-unit | computador | 153 | 0 | 0 | `./gradlew :instant-core:test` |
| instant-dataset | computador | 60 | 0 | 0 | `python3 -m unittest discover -s tests/instant` |
| instant-docs | computador | 1 | 0 | 0 | `python3 tools/report/instant_compat.py --check` |
| instant-homologation-tools | computador | 34 | 0 | 0 | `python3 -m unittest discover -s tests/homologation` |
| instant-instrumented-api27 | emulador Android x86_64 | 9 | 0 | 0 | `am instrument com.elonext.poco.instant.android.test (emulador API 27)` |
| instant-instrumented-api30 | emulador Android x86_64 | 9 | 0 | 0 | `am instrument com.elonext.poco.instant.android.test (emulador API 30)` |
| instant-instrumented-api36 | emulador Android x86_64 | 9 | 0 | 0 | `am instrument com.elonext.poco.instant.android.test (emulador API 36, 4 KB, ro.hw_timeout_multiplier=20)` |
| instant-lint | computador | 1 | 0 | 0 | `./gradlew :instant:lintRelease` |
| instant-policy | computador | 8 | 0 | 0 | `python3 -m unittest discover -s tests/policy` |
| instant-regression-core | computador | 321 | 0 | 0 | `./gradlew :core:test --rerun` |
| instant-regression-engine | computador | 231 | 0 | 0 | `./gradlew :engine:testDebugUnitTest --rerun` |
| instant-regression-neural | computador | 181 | 0 | 0 | `./gradlew :neural-core:test :neural:testDebugUnitTest` |
| instant-rehearsal | emulador Android x86_64 | 46 | 6 | 0 | `instant_physical.py --rehearsal, 26 comandos em cada uma das APIs 27 e 30; as 6 falhas são recusas por falta de flash e de reprodutor no emulador` |
| instant-sample-r8 | emulador Android x86_64 | 2 | 0 | 0 | `instant_physical.py --rehearsal: pacote minificado instala, abre, executa comandos reais e conclui o benchmark sem falha (APIs 27 e 30)` |
| instant-supply-chain | computador | 1 | 0 | 0 | `python3 tools/security/supply_chain.py --instant` |
| instrumented-api27 | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| instrumented-api30 | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| instrumented-api36 | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| instrumented-api36-atd | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| instrumented-api37 | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| memory-android-unit | computador | 100 | 0 | 0 | `./gradlew :memory:testDebugUnitTest` |
| memory-core-unit | computador | 237 | 0 | 0 | `./gradlew :memory-core:test` |
| memory-homologation-script | computador | 43 | 0 | 0 | `python3 -m unittest discover -s tests/homologation` |
| memory-instrumented-api27 | emulador Android x86_64 | 10 | 0 | 0 | `am instrument (MemoryDeviceTest, NeuralMemoryDeviceTest, MemoryHomologationTest)` |
| memory-instrumented-api30 | emulador Android x86_64 | 10 | 0 | 0 | `am instrument (MemoryDeviceTest, NeuralMemoryDeviceTest, MemoryHomologationTest)` |
| memory-instrumented-api36 | emulador Android x86_64 | 10 | 0 | 0 | `am instrument (MemoryDeviceTest, NeuralMemoryDeviceTest, MemoryHomologationTest)` |
| memory-policy | computador | 12 | 0 | 0 | `python3 -m unittest discover -s tests/policy` |
| memory-regression-core | computador | 321 | 0 | 0 | `./gradlew :core:test` |
| memory-regression-engine | computador | 231 | 0 | 0 | `./gradlew :engine:testDebugUnitTest` |
| memory-regression-instant | computador | 24 | 0 | 0 | `./gradlew :instant:testDebugUnitTest` |
| memory-regression-instant-core | computador | 153 | 0 | 0 | `./gradlew :instant-core:test` |
| memory-regression-neural | computador | 32 | 0 | 0 | `./gradlew :neural:testDebugUnitTest` |
| memory-regression-neural-core | computador | 158 | 0 | 0 | `./gradlew :neural-core:test` |
| memory-regression-thermal | computador | 32 | 0 | 0 | `./gradlew :thermal:testDebugUnitTest` |
| memory-regression-thermal-core | computador | 192 | 0 | 0 | `./gradlew :thermal-core:test` |
| native-arm | ARM emulado (QEMU) | 23 | 0 | 0 | `bash tools/native/run_native_tests.sh reports/native.json` |
| neural-android-unit | computador | 32 | 0 | 0 | `./gradlew :neural:testDebugUnitTest` |
| neural-cold-cache-r8 | emulador Android x86_64 | 7 | 0 | 0 | `neural_sample.sh com cache de arquivos apagado: 3 rodadas na API 27, 3 na 30 e 1 na 36` |
| neural-core-unit | computador | 158 | 0 | 0 | `./gradlew :neural-core:test` |
| neural-docs | computador | 1 | 0 | 0 | `python3 tools/report/neural_compat.py && git diff` |
| neural-homologation-tools | computador | 27 | 0 | 0 | `python3 -m unittest discover -s tests/homologation` |
| neural-instrumented-api27 | emulador Android x86_64 | 10 | 0 | 0 | `am instrument, testes do Neural Engine (emulador API 27)` |
| neural-instrumented-api30 | emulador Android x86_64 | 10 | 0 | 0 | `am instrument, testes do Neural Engine (emulador API 30)` |
| neural-instrumented-api36 | emulador Android x86_64 | 11 | 0 | 0 | `am instrument, testes do Neural Engine (emulador API 36, 4 KB, ro.hw_timeout_multiplier=20)` |
| neural-lint | computador | 1 | 0 | 0 | `./gradlew :neural:lintRelease` |
| neural-native-arm | ARM emulado (QEMU) | 19 | 0 | 0 | `bash tools/native/run_native_tests.sh reports/neural/native-arm.json` |
| neural-rehearsal-api30 | emulador Android x86_64 | 2 | 0 | 0 | `python3 tools/homologation/neural_physical.py --rehearsal --skip-build --rounds 1 --sustain-seconds 5 --variants cpu` |
| neural-sample-r8 | emulador Android x86_64 | 6 | 0 | 0 | `COLD=1 scripts/neural_sample.sh <serial> neural-sample-cpu-minified.apk reports/neural/instrumented/a36d-38c3d81/frio-1` |
| neural-supply-chain | computador | 1 | 0 | 0 | `python3 tools/security/supply_chain.py --neural` |
| orchestration | computador | 42 | 0 | 0 | `python3 -m unittest discover -s tests/orchestration` |
| policy | computador | 4 | 0 | 0 | `python3 -m unittest discover -s tests/policy` |
| reproducible-build | computador | 2 | 0 | 0 | `bash scripts/reproducible.sh` |
| sample-api27 | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| sample-api30 | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| sample-api36 | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| sample-api36-atd | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| sample-api37 | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| supply-chain | computador | 1 | 0 | 0 | `python3 tools/security/supply_chain.py` |
| thermal-android-unit | computador | 32 | 0 | 0 | `./gradlew :thermal:testDebugUnitTest` |
| thermal-core-unit | computador | 192 | 0 | 0 | `./gradlew :thermal-core:test` |
| thermal-homologation-tool | computador | 39 | 0 | 0 | `python3 -m unittest discover -s tests/homologation` |
| thermal-instrumented-api27 | emulador Android x86_64 | 4 | 0 | 0 | `am instrument ThermalDeviceTest,ThermalHomologationTest` |
| thermal-instrumented-api30 | emulador Android x86_64 | 4 | 0 | 0 | `am instrument ThermalDeviceTest,ThermalHomologationTest` |
| thermal-instrumented-api36 | emulador Android x86_64 | 4 | 0 | 0 | `am instrument ThermalDeviceTest,ThermalHomologationTest` |
| thermal-policy | computador | 10 | 0 | 0 | `python3 -m unittest discover -s tests/policy` |
| thermal-regression-core | computador | 321 | 0 | 0 | `./gradlew :core:test` |
| thermal-regression-engine | computador | 231 | 0 | 0 | `./gradlew :engine:testDebugUnitTest` |
| thermal-regression-instant | computador | 24 | 0 | 0 | `./gradlew :instant:testDebugUnitTest` |
| thermal-regression-instant-core | computador | 153 | 0 | 0 | `./gradlew :instant-core:test` |
| thermal-regression-neural | computador | 32 | 0 | 0 | `./gradlew :neural:testDebugUnitTest` |
| thermal-regression-neural-core | computador | 158 | 0 | 0 | `./gradlew :neural-core:test` |

## O que cada camada cobre

- **core-unit**: detecção, catálogo, política, fallback, diagnóstico e validação, com perfis simulados.
- **android-unit**: camada Android real sobre Robolectric nas APIs 27 a 36, sem biblioteca nativa.
- **homologation**: regras do procedimento físico; emulador, outro aparelho ou limite estourado nunca viram aprovação.
- **native-arm**: rotinas nativas em 8 modelos de CPU arm64 e 3 arm32, com controle negativo que precisa falhar por SIGILL; ASan e UBSan; Vulkan e NNAPI simulados com falha em cada etapa e contagem de objetos vivos.
- **instrumented-api\***: biblioteca nativa, OpenGL ES, Vulkan, cache, concorrência e monitor dentro do Android.
- **sample-api\***: aplicativo de diagnóstico minificado (R8), três processos novos por versão.

## O que não foi testado

- Nenhum POCO físico: GPU Adreno ou Mali, NPU, temperatura, HyperOS e MIUI reais.
- Biblioteca nativa dentro do Android em ARM: os emuladores desta máquina são x86_64.
- Páginas de 16 KB em ARM real: a biblioteca x86_64 carregou e passou em emulador de 16 KB (API 36); da arm64 só o alinhamento foi conferido.
- Android 17 (API 37) em aparelho: executado apenas em emulador x86_64.
- O driver do emulador da API 36 perde um canal por ciclo EGL, mesmo em uma sequência mínima com encerramento completo. O teste compara com esse controle; nas APIs 27 e 30 o controle é zero.
