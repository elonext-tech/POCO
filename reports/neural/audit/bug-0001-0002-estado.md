# BUG-0001 e BUG-0002: estado em 23/12/2026

Escrito por quem coordenou a correção; não é auditoria. Código `6a20b40`.

**BUG-0001, aberto.** A devolução de vaga, o prazo e a troca para a CPU foram revistos, sem defeito. Dois defeitos sob falta de memória foram corrigidos, com teste que falha sem a correção: a thread de carga que não podia ser criada derrubava o pedido, e a falta de memória na carga não soltava as sessões ociosas.
Na API 36 emulada houve uma rodada fria aprovada (`reports/neural/instrumented/a36d-6a20b40/`), mas o orçamento saiu conservador, só com a CPU de referência, porque a memória física não foi lida a tempo. **Não vale como prova.** Suspeita, não reproduzida: `AndroidProviders.kt` lê `Debug.getMemoryInfo`, lento, na mesma etapa que lê a RAM. Próximo passo: separar as duas leituras e repetir três rodadas com o LiteRT no orçamento.

**BUG-0002, aberto.** A prova deixou de depender do log: vem do plano de execução do próprio Interpreter, que encolhe quando o XNNPACK assume nós. O método é do LiteRT, mas não é API pública. Sem prova, o estado é desconhecido; o resultado do modelo não muda.
Medido na API 36 emulada (`reports/neural/instrumented/a36d-5585f83/instrumentation.txt`, 11 de 11 testes): sem o XNNPACK o plano tem exatamente um nó por operador nos seis modelos; com ele, encolhe em todos (9 para 1, 21 para 1, 9 para 6, 9 para 2, 4 para 1, 4 para 2). A prova veio em 10 de 10 aberturas; na rodada fria, os seis modelos também a tiveram. Antes, a API 36 dava 0 de 144 execuções.
A primeira execução (`a36d-6a20b40/instrumentation-falha-do-teste.txt`) falhou em 1 de 11: o teste montava um grafo fictício de 1 operador. Foi corrigido o teste, não a prova.
Falta para encerrar: conferência independente e repetição nas APIs 27 e 30.
