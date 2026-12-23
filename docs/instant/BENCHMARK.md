# Desempenho do Instant Response

Gerado por `python3 tools/report/instant_benchmark.py`. Não edite à mão.

**Nada foi medido em aparelho POCO.** Os números vêm do emulador sem aceleração de hardware, muito mais lento que um celular, e só mostram a ordem de grandeza.

O tempo do reconhecimento de voz e o do aplicativo aberto ficam fora. O cache é apagado antes de cada pedido, para medir o caminho inteiro.

## O que falta

Tempos, memória e consumo em aparelhos C, M, X e F: `tools/homologation/instant_physical.py`.
