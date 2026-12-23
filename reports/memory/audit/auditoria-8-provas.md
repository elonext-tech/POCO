# Conferência das provas do Pilar 05, commit 0525b5b

**SG-007: APROVADO, sem os critérios físicos.** O código está aprovado nos 25 componentes. SG-001 ainda não está provado pelos arquivos publicados, e há textos a corrigir antes do registro. Foi só leitura: não rodei testes nem alterei nada.

## Por item

| Item | Resultado | Base |
|---|---|---|
| SR-24.1 | **SUSTENTADO** | API 27 e 36: 10 testes OK cada, com PSS, RSS, heaps, carga, primeiro uso, uso repetido, descarga e 10 ciclos. O roteiro físico recolhe e exige `MODEL` |
| SR-24.3 | **SUSTENTADO** | `host.json` tem commit, ambiente, amostras, mediana, p95, memória e efeito no Instant Response. Os números de `BENCHMARK.md` conferem. Os casos com e sem Smart RAM se alternam |
| SR-25.1 | **SUSTENTADO** ao gravar este relatório como `auditoria-8-provas.md` | O resumo já cita esse arquivo, que ainda não existe |
| SR-25.2 | **SUSTENTADO**, com ressalva | As contagens dos cenários 1 a 22 batem com `core-unit.txt`. A autoria vem do registro do projeto; o git mostra um só autor e não a prova |
| SR-25.3 | **SUSTENTADO** | Sementes fixas, ordem forçada em `audit/` e limites declarados |
| SR-25.4 | **SUSTENTADO** | Contagens, commits e situações batem com os dez relatórios. Rodada 3 neural: aprovada |
| SG-001 | **NÃO SUSTENTADO pelos arquivos publicados** | 237 e 100 testes, 0 falhas e 0 pulados. Faltam os testes em Python: `MemoryPolicyTest` e `tests/homologation/test_memory_physical.py` |
| SG-004 | **SUSTENTADO** | O custo está medido e documentado. Não publique com os marcadores `@30…` |
| SG-005 | **SUSTENTADO** | Os oito módulos têm 0 falhas, e confirmei que não mudaram desde 9bd6ace. A falha da primeira passagem está declarada |

A frase "quatro testes ajustados, todos considerados legítimos" está correta: `aviso nao espera o disco`, `duas admissoes pendentes…` e as trocas dos testes de B3 e B5.

## Correções necessárias

1. **SG-001:** publicar o resultado dos testes em Python do pilar, por exemplo em `reports/memory/tests/python.txt`, com commit, contagem e horário.
2. **`android-unit.txt`, cabeçalho:** atribui a execução ao commit d9fc609, mas ela ocorreu às 20:54:06 e esse commit é das 20:58:46. O módulo `memory/` e a produção não mudaram, então o resultado vale. Trocar por:
 > executado às 20:54:06Z, antes do commit d9fc609; `memory/` e `memory-core/src/main` são iguais aos de 0243ea1 e d9fc609
3. **`BENCHMARK.md`, emuladores:** o bloco não tinha 32 MB nas duas versões. Trocar por:
 > "Modelo" é um bloco de memória compartilhada, de 30 MB na API 27 e 32 MB na API 36, não uma inferência.
4. **`BENCHMARK.md`, marcadores `@30…`:** preencher com a execução real ou retirar a coluna.
5. **`BENCHMARK.md`, roteiro físico:** trocar "latência fria e quente" por:
 > tempo do primeiro uso e do uso repetido de um bloco de memória, não de inferência
6. **`resumo.md`, cenário 23:** cita `api30`, que ainda não existe. Usar `api{27,36}` até a execução terminar.
7. **`resumo.md`, cenário 13:** a frase "valem em qualquer ordem que aparecer" promete demais. Trocar por:
 > Ele mostra que os limites valeram nas ordens que ocorreram nessas execuções, não em todas as possíveis.
8. **`AGENTS.md`:** diz "cenários 1 a 25 escritos sem ver a implementação". O correto é **1 a 22**, como no resumo.
9. **`SECURITY.md`, rodadas:** trocar "em sete rodadas" por:
 > sete rodadas de controle e três de neural e segurança, mais a conferência das provas

## `SECURITY.md`: faltam dois baixos

Os oito do meu relatório final estão lá, além de S1, S3 e do descarte repetido no cache. Faltam dois da primeira auditoria neural, que não aparecem como resolvidos nas rodadas 2 e 3:

| Achado | Texto sugerido |
|---|---|
| **B6** | Buffer direto pode contar no heap Java do Android: tensores e KV Cache não passam pela conferência desse heap. Não provado; falta de memória ao alocar é contida |
| **B7** | A reserva volta antes da memória real: buffers e mapas dependem do coletor de lixo, então o valor "solto" pode aparecer depois na leitura do sistema. Não provado |

Convém registrar também que a limpeza das cópias antigas de tokens foi conferida só por leitura, sem teste (ressalva de SR-13 na rodada 3).

## Veredito para SG-007

- **SR-01 a SR-07 e SR-17 a SR-25:** aprovados por mim, sem os critérios físicos.
- **SR-08 a SR-16 e segurança:** aprovados pelo outro auditor na rodada 3. Conferi o relatório, não refiz a auditoria.
- **GRAVES e MÉDIOS abertos:** nenhum conhecido.

Esta aprovação não cobre SG-001 enquanto faltar o item 1, SG-002 enquanto a API 30 não terminar, nem SG-009 e SG-010, que dependem de aparelho físico. A aprovação final do pilar é do proprietário.

**Limitações:** prazo de 3 minutos. Não recalculei o hash do APK. Os arquivos de resultado foram aceitos como publicados; conferi a coerência interna, os horários e os commits. Somos agentes da mesma sessão, não uma auditoria externa, como o resumo já declara.
