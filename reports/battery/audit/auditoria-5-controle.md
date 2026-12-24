CONFERÊNCIA DAS PROVAS, PILAR 06, CONTROLE (47 critérios TESTED). Código 22c9ffe.
Li critérios, testes, resultados e código. Não reexecutei testes nem recalculei os sha256; o `validate` precisa confirmá-los.

**Resultados citados:** existem e estão sem falha nem pulado: núcleo 187, Android 60, política 15, instrumentados 7 em cada API (27, 30 e 36, mesmo APK `8fe02b73…`).

**Podem ir a VERIFIED (45)**
- BI-01.1, 01.2, 01.3, 01.4
- BI-02.1, 02.2, 02.3
- BI-03.1, 03.2, 03.3, 03.4
- BI-04.2, 04.3, 04.4
- BI-05.1, 05.2, 05.3, 05.4
- BI-06.1, 06.2, 06.3
- BI-07.1, 07.2, 07.3
- BI-08.1, 08.2, 08.3
- BI-10.1, 10.2, 10.3, 10.4
- BI-11.1, 11.3, 11.4
- BI-12.1, 12.2, 12.3, 12.4
- BI-13.1, 13.2, 13.3
- BI-22.1, 22.2, 22.3, 22.4

**Só depois de completar a prova (1)**
- **BI-11.2:** os testes provam o encaixe, mas nenhuma prova citada sustenta "sem mudar o código dele". Anexe `reports/battery/tests/regressao.txt`, que registra o diff vazio dos pilares 01 a 05. Com isso, pode ir.

**Não podem (6)**
- **BI-04.1, achado novo, baixo, que deixei passar nas rodadas 3 e 4.** O critério exige descartar leitura fora de ordem "com o motivo registrado". Em `BatteryController.kt`, `if (reading != null && ticket >= applied)` descarta sem registrar.
  - Passos: A pede e lê; B pede depois, lê e aplica; A chega e é descartada. `OUT_OF_ORDER` não aparece em `issues`; antes de 5178317, com instante anterior, aparecia.
  - Os testes citados só cobrem instante alterado em leitura com número novo. O nível não é afetado, só o diagnóstico.
  - Para liberar: registrar o motivo nesse caminho, com teste, e repetir as suítes. Limitação escrita não basta, pois o texto é travado.
- **BI-02.4, 06.4, 07.4, 08.4, 13.4:** exigem POCO físico. Continuam BLOCKED.

**Provas a reforçar, sem impedir**
- BI-13.1: cite também API 30 e 36; na API 27 não existem classe de uso, restrição nem sono leve. O teste Android local já cobre.
- BI-02.3: cite os instrumentados; `@TargetApi` silencia o lint.
- BI-01.1: cite `battery-core/build.gradle.kts`; o teste de política só confere imports do Android. Conferi as dependências por leitura.
- BI-05.2: registre a limitação: após 30 s ou mais parado, a primeira leitura comprovada vale direto, sem margem nem espera.

**Textos a corrigir**
- `docs/battery/ARCHITECTURE.md:43`: incluir essa exceção após parada.
- `ARCHITECTURE.md:44`: sem leitura confiável, um nível baixo ou crítico continua; com sinais contraditórios, só o normal vira desconhecido.
- `ARCHITECTURE.md:46`: na tomada, não há leitura por minuto se só a economia segura o nível e a carga sobra.
- `reports/battery/audit/resumo.md`, rodada 4: meu veredito foi "aprovado com ressalvas". Acrescente esta conferência e BI-04.1.
- `docs/battery/SECURITY.md`: acrescentar BI-04.1 aos achados abertos. As duas limitações que pedi estão corretas.
- `INTEGRATION.md` e `COMPATIBILITY.md`: conferem com o código, sem correção necessária.

**Veredito: APROVADO COM RESSALVAS.** Nenhum defeito médio ou grave. BI-04 não fecha até corrigir 04.1; BI-11 depende do anexo; BI-02, 06, 07, 08 e 13 dependem de aparelho. Não é homologação nem aprovação do proprietário; o pilar segue ANTICIPATED.
