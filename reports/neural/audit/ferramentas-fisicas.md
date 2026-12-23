# Auditoria das ferramentas de medição física do pilar 02

Auditor: `quality-auditor`, só leitura, sem participação na implementação. Transcrição resumida dos quatro pareceres de 2026-12-23. O auditor não reexecutou testes, compilação nem a consulta de vulnerabilidades.

| Rodada | Veredito | Achados |
|---|---|---|
| 1 | REPROVADO | B1 acelerador que caiu ainda passava; B2 falha de medição sumia do relatório; B3 resumo antigo reaproveitado em NG-009; B4 medição com a tela apagada; M1 a M7 menores |
| 2 | APROVADO com ressalvas | B1 a B4 e M1 a M7 resolvidos. N1 modelo sem prova do XNNPACK omitido; N2 roteiro parava se o HyperOS negasse o comando de tela; N3 mudança não gravada ignorada em `--families` |
| 3 | APROVADO COM RESSALVAS na parte não física; roteiro REPROVADO para uso | F1 commit lido só no fim e pacote não fixado: a medição podia ser atribuída a outro código |
| 4 | F1 RESOLVIDO; roteiro LIBERADO | Condição: os 2 testes novos e o ensaio final sem falha no commit usado |

Escopo do parecer: as mudanças das quatro rodadas, não uma nova auditoria do pilar inteiro. NG-002: VERIFICADO por leitura dos relatórios regerados.

Conferido no agendador: sem laço infinito, inanição ou aviso perdido; `closed` é testado antes da repetição e o prazo da thread não é renovado por ela.

## Ressalvas abertas

- As suítes do Android 8.1 e 16 e do pacote minificado nessas versões são anteriores às mudanças de hoje no agendador, na medição e nas sondas. Repetir antes do gate.
- Variantes `gpu`, `qualcomm` e `mediatek` do `neural-sample` compiladas e não executadas com as mudanças de hoje.
- O consumo não pôde ser exercitado: o emulador não tem medidor de bateria.
- "Runtime" no SBOM cobre só a variante `cpu`; reclassificar GPU e NPU se um dia forem distribuídas.
- Nada foi medido em aparelho POCO. A liberação é da ferramenta e não comprova nenhum critério físico.

## Condição da rodada 4, conferida pelo coordenador

Ensaio completo no Android 11 emulado, commit `8637655` do início ao fim, um só pacote, nenhuma falha, campo `proven` presente (`reports/neural/rehearsal/api30.json`). Os 27 testes do roteiro e os 10 instrumentados na API 30 passaram no mesmo commit.
