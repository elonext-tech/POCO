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

## emulador sem aceleração de hardware: a27

Ambiente `EMULATOR`, sem condições registradas. Fonte: `reports/neural/instrumented/a27/neural-benchmark.json`.

| Modelo | Motor | Hardware efetivo | Carga (ms) | 1ª (ms) | P50 (ms) | P95 (ms) | Inferências/s | Pico de RAM (MB) | P95/P50 | Mesma saída sempre | Liberação (ms) | Consumo |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| digits-cnn-fp16 | litert-builtin | CPU_OPTIMIZED | 14,967 | 19,805 | 14,870 | 21,640 | 67 | 105 | 1,46 | sim | 0,379 | indisponível |
| digits-cnn-fp16 | litert-xnnpack | CPU_OPTIMIZED | 162,201 | 17,407 | 14,171 | 32,960 | 71 | 105 | 2,33 | sim | 0,889 | indisponível |
| digits-cnn-fp16 | referencia-kotlin | CPU_BASIC | 231,185 | 32,215 | 18,991 | 27,232 | 53 | 106 | 1,43 | sim | 0,020 | indisponível |
| digits-cnn-fp32 | litert-builtin | CPU_OPTIMIZED | 10,814 | 23,682 | 14,411 | 22,638 | 69 | 105 | 1,57 | sim | 0,580 | indisponível |
| digits-cnn-fp32 | litert-xnnpack | CPU_OPTIMIZED | 322,008 | 39,992 | 15,843 | 25,002 | 63 | 106 | 1,58 | sim | 2,786 | indisponível |
| digits-cnn-fp32 | referencia-kotlin | CPU_BASIC | 28,097 | 508,672 | 41,528 | 197,051 | 24 | 105 | 4,75 | sim | 0,016 | indisponível |
| digits-cnn-int4 | litert-builtin | CPU_OPTIMIZED | 4,017 | 11,238 | 4,422 | 10,878 | 226 | 104 | 2,46 | sim | 0,716 | indisponível |
| digits-cnn-int4 | litert-xnnpack | CPU_OPTIMIZED | 171,685 | 4,304 | 3,220 | 10,027 | 311 | 107 | 3,11 | sim | 0,532 | indisponível |
| digits-cnn-int4 | referencia-kotlin | CPU_BASIC | 86,222 | 43,803 | 39,802 | 85,522 | 25 | 107 | 2,15 | sim | 0,032 | indisponível |
| digits-cnn-int8 | litert-builtin | CPU_OPTIMIZED | 4,668 | 6,602 | 2,182 | 7,081 | 458 | 106 | 3,25 | sim | 0,663 | indisponível |
| digits-cnn-int8 | litert-xnnpack | CPU_OPTIMIZED | 106,665 | 1,195 | 0,714 | 1,224 | 1401 | 106 | 1,71 | sim | 0,799 | indisponível |
| digits-cnn-int8 | referencia-kotlin | CPU_BASIC | 17,836 | 72,427 | 10,497 | 26,158 | 95 | 106 | 2,49 | sim | 0,024 | indisponível |
| digits-mlp-fp32 | litert-builtin | CPU_OPTIMIZED | 6,379 | 0,826 | 0,297 | 0,469 | 3372 | 105 | 1,58 | sim | 0,267 | indisponível |
| digits-mlp-fp32 | litert-xnnpack | CPU_OPTIMIZED | 143,135 | 0,815 | 0,353 | 0,689 | 2835 | 104 | 1,95 | sim | 0,367 | indisponível |
| digits-mlp-fp32 | referencia-kotlin | CPU_BASIC | 3,423 | 3,179 | 0,305 | 0,489 | 3281 | 105 | 1,61 | sim | 0,003 | indisponível |
| digits-mlp-int8 | litert-builtin | CPU_OPTIMIZED | 4,996 | 0,590 | 0,058 | 0,094 | 17296 | 105 | 1,63 | sim | 0,258 | indisponível |
| digits-mlp-int8 | litert-xnnpack | CPU_OPTIMIZED | 177,521 | 0,635 | 0,111 | 0,236 | 9007 | 105 | 2,13 | sim | 0,358 | indisponível |
| digits-mlp-int8 | referencia-kotlin | CPU_BASIC | 4,775 | 0,508 | 0,128 | 0,191 | 7807 | 105 | 1,49 | sim | 0,003 | indisponível |

Antes e depois do XNNPACK, mesmo aparelho e mesma execução (P50):

| Modelo | Sem XNNPACK (ms) | Com XNNPACK (ms) | Razão |
|---|---|---|---|
| digits-cnn-fp16 | 14,870 | 14,171 | 1,05x |
| digits-cnn-fp32 | 14,411 | 15,843 | 0,91x |
| digits-cnn-int4 | 4,422 | 3,220 | 1,37x |
| digits-cnn-int8 | 2,182 | 0,714 | 3,06x |
| digits-mlp-fp32 | 0,297 | 0,353 | 0,84x |
| digits-mlp-int8 | 0,058 | 0,111 | 0,52x |

Ficou mais lento com XNNPACK em 3 de 6 modelos: digits-cnn-fp32, digits-mlp-fp32, digits-mlp-int8. A carga do `litert-xnnpack` inclui a leitura do log que comprova a delegação e não representa o custo do XNNPACK: no Android 16 emulado, a abertura em si levou de 19 a 44 ms pelas marcas do log. O custo real precisa ser medido em aparelho físico. Cada ambiente tem uma só execução, em ordem fixa, e isso não prova ganho.

## emulador sem aceleração de hardware: a27-807f116

Ambiente `EMULATOR`, rodada=0. Fonte: `reports/neural/instrumented/a27-807f116/neural-benchmark.json`.

| Modelo | Motor | Hardware efetivo | Carga (ms) | 1ª (ms) | P50 (ms) | P95 (ms) | Inferências/s | Pico de RAM (MB) | P95/P50 | Mesma saída sempre | Liberação (ms) | Consumo |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| digits-cnn-fp16 | litert-builtin | CPU_OPTIMIZED | 6,907 | 19,045 | 15,838 | 20,162 | 63 | 106 | 1,27 | sim | 0,355 | indisponível |
| digits-cnn-fp16 | litert-xnnpack | CPU_OPTIMIZED | 118,598 | 16,640 | 15,695 | 20,109 | 64 | 106 | 1,28 | sim | 0,711 | indisponível |
| digits-cnn-fp16 | referencia-basica | CPU_BASIC | 10,963 | 18,565 | 18,420 | 21,517 | 54 | 107 | 1,17 | sim | 0,006 | indisponível |
| digits-cnn-fp16 | referencia-kotlin | CPU_BASIC | 7,578 | 22,907 | 20,392 | 49,423 | 49 | 106 | 2,42 | sim | 0,006 | indisponível |
| digits-cnn-fp32 | litert-builtin | CPU_OPTIMIZED | 7,236 | 32,000 | 16,632 | 22,197 | 60 | 107 | 1,33 | sim | 0,487 | indisponível |
| digits-cnn-fp32 | litert-xnnpack | CPU_OPTIMIZED | 116,445 | 18,475 | 17,167 | 23,960 | 58 | 106 | 1,40 | sim | 5,081 | indisponível |
| digits-cnn-fp32 | referencia-basica | CPU_BASIC | 7,367 | 26,248 | 23,302 | 47,565 | 43 | 107 | 2,04 | sim | 0,005 | indisponível |
| digits-cnn-fp32 | referencia-kotlin | CPU_BASIC | 3,428 | 24,441 | 20,839 | 46,599 | 48 | 106 | 2,24 | sim | 0,034 | indisponível |
| digits-cnn-int4 | litert-builtin | CPU_OPTIMIZED | 3,981 | 8,243 | 3,520 | 15,449 | 284 | 108 | 4,39 | sim | 0,563 | indisponível |
| digits-cnn-int4 | litert-xnnpack | CPU_OPTIMIZED | 117,214 | 4,228 | 3,443 | 5,292 | 290 | 107 | 1,54 | sim | 0,499 | indisponível |
| digits-cnn-int4 | referencia-basica | CPU_BASIC | 10,662 | 8,046 | 4,661 | 6,748 | 215 | 108 | 1,45 | sim | 0,005 | indisponível |
| digits-cnn-int4 | referencia-kotlin | CPU_BASIC | 4,243 | 5,139 | 4,572 | 6,631 | 219 | 107 | 1,45 | sim | 0,004 | indisponível |
| digits-cnn-int8 | litert-builtin | CPU_OPTIMIZED | 4,374 | 13,340 | 2,237 | 3,633 | 447 | 107 | 1,62 | sim | 0,825 | indisponível |
| digits-cnn-int8 | litert-xnnpack | CPU_OPTIMIZED | 159,310 | 1,220 | 0,838 | 1,243 | 1193 | 107 | 1,48 | sim | 0,513 | indisponível |
| digits-cnn-int8 | referencia-basica | CPU_BASIC | 3,054 | 2,999 | 2,526 | 3,850 | 396 | 107 | 1,52 | sim | 0,006 | indisponível |
| digits-cnn-int8 | referencia-kotlin | CPU_BASIC | 2,106 | 6,422 | 2,426 | 15,871 | 412 | 107 | 6,54 | sim | 0,006 | indisponível |
| digits-mlp-fp32 | litert-builtin | CPU_OPTIMIZED | 2,623 | 0,712 | 0,302 | 0,363 | 3314 | 106 | 1,20 | sim | 0,212 | indisponível |
| digits-mlp-fp32 | litert-xnnpack | CPU_OPTIMIZED | 110,204 | 0,734 | 0,364 | 0,643 | 2749 | 106 | 1,77 | sim | 0,327 | indisponível |
| digits-mlp-fp32 | referencia-basica | CPU_BASIC | 2,044 | 0,907 | 0,329 | 0,612 | 3042 | 106 | 1,86 | sim | 0,005 | indisponível |
| digits-mlp-fp32 | referencia-kotlin | CPU_BASIC | 0,955 | 0,528 | 0,330 | 0,468 | 3035 | 106 | 1,42 | sim | 0,005 | indisponível |
| digits-mlp-int8 | litert-builtin | CPU_OPTIMIZED | 5,641 | 0,552 | 0,071 | 0,100 | 14058 | 107 | 1,40 | sim | 0,260 | indisponível |
| digits-mlp-int8 | litert-xnnpack | CPU_OPTIMIZED | 113,285 | 0,390 | 0,056 | 0,081 | 17872 | 106 | 1,45 | sim | 0,332 | indisponível |
| digits-mlp-int8 | referencia-basica | CPU_BASIC | 0,678 | 0,273 | 0,093 | 0,139 | 10762 | 107 | 1,50 | sim | 0,005 | indisponível |
| digits-mlp-int8 | referencia-kotlin | CPU_BASIC | 0,975 | 0,362 | 0,093 | 0,129 | 10771 | 107 | 1,39 | sim | 0,005 | indisponível |

Antes e depois do XNNPACK, mesmo aparelho e mesma execução (P50):

| Modelo | Sem XNNPACK (ms) | Com XNNPACK (ms) | Razão |
|---|---|---|---|
| digits-cnn-fp16 | 15,838 | 15,695 | 1,01x |
| digits-cnn-fp32 | 16,632 | 17,167 | 0,97x |
| digits-cnn-int4 | 3,520 | 3,443 | 1,02x |
| digits-cnn-int8 | 2,237 | 0,838 | 2,67x |
| digits-mlp-fp32 | 0,302 | 0,364 | 0,83x |
| digits-mlp-int8 | 0,071 | 0,056 | 1,27x |

Ficou mais lento com XNNPACK em 2 de 6 modelos: digits-cnn-fp32, digits-mlp-fp32. A carga do `litert-xnnpack` inclui a leitura do log que comprova a delegação e não representa o custo do XNNPACK: no Android 16 emulado, a abertura em si levou de 19 a 44 ms pelas marcas do log. O custo real precisa ser medido em aparelho físico. Cada ambiente tem uma só execução, em ordem fixa, e isso não prova ganho.

## emulador sem aceleração de hardware: a30

Ambiente `EMULATOR`, sem condições registradas. Fonte: `reports/neural/instrumented/a30/neural-benchmark.json`.

| Modelo | Motor | Hardware efetivo | Carga (ms) | 1ª (ms) | P50 (ms) | P95 (ms) | Inferências/s | Pico de RAM (MB) | P95/P50 | Mesma saída sempre | Liberação (ms) | Consumo |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| digits-cnn-fp16 | litert-builtin | CPU_OPTIMIZED | 14,759 | 64,493 | 15,771 | 23,071 | 63 | 155 | 1,46 | sim | 1,193 | indisponível |
| digits-cnn-fp16 | litert-xnnpack | CPU_OPTIMIZED | 263,713 | 18,543 | 15,022 | 21,913 | 67 | 154 | 1,46 | sim | 0,861 | indisponível |
| digits-cnn-fp16 | referencia-kotlin | CPU_BASIC | 14,671 | 19,181 | 20,082 | 42,804 | 50 | 155 | 2,13 | sim | 0,024 | indisponível |
| digits-cnn-fp32 | litert-builtin | CPU_OPTIMIZED | 17,680 | 90,456 | 27,511 | 67,124 | 36 | 154 | 2,44 | sim | 0,540 | indisponível |
| digits-cnn-fp32 | litert-xnnpack | CPU_OPTIMIZED | 303,138 | 23,664 | 17,538 | 32,805 | 57 | 155 | 1,87 | sim | 11,511 | indisponível |
| digits-cnn-fp32 | referencia-kotlin | CPU_BASIC | 8,119 | 56,396 | 40,121 | 58,033 | 25 | 155 | 1,45 | sim | 0,030 | indisponível |
| digits-cnn-int4 | litert-builtin | CPU_OPTIMIZED | 20,207 | 31,310 | 16,138 | 52,865 | 62 | 153 | 3,28 | sim | 2,657 | indisponível |
| digits-cnn-int4 | litert-xnnpack | CPU_OPTIMIZED | 271,943 | 8,830 | 4,161 | 7,028 | 240 | 153 | 1,69 | sim | 0,799 | indisponível |
| digits-cnn-int4 | referencia-kotlin | CPU_BASIC | 11,345 | 4,899 | 8,841 | 19,077 | 113 | 153 | 2,16 | sim | 0,022 | indisponível |
| digits-cnn-int8 | litert-builtin | CPU_OPTIMIZED | 7,815 | 9,003 | 2,619 | 4,046 | 382 | 153 | 1,54 | sim | 0,439 | indisponível |
| digits-cnn-int8 | litert-xnnpack | CPU_OPTIMIZED | 471,375 | 3,845 | 1,599 | 2,509 | 625 | 155 | 1,57 | sim | 0,710 | indisponível |
| digits-cnn-int8 | referencia-kotlin | CPU_BASIC | 54,483 | 11,654 | 2,840 | 5,637 | 352 | 153 | 1,98 | sim | 0,017 | indisponível |
| digits-mlp-fp32 | litert-builtin | CPU_OPTIMIZED | 11,872 | 1,842 | 0,664 | 2,098 | 1506 | 153 | 3,16 | sim | 0,369 | indisponível |
| digits-mlp-fp32 | litert-xnnpack | CPU_OPTIMIZED | 358,203 | 1,286 | 0,775 | 2,006 | 1291 | 153 | 2,59 | sim | 1,570 | indisponível |
| digits-mlp-fp32 | referencia-kotlin | CPU_BASIC | 3,252 | 0,839 | 0,727 | 2,113 | 1376 | 153 | 2,91 | sim | 0,021 | indisponível |
| digits-mlp-int8 | litert-builtin | CPU_OPTIMIZED | 11,538 | 1,991 | 0,251 | 1,241 | 3981 | 154 | 4,94 | sim | 0,457 | indisponível |
| digits-mlp-int8 | litert-xnnpack | CPU_OPTIMIZED | 385,464 | 1,004 | 0,280 | 1,084 | 3567 | 154 | 3,87 | sim | 1,106 | indisponível |
| digits-mlp-int8 | referencia-kotlin | CPU_BASIC | 6,210 | 0,799 | 0,350 | 1,592 | 2855 | 154 | 4,55 | sim | 0,017 | indisponível |

Antes e depois do XNNPACK, mesmo aparelho e mesma execução (P50):

| Modelo | Sem XNNPACK (ms) | Com XNNPACK (ms) | Razão |
|---|---|---|---|
| digits-cnn-fp16 | 15,771 | 15,022 | 1,05x |
| digits-cnn-fp32 | 27,511 | 17,538 | 1,57x |
| digits-cnn-int4 | 16,138 | 4,161 | 3,88x |
| digits-cnn-int8 | 2,619 | 1,599 | 1,64x |
| digits-mlp-fp32 | 0,664 | 0,775 | 0,86x |
| digits-mlp-int8 | 0,251 | 0,280 | 0,90x |

Ficou mais lento com XNNPACK em 2 de 6 modelos: digits-mlp-fp32, digits-mlp-int8. A carga do `litert-xnnpack` inclui a leitura do log que comprova a delegação e não representa o custo do XNNPACK: no Android 16 emulado, a abertura em si levou de 19 a 44 ms pelas marcas do log. O custo real precisa ser medido em aparelho físico. Cada ambiente tem uma só execução, em ordem fixa, e isso não prova ganho.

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

Ficou mais lento com XNNPACK em 2 de 6 modelos: digits-cnn-fp16, digits-mlp-fp32. A carga do `litert-xnnpack` inclui a leitura do log que comprova a delegação e não representa o custo do XNNPACK: no Android 16 emulado, a abertura em si levou de 19 a 44 ms pelas marcas do log. O custo real precisa ser medido em aparelho físico. Cada ambiente tem uma só execução, em ordem fixa, e isso não prova ganho.

## emulador sem aceleração de hardware: a36-807f116

Ambiente `EMULATOR`, rodada=0. Fonte: `reports/neural/instrumented/a36-807f116/neural-benchmark.json`.

| Modelo | Motor | Hardware efetivo | Carga (ms) | 1ª (ms) | P50 (ms) | P95 (ms) | Inferências/s | Pico de RAM (MB) | P95/P50 | Mesma saída sempre | Liberação (ms) | Consumo |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| digits-cnn-fp16 | litert-builtin | CPU_OPTIMIZED | 5,569 | 27,822 | 19,064 | 28,865 | 52 | 166 | 1,51 | sim | 0,666 | indisponível |
| digits-cnn-fp16 | litert-xnnpack | CPU_OPTIMIZED | 647,247 | 31,672 | 18,628 | 31,336 | 54 | 165 | 1,68 | sim | 0,662 | indisponível |
| digits-cnn-fp16 | referencia-basica | CPU_BASIC | 9,873 | 31,622 | 23,505 | 31,147 | 43 | 166 | 1,33 | sim | 0,006 | indisponível |
| digits-cnn-fp16 | referencia-kotlin | CPU_BASIC | 6,659 | 27,078 | 24,076 | 57,099 | 42 | 166 | 2,37 | sim | 0,005 | indisponível |
| digits-cnn-fp32 | litert-builtin | CPU_OPTIMIZED | 5,452 | 36,806 | 22,609 | 54,496 | 44 | 165 | 2,41 | sim | 0,567 | indisponível |
| digits-cnn-fp32 | litert-xnnpack | CPU_OPTIMIZED | 502,812 | 17,314 | 27,824 | 78,531 | 36 | 167 | 2,82 | sim | 1,141 | indisponível |
| digits-cnn-fp32 | referencia-basica | CPU_BASIC | 5,295 | 25,864 | 23,281 | 28,947 | 43 | 165 | 1,24 | sim | 0,004 | indisponível |
| digits-cnn-fp32 | referencia-kotlin | CPU_BASIC | 4,491 | 28,162 | 33,187 | 46,068 | 30 | 164 | 1,39 | sim | 0,004 | indisponível |
| digits-cnn-int4 | litert-builtin | CPU_OPTIMIZED | 5,762 | 25,222 | 4,156 | 8,705 | 241 | 163 | 2,09 | sim | 1,037 | indisponível |
| digits-cnn-int4 | litert-xnnpack | CPU_OPTIMIZED | 436,174 | 6,800 | 4,054 | 7,665 | 247 | 163 | 1,89 | sim | 0,952 | indisponível |
| digits-cnn-int4 | referencia-basica | CPU_BASIC | 9,707 | 7,009 | 5,011 | 9,732 | 200 | 164 | 1,94 | sim | 0,004 | indisponível |
| digits-cnn-int4 | referencia-kotlin | CPU_BASIC | 11,971 | 11,886 | 8,676 | 17,084 | 115 | 163 | 1,97 | sim | 0,004 | indisponível |
| digits-cnn-int8 | litert-builtin | CPU_OPTIMIZED | 5,861 | 8,303 | 2,512 | 5,432 | 398 | 166 | 2,16 | sim | 0,370 | indisponível |
| digits-cnn-int8 | litert-xnnpack | CPU_OPTIMIZED | 397,383 | 2,647 | 0,925 | 4,127 | 1081 | 166 | 4,46 | sim | 0,509 | indisponível |
| digits-cnn-int8 | referencia-basica | CPU_BASIC | 7,212 | 2,617 | 2,793 | 7,168 | 358 | 166 | 2,57 | sim | 0,005 | indisponível |
| digits-cnn-int8 | referencia-kotlin | CPU_BASIC | 4,848 | 4,035 | 2,618 | 5,434 | 382 | 166 | 2,08 | sim | 0,004 | indisponível |
| digits-mlp-fp32 | litert-builtin | CPU_OPTIMIZED | 2,981 | 0,695 | 0,312 | 1,310 | 3204 | 164 | 4,20 | sim | 0,223 | indisponível |
| digits-mlp-fp32 | litert-xnnpack | CPU_OPTIMIZED | 319,431 | 1,084 | 0,368 | 1,464 | 2719 | 164 | 3,98 | sim | 0,299 | indisponível |
| digits-mlp-fp32 | referencia-basica | CPU_BASIC | 0,848 | 0,560 | 0,344 | 1,750 | 2910 | 164 | 5,09 | sim | 0,003 | indisponível |
| digits-mlp-fp32 | referencia-kotlin | CPU_BASIC | 0,886 | 0,652 | 0,341 | 0,761 | 2934 | 164 | 2,23 | sim | 0,004 | indisponível |
| digits-mlp-int8 | litert-builtin | CPU_OPTIMIZED | 3,856 | 0,367 | 0,063 | 0,209 | 15796 | 163 | 3,30 | sim | 0,231 | indisponível |
| digits-mlp-int8 | litert-xnnpack | CPU_OPTIMIZED | 322,481 | 0,403 | 0,056 | 0,213 | 17933 | 163 | 3,82 | sim | 0,310 | indisponível |
| digits-mlp-int8 | referencia-basica | CPU_BASIC | 0,780 | 0,246 | 0,094 | 0,233 | 10635 | 163 | 2,48 | sim | 0,004 | indisponível |
| digits-mlp-int8 | referencia-kotlin | CPU_BASIC | 1,217 | 0,298 | 0,079 | 0,192 | 12704 | 163 | 2,44 | sim | 0,004 | indisponível |

Antes e depois do XNNPACK, mesmo aparelho e mesma execução (P50):

| Modelo | Sem XNNPACK (ms) | Com XNNPACK (ms) | Razão |
|---|---|---|---|
| digits-cnn-fp16 | 19,064 | 18,628 | 1,02x |
| digits-cnn-fp32 | 22,609 | 27,824 | 0,81x |
| digits-cnn-int4 | 4,156 | 4,054 | 1,03x |
| digits-cnn-int8 | 2,512 | 0,925 | 2,71x |
| digits-mlp-fp32 | 0,312 | 0,368 | 0,85x |
| digits-mlp-int8 | 0,063 | 0,056 | 1,14x |

Ficou mais lento com XNNPACK em 2 de 6 modelos: digits-cnn-fp32, digits-mlp-fp32. A carga do `litert-xnnpack` inclui a leitura do log que comprova a delegação e não representa o custo do XNNPACK: no Android 16 emulado, a abertura em si levou de 19 a 44 ms pelas marcas do log. O custo real precisa ser medido em aparelho físico. Cada ambiente tem uma só execução, em ordem fixa, e isso não prova ganho.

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

P50, P95, memória, temperatura e consumo em POCO físico (NE-022.4), ganho das rotinas ARM (NE-004.3) e do XNNPACK (NE-005.5), e execução em GPU e NPU (NE-006.4, NE-007.4, NE-008.3). As ferramentas estão prontas: `tools/homologation/neural_physical.py` mede tempo, memória, temperatura e consumo na CPU, na GPU e nas NPUs Qualcomm e MediaTek. Falta o aparelho; na NPU Qualcomm, também a decisão do proprietário sobre a licença do runtime QNN.
