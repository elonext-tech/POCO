AUDITORIA 3, PILAR 06, CONTROLE (BI-01 a 08, 10 a 13, 22). Código: 5178317.
**Escopo: APROVADO COM RESSALVAS.** D1 a D4 resolvidos no código, nenhum defeito médio ou grave encontrado, um achado novo baixo (G1).

**Método e limite**
- Não tenho terminal: não reexecutei nenhum teste. Li o código, os testes e os XML.
- Núcleo: 186 aprovados, 0 falhas, 0 pulados. Bate com a soma dos 18 XML (03:27:56 a 03:28:05 UTC, depois do commit das 03:26:54) e com 186 `@Test` no disco.
- Android: 60 aprovados, 0 falhas (XML de 03:27:18; 10 testes em 6 versões).
- Esses XML estão em /tmp/claude-0/s/699141695365/scratchpad/mine. Conferi ali só as linhas alteradas, não a cópia inteira. Os XML em battery-core/build são antigos (03:09, 1 falha) e não servem de evidência.

**Situação de D1 a D4**
- **D1 resolvido.** `heavy()` confere `maxHeavy` depois de `begin()`; a recusa fecha a atividade e o registro. O teste falha em 4f46c23.
- **D2 resolvido.** A espera da fila é o maior valor entre 5 min e `minWakeMs`. Avisos do carregador e as esperas mais curtas continuam valendo. O teste falha em 4f46c23 (12 leituras em uma hora).
- **D3 resolvido no caso relatado (100%).** Não reabre C4: sem recarga, `estimatedAt` não cai, e a queda só ocorre de ON_BATTERY para uma fase na tomada. O teste falha em 4f46c23. Resíduo em G1.
- **D4 resolvido, por leitura.** `submit` chama `pump()` após a devolução. Não achei laço: o trabalho devolvido segue bloqueado pelo mesmo motivo; parado ou encerrado, nada é solto.
  - **Correção ao relato:** a falha do teste "F1 e D4" em 4f46c23 não prova D4. O XML mostra `expected:<[x]> but was:<[]>`, a última asserção; `assertEquals(1, y)` já passava. Quem falhou lá foi F1. Pela leitura, com F1 corrigido e sem o `pump()`, `y` ficaria em 0 e o teste falharia, mas isso não foi executado. Para provar: retirar só o `pump()` de `submit` e rodar esse teste.
- **C3:** o teste com despachante imediato passa em 4f46c23, como esperado, pois C3 já estava corrigido lá. Não vi execução contra 37e60e0; a falha no código original não está demonstrada.

**Outras mudanças, sem defeito encontrado**
- Leitura com número antigo: a que prevalece foi pedida depois, portanto não é mais velha que o pedido descartado.
- `ledger.observe()`: a ordem é controlador e depois registro. O registro chama `read()` fora da própria trava, então não há trava cruzada. Leitura repetida não conta.
- `scheduler.changed()` no temporizador: roda fora das travas e só com fila.

**Achado novo**
- **G1, baixo (BI-10), BatteryController.kt:336 e 367.** A correção de D3 não conta recarga feita com o controlador parado.
  - Passos: perfil automático sem `capacityMah`; `start()` a 100% com contador errado (6000 mAh; real 4450) dá AMPLE; `stop()`; o aparelho recarrega e recalibra; `start()` a 100%. A fase anterior é UNKNOWN, `estimatedAt` segue 100, `100 <= 100` retorna e AMPLE permanece.
  - Mesmo efeito sem parar: quem só carrega até 80% precisa de 20 recargas para refazer a estimativa.
  - Efeito: atenção começa em 25% em vez de 35%, e nível baixo em 15% em vez de 20%, até uma recarga a 100% com o controlador ativo ou o fim do processo.
  - Sugestão: reduzir ou zerar `estimatedAt` também em `stop()`.

**Veredito por componente**
- Aprovados na parte de código e testes locais: BI-01, 02, 03, 04, 05, 06, 07, 08, 11, 12, 13 e 22.
- Aprovado com ressalva: BI-10 (G1).

**Pendências, não aprovadas por este parecer**
- Instrumentados com o APK final: em execução. Critério que dependa deles continua aberto.
- Bloqueados por falta de aparelho POCO: BI-02.4, 06.4, 07.4, 08.4 e 13.4.
- G1: corrigir, ou o responsável humano registrar o aceite.
- Este parecer não é homologação nem aprovação do proprietário; o pilar segue ANTICIPATED.
