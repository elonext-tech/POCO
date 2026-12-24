CONFERÊNCIA FINAL, PILAR 06, CONTROLE. Código: 22c9ffe. Por leitura de código e XML; não reexecutei testes.

**G1: resolvido.** `stop()` zera `estimatedAt` dentro da trava, e a leitura seguinte refaz a estimativa. O XML da cópia `old` mostra o teste falhando antes (`Actual: AMPLE`); em 22c9ffe ele passa.
**D4: provado isoladamente.** O XML confirma `expected:<1> but was:<0>`.
**Evidência:** 187 no núcleo (soma dos 18 XML) e 60 no Android, 0 falhas e 0 pulados, iniciados às 03:31:38 UTC, depois do commit das 03:31:30.

**Defeito novo: nenhum médio ou grave.**
- `CounterStep`: o índice fica sempre dentro da lista e o passo nunca é menor que o da regra anterior, então a comparação entre motores só fica mais cautelosa.
- Observação baixa, sem exigir correção: parar e iniciar com pouca carga troca uma estimativa boa por outra menos precisa. Ex.: 4450 mAh reais; reinício a 22% com 22,9% de carga real dá cerca de 4630, e COMPACT vira STANDARD (atenção em 30% em vez de 35%). É o mesmo que abrir o processo com 22%. Inclua na limitação.

**Vereditos em 22c9ffe:** os da 3ª conferência valem, e BI-10 passa a aprovado, sem a ressalva G1. BI-01 a 08, 10 a 13 e 22: aprovados em código e testes locais.
**BI-25.1, minha parte: atendido.** Não implementei nada, e os 13 componentes têm veredito próprio.
**BI-25.4, minha parte: atendido.** C1 a C6 (médios) foram corrigidos e conferidos de novo; não houve grave. O critério inteiro depende também do outro auditor.

**Limitação dos 80%: não impede nada.** Nenhum critério de BI-10 exige refazer a estimativa em prazo definido, e o perfil declara que não é calibrado. Corrija meu número: são **21** recargas, não 20 (com 20, `80 <= 80` ainda retorna). Documente também o efeito (se a estimativa errou para cima, os limites ficam menos cautelosos) e que `stop()`/`start()` ou um novo processo a refaz. O aceite do risco cabe ao responsável humano.

**Pendentes:** os instrumentados em disco (API 27 e 36, `OK (7 tests)`) são de 39e35b3 e não valem para 22c9ffe. Bloqueados sem aparelho POCO: BI-02.4, 06.4, 07.4, 08.4 e 13.4.
**Escopo: APROVADO COM RESSALVAS**, só por essas pendências e pela limitação a documentar. Não é homologação nem aprovação do proprietário.
