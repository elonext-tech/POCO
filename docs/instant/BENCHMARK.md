# Desempenho do Instant Response

Gerado por `python3 tools/report/instant_benchmark.py`. Não edite à mão.

**Nada foi medido em aparelho POCO.** Os números vêm do emulador sem aceleração de hardware, muito mais lento que um celular, e só mostram a ordem de grandeza.

O tempo do reconhecimento de voz e o do aplicativo aberto ficam fora. O cache é apagado antes de cada pedido, para medir o caminho inteiro.

## Android API 27: emulador sem aceleração de hardware

Fonte: `reports/instant/instrumented/a27-38c3d81/summary.json`. Pacote minificado, SHA-256 `ad1871c1016113ca`.

| Etapa (ms) | Amostras | P50 | P95 | P99 | Máximo |
|---|---|---|---|---|---|
| Normalização | 280 | 1,050 | 8,959 | 19,665 | 23,847 |
| Reconhecimento | 280 | 6,334 | 31,733 | 62,206 | 73,029 |
| Resolução do aplicativo | 40 | 1,407 | 14,895 | 34,100 | 34,100 |
| Autorização | 280 | 0,010 | 0,026 | 0,073 | 11,886 |
| Despacho, até o Android aceitar | 240 | 18,225 | 135,963 | 171,891 | 212,378 |
| Espera pela prova do efeito | 120 | 1,893 | 6,906 | 13,913 | 16,168 |
| Resposta | 120 | 0,671 | 1,813 | 6,090 | 17,580 |
| Total do pedido | 280 | 31,948 | 152,136 | 185,521 | 228,656 |

- Primeiro pedido, com leitura do catálogo: 822,8 ms. Motor novo com as classes já carregadas: 455,3 ms.
- Pico de memória do processo de teste inteiro: 120 MB.
- Metas (reconhecimento P95 até 100 ms, despacho P95 até 300 ms) neste ambiente: atendidas. Medições com falha: 0.
- Comandos reais conferidos na tela do Android: 22 de 26.

## Tamanho

O mesmo aplicativo de teste, minificado com R8, tem 505 KB com o pilar e 379 KB sem ele.
O pilar acrescenta **126 KB**, para uma meta de 2.048 KB.

## O que falta

Tempos, memória e consumo em aparelhos C, M, X e F: `tools/homologation/instant_physical.py`.
