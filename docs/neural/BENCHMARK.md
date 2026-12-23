# Relatório de benchmark do Neural Engine

Gerado por `tools/report/neural_benchmark.py`. **Nenhum número foi medido em um aparelho POCO.** Computador e emulador servem para comprovar o funcionamento e comparar motores no mesmo ambiente; não preveem o desempenho em um telefone.

## computador (JVM): benchmark

Ambiente `HOST_JVM`, java=21.0.13.1 arch=amd64 cores=4. Fonte: `reports/neural/host/benchmark.json`.

| Modelo | Motor | Hardware efetivo | Carga (ms) | 1ª (ms) | P50 (ms) | P95 (ms) | Inferências/s | Pico de RAM (MB) | P95/P50 | Repetível | Liberação (ms) | Consumo |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| digits-cnn-fp16 | referencia-kotlin | CPU_BASIC | 1,234 | 0,261 | 0,227 | 0,316 | 4402 | 92 | 1,39 | sim | 0,001 | indisponível |
| digits-cnn-fp32 | referencia-kotlin | CPU_BASIC | 1,343 | 1,088 | 0,184 | 0,330 | 5428 | 90 | 1,79 | sim | 0,005 | indisponível |
| digits-cnn-int4 | referencia-kotlin | CPU_BASIC | 3,591 | 0,583 | 0,293 | 0,416 | 3414 | 108 | 1,42 | sim | 0,002 | indisponível |
| digits-cnn-int8 | referencia-kotlin | CPU_BASIC | 0,761 | 1,230 | 0,217 | 0,411 | 4600 | 97 | 1,89 | sim | 0,002 | indisponível |
| digits-mlp-fp32 | referencia-kotlin | CPU_BASIC | 0,284 | 0,080 | 0,003 | 0,004 | 337724 | 108 | 1,19 | sim | 0,001 | indisponível |
| digits-mlp-int8 | referencia-kotlin | CPU_BASIC | 0,343 | 0,072 | 0,004 | 0,007 | 242601 | 108 | 1,74 | sim | 0,001 | indisponível |

## Quantização

| Variante | Precisão | Tamanho (bytes) | Origem (bytes) | Redução | Perda de acerto | Base |
|---|---|---|---|---|---|---|
| digits-cnn-fp16 | FLOAT16 | 92904 | 178248 | 48% | 0,00 ponto(s) | Medido em 450 amostras |
| digits-cnn-int8 | INT8 | 52736 | 178248 | 70% | 0,00 ponto(s) | Medido em 450 amostras |
| digits-cnn-int4 | INT4 | 28640 | 178248 | 84% | -0,22 ponto(s) | Medido em 450 amostras |
| digits-mlp-int8 | INT8 | 7128 | 16120 | 56% | 0,00 ponto(s) | Medido em 450 amostras |

Perda negativa significa que a variante acertou mais que a origem.

## Precisão da CPU de referência

Comparação com a saída do interpretador oficial, nos casos de referência que acompanham cada modelo.

| Modelo | Casos | Erro máximo | Erro médio | Mesma classe | Resultado |
|---|---|---|---|---|---|
| digits-cnn-fp32 | 24 | 1.4e-06 | 4.1e-08 | 100% | aceito |
| digits-cnn-fp16 | 24 | 1.4e-06 | 4.1e-08 | 100% | aceito |
| digits-cnn-int8 | 24 | 0.0078 | 6.5e-05 | 100% | aceito |
| digits-cnn-int4 | 24 | 2.1e-07 | 1.3e-08 | 100% | aceito |
| digits-mlp-fp32 | 24 | 3.6e-07 | 1.6e-08 | 100% | aceito |
| digits-mlp-int8 | 24 | 0 | 0 | 100% | aceito |

## O que falta

P50, P95, memória, temperatura e consumo em POCO físico (NE-022.4), ganho das rotinas ARM (NE-004.3) e do XNNPACK (NE-005.5), e execução em GPU e NPU (NE-006.4, NE-007.4, NE-008.3). O aplicativo `neural-sample` faz essas medições por ADB, com pacote minificado.
