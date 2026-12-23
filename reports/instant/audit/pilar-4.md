# Auditoria independente do pilar 03, Instant Response (4ª rodada)

Código auditado: `38c3d81`, em 23/12/2026. Só o que mudou desde `pilar-3.md`; o código do pilar é o mesmo.

## Veredito: NÃO APROVADO

Contagem atual dos 90: CUMPRE 76, PENDENTE_REGISTRO 4, NAO_CUMPRE 3, FISICO 7.

| Id | Veredito | Motivo |
|---|---|---|
| IR-002.4 | NAO_CUMPRE | 92,02% e 95,13% em conjuntos inéditos, contra 98% |
| IR-006.1 | CUMPRE | Os 46 comandos têm respostas, com teste |
| IR-024.3 | NAO_CUMPRE | Reconhecimento dentro da meta (31,7 ms na API 27 e 60,9 ms na 30). Despacho fora: P95 de 364,3 ms na API 30 e de 1.045 ms em 40 aberturas de tela, para um limite de 300 ms. Concordo com o registro como não atendido |
| IG-003 | PENDENTE_REGISTRO | 9 de 9 nas APIs 27 e 30. Na 36, `a36d-38c3d81/instrumentation.txt` ainda está vazio |
| IG-004 | CUMPRE | O pacote com R8 executou comandos reais: 22 de 26 na API 27 e 24 de 26 na 30. Os outros foram recusados com o motivo certo, por falta de lanterna ou de reprodutor. O critério não exige a API 36 |
| IG-005 | PENDENTE_REGISTRO | O texto das APIs 27 e 30 está fiel às evidências; falta trocar `@@API36@@` pelo resultado real |
| IG-007 | PENDENTE_REGISTRO | Computador aprovado: core 321, repetido às 15:39, engine 231 e neural 181. Neural instrumentado com 10 de 10 nas APIs 27 e 30; falta a 36. O achado N2 de `bug-0001-3.md` precisa ser explicado antes de afirmar que nada regrediu |
| IG-008 | NAO_CUMPRE | Esta revisão não aprova, por causa de IR-002.4 e IR-024.3 |
| IG-009 | PENDENTE_REGISTRO | `docs/instant/TESTS.md` segue sem linhas |

Os sete critérios físicos continuam bloqueados: IR-008.4, IR-009.4, IR-011.3, IR-024.4, IR-025.4, IG-010 e IG-011.

## Observação

`docs/instant/BENCHMARK.md` ganhou, durante esta conferência, a tabela de abertura de telas e o aviso de que a medição geral não as inclui. Com isso, o documento está fiel às evidências.

## Não verificado

API 36 e aparelhos POCO.

## Conferência final

Substitui a tabela acima nos dois itens abaixo. O código continua igual ao de `38c3d81`.

| Id | Estado | Prova |
|---|---|---|
| IG-003 | CUMPRE | API 36 com 9 de 9 em `a36d-38c3d81/instrumentation.txt`, somada às 9 de 9 das APIs 27 e 30. Ressalva: o Android 16 emulado usou `ro.hw_timeout_multiplier=20` e página de 4 KB |
| IG-005 | CUMPRE | Marcador preenchido; previsto e comprovado separados; o texto declara que o pacote minificado não foi repetido na API 36 |

**Ajuste recomendado em `docs/instant/COMPATIBILITY.md`:** na linha da API 36, dizer que abrir as Configurações também não foi comprovado. A imagem não tem essa tela, e o teste passou conferindo a resposta `NO_HANDLER`.

Contagem atual: CUMPRE 78, PENDENTE_REGISTRO 2 (IG-007 e IG-009), NAO_CUMPRE 3 (IR-002.4, IR-024.3 e IG-008), FISICO 7. **O pilar 03 segue NÃO APROVADO.**
