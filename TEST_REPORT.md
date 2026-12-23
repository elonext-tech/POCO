# Relatório de testes

> Gerado por `tools/report/results.py`. Não edite à mão.

Última execução de cada conjunto: 724 aprovados, 0 falhas, 0 pulados. **Nenhum teste foi executado em aparelho físico.**

| Conjunto | Ambiente | Aprovados | Falhas | Pulados | Comando |
|---|---|---|---|---|---|
| android-unit | computador | 231 | 0 | 0 | `./gradlew :engine:testDebugUnitTest` |
| catalog | computador | 25 | 0 | 0 | `python3 -m unittest discover -s tests/catalog` |
| core-unit | computador | 321 | 0 | 0 | `./gradlew :core:test` |
| elf | computador | 2 | 0 | 0 | `python3 tools/native/check_elf.py engine/build/outputs/aar/engine-release.aar` |
| homologation | computador | 8 | 0 | 0 | `python3 -m unittest discover -s tests/homologation` |
| instrumented-api27 | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| instrumented-api30 | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| instrumented-api36 | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| instrumented-api36-atd | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| instrumented-api37 | emulador Android x86_64 | 10 | 0 | 0 | `scripts/instrument.sh` |
| native-arm | ARM emulado (QEMU) | 23 | 0 | 0 | `bash tools/native/run_native_tests.sh reports/native.json` |
| orchestration | computador | 42 | 0 | 0 | `python3 -m unittest discover -s tests/orchestration` |
| policy | computador | 4 | 0 | 0 | `python3 -m unittest discover -s tests/policy` |
| reproducible-build | computador | 2 | 0 | 0 | `bash scripts/reproducible.sh` |
| sample-api27 | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| sample-api30 | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| sample-api36 | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| sample-api36-atd | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| sample-api37 | emulador Android x86_64 | 3 | 0 | 0 | `scripts/repeat_sample.sh (3 repetições)` |
| supply-chain | computador | 1 | 0 | 0 | `python3 tools/security/supply_chain.py` |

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
