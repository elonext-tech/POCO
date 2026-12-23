# Compatibilidade do Neural Engine

## Perfis

| Perfil | Quando se aplica | Memória | Inferências simultâneas | Threads | Aceleradores |
|---|---|---|---|---|---|
| C | Menos de 3,5 GB, menos de 4 núcleos, 32 bits ou informação ausente | 64 MB | 1 | 2 | não |
| M | Demais aparelhos de 64 bits | 256 MB | 2 | 2 | após calibração |
| X | 5 GB ou mais, 6 núcleos ou mais, GPU e DOTPROD comprovados | 512 MB | 2 | 4 | após calibração |
| F | 7 GB ou mais, 8 núcleos ou mais, GPU e I8MM comprovados | 1024 MB | 3 | 4 | após calibração |

Os valores são tetos. A política do POCO Engine, a bateria e a temperatura podem reduzi-los, nunca aumentá-los. Um POCO C potente recebe o perfil que as capacidades dele justificam.

## Previsto por família

<!-- previsto:inicio -->
Previsão pela ficha do catálogo, não medição. O perfil real é decidido em cada aparelho pelas capacidades medidas, não pela família. Nenhum aparelho POCO foi testado fisicamente.

| Família | Aparelhos | Android de fábrica (API) | RAM (GB) | Qualcomm | MediaTek | Outro ou sem fonte | CPU de referência | CPU com XNNPACK | GPU | NPU | Homologação física |
|---|---|---|---|---|---|---|---|---|---|---|---|
| C | 19 | 29 a 36 | 2 a 8 | 1 | 12 | 6 | prevista | prevista | depende da calibração | depende do módulo opcional e do processador | pendente |
| F | 18 | 27 a 36 | 6 a 16 | 17 | 1 | 0 | prevista | prevista | depende da calibração | depende do módulo opcional e do processador | pendente |
| M | 26 | 29 a 36 | 4 a 12 | 11 | 15 | 0 | prevista | prevista | depende da calibração | depende do módulo opcional e do processador | pendente |
| PAD | 4 | 34 a 36 | 4 a 8 | 4 | 0 | 0 | prevista | prevista | depende da calibração | depende do módulo opcional e do processador | pendente |
| X | 20 | 29 a 36 | 6 a 12 | 14 | 6 | 0 | prevista | prevista | depende da calibração | depende do módulo opcional e do processador | pendente |
<!-- previsto:fim -->

## Comprovado

Só em emulador x86_64 sem aceleração de hardware, com os mesmos seis modelos reais. **Nada foi comprovado em aparelho POCO.** Evidência em `reports/neural/instrumented/`.

| Ambiente | Página | CPU de referência | CPU com XNNPACK | GPU | NPU | Pacote minificado |
|---|---|---|---|---|---|---|
| Android 8.1 (API 27) | 4 KB | comprovada | comprovada nos 6 modelos | recusada pelo driver emulado, seguiu na CPU | indisponível, com motivo | executou os 6 modelos |
| Android 11 (API 30) | 4 KB | comprovada | comprovada nos 6 modelos | recusada pelo driver emulado, seguiu na CPU | indisponível, com motivo | executou os 6 modelos |
| Android 16 (API 36) | 16 KB | comprovada | comprovada nos 6 modelos | recusada pelo driver emulado, seguiu na CPU | indisponível, com motivo | executou os 6 modelos |

As rotinas ARM do POCO Engine passaram em ARM emulado por QEMU (`reports/neural/native-arm.json`). Execução em GPU ou NPU, ganho de desempenho, temperatura e consumo não foram comprovados em lugar nenhum.

