# Arquitetura do Smart RAM

O pilar decide quanta memória a IA pode usar agora e o que soltar primeiro. `memory-core` decide, em Kotlin puro; `memory` lê o Android.

```mermaid
flowchart TB
  subgraph android["memory (Android)"]
    AM["ActivityManager, Debug, /proc/self"]
    CB["Avisos de memória e de tela"]
    ST["Arquivo de estado<br/>até 4 KB"]
    PLAT["AndroidMemoryPlatform<br/>SR-02, 03"]
    AM --> PLAT
    CB --> PLAT
  end
  subgraph core["memory-core (sem Android)"]
    SENS["sensing e profile<br/>validade, pressão, perfil<br/>SR-02 a 05"]
    CTRL["MemoryController<br/>SR-01, 17, 21, 22"]
    BUD["MemoryBudget e SystemReserve<br/>SR-06, 07"]
    ALLOC["AllocationCoordinator<br/>SR-18"]
    MODEL["model<br/>cadastro, carga, descarga, mapeamento, variantes, KV<br/>SR-08 a 13"]
    RES["tensor, resource, cache<br/>SR-14 a 16"]
    POL["policy<br/>contratos de voz e visão<br/>SR-19, 20"]
    REC["recovery<br/>SR-23"]
    DIAG["diagnóstico e medição<br/>SR-24"]
    SENS --> CTRL --> BUD --> ALLOC
    MODEL --> ALLOC
    RES --> ALLOC
    POL --> ALLOC
    CTRL -->|"soltar"| MODEL
    CTRL -->|"soltar"| RES
    CTRL --> REC
    CTRL --> DIAG
  end
  PLAT --> SENS
  ST --> REC
  P1["Pilar 01<br/>POCO Engine"] --> HOST["MemoryHost"]
  CTRL --> HOST
  HOST --> P4["Pilar 04<br/>ThermalHost"]
  P4 --> P2["Pilar 02<br/>Neural Engine"]
  P4 --> P3["Pilar 03<br/>Instant Response"]
```

## Emergência

```mermaid
sequenceDiagram
  participant A as Android
  participant C as MemoryController
  participant K as Coordenador
  participant T as Tarefas
  participant R as Consumidores
  A->>C: aviso ou leitura crítica
  C->>K: limites novos, nada pesado entra
  C->>T: cancela o que está abaixo de voz
  C->>R: caches, buffers parados, modelos ociosos
  C->>K: orçamento reduzido
  C->>C: guarda o estado mínimo
  Note over C: volta em etapas de 40, 60, 80 e 100%
```

Modelo em uso não é fechado: a descarga espera a última execução terminar.

## Decisões

- **O orçamento é o menor de todos.** Perfil, nível, memória livre menos a reserva do sistema, política do pilar 01 e percentual do pilar 04 entram juntos. RAM total alta com pouca memória livre dá orçamento pequeno.
- **Reservar antes de alocar.** O pico previsto é reservado e depois reduzido ao valor estável. Uma alocação posterior à última leitura ainda não aparece no "disponível" e é descontada, para não contar a mesma memória livre duas vezes.
- **Comando local fora do orçamento.** Até 4 MB por pedido e oito ao mesmo tempo, sem consultar o Android.
- **Fila com teto.** Ordem por classe e chegada, prazo por pedido e, depois de oito ultrapassagens, a vez do pedido grande.
- **Nada em repouso.** Em nível normal e sem reserva não há espera agendada; os avisos do Android bastam. Enquanto houver memória reservada há uma conferência a cada 30 s, que também descarrega o que venceu: modelo, sessão do Neural Engine, cache, contexto e buffer parados. Quando tudo vence, as conferências param.
- **Expansão virtual não é RAM.** O swap aparece no diagnóstico e nunca entra em conta.
- **Mapear não elimina o consumo.** As páginas usadas de um modelo mapeado ocupam RAM; o Android pode devolvê-las sob pressão e lê-las de novo do disco.
- **Sem biblioteca nativa nova.** Os recursos nativos reais são as sessões do LiteRT, os buffers diretos e a memória compartilhada do Android. `NativeResources` controla a posse em Kotlin; uma camada JNI própria só acrescentaria outro lugar para vazar.
- **Nenhuma mudança no código dos pilares 01 a 04.**
