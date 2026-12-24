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

Diagnóstico completo: 2.704, 2.858, 2.568 ms, variação 10.8%. OpenGL ES OPERATION_VERIFIED, Vulkan UNAVAILABLE.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 18.254, 18.172, 18.132 | 0.7% | 21.638, 21.607, 24.238 | 12.2% |
| dot-i8/CPU_OPTIMIZED | 16.647, 16.862, 16.674 | 1.3% | 21.174, 23.423, 22.081 | 10.2% |
| snapshot em memória | 369, 511, 388 | 36.6% | 405, 547, 409 | 34.7% |
| referência Kotlin | 18.133, 18.264, 18.661 | 2.9% | 22.867, 22.410, 23.548 | 5.0% |

Reproduzível: sim. Limite de 30% na mediana das operações a partir de 10 µs, com o aplicativo compilado antes.

### API 30 (EMULATOR, `reports/emulator/sample-api30.json`)

Diagnóstico completo: 5.982, 6.106, 5.396 ms, variação 11.9%. OpenGL ES OPERATION_VERIFIED, Vulkan OPERATION_VERIFIED.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 18.534, 17.987, 18.494 | 3.0% | 21.766, 22.018, 23.169 | 6.4% |
| dot-i8/CPU_OPTIMIZED | 16.405, 16.614, 17.767 | 8.2% | 20.676, 21.384, 23.171 | 11.7% |
| snapshot em memória | 219, 220, 250 | 14.1% | 240, 260, 273 | 12.7% |
| referência Kotlin | 17.924, 17.932, 17.995 | 0.4% | 20.761, 21.392, 21.787 | 4.8% |

Reproduzível: sim. Limite de 30% na mediana das operações a partir de 10 µs, com o aplicativo compilado antes.

### API 36 (EMULATOR, `reports/emulator/sample-api36-atd.json`)

Diagnóstico completo: 7.130, 6.160, 5.641 ms, variação 24.2%. OpenGL ES OPERATION_VERIFIED, Vulkan OPERATION_VERIFIED.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 17.949, 16.446, 17.899 | 8.4% | 22.475, 22.197, 21.912 | 2.5% |
| dot-i8/CPU_OPTIMIZED | 15.619, 15.433, 14.132 | 9.6% | 28.068, 30.891, 17.923 | 46.2% |
| snapshot em memória | 251, 225, 245 | 10.6% | 261, 255, 263 | 3.1% |
| referência Kotlin | 215, 183, 187 | 17.1% | 234, 190, 193 | 22.8% |

Reproduzível: sim. Limite de 30% na mediana das operações a partir de 10 µs, com o aplicativo compilado antes.

### API 36 (EMULATOR, `reports/emulator/sample-api36.json`)

Diagnóstico completo: 10.844, 8.550, 9.272 ms, variação 24.7%. OpenGL ES OPERATION_VERIFIED, Vulkan OPERATION_VERIFIED.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 230.760, 290.451, 290.694 | 20.6% | 4.873.044, 7.072.726, 5.487.965 | 40.1% |
| dot-i8/CPU_OPTIMIZED | 17.209, 16.995, 15.071 | 12.6% | 26.420, 23.758, 20.218 | 26.1% |
| snapshot em memória | 1.093, 1.062, 1.014 | 7.4% | 1.161, 2.275, 1.227 | 90.8% |
| referência Kotlin | 16.938, 290.910, 278.429 | 98.4% | 22.540, 7.105.984, 4.694.872 | 150.9% |

Medida antes da compilação prévia: a mesma função saiu ora interpretada, ora compilada. Não vale como prova de repetição.

### API 37 (EMULATOR, `reports/emulator/sample-api37.json`)

Diagnóstico completo: 8.872, 8.063, 7.397 ms, variação 18.3%. OpenGL ES OPERATION_VERIFIED, Vulkan UNAVAILABLE.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 21.226, 438.923, 21.296 | 1961.4% | 331.962, 8.414.801, 1.883.982 | 429.0% |
| dot-i8/CPU_OPTIMIZED | 17.807, 20.050, 18.684 | 12.0% | 25.660, 27.270, 48.076 | 82.2% |
| snapshot em memória | 2.433, 2.549, 1.384 | 47.9% | 3.372, 3.515, 3.016 | 14.8% |
| referência Kotlin | 17.929, 444.483, 17.620 | 2380.9% | 27.952, 8.724.496, 28.962 | 30027.4% |

Medida antes da compilação prévia: a mesma função saiu ora interpretada, ora compilada. Não vale como prova de repetição.

O P95 varia mais que a mediana: o emulador divide 4 núcleos com o restante da máquina.

## Limites conferidos por teste

- `initialize` não aciona drivers e lê cada fonte uma única vez.
- Estado do sistema por eventos, sem consulta periódica.
- Medição limitada em repetições e tempo; resultado de emulador nunca é marcado como POCO.

## Para medir no POCO X8 Pro

```bash
python3 tools/homologation/physical.py
```

Procedimento em `docs/PHYSICAL_HOMOLOGATION.md`.
