# Auditoria 11: instrumentados nas três versões

**Reprovo a frase sobre as 3 falhas da API 30: ela afirma mais do que a prova permite.** Os 10 testes passaram nas três versões, com o mesmo APK, e a mudança dos testes é legítima. Não encontrei defeito novo no Smart RAM. Só li arquivos; não rodei nem alterei nada.

## Achados

| Gravidade | Achado | Correção |
|---|---|---|
| **MÉDIO** | `BENCHMARK.md` diz que os 3 testes "rodaram num sistema que havia reiniciado **assim**". A tentativa é das 21:25, e o log que mostra a causa começa às 21:59. O logcat dela não está no scratchpad. `resumo.md` repete o excesso: "a causa foi encontrada" | Usar o texto abaixo |
| **MÉDIO** | O registro está desatualizado. O hash das evidências não bate em SR-24.1, SR-24.2, SR-25.1 a 25.4, SG-002 e SG-004. `TESTS.md` ainda mostra a API 30 com 5, 4 e 1, e as três versões no commit 0243ea1 | Registrar de novo pelo CLI, incluir a API 30 em SG-002 e gerar `TESTS.md` |
| **BAIXO** | `ambiente.md` fala em quatro tentativas na API 36, três delas encerradas pelo vigia. Achei três saídas de instrumentação sem teste e três encerramentos em **dois** registros. O bloqueio das 23:03:39 não tem linha de encerramento | Contar encerramentos, não tentativas |
| **BAIXO** | Houve outra ida à API 30, das 21:33 às 21:35 (`a30.out`), sem resultado final e não publicada | Citar em `ambiente.md` |
| **BAIXO** | A próxima ação do `HANDOFF.md` ainda manda repetir a API 30. As limitações de SR-23.1, SG-001 e SG-002 também estão antigas | Atualizar junto com o registro |

**Texto para `BENCHMARK.md`:**
> Os 3 testes que falharam na primeira tentativa rodaram depois de um reinício do sistema. O registro dessa tentativa não foi guardado, então a ligação com a causa acima é provável, não provada. Os mesmos testes passaram duas vezes num sistema estável, a primeira sem mudança no código.

**Texto para `resumo.md`:**
> Depois disso, a causa dos reinícios do emulador foi identificada em execuções posteriores, e os 10 testes passaram nas três versões.

## 1. Mudança nos testes: LEGÍTIMA

- **Escopo:** entre 4b94d92 e 104afd2 só mudaram três arquivos de `androidTest`. A produção é igual à de 0243ea1.
- **Motivo confirmado:** na tentativa 2, a memória era de 166.400 KB antes dos ciclos e de 125.376 KB depois. A sobra foi devolvida no meio da medição. Isso se repetiu na execução aprovada: 164.224 e 126.224 KB.
- **Crescimento:** agora é medido logo antes e logo depois de ocupar o bloco, com o mesmo limite de metade dele. Continua bastando um ciclo atingir o limite, como antes.
- **Devolução:** ficou **igual ou mais rígida**. A referência é a menor leitura, que nunca passa da inicial. Um vazamento a cada ciclo continua reprovando.
- **Pastas:** a asserção é mais rígida, porque antes o retorno de `mkdirs()` era ignorado.

## 2. Resultados: CONFIRMADOS

- **Testes:** API 27, 30 e 36 têm 10 concluídos cada e `OK (10 tests)`, sem falha nem pulado.
- **APK:** o hash de `m9.apk` é o dos três cabeçalhos (`aa6f9572…`), e ele contém o código novo dos testes.
- **Saídas:** as publicadas são iguais às originais, fora o cabeçalho e as medições anexadas.
- **Tabela:** todos os valores de `BENCHMARK.md` conferem com os logs.

## 3. Causa das quedas do emulador

- **API 30: SUSTENTADA para as quedas registradas.** Às 22:05 e às 22:10 o Android encerrou o processo de rede por falta de resposta, e o `system_server` caiu em seguida. Com o ajuste, a mesma falta de resposta ocorreu às 22:19, sem encerramento nem queda.
- **API 36: SUSTENTADA.** O vigia encerrou o sistema três vezes, após 68, 69 e 76 s de bloqueio. Nenhum teste tinha começado.

**Os ajustes mascaram defeito do Smart RAM? Não há sinal disso.**
- A API 27 passou sem nenhum ajuste.
- Na API 30, o ajuste muda o tratamento da falta de resposta, mas não apaga o registro dela. O log não mostra nenhuma do pacote do pilar.
- Na API 36, o multiplicador 20 poderia esconder uma demora na thread principal. Essa execução **não prova** ausência de ANR; isso fica para o aparelho físico.

## 4. Pareceres

| Item | Parecer |
|---|---|
| SG-001 | **SUSTENTADO.** O resultado mais recente de cada suíte não tem falha nem pulado. Pode ir a VERIFIED depois de atualizar o registro e `TESTS.md` |
| SG-002 | **SUSTENTADO.** 10 de 10 no Android 8.1, 11 e 16. Declarar os ajustes do emulador como limitação |
| SG-004 | **SUSTENTADO** quanto ao custo. Corrigir a frase e refazer o hash |
| SR-24.1 | **SUSTENTADO** nas três versões |
| SR-24.2 | **SUSTENTADO.** Nenhum recurso esquecido, nenhuma reserva presa e nenhum crescimento contínuo |
| SR-25.1, 25.2 e 25.3 | **SUSTENTADOS.** Refazer o hash de `resumo.md` |
| SR-25.4 | **SUSTENTADO.** Nenhum achado grave ou médio de código aberto. Os dois médios acima são de texto e registro |
| SG-007 | **APROVADO**, sem os critérios físicos. A condição que deixei para SR-23 foi atendida: os testes de recuperação passaram num Android 11 estável |

**B-0009:** pode ser encerrado. A execução pedida existe, com o código final.

**BUG-0017:** pode ser encerrado **sem dizer que a causa foi provada**. Resolução sugerida:
> Não se repetiu: os 3 testes passaram em duas execuções num Android 11 estável, a primeira com o mesmo código da falha. Causa provável: reinício do sistema do emulador. O registro da tentativa original não foi guardado.

## O que não pude confirmar

- A causa do reinício anterior à primeira tentativa da API 30.
- O valor de `ro.hw_timeout_multiplier` e o `system_server` 2411 na execução final da API 36. Não achei o logcat completo dela; só o cabeçalho e `ambiente.md` informam isso.
- A primeira tentativa da API 36, sem registro.
- Que `m9.apk` foi compilado exatamente de 104afd2. Ele foi gravado 6 segundos antes do commit e contém as mudanças.

SG-009 e SG-010 continuam dependendo de aparelho físico e da aprovação dos pilares 01 a 04. A aprovação final é do proprietário.
