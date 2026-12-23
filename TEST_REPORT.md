# Relatório de testes

> Gerado por `tools/report/results.py`. Não edite à mão.

Última execução de cada conjunto: 565 aprovados, 0 falhas, 0 pulados. **Nenhum teste foi executado em aparelho físico.**

| Conjunto | Ambiente | Aprovados | Falhas | Pulados | Comando |
|---|---|---|---|---|---|
| android-unit | computador | 171 | 0 | 0 | `./gradlew :engine:testDebugUnitTest` |
| catalog | computador | 25 | 0 | 0 | `python3 -m unittest discover -s tests/catalog` |
| core-unit | computador | 304 | 0 | 0 | `./gradlew :core:test` |
| native-arm | ARM emulado (QEMU) | 22 | 0 | 0 | `bash tools/native/run_native_tests.sh reports/native.json` |
| orchestration | computador | 40 | 0 | 0 | `python3 -m unittest discover -s tests/orchestration` |
| reproducible-build | computador | 2 | 0 | 0 | `bash scripts/reproducible.sh` |
| supply-chain | computador | 1 | 0 | 0 | `python3 tools/security/supply_chain.py` |

## O que cada camada cobre

- **core-unit**: detecção, catálogo, política, fallback, diagnóstico e validação, com perfis simulados.
- **android-unit**: camada Android real sobre Robolectric nas APIs 27 a 36, sem biblioteca nativa.
- **native-arm**: rotinas nativas em 8 modelos de CPU arm64 e 3 arm32, com controle negativo que precisa falhar por SIGILL; ASan e UBSan; Vulkan e NNAPI simulados com falha em cada etapa e contagem de objetos vivos.
- **instrumented-api\***: biblioteca nativa, OpenGL ES, Vulkan, cache, concorrência e monitor dentro do Android.
- **sample-api\***: aplicativo de diagnóstico minificado (R8), três processos novos por versão.

## O que não foi testado

- Nenhum POCO físico: GPU Adreno ou Mali, NPU, temperatura, HyperOS e MIUI reais.
- Biblioteca nativa dentro do Android em ARM: os emuladores desta máquina são x86_64.
- Sistema com páginas de 16 KB: só o alinhamento do arquivo foi conferido.
- Android 17 (API 37): compilado contra ele, não executado.
- O driver do emulador da API 36 perde um canal por ciclo EGL, mesmo em uma sequência mínima com encerramento completo. O teste compara com esse controle; nas APIs 27 e 30 o controle é zero.
