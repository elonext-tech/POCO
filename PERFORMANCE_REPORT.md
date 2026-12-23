# Relatório de desempenho

> Gerado por `tools/report/results.py`. Não edite à mão.

**Não há medição em POCO físico.** Os tempos abaixo vêm de emulador x86_64 sem aceleração de hardware e servem apenas para mostrar que o método funciona e varia pouco ou muito. Não representam nenhum aparelho.

## Tamanho

- AAR: 147.773 B.
- Aplicativo de diagnóstico minificado, com x86_64 para emulador: 437.326 B.
- arm64-v8a: 43208 B (42.2 KiB)
- armeabi-v7a: 27724 B (27.1 KiB)

## Emulador: três processos novos por versão

Variação = (máximo - mínimo) / mediana entre as três execuções.

### API 36 (EMULATOR, `reports/emulator/sample-api36.json`)

Diagnóstico completo: 6.170, 6.066, 7.733 ms, variação 27.0%. OpenGL ES OPERATION_VERIFIED, Vulkan OPERATION_VERIFIED.

| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |
|---|---|---|---|---|
| dot-i8/CPU_BASIC | 18.289, 16.759, 32.392 | 85.5% | 313.417, 316.053, 5.903.514 | 1768.7% |
| dot-i8/CPU_OPTIMIZED | 17.272, 21.207, 18.992 | 20.7% | 26.779, 33.623, 24.631 | 33.6% |
| snapshot em memória | 1.121, 949, 1.159 | 18.7% | 1.176, 1.056, 1.249 | 16.4% |
| referência Kotlin | 18.265, 18.672, 19.516 | 6.7% | 22.106, 30.036, 25.327 | 31.3% |

Variações altas, sobretudo no P95, são esperadas aqui: o emulador divide 4 núcleos com o restante da máquina.

## Limites conferidos por teste

- `initialize` não aciona drivers e lê cada fonte uma única vez.
- Estado do sistema por eventos, sem consulta periódica.
- Medição limitada em repetições e tempo; resultado de emulador nunca é marcado como POCO.

## Para medir no POCO X8 Pro

```bash
scripts/instrument.sh <serial> reports/physical/instrumented.txt
```

```bash
scripts/repeat_sample.sh <serial> sample/build/outputs/apk/minified/sample-minified.apk reports/physical/x8pro.json 5
```
