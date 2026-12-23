# Relatório de benchmark do Neural Engine

Gerado por `tools/report/neural_benchmark.py`. **Nenhum número foi medido em um aparelho POCO.** Computador e emulador servem para comprovar o funcionamento e comparar motores no mesmo ambiente; não preveem o desempenho em um telefone.

## computador (JVM): benchmark

Ambiente `HOST_JVM`, java=21.0.13.1 arch=amd64 cores=4. Fonte: `reports/neural/host/benchmark.json`.

| Modelo | Motor | Hardware efetivo | Carga (ms) | 1ª (ms) | P50 (ms) | P95 (ms) | Inferências/s | Pico de RAM (MB) | P95/P50 | Mesma saída sempre | Liberação (ms) | Consumo |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| digits-cnn-fp16 | referencia-kotlin | CPU_BASIC | 1,234 | 0,261 | 0,227 | 0,316 | 4402 | 92 | 1,39 | sim | 0,001 | indisponível |
| digits-cnn-fp32 | referencia-kotlin | CPU_BASIC | 1,343 | 1,088 | 0,184 | 0,330 | 5428 | 90 | 1,79 | sim | 0,005 | indisponível |
| digits-cnn-int4 | referencia-kotlin | CPU_BASIC | 3,591 | 0,583 | 0,293 | 0,416 | 3414 | 108 | 1,42 | sim | 0,002 | indisponível |
| digits-cnn-int8 | referencia-kotlin | CPU_BASIC | 0,761 | 1,230 | 0,217 | 0,411 | 4600 | 97 | 1,89 | sim | 0,002 | indisponível |
| digits-mlp-fp32 | referencia-kotlin | CPU_BASIC | 0,284 | 0,080 | 0,003 | 0,004 | 337724 | 108 | 1,19 | sim | 0,001 | indisponível |
| digits-mlp-int8 | referencia-kotlin | CPU_BASIC | 0,343 | 0,072 | 0,004 | 0,007 | 242601 | 108 | 1,74 | sim | 0,001 | indisponível |

## emulador sem aceleração de hardware: a36

Ambiente `EMULATOR`, sem condições registradas. Fonte: `reports/neural/instrumented/a36/neural-benchmark.json`.

| Modelo | Motor | Hardware efetivo | Carga (ms) | 1ª (ms) | P50 (ms) | P95 (ms) | Inferências/s | Pico de RAM (MB) | P95/P50 | Mesma saída sempre | Liberação (ms) | Consumo |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| digits-cnn-fp16 | litert-builtin | CPU_OPTIMIZED | 35,451 | 99,915 | 36,179 | 45,615 | 28 | 184 | 1,26 | sim | 3,897 | indisponível |
| digits-cnn-fp16 | litert-xnnpack | CPU_OPTIMIZED | 1107,613 | 54,198 | 40,616 | 60,192 | 25 | 185 | 1,48 | sim | 1,326 | indisponível |
| digits-cnn-fp16 | referencia-kotlin | CPU_BASIC | 46,703 | 78,977 | 69,261 | 96,745 | 14 | 185 | 1,40 | sim | 0,020 | indisponível |
| digits-cnn-fp32 | litert-builtin | CPU_OPTIMIZED | 12,875 | 49,522 | 36,614 | 51,639 | 27 | 184 | 1,41 | sim | 0,512 | indisponível |
| digits-cnn-fp32 | litert-xnnpack | CPU_OPTIMIZED | 1325,592 | 69,786 | 35,603 | 52,512 | 28 | 185 | 1,47 | sim | 1,040 | indisponível |
| digits-cnn-fp32 | referencia-kotlin | CPU_BASIC | 22,473 | 51,303 | 60,868 | 80,723 | 16 | 184 | 1,33 | sim | 0,023 | indisponível |
| digits-cnn-int4 | litert-builtin | CPU_OPTIMIZED | 23,538 | 40,333 | 13,317 | 23,554 | 75 | 184 | 1,77 | sim | 9,575 | indisponível |
| digits-cnn-int4 | litert-xnnpack | CPU_OPTIMIZED | 1199,127 | 8,567 | 11,626 | 23,742 | 86 | 188 | 2,04 | sim | 0,501 | indisponível |
| digits-cnn-int4 | referencia-kotlin | CPU_BASIC | 106,822 | 10,027 | 11,991 | 18,009 | 83 | 184 | 1,50 | sim | 0,012 | indisponível |
| digits-cnn-int8 | litert-builtin | CPU_OPTIMIZED | 17,377 | 52,771 | 14,187 | 29,911 | 70 | 186 | 2,11 | sim | 0,481 | indisponível |
| digits-cnn-int8 | litert-xnnpack | CPU_OPTIMIZED | 973,014 | 1,381 | 0,910 | 17,256 | 1099 | 184 | 18,96 | sim | 0,509 | indisponível |
| digits-cnn-int8 | referencia-kotlin | CPU_BASIC | 28,755 | 9,476 | 10,869 | 23,113 | 92 | 186 | 2,13 | sim | 0,013 | indisponível |
| digits-mlp-fp32 | litert-builtin | CPU_OPTIMIZED | 17,223 | 11,988 | 0,222 | 8,883 | 4504 | 184 | 40,01 | sim | 0,305 | indisponível |
| digits-mlp-fp32 | litert-xnnpack | CPU_OPTIMIZED | 1250,973 | 0,950 | 0,351 | 9,409 | 2846 | 184 | 26,78 | sim | 0,349 | indisponível |
| digits-mlp-fp32 | referencia-kotlin | CPU_BASIC | 1,300 | 0,573 | 0,315 | 9,484 | 3179 | 184 | 30,15 | sim | 0,010 | indisponível |
| digits-mlp-int8 | litert-builtin | CPU_OPTIMIZED | 12,296 | 0,519 | 0,058 | 0,158 | 17100 | 184 | 2,71 | sim | 0,324 | indisponível |
| digits-mlp-int8 | litert-xnnpack | CPU_OPTIMIZED | 668,518 | 0,569 | 0,053 | 0,174 | 18783 | 184 | 3,27 | sim | 0,364 | indisponível |
| digits-mlp-int8 | referencia-kotlin | CPU_BASIC | 1,416 | 0,646 | 0,097 | 0,261 | 10265 | 184 | 2,68 | sim | 0,011 | indisponível |

Antes e depois do XNNPACK, mesmo aparelho e mesma execução (P50):

| Modelo | Sem XNNPACK (ms) | Com XNNPACK (ms) | Razão |
|---|---|---|---|
| digits-cnn-fp16 | 36,179 | 40,616 | 0,89x |
| digits-cnn-fp32 | 36,614 | 35,603 | 1,03x |
| digits-cnn-int4 | 13,317 | 11,626 | 1,15x |
| digits-cnn-int8 | 14,187 | 0,910 | 15,59x |
| digits-mlp-fp32 | 0,222 | 0,351 | 0,63x |
| digits-mlp-int8 | 0,058 | 0,053 | 1,10x |

Ficou mais lento com XNNPACK em 2 de 6 modelos: digits-cnn-fp16, digits-mlp-fp32. A carga do `litert-xnnpack` inclui a leitura do log que comprova a delegação e não representa o custo do XNNPACK: no Android 16 emulado, a abertura em si levou de 19 a 44 ms pelas marcas do log. O custo real precisa ser medido em aparelho físico. Uma só execução, em ordem fixa, não prova ganho.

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

P50, P95, memória, temperatura e consumo em POCO físico (NE-022.4), ganho das rotinas ARM (NE-004.3) e do XNNPACK (NE-005.5), e execução em GPU e NPU (NE-006.4, NE-007.4, NE-008.3). Por ADB, o `neural-sample` minificado mede tempo e memória na CPU e na GPU. Ele ainda não mede consumo (a sonda existe em `AndroidProbes`, mas exige uma carga longa), não tem variante para NPU e não lê temperatura.
