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

A tabela resume o pilar inteiro; a API 36 com página de 16 KB é de `16a2227` e não foi repetida depois da correção do BUG-0001. Com o código atual (`38c3d81`), o pacote minificado executou os 6 modelos com o cache de arquivos apagado e 2,5 GB de memória: 3 de 3 rodadas na API 27, 3 de 3 na API 30 e 1 de 1 na API 36 com página de 4 KB. Os testes instrumentados passaram em 10 de 10 nas APIs 27, 30 e 36 (4 KB, com `ro.hw_timeout_multiplier=20`).

**Defeito ainda aberto (BUG-0001):** com menos de 3 GB de memória, a primeira abertura da biblioteca do LiteRT podia passar do prazo do pedido e segurar a única vaga (`reports/neural/instrumented/a36-807f116/LEIA.md`). A correção tem testes de computador que falham quando a preparação da biblioteca é desligada, e passou nas rodadas frias acima. Falta repetir na API 36 vezes suficientes, com o LiteRT liberado pelo orçamento, para encerrar.

**Prova do XNNPACK:** na rodada da API 36 com `38c3d81` os 6 modelos responderam certo pelo LiteRT, mas o motor não obteve a prova de que o XNNPACK recebeu os nós, e por isso não a declara. Na terceira rodada da API 30 isso ocorreu em 74 de 144 execuções. Nos testes instrumentados da mesma API 36 a prova apareceu em 10 de 10 aberturas, então a falta não é fixa. A causa não foi determinada.

**Qualcomm:** o runtime QNN não está no projeto, porque a licença é proprietária e só o proprietário pode aceitá-la. Sem ele, a NPU Qualcomm é informada como indisponível e a inferência segue na CPU.

As rotinas ARM do POCO Engine passaram em ARM emulado por QEMU (`reports/neural/native-arm.json`). Execução em GPU ou NPU, ganho de desempenho, temperatura e consumo não foram comprovados em lugar nenhum.

