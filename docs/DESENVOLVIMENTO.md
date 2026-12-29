# Desenvolvimento

Fundação tecnológica do ELONEXT para a família POCO. Este repositório contém o **pilar 01, POCO Engine**: identifica o aparelho, mede o que ele realmente oferece e entrega limites seguros para os próximos pilares. É uma biblioteca Android (AAR). O **aplicativo ELONEXT** está em [`app/`](../app/README.md) e usa os pilares deste repositório.

O estado real de cada requisito está em [PILLAR_01_ACCEPTANCE.md](../PILLAR_01_ACCEPTANCE.md) e no painel (`python3 -m orchestration dashboard-serve`).

## Módulos

| Caminho | Conteúdo |
|---|---|
| `core/` | Kotlin puro: contratos, detecção, registro de capacidades, políticas, fallback, diagnóstico e validação |
| `engine/` | AAR: providers Android, camada nativa C++ e catálogo embutido |
| `catalog/poco/`, `tools/catalog/` | Catálogo POCO e o pipeline que o gera |
| `neural-core/`, `neural/`, `neural-sample/` | Pilar 02, Neural Engine, em desenvolvimento antecipado ([documentos](../pillars/02-neural-engine/README.md)) |
| `instant-core/`, `instant/`, `instant-sample/` | Pilar 03, Instant Response, em desenvolvimento antecipado ([documentos](../pillars/03-instant-response/README.md)) |
| `thermal-core/`, `thermal/` | Pilar 04, Thermal Control, em desenvolvimento antecipado ([documentos](../pillars/04-thermal-control/README.md)) |
| `memory-core/`, `memory/` | Pilar 05, Smart RAM, em desenvolvimento antecipado ([documentos](../pillars/05-smart-ram/README.md)) |
| `battery-core/`, `battery/` | Pilar 06, Battery Intelligence, em desenvolvimento antecipado ([documentos](../pillars/06-battery-intelligence/README.md)) |
| `voice-core/`, `voice-onnx/`, `voice/` | Pilar 07, Voice Engine, em desenvolvimento antecipado ([documentos](../pillars/07-voice-engine/README.md)) |
| `app/`, `assistant/` | Aplicativo ELONEXT e o assistente: voz, memória, automação, visão e modelos ([documentos](../app/README.md)) |
| `sample/` | Aplicativo mínimo de diagnóstico para homologação física |
| `benchmark/`, `macrobenchmark/` | AndroidX Benchmark (execução em aparelho) |
| `orchestration/`, `registry/`, `pillars/`, `dashboard/` | Gestão dos 20 pilares |

## Requisitos e comandos

JDK 21, Python 3.11+, Android SDK com plataforma 37, build-tools 37.0.0, NDK 28.2.13676358 e CMake 3.31.6. O teste ARM usa `qemu-user-static`.

```bash
export ANDROID_HOME=/caminho/do/android-sdk
```

```bash
./gradlew :engine:assembleRelease
```

```bash
bash scripts/verify.sh
```

Para integrar, veja [INTEGRATION_GUIDE.md](../INTEGRATION_GUIDE.md). Para continuar o trabalho em outra sessão, comece por [HANDOFF.md](../HANDOFF.md).
