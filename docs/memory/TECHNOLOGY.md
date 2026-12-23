# Tecnologias

| Tecnologia | Uso | Situação |
|---|---|---|
| Kotlin, corrotinas, serialização | já no projeto | sem versão nova |
| `ActivityManager`, `ComponentCallbacks2`, `ApplicationExitInfo`, `Debug` | APIs do Android | documentação oficial consultada pelo Context7 em 23/12/2026 |
| LiteRT | motor do pilar 02, reaproveitado | nenhum motor novo |
| llama.cpp e onnxruntime | referência de técnica: mapeamento de pesos e limite do KV Cache | nenhum código copiado, não incluídos |
| LeakCanary | referência | não incluído: vigia objetos Java; o risco aqui são recursos nativos, cobertos por `NativeResources.leaks()` |
| Perfetto e `dumpsys meminfo` | roteiro físico | não executados: dependem de aparelho |
| AndroidX Benchmark | módulos `benchmark` e `macrobenchmark` já existentes | não usado neste pilar; a medição própria separa o custo do Smart RAM |

Nenhuma biblioteca foi acrescentada e nenhum modelo foi baixado ou convertido.
