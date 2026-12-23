# Medição

Nenhum número daqui descreve um POCO. PSS, latência, ciclos e encerramentos em aparelho aguardam homologação física.

## Custo do próprio Smart RAM

Medido no computador de desenvolvimento (JVM), em 23/12/2026, com sinais simulados. Arquivo gerado pela execução, com o commit: `reports/memory/benchmark/host.json`. O campo `sdk` vem da plataforma simulada, não de um Android.

| Operação | Amostras | Mediana | P95 | Quando ocorre |
|---|---|---|---|---|
| Ler os limites (`limits()`) | 20.000 | 0,31 µs | 0,59 µs | a cada pedido |
| Reservar e devolver | 20.000 | 1,2 µs | 2,6 µs | a cada tarefa com memória |
| Admissão de comando local | 20.000 | 0,73 µs | 1,2 µs | a cada comando |
| Reavaliar tudo (`refresh()`) | 200 | 88 µs | 416 µs | por evento ou leitura agendada |

A memória residente do processo de teste foi de 217.588 para 234.168 KB durante a medição. O valor inclui a própria JVM e as amostras; não separa o custo do Smart RAM.

## Efeito no Instant Response

2.000 comandos "Abre o WhatsApp." por caso, depois de 3.000 de aquecimento, no computador:

| Caso | Mediana |
|---|---|
| Sem Smart RAM | 79,1 µs |
| Com Smart RAM | 80,8 µs |
| Com Smart RAM em nível crítico | 66,9 µs |

O acréscimo foi de 1,7 µs. Os dois primeiros casos se alternam a cada comando. O caso crítico roda depois deles, com a JVM mais aquecida: ele mostra que o comando continua rápido, não que fica mais rápido. Nenhum comando carregou modelo nem reservou memória.

## Emuladores

Em emulação completa por software, com disputa de CPU. Os tempos servem só para mostrar que a ferramenta funciona. "Modelo" é um bloco de memória compartilhada, de 30 MB na API 27 e 32 MB na API 36, não uma inferência.

| Medida | API 27 | API 36 |
|---|---|---|
| Carga, mediana | 8,0 ms | 124 ms |
| Primeiro uso, mediana | 114 ms | 1.123 ms |
| Uso repetido, mediana | 5,4 ms | 9,5 ms |
| Descarga, mediana | 22 ms | 68 ms |
| PSS antes | 19.149 KB | 32.778 KB |
| PSS no pico | 50.089 KB | 65.522 KB |
| PSS depois de 10 ciclos | 19.080 KB | 33.102 KB |
| Reservas e recursos esquecidos | 0 | 0 |

A reavaliação completa levou 42 ms (API 27) e 95 ms (API 36) de mediana, dominada por chamadas ao sistema num emulador lento. Por isso, chame `start()`, `refresh()` e `measure()` fora da thread principal.

No Android 11 (API 30) emulado não há medição válida: a única execução teve 5 testes aprovados e 3 falhas, e o sistema do emulador caiu antes do fim (`reports/memory/instrumented/api30/tentativa-reprovada.txt`).

## Leitura da memória

| Situação | Leituras |
|---|---|
| Parado | nenhuma |
| Nível normal, sem reserva nem fila | nenhuma; só os avisos do Android |
| Com reserva, fila ou nível alto | agendada, com intervalo mínimo |

## Roteiro físico

```bash
python3 tools/homologation/memory_physical.py --help
```

O roteiro recusa emulador, mede PSS, heaps, ciclos e o tempo do primeiro uso e do uso repetido de um bloco de memória, não de inferência, e grava o resultado em `reports/memory/physical/`. Os perfis de RAM só devem ser recalibrados com essas medições.
