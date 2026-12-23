# Medição

Nenhum número daqui descreve um POCO. Temperatura, energia e desempenho sustentado aguardam aparelho físico.

## Custo do próprio Thermal Control

Medido no computador de desenvolvimento (JVM), em 23/12/2026, com sinais simulados: `reports/thermal/benchmark/host.json`.

| Operação | Mediana | P95 | Quando ocorre |
|---|---|---|---|
| Ler os limites (`limits()`) | 0,15 µs | 0,18 µs | a cada pedido de trabalho |
| Reavaliar tudo (`refresh()`) | 6,2 µs | 16 µs | a cada evento ou amostra |

O valor não inclui a chamada ao serviço do Android, que só o aparelho mede. A frequência é limitada:

| Situação | Consultas à margem | Esperas ativas |
|---|---|---|
| Parado | nenhuma | nenhuma |
| Repouso, nível normal | nenhuma, só ouvinte | nenhuma |
| Trabalho leve | a cada 25 s; mais rápido com calor | uma |
| Trabalho pesado | a cada 15 s; 10 s com calor ou tendência de alta | uma |

O limite de 10 s vale para qualquer sequência de chamadas; o teste pede 1.000 reavaliações seguidas.

## Ferramenta

`ThermalBenchmark` mede latência, memória, simultaneidade, níveis vistos, primeiro e último quarto da carga (desempenho sustentado) e tempo de recuperação. Fora de aparelho físico, temperatura, margem e energia ficam vazias por construção.

## Roteiro físico

```bash
python3 tools/homologation/thermal_physical.py --seconds 900 --profile C   # aparelho fora da tomada, por Wi-Fi
```

O roteiro compila o commit atual, roda a carga, lê bateria e estado térmico pelo sistema a cada 10 s e grava `reports/thermal/physical/<aparelho>/summary.json`. Ele não aquece o aparelho por outro meio nem injeta temperatura. Se o aparelho não chegar à limitação, os critérios de previsão e recuperação ficam "não medido".

Para investigar um resultado, grave um rastro do Perfetto em paralelo:

```bash
adb shell perfetto -o /data/misc/perfetto-traces/termico.pftrace -t 60s sched freq thermal power
```

O Perfetto não foi executado: depende de aparelho.
