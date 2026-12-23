# Arquitetura do Neural Engine

## Módulos

```mermaid
flowchart TB
  app["Aplicativo (futuro ELONEXT)"] --> factory
  subgraph neural["neural · Android"]
    factory[NeuralEngineFactory]
    xnn["LiteRtCpuBackend<br/>LiteRT + XNNPACK"]
    gpu["LiteRtGpuBackend<br/>módulo opcional"]
    qnn["QualcommBackend<br/>módulo opcional"]
    mtk["MediaTekBackend<br/>módulo opcional"]
  end
  subgraph core2["neural-core · Kotlin puro"]
    engine[NeuralEngine]
    router[Router]
    registry[BackendRegistry]
    sched[InferenceScheduler]
    sessions[SessionManager]
    budget[ResourceBudget]
    models["ModelLoader<br/>SecureModelStore"]
    ref["ReferenceCpuBackend<br/>caminho universal"]
    prec[PrecisionValidator]
    diag["NeuralDiagnostics<br/>NeuralBenchmark"]
  end
  subgraph p1["Pilar 01 · POCO Engine, sem alteração"]
    poco["PocoEngine<br/>capacidades, política, admissão"]
    jni["Rotinas ARM NEON, DOTPROD, I8MM"]
  end
  factory --> engine
  engine --> router & registry & sched & sessions & budget & models & prec & diag
  registry --> xnn & gpu & qnn & mtk & ref
  budget --> poco
  engine --> poco
  ref -.-> jni
```

`neural-core` não conhece Android nem LiteRT: tudo o que decide pode ser testado na JVM. `neural` contém apenas o que precisa do sistema.

## Uma inferência

```mermaid
sequenceDiagram
  participant A as Aplicativo
  participant E as NeuralEngine
  participant P as POCO Engine
  participant S as Agendador
  participant B as Backend
  A->>E: run(pedido)
  E->>P: política e estado térmico atuais
  E->>E: orçamento, menor modelo suficiente, ordem dos motores
  E->>P: admit(memória, prioridade, custoso?)
  E->>S: entra na fila com prazo
  S->>B: abre ou reutiliza a sessão
  B-->>S: saída ou falha
  alt falhou, travou ou ficou impreciso
    S->>B: próximo motor, uma vez cada
  end
  E-->>A: Success ou Failure, com o relatório
```

`run` nunca lança erro previsto: devolve `NeuralResult.Failure` com código. Só o cancelamento de quem chamou é repassado como `CancellationException`.

## Regras

- **Aceleração exige medição.** GPU e NPU só entram na rota depois de `calibrate()`, se a precisão passar na tolerância do modelo e a mediana for menor que a da CPU naquele aparelho.
- **O backend efetivo é declarado com prova.** `Placement.effective` fica vazio quando o runtime não confirma onde o modelo executou.
- **A CPU de referência é sempre a última e nunca é suspensa.**
- **A política do pilar 01 é um teto.** O perfil do Neural Engine, o Battery Intelligence e o Thermal Control só podem restringir mais.
- **O perfil C, M, X ou F vem das capacidades medidas**, não do nome do aparelho. Aparelho desconhecido recebe o perfil mais conservador.
- **Nada fica em segundo plano.** Threads e sessões ociosas são encerradas; nenhum agente do repositório executa no telefone.

## Dependências entre componentes

```mermaid
flowchart LR
  n1["001 Core"] --> n10["010 Router"] & n11["011 Loader"] & n12["012 Sessões"] & n15["015 Fallback"] & n17["017 Orçamento"] & n18["018 Energia"] & n19["019 Térmico"] & n20["020 Benchmark"] & n23["023 Diagnóstico"]
  n3["003 LiteRT"] --> n11 & n13["013 Tensores"]
  n4["004 ONNX/LiteRT Android"] --> n2["002 Registro"] & n3
  n5["005 CPU ARM"] --> n10
  n6["006 GPU"] --> n10 & n21["021 Precisão"]
  n7["007 Qualcomm"] --> n10 & n16["016 Hardware"]
  n8["008 MediaTek"] --> n10 & n16
  n9["009 Operadores"] --> n3 & n5
  n12 --> n13 & n24["024 Cofre"]
  n14["014 Quantização"] --> n3 & n21
  n15 --> n2 & n10 & n14 & n23
  n16 --> n10
  n17 --> n12
  n18 --> n23
  n19 --> n17 & n18
  n20 --> n10 & n15 & n21
  n21 --> n11
  n22["022 Concorrência"] --> n16 & n17
  n23 --> n2
  n25["025 Extensão"] --> n2 & n10 & n16
```

A lista legível por máquina está em `pillars/02-neural-engine/components.json`.

## Como acrescentar um motor

Implemente `InferenceBackend` (`availability`, `unsupported`, `open`) e passe a instância em `NeuralEngineFactory.create(backends = ...)`. O registro, a calibração, o fallback e o diagnóstico passam a valer sem outra mudança.
