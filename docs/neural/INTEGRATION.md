# Guia de integração

## Dependência

```kotlin
dependencies {
    implementation(project(":neural"))                                   // CPU: LiteRT + XNNPACK e referência em Kotlin
    implementation("com.google.ai.edge.litert:litert-gpu:2.5.0")         // opcional: GPU
}
```

Sem os módulos opcionais nada quebra: o backend informa a ausência e a CPU atende. As NPUs exigem os artefatos oficiais `litert-npu-runtime-qualcomm` ou `litert-npu-runtime-mediatek`, na mesma versão do LiteRT, e `useLegacyPackaging = true`. A da Qualcomm também precisa de `com.qualcomm.qti:qnn-runtime`, de licença proprietária: o aplicativo decide se a aceita.

## Uso

```kotlin
val poco = PocoEngineFactory.create(context)
poco.initialize()
val neural = NeuralEngineFactory.create(context, poco, NeuralEngineFactory.assets(context))

// Pela tarefa: entradas FLOAT32, o roteador escolhe a menor variante suficiente e a saída volta em FLOAT32.
when (val r = neural.run(InferenceRequest(inputs, task = "digit-classification"))) {
    is NeuralResult.Success -> use(r.outputs)          // r.report diz o motor usado e a prova
    is NeuralResult.Failure -> show(r.error.code)      // código estável, sem dados do usuário
}
```

- **Modelo específico:** use `modelId`; as entradas precisam ter o tipo e a quantização exatos do modelo.
- **Aceleradores:** chame `neural.calibrate(modelId)` uma vez, com o consentimento da pessoa, porque isso toca nos drivers. O resultado fica salvo até o sistema ou o engine mudar.
- **Memória:** chame `neural.trim()` em `onTrimMemory` e `neural.close()` ao terminar.
- **Política:** quando `poco.policy` mudar, chame `neural.refresh()` para que a fila use o limite novo na hora e as sessões ociosas que não cabem mais sejam fechadas.
- **Medições:** use `neural.measure(modelId, motor, NeuralBenchmark(...))`, que passa pela admissão do POCO Engine.
- **Prazos:** o tempo limite vem da política do POCO Engine; `timeoutMs` só pode reduzi-lo.

## Modelos fora do APK

`NeuralEngineFactory.installable(context, chavePublica, embutidos)` devolve o cofre e o repositório combinado. O cofre aceita um catálogo assinado (ECDSA P-256 com SHA-256) e modelos cujo SHA-256 e tamanho batem com ele. Versão anterior à instalada é recusada. A instalação lenta de um modelo não bloqueia o uso dos outros. O download em si não faz parte deste pilar: o aplicativo entrega um `InputStream`.

A chave **privada** nunca entra no repositório nem no aplicativo.

## Erros

`NeuralErrorCode` tem um código estável por causa. Os mais comuns: `ADMISSION_REFUSED` (a política recusou agora, pode tentar depois), `MODEL_OVER_BUDGET`, `INPUT_INVALID`, `TIMEOUT`, `QUEUE_FULL` e `MODEL_UNTRUSTED`.

## Medir em um aparelho

Nenhum aparelho POCO passou por isto ainda. Prepare o aparelho como em `docs/PHYSICAL_HOMOLOGATION.md`: depuração USB, instalar via USB, bateria acima de 50%, aparelho frio e tela desbloqueada.

```bash
python3 tools/homologation/neural_physical.py
```

O roteiro reconhece o aparelho pelo catálogo, compila as variantes de teste (`cpu`, `gpu` e a NPU do processador), mede três rodadas em ordem alternada e depois uma carga prolongada de 60 segundos por motor. Grava tudo em `reports/neural/physical/<codinome>/`, sem número de série, e imprime os comandos de registro do que passou. Se o aplicativo cair, ele registra a falha e abre de novo, para conferir que a CPU assume.

**Consumo.** Só sai com o aparelho fora da tomada: use a depuração por Wi-Fi (Android 11 ou mais novo) e tire o cabo. No USB o relatório fica sem consumo e NE-022.4 não passa sozinho. A energia é do aparelho inteiro; a potência em repouso, com a tela acesa, vai junto para a comparação. A carga para a 45 °C de bateria ou no estado térmico severo.

**NPU MediaTek.** Já vai na variante `mediatek`, com o runtime oficial da Google (Apache 2.0) e as bibliotecas do próprio aparelho.

**NPU Qualcomm.** A variante `qualcomm` traz a parte da Google. O runtime QNN tem licença proprietária e não acompanha o projeto; se o proprietário aceitar a licença, informe a versão exata:

```bash
python3 tools/homologation/neural_physical.py --qnn <versão>
```

| Critério | Resultado automático |
|---|---|
| NE-004.3, NE-005.5 | PASS com ganho em todos os modelos e rodadas; MEASURED com ganho em parte deles; FAIL sem ganho |
| NE-006.4, NE-007.4, NE-008.3, NE-016.4 | PASS só se o runtime confirmar o modelo inteiro no acelerador e a saída for aceita na calibração |
| NE-009.4 | aplica-se a aparelhos lançados até o Android 10; o corte é do roteiro, e quem verifica decide |
| NE-022.4 | PASS com tempo, memória, temperatura e consumo; MEASURED sem consumo |

Depois de medir um aparelho de cada família, consolide NG-009:

```bash
python3 tools/homologation/neural_physical.py --families
```

`--rehearsal` ensaia o roteiro em emulador; esse resultado é recusado pelo registro. Só uma execução em POCO físico serve de evidência.
