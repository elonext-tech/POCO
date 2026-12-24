# Conferência das provas no registro, pilar 06 (energia e segurança)

**Limite:** só leitura. Não reexecutei testes, não recalculei SHA-256 e não rodei `git diff`. São declarações suas: o `src` igual a 22c9ffe, o APK compilado dele e o `src` dos pilares 01 a 05 sem mudança desde 0e460ba. Verificado aqui quer dizer código e testes locais ou em emulador, não homologação.

## Podem ir a VERIFIED (45 critérios e 6 portões)
- BI-09.1, 09.2, 09.3
- BI-14.1, 14.2, 14.3, 14.4
- BI-15.1, 15.2, 15.3
- BI-16.1, 16.2, 16.3, 16.4
- BI-17.1, 17.2, 17.3, 17.4 (o teste de 17.3 confere, sim, o tipo de rede; minha nota da 1ª rodada não vale mais)
- BI-18.1, 18.2, 18.3, 18.4
- BI-19.1, 19.2, 19.3, 19.4
- BI-20.1, 20.2, 20.3, 20.4
- BI-21.1, 21.2, 21.3, 21.4
- BI-23.1, 23.2, 23.3, 23.4
- BI-24.1 (decidir, admitir e reler medidos, com ambiente; a tabela bate com `host.json` e os três `custo.json`), 24.2, 24.3
- BI-25.1, 25.2, 25.3, 25.4 (os dois pareceres dão 25.1 e 25.4 como atendidos). Em 25.2, a autoria fora da implementação vem só de `AGENTS.md` e do registro.
- BG-001: 187 + 60 + 15 + 49 e 7 por API, sem falha nem pulado.
- BG-002: `OK (7 tests)` nas APIs 27, 30 e 36, mesmo hash de APK, `system_server` com o mesmo PID antes e depois.
- BG-003, **com ajuste antes**: registrar a limitação "7 avisos em ferramentas de desenvolvimento, que não vão para o aplicativo", como no pilar 05. `runtime` está vazio, mas a limitação está em branco.
- BG-004.
- BG-005: 1480 testes, soma conferida, sem falha nem pulado, na cópia de 37e60e0. Depende da declaração sobre o `src`.
- BG-006, **com ajuste antes**: citar `reports/battery/audit/auditoria-4-energia-e-seguranca.md`. Hoje a única prova é `SECURITY.md`, escrito por quem implementou.

## Não podem
- **BI-09.4, 15.4, 24.4 e BG-009:** exigem aparelho POCO.
- **BG-010:** depende da homologação e da aprovação dos pilares 01 a 05 pelo proprietário.
- **BG-007 e BG-008:** fora do pedido; não opinei.

## Textos a corrigir (nenhum muda veredito)
1. `reports/battery/audit/resumo.md`, rodada 4, controle: o parecer diz "APROVADO COM RESSALVAS", por pendências e pela limitação a documentar. O resumo mostra só "aprovado em código e testes locais". O mesmo vale para a quarta rodada em `docs/battery/AGENTS.md`.
2. `reports/battery/instrumented/ambiente.md`: "As rodadas anteriores às correções da auditoria também passaram" não tem prova. O outro auditor viu só as APIs 27 e 36, de 39e35b3, já depois das duas primeiras levas de correção. Remova a frase.
3. `docs/battery/SECURITY.md`, 1º item: `BatteryPolicyTest` não confere dependência, e a parte do manifesto passa sem olhar nada, porque o módulo não tem manifesto próprio. Cite o SBOM para dependências e o manifesto mesclado para permissões e componentes.
4. `docs/battery/BENCHMARK.md`: "A releitura é dominada por chamadas ao sistema" não foi medido em separado. Na API 27, a admissão sem o pilar ficou cerca de 500 vezes mais lenta que no computador, e a releitura, cerca de 300. Escreva "inclui chamadas ao sistema"; o conselho sobre a thread principal continua válido.
5. `docs/battery/MATRIX.md`: BG-008 aparece "Não iniciado", mas está VERIFIED em `requirements.json`. Gere de novo no fim.
6. BI-25.2 no registro: retire `FirstAuditTest` e `SecondAuditTest`. Os auditores só tinham leitura, então não os escreveram; os de `scenario/` bastam.
7. BI-25.4: inclua as auditorias 2 e 3, onde estão as conferências das correções.
8. `docs/battery/TESTS.md`: diga que 15 e 49 são as suítes inteiras; do pilar 06 são 3 e 6.
9. `reports/battery/sbom.cdx.json`: o componente principal é `engine`, não `battery`. A lista serve; o nome não.

**Ordem:** `SECURITY.md`, `BENCHMARK.md` e `ambiente.md` são provas com hash (BG-006, BG-004 e BG-002). Corrija, registre a prova de novo e só então verifique. Se `SECURITY.md` mudar além do item 3, quero reler.

**H1:** bem documentado em `SECURITY.md`; a conta do exemplo e os limites de 30% e 35% conferem. O aceite dos riscos baixos cabe ao responsável humano.

## Veredito do escopo
**APROVADO em código, testes locais e emulador**, com os ajustes de registro em BG-003 e BG-006 feitos antes. Nenhum achado grave ou médio meu está aberto. Isto não é homologação física nem aprovação do proprietário, e o pilar segue ANTICIPATED, sem gate nem merge definitivo. Mudança em `src/main` exige nova conferência.
