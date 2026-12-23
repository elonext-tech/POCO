# Integração

```kotlin
val engine = PocoEngineFactory.create(context)
engine.initialize()

val ram = SmartRamFactory.create(context)
val before = ram.start()               // fora da thread principal; traz sugestões depois de um reinício
val thermal = ThermalControlFactory.create(context, engine)
thermal.start()

// Os dois limites valem juntos: o térmico por fora, a memória por dentro.
val host = thermal.guard(ram.guard(engine))
ram.followTemperature { thermal.limits().memoryPercent }
scope.launch { thermal.state.collect { ram.reconsider() } }

// Pilar 02: as sessões entram na conta e são soltas sob pressão
val neural = NeuralEngine(NeuralPlatform(host) { hardware }, models, NeuralEngineFactory.backends(context, engine))
ram.register(NeuralMemory(neural))

// Pilar 03: InstantPlatform(host = host, …)

// Trabalho pesado fora do Neural Engine
when (val result = ram.run(MemoryRequest("resumo", bytes, TaskClass.CONVERSATION, MemoryKind.TENSOR), timeoutMs = 2_000) { gerar() }) {
    is TaskOutcome.Done -> mostrar(result.value)
    is TaskOutcome.Refused -> avisar(result.refusal.detail)
    is TaskOutcome.Interrupted -> avisar("Interrompido por falta de memória")
}

ram.mode(ForegroundMode.GAME)          // o aplicativo informa; o pilar não espia outros aplicativos
```

Quem guarda memória descartável implementa `MemoryConsumer` e se registra: `CostAwareCache`, `TensorPool`, `SmartModelLoader` e `KvCacheManager` já fazem isso.

Chame `start()`, `stop()`, `refresh()` e `measure()` fora da thread principal.

## Próximos pilares

| Pilar | Encaixe pronto | O que não existe |
|---|---|---|
| 06 Battery Intelligence | `BatteryIntelligence` ao lado de `ram.control` em `BudgetControls` | política de bateria |
| 07 Voice Engine | `VoiceMemoryPolicy` | motor, modelo, captura ou permissão de áudio |
| 09 Vision Engine | `VisionMemoryPolicy` | câmera, permissão ou motor de visão |
| 17 Agent Orchestrator | `MemoryHost` é `AgentOrchestratorHost`; `MemoryController.run` | orquestrador |
| 18 Self-Recovery | `MemoryController.state`, `NativeResources.leaks()` e `diagnostics` | recuperação automática |

A classe `TaskClass.VOICE` e o KV Cache não têm relação com a memória pessoal do pilar 15: o KV Cache é estado temporário de uma conversa e nunca é gravado.
