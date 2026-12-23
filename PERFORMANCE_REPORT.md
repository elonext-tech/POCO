# Relatório de desempenho

> Gerado por `tools/report/results.py`. Não edite à mão.

**Não há medição em POCO físico.** Os tempos abaixo vêm de emulador x86_64 sem aceleração de hardware e servem apenas para mostrar que o método funciona e varia pouco ou muito. Não representam nenhum aparelho.

## Tamanho

- AAR: 148.499 B.
- Aplicativo de diagnóstico minificado, com x86_64 para emulador: 408.104 B.
- arm64-v8a: 43504 B (42.5 KiB)
- armeabi-v7a: 27972 B (27.3 KiB)

## Emulador: três processos novos por versão

Variação = (máximo - mínimo) / mediana entre as três execuções.

### API 27 (EMULATOR, `reports/emulator/sample-api27.json`)

Diagnóstico completo: 6.357, 5.406, 5.428 ms, variação 17.5%. OpenGL ES OPERATION_VERIFIED, Vulkan UNAVAILABLE.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 1.172.605, 639.027, 637.220 | 83.8% | 16.944.283, 6.741.575, 5.111.776 | 175.5% |
| dot-i8/CPU_OPTIMIZED | 53.946, 30.412, 34.127 | 69.0% | 98.877, 52.482, 52.283 | 88.8% |
| snapshot em memória | 15.031, 10.466, 9.354 | 54.2% | 23.053, 18.296, 15.333 | 42.2% |
| referência Kotlin | 665.213, 625.310, 625.816 | 6.4% | 8.538.184, 6.325.246, 5.126.905 | 53.9% |

### API 30 (EMULATOR, `reports/emulator/sample-api30.json`)

Diagnóstico completo: 7.480, 7.882, 6.925 ms, variação 12.8%. OpenGL ES OPERATION_VERIFIED, Vulkan DRIVER_FAILURE.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 33.796, 34.692, 34.683 | 2.6% | 57.674, 53.252, 82.074 | 50.0% |
| dot-i8/CPU_OPTIMIZED | 17.276, 18.042, 17.402 | 4.4% | 26.735, 26.055, 36.283 | 38.3% |
| snapshot em memória | 2.781, 1.462, 1.460 | 90.4% | 3.459, 1.534, 1.910 | 100.8% |
| referência Kotlin | 17.770, 17.151, 17.831 | 3.8% | 21.433, 40.755, 31.524 | 61.3% |

### API 36 (EMULATOR, `reports/emulator/sample-api36-atd.json`)

Diagnóstico completo: 8.604, 9.955, 7.439 ms, variação 29.2%. OpenGL ES OPERATION_VERIFIED, Vulkan OPERATION_VERIFIED.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 293.150, 290.436, 291.254 | 0.9% | 4.883.178, 5.424.759, 4.913.776 | 11.0% |
| dot-i8/CPU_OPTIMIZED | 13.487, 16.673, 17.038 | 21.3% | 22.034, 29.112, 22.451 | 31.5% |
| snapshot em memória | 841, 943, 997 | 16.5% | 1.327, 1.009, 1.080 | 29.4% |
| referência Kotlin | 289.668, 16.723, 290.954 | 94.7% | 6.161.185, 21.140, 8.884.220 | 143.9% |

### API 36 (EMULATOR, `reports/emulator/sample-api36.json`)

Diagnóstico completo: 10.844, 8.550, 9.272 ms, variação 24.7%. OpenGL ES OPERATION_VERIFIED, Vulkan OPERATION_VERIFIED.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 230.760, 290.451, 290.694 | 20.6% | 4.873.044, 7.072.726, 5.487.965 | 40.1% |
| dot-i8/CPU_OPTIMIZED | 17.209, 16.995, 15.071 | 12.6% | 26.420, 23.758, 20.218 | 26.1% |
| snapshot em memória | 1.093, 1.062, 1.014 | 7.4% | 1.161, 2.275, 1.227 | 90.8% |
| referência Kotlin | 16.938, 290.910, 278.429 | 98.4% | 22.540, 7.105.984, 4.694.872 | 150.9% |

### API 37 (EMULATOR, `reports/emulator/sample-api37.json`)

Diagnóstico completo: 8.872, 8.063, 7.397 ms, variação 18.3%. OpenGL ES OPERATION_VERIFIED, Vulkan UNAVAILABLE.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 21.226, 438.923, 21.296 | 1961.4% | 331.962, 8.414.801, 1.883.982 | 429.0% |
| dot-i8/CPU_OPTIMIZED | 17.807, 20.050, 18.684 | 12.0% | 25.660, 27.270, 48.076 | 82.2% |
| snapshot em memória | 2.433, 2.549, 1.384 | 47.9% | 3.372, 3.515, 3.016 | 14.8% |
| referência Kotlin | 17.929, 444.483, 17.620 | 2380.9% | 27.952, 8.724.496, 28.962 | 30027.4% |

Variações altas, sobretudo no P95, são esperadas aqui: o emulador divide 4 núcleos com o restante da máquina.

## Limites conferidos por teste

- `initialize` não aciona drivers e lê cada fonte uma única vez.
- Estado do sistema por eventos, sem consulta periódica.
- Medição limitada em repetições e tempo; resultado de emulador nunca é marcado como POCO.

## Para medir no POCO X8 Pro

```bash
python3 tools/homologation/physical.py
```

Procedimento em `docs/PHYSICAL_HOMOLOGATION.md`.
