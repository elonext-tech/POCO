# Integração

```kotlin
val engine = PocoEngineFactory.create(context)
engine.initialize()

val ram = SmartRamFactory.create(context).also { it.start() }
val thermal = ThermalControlFactory.create(context, engine).also { it.start() }
val battery = BatteryIntelligenceFactory.create(context, engine)
battery.start()                        // fora da thread principal

// Vale sempre o limite mais restritivo dos três.
val host = battery.guard(thermal.guard(ram.guard(engine)))

// Pilar 02: o encaixe do pilar 06 já existia no Neural Engine.
val controls = BudgetControls(thermal = thermal.control, memory = ram.control, battery = battery.control)

// Pilar 03: InstantPlatform(host = host, …)

// Trabalho pesado, interrompido se a bateria ficar crítica
when (val result = battery.heavy("resumo") { gerar() }) {
    is EnergyOutcome.Done -> mostrar(result.value)
    is EnergyOutcome.Refused -> avisar(result.reason)
    is EnergyOutcome.Interrupted -> avisar("Interrompido por bateria crítica")
}

// Segundo plano: roda agora ou espera a condição
battery.scheduler.submit("indice", EnergyNeed.CHARGING, heavy = true) { indexar() }

// Condições para o agendador do Android; quem agenda é o aplicativo
JobInfo.Builder(1, component).energy(ChargingWindow.constraints(EnergyNeed.CHARGING, heavy = true, usesNetwork = false))

battery.close()
```

- `heavy()` não reserva vaga: peça ao `host`. Quem usa só o `host` para trabalho longo precisa de duas chamadas: `battery.begin(EnergyActivity.HEAVY)` mantém a leitura periódica, e `battery.critical.register(id) { cancelar }` recebe o pedido de parada no nível crítico. `heavy()` e o agendador já fazem as duas.
- Com o pilar parado, a fila do agendador espera.
- `tune()` devolve as reduções feitas. Se `mustInform` for verdadeiro, avise a pessoa: a resposta pode mudar.
- A fila do agendador vive só na memória do processo. Trabalho que precisa sobreviver ao encerramento é do `JobScheduler`.
- `ledger.begin(id, motor)` mede a tarefa inteira. Se a medição ficar dentro de `heavy()` ou de um trabalho da fila, passe `insideActivity = true`; qualquer outra atividade de IA no período invalida a medida. O id é um código curto em minúsculas, nunca texto da pessoa.
- O erro do contador é aprendido com as leituras do próprio aparelho. Medições de poucos segundos ou um contador grosseiro não chegam a mudar a ordem dos motores; prefira tarefas de alguns minutos.
- Depois de `close()`, `start()` e `guard()` lançam `IllegalStateException`.

## Próximos pilares

| Pilar | Encaixe pronto | O que não existe |
|---|---|---|
| 07 e 08, voz | `VoiceEnergyPolicy` | motor, captura ou permissão de áudio |
| 09 e 10, visão e tela | `VisionEnergyPolicy` | câmera, captura ou permissão |
| 17 Agent Orchestrator | `BatteryHost` é `AgentOrchestratorHost`; `scheduler` e `heavy` | orquestrador |
| Rede | `NetworkEnergyPolicy` diz agora, agrupar ou adiar | o pilar não abre conexão |
