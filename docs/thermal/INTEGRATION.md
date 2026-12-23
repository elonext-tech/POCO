# Integração

```kotlin
val engine = PocoEngineFactory.create(context)
engine.initialize()

val thermal = ThermalControlFactory.create(context, engine)
thermal.start()                       // na tela visível ou no serviço em uso
val host = thermal.guard(engine)      // pilares 01, 02 e 03 com os limites térmicos

// Pilar 02: basta o hospedeiro. `BudgetControls(thermal = thermal.control)` é opcional; usado junto, no mesmo nível, não reduz duas vezes.

// Trabalho pesado fora do Neural Engine
when (val result = thermal.heavy(ResourceRequest("resumo", setOf(CPU_HEAVY, MODEL), USER_VISIBLE), waitMs = 2_000) { gerar() }) {
    is HeavyOutcome.Done -> mostrar(result.value)
    is HeavyOutcome.Refused -> avisar(result.reason)
    is HeavyOutcome.Interrupted -> avisar("Interrompido para esfriar o aparelho")
}

thermal.stop()                        // remove o ouvinte
```

Use `host` no lugar do engine em `NeuralPlatform(host = …)` e `InstantPlatform(host = …)`. Há um hospedeiro por engine: pedir de novo devolve o mesmo.

Parado, o controlador mantém o nível alto que tinha; se estava baixo, passa a desconhecido.

## Redução que muda a resposta

`thermal.tune(pedido, suportados)` devolve os parâmetros e a lista de reduções. Com `mustInform`, o aplicativo precisa avisar a pessoa. Contexto, tamanho da resposta e modelo mudam a resposta; threads, lote, simultaneidade e prioridade não.

## Próximos pilares

| Pilar | Encaixe pronto | O que não existe |
|---|---|---|
| 05 Smart RAM | `SmartRam` do pilar 01 ao lado do controle térmico em `BudgetControls` | qualquer política de memória |
| 06 Battery Intelligence | `BatteryIntelligence` em `BudgetControls`; temperatura da bateria em `ThermalSnapshot.readings` | política de bateria |
| 17 Agent Orchestrator | `ThermalHost` é `AgentOrchestratorHost`; recurso `AGENT` no coordenador | orquestrador |
| 18 Self-Recovery | `ThermalController.state`, `emergency.stuck()` e `diagnostics` | recuperação automática |

Chame `start()`, `refresh()` e `begin()` fora da thread principal: eles consultam serviços do sistema.
