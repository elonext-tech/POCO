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

Nenhum aparelho POCO passou por isto ainda. Com a depuração USB ligada:

```bash
./gradlew :neural-sample:assembleCpuMinified :neural-sample:assembleGpuMinified
scripts/neural_sample.sh <serial> neural-sample/build/outputs/apk/cpu/minified/neural-sample-cpu-minified.apk <pasta>
PACKAGE=com.elonext.poco.neural.diagnostic.gpu scripts/neural_sample.sh <serial> neural-sample/build/outputs/apk/gpu/minified/neural-sample-gpu-minified.apk <pasta>
```

O script guarda o log, `neural-diagnostics.json` e `neural-benchmark.json`. As medições saem por `dumpsys activity`, que só o ADB pode chamar, sem root. Essa extração foi comprovada no Android 8.1, 11 e 16, só em emulador. Só uma execução em POCO físico serve de evidência para os critérios físicos.
