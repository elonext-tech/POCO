# Medição

Nenhum número daqui descreve um POCO. Consumo, autonomia e custo em aparelho aguardam homologação física.

## Custo do próprio Battery Intelligence

Medido no computador de desenvolvimento (JVM), em 24/12/2026, com sinais simulados: `reports/battery/benchmark/host.json`. O campo `sdk` vem da plataforma simulada, não de um Android.

| Operação | Amostras | Mediana | P95 | Quando ocorre |
|---|---|---|---|---|
| Ler os limites | 20.000 | 0,053 µs | 0,081 µs | a cada pedido |
| Reler e reavaliar tudo | 200 | 60 µs | 136 µs | por evento ou leitura agendada |
| Admissão sem o pilar | 20.000 | 0,27 µs | 1,0 µs | referência |
| Admissão com o pilar | 20.000 | 2,0 µs | 7,0 µs | a cada tarefa |
| Comando rápido | 20.000 | 0,078 µs | 0,083 µs | a cada comando |

O pilar acrescenta cerca de 1,7 µs por tarefa admitida. O comando rápido não relê a bateria.

## Emuladores

Emulação completa por software, com bateria simulada: serve para mostrar que a ferramenta funciona, não para desempenho. Os valores ficam em `reports/battery/instrumented/api*/custo.json`.

| Mediana | API 27 | API 30 | API 36 |
|---|---|---|---|
| Ler os limites | 7,4 µs | 0,93 µs | 6,3 µs |
| Reler e reavaliar tudo | 16 ms | 164 ms | 139 ms |
| Admissão sem o pilar | 102 µs | 41 µs | 88 µs |
| Admissão com o pilar | 670 µs | 1,0 ms | 1,7 ms |
| Comando rápido | 15 µs | 24 µs | 82 µs |

A releitura inclui várias chamadas ao sistema. Por isso, chame `start()` e `refresh()` fora da thread principal.

Nenhum emulador mede consumo: a corrente é simulada, e o pilar devolve o consumo vazio com o motivo `VIRTUAL_DEVICE`.

## Leitura da bateria

| Situação | Leituras |
|---|---|
| Sem atividade de IA, nível estável | nenhuma; só os avisos do Android |
| Atividade leve / pesada | a cada 60 s / 30 s |
| Carregando com o nível ainda reduzido | a cada 60 s, até normalizar |
| Fila esperando | a cada 5 min, ou no intervalo do nível se for maior |

Nenhuma leitura agendada segura o sono do aparelho.

## Roteiro físico

```bash
python3 tools/homologation/battery_physical.py --help
```

O roteiro recusa emulador, a não ser em ensaio, e grava em `reports/battery/physical/`. Os perfis só devem ser recalibrados com essas medições.
