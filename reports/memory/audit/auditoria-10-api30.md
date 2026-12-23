# Parecer sobre a API 30 e os textos do fechamento, Pilar 05

**As falhas apontam para o emulador, mas a causa não está provada. SG-007 continua APROVADO, sem os critérios físicos. SG-001 deixa de estar sustentado.** SG-002 BLOCKED está correto, com três textos a corrigir. Só li arquivos; não rodei testes nem alterei nada.

## 1. As três falhas

| Teste | O que o log prova | Leitura |
|---|---|---|
| `modelIsMappedAndVerifiedFromPrivateStorage` | `ENOENT` no `writeBytes` do próprio teste, antes de chamar `MappedModelRepository` | Não é falha do mapeamento. Esse código **não foi testado** na API 30 |
| `storeSurvivesANewInstance` | O `AtomicFile` do Android não conseguiu criar a pasta em `cache/` | O teste já tinha chamado `mkdirs()`, mas ignora o retorno. `FileStateStore` só recebeu a pasta e repassou o erro |
| `nivelRealECicloDeVida` | `cleanStop` veio `null` na segunda abertura, ou seja, o estado não voltou | **O log não mostra o motivo.** Combina com gravação que falhou e foi contida, mas isso é inferência |

- **A favor do emulador:** duas pastas diferentes (`cache` e `no_backup`) falharam, uma delas sem código do pilar. O sistema já havia reiniciado e caiu depois. O mesmo APK passou em 10 de 10 nas APIs 27 e 36. Na produção do pilar, a única remoção de arquivo é a do próprio estado.
- **O que falta provar:** nenhuma execução íntegra na API 30 descarta um defeito específico dela.

**Critérios já verificados:** nenhum cai.
- **SR-02 e SR-03:** os quatro testes de leitura e ouvinte passaram também na API 30.
- **SR-11.1 a 11.3:** a evidência são os testes no computador e a auditoria neural.
- **SR-23.1 a 23.3:** valem pelos testes locais e pelas APIs 27 e 36. Registre a limitação: "recuperação sem confirmação na API 30 (BUG-0016)".
- **SR-24.1:** vale pelas APIs 27 e 36. Os testes de custo e de ciclos não terminaram na API 30.

**SG-007:** mantido, porque nenhum defeito do código foi demonstrado. Se a repetição num Android 11 estável falhar igual, a aprovação de SR-23 precisa ser reaberta.

## SG-001: corrijo meu parecer anterior

O critério diz "**todas as suítes do pilar** passam sem falha nem teste pulado". Agora `TESTS.md` registra `memory-instrumented-api30`, suíte do pilar, com 4 falhas e 1 pulado. Meu "SUSTENTADO" veio antes dessa execução e só olhou as suítes locais.

**SG-001 deve sair de VERIFIED** até a API 30 passar em 10 de 10. Sugestão de limitação:

> Suítes no computador e APIs 27 e 36 sem falha nem pulado. A suíte da API 30 foi reprovada (BUG-0016, B-0009).

`auditoria-9-fechamento.md` é o meu relatório literal e deve ficar como está. Grave este parecer ao lado dele, como correção.

## 2. Textos do fechamento

| Item | Resultado |
|---|---|
| SG-004 | **SUSTENTADO.** A coluna e os marcadores saíram, e a falta de medição na API 30 está declarada |
| SR-25.1 a SR-25.4 | **SUSTENTADOS.** O cenário 23 cita só `api{27,36}` e diz que a API 30 foi reprovada e está pendente |

Os hashes de todas as evidências do pilar batem com os arquivos atuais.

## 3. SG-002, BUG-0016 e B-0009

**BLOCKED está honesto:** a reprovação foi publicada e a limitação diz que pode ser "o emulador ou o código". Corrija:

1. **BUG-0016 e a limitação de SG-002** afirmam como fato que a pasta não existia nas três falhas. Isso só aparece em duas. Texto sugerido:
   > API 30 emulada: 3 testes falharam. Em 2, não foi possível criar ou abrir arquivo na pasta privada; no terceiro, o estado salvo não voltou, sem motivo no log. O sistema do emulador havia reiniciado. Causa não provada.
2. **Contagem:** `TESTS.md` e `HANDOFF.md` mostram 5, 4 e 1, enquanto os outros textos dizem 3 falhas e 2 não concluídos. Explique que o nono teste, interrompido pela queda, conta como falha, e o décimo, que não começou, como pulado.
3. **`HANDOFF.md`, próxima ação:** cita B-0008, já resolvido. O correto é **B-0009**.

## Para a próxima execução

- Antes dos testes, confirmar que o sistema terminou de iniciar e que `cache` e `no_backup` do aplicativo de teste existem e aceitam escrita.
- Fazer os testes conferirem o retorno de `mkdirs()`.
- Guardar o logcat e o diagnóstico do Smart RAM, para explicar o terceiro caso se ele se repetir.

Se os arquivos de teste mudarem, o APK muda: será preciso repetir também as APIs 27 e 36, ou declarar que os APKs são diferentes.
