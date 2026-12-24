# Auditorias do pilar 06

Dois agentes que não escreveram o código, só com leitura, em quatro rodadas de código e uma das provas registradas. Não é auditoria externa: são agentes da mesma sessão. Nenhum deles reexecutou testes; conferiram os arquivos de resultado.

| Rodada | Código | Controle (BI-01 a 08, 10 a 13, 22) | Energia e segurança (BI-09, 14 a 21, 23 a 25, BG-006) |
|---|---|---|---|
| 1 | 37e60e0 | reprovado: 6 médios, 3 baixos | reprovado: 1 grave, 7 médios, 6 baixos |
| 2 | 912ec5c | aprovado com ressalvas: 4 baixos | reprovado: 2 médios, 2 baixos |
| 3 | 5178317 | aprovado com ressalvas: 1 baixo | aprovado com ressalvas: 2 baixos |
| 4 | 22c9ffe | aprovado com ressalvas, pelas pendências de execução e pela limitação a documentar | aprovado: 1 baixo |
| 5, provas registradas | 22c9ffe | 45 critérios liberados; BI-04.1 reprovado (baixo) e BI-11.2 sem anexo | 45 critérios e 6 portões liberados, com ajustes de texto e registro |
| 6, correção de BI-04.1 | b8c79bb | aprovado com ressalvas: 47 critérios liberados, sob condição de repetir as execuções | aprovado: 45 critérios e 6 portões liberados, sob condição de repetir as execuções |

As condições eram: instrumentados nas três versões com o APK de b8c79bb, `python.txt` e `host.json` refeitos, tabelas atualizadas e provas registradas de novo. As últimas observações baixas das duas auditorias são o mesmo ponto e estão em `docs/battery/SECURITY.md`. Os critérios físicos não foram aprovados.
