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
  E->>P: admit(memória, prioridade, custoso?), um por motor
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
- **O backend efetivo é declarado com prova.** `Placement.effective` fica vazio quando o runtime não confirma onde o modelo executou. No XNNPACK a prova é uma linha do log do LiteRT, que o Android pode descartar. Nesse caso o modelo roda igual, mas o resultado declara "sem prova". Depois de oito aberturas seguidas sem a linha, a instância deixa de procurá-la, para não atrasar aparelhos com o log desativado.
- **A CPU de referência é sempre a última e nunca é desativada.** Se uma medição a colocar fora da tolerância, o resultado traz o aviso. Um acelerador mais lento que ela não entra na rota.
- **A primeira carga da biblioteca não ocupa vaga.** `RuntimePreparer` carrega cada motor uma única vez, em uma thread própria e única. O pedido cede a vaga enquanto espera, e espera só até a sua parte do prazo: se a carga demorar mais, o pedido segue para a CPU de referência ou termina com `TIMEOUT`, e os seguintes aproveitam a mesma carga, sem repeti-la. Carga que falha conta uma vez como defeito e pode ser tentada de novo. Como a thread é uma só, uma biblioteca travada adia a dos outros motores; a CPU de referência não tem biblioteca e continua atendendo.
- **A leitura do log que prova o XNNPACK tem limite.** Na abertura ela usa no máximo um quarto do prazo; depois do resultado, metade do que sobrar. Ela respeita o cancelamento e pode terminar depois que o resultado já existe. Enquanto a prova não aparece, o motor informa que não a tem.
- **A vaga acompanha o trabalho.** Cada motor pede a própria vaga ao POCO Engine, e ela só volta quando o trabalho para de fato. Um motor que ignora o cancelamento continua contando no limite: com limite de uma operação, os pedidos seguintes são recusados ou terminam por prazo até ele parar. Se um driver nunca parar, só reiniciar o aplicativo recupera o engine nesse limite.
- **Reprovar exige medir.** Prazo esgotado, fila, memória ou encerramento durante a calibração não reprovam um motor. Já uma abertura que passa da metade do prazo do pedido conta como falha: se isso se repetir a cada início, a CPU atende e o acelerador fica fora de uso. Em aparelho lento a calibração pode ficar incompleta: no Android 8.1 emulado, com prazo de 2 s, só 6 dos 12 pares de modelo e motor terminaram. Nenhum motor foi reprovado por isso, e os 6 modelos responderam certo.
- **A política do pilar 01 é um teto.** O perfil do Neural Engine, o Battery Intelligence e o Thermal Control só podem restringir mais.
- **O perfil C, M, X ou F vem das capacidades medidas**, não do nome do aparelho. Aparelho desconhecido recebe o perfil mais conservador.
- **Nada fica em segundo plano.** Threads e sessões ociosas são encerradas; nenhum agente do repositório executa no telefone.

## Dependências entre componentes

A seta aponta para o componente de que se depende.

```mermaid
flowchart LR
  NE001["001 Neural Core"]
  NE002["002 Hardware Detector"]
  NE003["003 CPU Engine"]
  NE004["004 ARM Optimization"]
  NE005["005 XNNPACK Engine"]
  NE006["006 GPU Engine"]
  NE007["007 Qualcomm Engine"]
  NE008["008 MediaTek Engine"]
  NE009["009 Legacy Compatibility"]
  NE010["010 Backend Registry"]
  NE011["011 Tensor Manager"]
  NE012["012 Model Loader"]
  NE013["013 Model Validator"]
  NE014["014 Quantization Engine"]
  NE015["015 Intelligent Router"]
  NE016["016 Execution Verifier"]
  NE017["017 Session Manager"]
  NE018["018 Thread Scheduler"]
  NE019["019 Timeout & Cancellation"]
  NE020["020 Fallback Engine"]
  NE021["021 Precision Validator"]
  NE022["022 Benchmark Engine"]
  NE023["023 Resource Budget"]
  NE024["024 Secure Model Manager"]
  NE025["025 Neural Diagnostics"]
  NE001 --> NE010 & NE011 & NE012 & NE015 & NE017 & NE018 & NE019 & NE020 & NE023
  NE003 --> NE011 & NE013
  NE004 --> NE002 & NE003
  NE005 --> NE010
  NE006 --> NE010 & NE021
  NE007 --> NE010 & NE016
  NE008 --> NE010 & NE016
  NE009 --> NE003 & NE005
  NE012 --> NE013 & NE024
  NE014 --> NE003 & NE021
  NE015 --> NE002 & NE010 & NE014 & NE023
  NE016 --> NE010
  NE017 --> NE012
  NE018 --> NE023
  NE019 --> NE017 & NE018
  NE020 --> NE010 & NE015 & NE021
  NE021 --> NE011
  NE022 --> NE016 & NE017
  NE023 --> NE002
  NE025 --> NE002 & NE010 & NE016
```

A lista legível por máquina está em `pillars/02-neural-engine/components.json`.

## Como acrescentar um motor

Implemente `InferenceBackend` (`availability`, `unsupported`, `open`) e passe a instância em `NeuralEngineFactory.create(backends = ...)`. O registro, a calibração, o fallback e o diagnóstico passam a valer sem outra mudança.
