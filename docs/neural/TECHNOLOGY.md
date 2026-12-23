# Escolha de tecnologias

Consulta em 2026-12-23 ao Maven Central, ao Google Maven e à documentação oficial. Tamanhos lidos dos arquivos publicados; "não medido" quando o arquivo não foi baixado.

## Decisão

**Um único runtime de produção: LiteRT 2.5.0** (formato TFLite), com XNNPACK embutido. GPU e NPU são módulos oficiais opcionais do mesmo runtime, declarados pelo aplicativo que os quiser. A **CPU de referência em Kotlin**, escrita neste projeto, garante um caminho em qualquer aparelho e serve de gabarito numérico.

Motivos:

1. Uma API cobre CPU, GPU, Qualcomm e MediaTek, que são os dois fabricantes da família POCO. As alternativas exigiriam dois ou três runtimes.
2. O runtime informa se todos os operadores saíram da CPU (`isNonCpuFullyAccelerated`) e permite desligar a volta automática. Sem isso não haveria como provar aceleração.
3. Licença Apache-2.0, minSdk 24 (o projeto usa 27) e bibliotecas arm64-v8a e armeabi-v7a.
4. O custo fica visível: 6,18 MB em arm64 sem compressão. GPU e NPU não pesam em quem não as declara.

## Comparação

| Tecnologia | Situação | Motivo |
|---|---|---|
| LiteRT 2.5.0 | **Adotado** | Runtime único; `libLiteRt.so` tem 6,18 MB em arm64 e 3,98 MB em armv7 |
| XNNPACK | **Adotado, dentro do LiteRT** | Rotinas ARM otimizadas sem biblioteca adicional |
| ARM NEON, DOTPROD, I8MM | **Adotado, dentro do XNNPACK e do POCO Engine** | O produto escalar do pilar 01 é reaproveitado pela CPU de referência |
| litert-gpu 2.5.0 | **Opcional** | 4,2 MB em arm64; o aplicativo declara se quiser GPU |
| litert-npu-runtime-qualcomm 2.5.0 (QNN) | **Opcional** | Exige também `com.qualcomm.qti:qnn-runtime`, de licença proprietária ("Qualcomm AI Hub Model License"), que o projeto não distribui. O `neural-sample` só o inclui com `-Ppoco.qnn=<versão>`, por decisão do proprietário |
| litert-npu-runtime-mediatek 2.5.0 (NeuroPilot) | **Opcional** | Usa as bibliotecas Neuron do próprio aparelho |
| Vulkan | Não usado para inferência | O acelerador de GPU do LiteRT usa OpenCL e OpenGL ES; o diagnóstico de Vulkan continua no pilar 01 |
| ONNX Runtime Mobile | Não adotado | Segundo runtime com a mesma função; o AAR não foi baixado, tamanho não medido |
| llama.cpp | Não adotado agora | Voltado a modelos de linguagem, que não fazem parte deste pilar. Pode entrar como outro `InferenceBackend` |
| MNN, ncnn | Não adotados | Não cobrem as duas NPUs pela mesma API e duplicariam o runtime; ncnn não está no Maven Central |
| LiteRT 1.4.2 | Não adotado | Menor, mas da linha anterior, sem a API que comprova a aceleração |
| litert-ynnpack 2.5.0 | Rejeitado | 12,3 MB com uma segunda cópia do runtime |
| NNAPI | Não é dependência | Descontinuada pelo Android a partir da versão 15 |
| Perfetto | Ferramenta, fora do pacote | Já usado no pilar 01 para rastros |
| AndroidX Benchmark | Ferramenta, fora do pacote | Já existe em `benchmark/`; o Neural Engine mede também em produção, pelo próprio `NeuralBenchmark` |

Nenhuma opção é paga. Dependências e licenças verificadas ficam em `reports/neural/sbom.cdx.json` e em `reports/neural/THIRD_PARTY_LICENSES.md`.

## Limites conhecidos

- O LiteRT só informa um operador recusado por GPU ou NPU ao compilar o modelo. Nesse caso a abertura falha e a CPU atende.
- O `CompiledModel` não oferece cancelamento. O engine devolve o controle a quem pediu e substitui a thread se a execução não terminar no prazo.
- A delegação ao XNNPACK não tem API pública. A prova vem da linha de log que o próprio runtime escreve; sem ela, nada é declarado.
