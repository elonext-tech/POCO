# Arquitetura

```
aplicativo / próximos pilares
        │  NeuralEngineHost, AgentOrchestratorHost, StateFlow<EngineSnapshot>
┌───────▼──────────────────────────── core (JVM puro) ───────────────────────────┐
│ PocoEngine                                                                     │
│   detecção: DeviceDetector, SocDetector, Analyzers, OemAdapters, Permissions   │
│   CapabilityMapper → CapabilityRegistry (snapshot imutável, troca atômica)     │
│   AdaptiveConfigurator → ResourcePolicyEngine → ResourceGovernor               │
│   RuntimeSelector → RuntimeExecutor (SafeRunner + CircuitBreaker)              │
│   DiagnosticEngine, ValidationEngine, BoundedBenchmark                         │
└───────▲────────────────────────────────────────────────────────────────────────┘
        │  interfaces de contracts/Providers.kt
┌───────┴──────────── engine (AAR) ────────────┐
│ platform: Build, memória, armazenamento, EGL │──► nativelayer ──JNI──► libpoco_engine.so
│ SystemMonitor, permissões, cache, sentinela  │     HWCAP, cpu_features, rotinas, Vulkan, NNAPI
└──────────────────────────────────────────────┘
```

## Decisões

| Decisão | Motivo |
|---|---|
| Dois módulos de produção (`core`, `engine`) em vez de um por componente | Compilação rápida, sem dependência circular; `core` é testado na JVM sem emulador |
| `Fact<T>` com estado, fonte e confiança | O construtor recusa valor em estado UNKNOWN, BLOCKED, ERROR ou UNAVAILABLE: valor falso não é representável |
| Detecção básica separada do diagnóstico | `initialize()` não toca em driver; `diagnose()` exige autorização |
| Perfil = menor teto entre todas as entradas | Determinístico, explicável, e nenhuma entrada isolada promove o aparelho |
| GPU/NPU só depois de comprovadas por operação | Anúncio do fabricante não é prova de funcionamento |
| Interseção entre HWCAP e cpu_features | Em contradição, o recurso não é usado |
| Sentinela em arquivo antes de tocar em driver | Uma queda nativa não pode ser capturada; o marcador impede a segunda |
| Bibliotecas do sistema nunca são descarregadas | NNAPI deixa threads HwBinder ativas; `dlclose` derrubava o processo (visto no emulador API 30) |
| Catálogo como asset JSON verificado por SHA-256 | Atualizável sem recompilar; interpretado só como dados |
| Sem injeção de dependência por framework | `EngineProviders` por construtor basta e não pesa no APK |

## Mapa da estrutura pedida

| Pedido | Local |
|---|---|
| core/contracts, capabilities, profiling, policy, diagnostics, device | pacotes de mesmo nome em `core/` |
| adapters/hyperos, miui, generic | `core/.../adapters/OemAdapters.kt` (lógica) e `AndroidBackgroundStateProvider` (leitura) |
| platform/android, platform/native | `engine/.../platform`, `engine/.../nativelayer` e `engine/src/main/cpp` |
| validation | `core/.../validation` |
| tests | `core/src/test`, `engine/src/test`, `engine/src/androidTest`, `tests/` |

## Concorrência

`initialize` e `diagnose` são serializados por mutex. Leituras independentes rodam em paralelo com tempo limite próprio. Trabalho nativo preso não pode ser interrompido: ele é abandonado, o componente fica degradado e o chamador continua.
