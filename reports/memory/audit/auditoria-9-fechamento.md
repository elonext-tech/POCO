# Fechamento das provas do Pilar 05

**SG-001: SUSTENTADO. SG-007: continua APROVADO, sem os critérios físicos.** Todas as correções que não dependem da API 30 estão certas. SG-002 continua pendente, e os itens 4 e 6 precisam ser resolvidos antes do registro final. Só li arquivos; não rodei testes nem alterei nada.

| Item | Resultado | Base |
|---|---|---|
| 1. `python.txt` | **Certo** | Commit 0525b5b, 21:02:02Z. 12 testes de política e 43 de homologação, os dois com `OK` e sem pulados. `MemoryPolicyTest` (2 testes) e `test_memory_physical.py` (4) existem nessas pastas, e `tests/` não mudou desde o commit |
| 2. Cabeçalho de `android-unit.txt` | **Certo** | Diz que a execução foi antes do commit citado e que o código é igual ao de 0243ea1. 100 PASS, 0 falhas, 0 pulados |
| 3. `BENCHMARK.md`, emuladores | **Certo** | 30 MB na API 27 e 32 MB na API 36, "não uma inferência" |
| 4. `BENCHMARK.md`, API 30 | **Aberto** | Restam 8 marcadores `@30…`, nas linhas 36 a 43 |
| 5. `BENCHMARK.md`, roteiro físico | **Certo** | Texto trocado como pedi |
| 6. `resumo.md`, cenário 23 | **Aberto** | A linha 63 ainda cita `api{27,30,36}`, e a pasta `api30` está vazia |
| 7. `resumo.md`, cenário 13 | **Certo** | Já não promete todas as ordens |
| 8. `AGENTS.md` | **Certo** | Cenários 1 a 22 |
| 9. `SECURITY.md`, rodadas | **Certo** | Sete de controle, três de neural e segurança, mais a conferência das provas |
| B6 e B7 | **Certos** | Descritos como baixos e "não provado". A limpeza dos tokens também consta como conferida só por leitura |
| `auditoria-8-provas.md` | **É o meu relatório** | Comparei com o texto que entreguei: todas as palavras são iguais. Só muda o recuo de cinco linhas de citação, sem efeito no sentido. **SR-25.1: SUSTENTADO** |
| `lint-aar.txt` | **Aceito como informativo** | Lint com 0 erros e 15 avisos; a soma dos tipos confere. Não abri o relatório original do lint, então não verifiquei os avisos |

**Ressalva em SG-001:** `python.txt` traz só os totais, sem o nome de cada teste. Aceitei o resultado como publicado. Isso não impede o critério.

## O que falta

- **Se a API 30 terminar bem:** preencher os 8 marcadores com os números reais e publicar os logs em `api30/`. O cenário 23 pode ficar como está. SG-002 ainda precisa de conferência com esses logs.
- **Se não terminar:** o plano está correto. Retirar a coluna, citar `api{27,36}` no cenário 23 e deixar SG-002 pendente, dizendo que a API 30 falhou ao iniciar.
- **Commit:** as correções ainda não foram commitadas. Os três arquivos novos (`python.txt`, `lint-aar.txt` e `auditoria-8-provas.md`) precisam entrar nele.

Não conferi as mudanças em `requirements.json`, `registry/`, `HANDOFF.md` e `dashboard/data.js`, que também estão sem commit. SG-009 e SG-010 dependem de aparelho físico, e a aprovação final é do proprietário.
