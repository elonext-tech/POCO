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

Em emulação completa por software. Os tempos servem só para mostrar que a ferramenta funciona. "Modelo" é um bloco de memória compartilhada, de 30 MB na API 27 e 32 MB nas outras, não uma inferência.

| Medida | API 27 | API 30 | API 36 |
|---|---|---|---|
| Carga, mediana | 4,7 ms | 64 ms | 88 ms |
| Primeiro uso, mediana | 117 ms | 731 ms | 941 ms |
| Uso repetido, mediana | 6,7 ms | 5,5 ms | 6,7 ms |
| Descarga, mediana | 31 ms | 46 ms | 44 ms |
| Reavaliação completa, mediana | 40 ms | 56 ms | 143 ms |
| PSS antes | 19.488 KB | 30.371 KB | 33.662 KB |
| PSS no pico | 50.248 KB | 63.211 KB | 66.334 KB |
| PSS depois de 10 ciclos | 18.710 KB | 29.154 KB | 33.530 KB |
| Reservas e recursos esquecidos | 0 | 0 | 0 |

A reavaliação completa é dominada por chamadas ao sistema num emulador lento. Por isso, chame `start()`, `refresh()` e `measure()` fora da thread principal.

A emulação por software é tão lenta que estoura prazos internos do Android durante o início:

- API 30: o sistema encerrava o processo de rede por falta de resposta e, por projeto, reiniciava inteiro. Ajuste: `anr_show_background=1`. Os 3 testes que falharam na primeira tentativa rodaram depois de um reinício do sistema. O registro dessa tentativa não foi guardado, então a ligação com a causa acima é provável, não provada. Os mesmos testes passaram duas vezes num sistema estável, a primeira sem mudança no código.
- API 36: o vigia do sistema reiniciava o Android antes de qualquer teste. Os registros guardados mostram três encerramentos. Ajuste: `ro.hw_timeout_multiplier=20`, o multiplicador de prazos do próprio Android, definido antes de o framework iniciar.

Os ajustes valem só para o emulador. Não mudam o aplicativo nem os limites dos testes. As duas tentativas reprovadas da API 30 estão guardadas em `reports/memory/instrumented/api30/`.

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
