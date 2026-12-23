# Auditoria independente do pilar 03, Instant Response (3ª rodada)

Código auditado: `38c3d81`, comparado com `6fe45fa`, em 23/12/2026. Complementa `pilar-2.md`; só leitura, sem Gradle nem emulador. O código do pilar não mudou depois desse commit até `2db26bc`.

## Veredito: NÃO APROVADO

Impedem a aprovação IR-002.4 (acurácia) e IR-024.3 (a prova do despacho é parcial). Contagem atual dos 90: CUMPRE 75, PENDENTE_REGISTRO 5, NAO_CUMPRE 3, FISICO 7.

## Critérios reavaliados

| Id | Antes | Agora | Motivo |
|---|---|---|---|
| IR-006.1 | NAO_CUMPRE | CUMPRE | Os 46 comandos têm respostas. `CriteriaTest` IR-006_1 confere identificador, frases, compatibilidade, respostas e os parâmetros que elas citam. Permissões, risco, executor e dependências são campos do tipo, com valor padrão: o teste não os confere um a um |
| IR-020.2 | PENDENTE_REGISTRO | CUMPRE | API 27: partida fria de 822,8 ms, em processo novo, e quente de 455,3 ms, identificadas como emulador em `BENCHMARK.md` |
| IR-020.3 | CUMPRE | CUMPRE | Agora com `size.json` de `38c3d81` em commit: 126 KB a mais com R8, para um limite de 2.048 KB |
| IR-024.3 | PENDENTE_REGISTRO | NAO_CUMPRE | Ver abaixo |
| IG-007 | PENDENTE_REGISTRO | PENDENTE_REGISTRO | Os testes de computador passam: core 321, engine 231, neural 181. O Neural Engine mudou, e falta a prova instrumentada dele nas APIs 30 e 36 |

### IR-024.3: a medição não cobre abrir telas e aplicativos

- **O que foi medido:** reconhecimento P95 de 31,7 ms e despacho P95 de 136,0 ms, com 240 despachos e nenhuma falha. Os dois números estão dentro da meta.
- **O que ficou de fora:** os despachos são só de utilidades e volume (`COMMANDS` em `InstantActivity.kt`). Abrir aplicativo entra apenas como pedido de aplicativo ausente, que não chega ao despacho.
- **Por que importa:** no ensaio do mesmo pacote, os dois únicos comandos que abriram uma tela gastaram 449 ms (câmera) e 938 ms (configurações) no despacho, acima de 300 ms. São uma amostra de cada, na primeira abertura e em emulador lento: não provam que a meta falha, mas impedem afirmar que ela é cumprida.
- **Correção da minha parte:** em `pilar-2.md` marquei este critério como pendente só da medição. Faltou dizer que a lista de comandos não abre telas, limite que a primeira auditoria já apontava (A3).
- **Como fechar:** medir com repetição o despacho de abrir aplicativo e tela no emulador e publicar o P95 separado. Ou o responsável registra que a meta vale só para comandos sem tela.

### Correção no registro das regressões

`core-regression.txt` diz `6fe45fa`, mas os 321 testes rodaram às 03:03, doze horas antes desse commit. O resultado continua válido, porque o último commit em `core` é `299f3b6`, das 02:11. A frase "executados em `6fe45fa`" está errada e deve ser corrigida. Os 231 do engine rodaram às 15:06, depois do commit.

## O que ainda não cumpre

| Id | Veredito | O que falta |
|---|---|---|
| IR-002.4 | NAO_CUMPRE | 98% em conjunto inédito; as medições deram 92,02% e 95,13% |
| IR-024.3 | NAO_CUMPRE | P95 do despacho ao abrir aplicativo e tela |
| IG-008 | NAO_CUMPRE | Revisão independente aprovada; depende dos dois acima |
| IG-003 | PENDENTE_REGISTRO | API 27 passou, 9 de 9; faltam 30 e 36 |
| IG-004 | PENDENTE_REGISTRO | Não reavaliado, a pedido. Na API 27 o pacote com R8 conferiu 22 de 26 comandos; os outros 4 foram recusados por falta de lanterna e de música |
| IG-005 | PENDENTE_REGISTRO | Preencher o comprovado em `COMPATIBILITY.md` |
| IG-007 | PENDENTE_REGISTRO | Neural Engine instrumentado nas APIs 30 e 36 |
| IG-009 | PENDENTE_REGISTRO | Documentos gerados ao fim das execuções |
| IR-008.4, IR-009.4, IR-011.3, IR-024.4, IR-025.4, IG-010, IG-011 | FISICO | Aparelhos POCO |

## Observações

- **Segurança (IG-006):** continua cumprindo. A linguagem não mudou; só entraram as perguntas de dúvida, e a mensagem ainda exige a confirmação com destino e texto.
- **Primeiro uso no emulador:** "Abre o Zap", primeiro pedido do ensaio, levou 1,19 s só no reconhecimento. É coerente com a partida fria e não entra no P95.

## Não verificado

- APIs 30 e 36, ainda em execução, e qualquer aparelho POCO.
- Os testes foram lidos nos relatórios gravados; não os repeti.
