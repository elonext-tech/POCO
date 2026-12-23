# Terceira conferência do Pilar 05, commit 247c41a: REPROVADO por um defeito MÉDIO (N1)

- **Testes:** rodei 43 direcionados em `:memory-core`. Passaram 41, incluindo os 14 da primeira rodada e os 7 da segunda, que entraram **sem nenhuma alteração**.
- **Falhas:** as 2 são testes novos meus, em `<cópia da auditoria>/aud5/memory-core/src/test/kotlin/com/elonext/poco/memory/audit/ThirdControlAuditTest.kt`.
- Não alterei produção nem fiz commit. Não repeti a suíte completa.

## Situação de cada N

| Achado | Situação |
|---|---|
| N1, admissão hospedada some da conta | **Não corrigido pelo caminho real** (abaixo) |
| N2, modelo barrado segura os leves | Corrigido (`lacksOnlyRoom`, inclusive heap Java, este por leitura) |
| N3, comando rápido e fim da sonda | Corrigido: repete sob a trava depois de qualquer recusa |
| N4, `onLowMemory` rebaixa crítico | Corrigido: um prazo por tipo, vale o mais grave |
| N5, percentual antigo | Corrigido por número de consulta |
| N6, temperatura sob trava no jogo | Corrigido |
| N7, carga parece queda do aparelho | **Parcial**: continua se a carga atravessar duas leituras |
| N8, leitura antes de a sessão alocar | Mitigado por `SETTLE_NS` de 2 s, por leitura. Carga acima de 2 s ainda escapa. BAIXO, não provado |
| N9 | Aberto, BAIXO, como combinado |
| N10, modelo recém-aberto descarregado | Corrigido por leitura (`sessions.opened` conta como uso) |
| SR-21.1, modelo pesado no jogo | Corrigido, com teste (`jogo interrompe conversa com modelo pesado e mantem a leve`) |

## Defeitos restantes

### GRAVE
Nenhum encontrado.

### MÉDIO

**N1 continua de ponta a ponta.** `MemoryController.admit()` chama `hosted()` no início, antes de qualquer reserva comum.
- **Causa:** `HeldLease.close()` agora guarda a admissão, mas o próximo pedido pergunta ao engine quanto ele tem. A sessão ainda não abriu, a resposta é 0, e `sessions(0)` apaga `hostedBytes` e `grown`. O teste anterior passava porque falava direto com o coordenador.
- **Cenário provado:** 700 MB livres. `MemoryHost.admit` concede 400 MB ao Neural Engine. Em seguida `broker.tryReserve` concede mais 600 MB: **1.000 MB sobre 700**.
- **Janela:** da admissão até o registro da sessão. Pelo código do engine, a leitura do arquivo do modelo pode ocorrer nesse intervalo, então ela pode ser maior do que eu supunha na segunda conferência. Não medi a duração.
- **Correção sugerida:** manter a admissão pendente numa conta separada. Ela sai quando o engine informar crescimento equivalente, quando a admissão do host for fechada ou por prazo curto. Um valor menor informado pelo engine não pode apagá-la. O fechamento é observável, porque `MemoryHost.admit` pode embrulhar o `Admission.Granted`.
- **Teste:** `admissao concedida continua contada antes de a sessao abrir`, com `NeuralEngine`, `NeuralMemory`, `MemoryHost` e controlador reais. A admissão é pedida direto ao host, sem rodar uma inferência.

### BAIXO

- **N7 (provado):** leituras aos 2 s e 3 s com a sessão registrada e ainda não alocada. A alocação aos 4 s vira "queda" de 500 MB. O efeito é só reserva maior, com teto de 10% da RAM. Teste `carga que dura duas leituras nao parece queda do aparelho`.
- **Espera pessimista (não provado):** depois de uma sessão abrir, um pedido em espera pode aguardar a próxima releitura, de até 30 s em NORMAL, porque a leitura precisa ser 2 s posterior. Erra para o lado seguro.
- **`memory_physical.py` não recolhe a linha MODEL.** O teste instrumentado a emite, mas o roteiro só guarda COST, CYCLE e DIAG, e a evidência física de SR-24.4 sairia sem PSS nem latência. Basta incluir `joined(log, "MODEL")` e exigi-lo.

Não achei regressão GRAVE ou MÉDIA nova em `trims`, `percent()`, `lacksOnlyRoom`, `coerceIn`, `quick` ou `wakeUp`.

## Critérios que eu tinha negado

| Critério | Resultado |
|---|---|
| 04.1 | SUSTENTADO |
| 06.1 | **NÃO**: N1, a admissão em curso não entra nas reservas ativas |
| 06.3 | SUSTENTADO |
| 17.2 | SUSTENTADO |
| 17.3 | SUSTENTADO |
| 17.4 | SUSTENTADO |
| 18.1 | **NÃO**: N1, reservas simultâneas passam do disponível |
| 21.1 | SUSTENTADO |
| 24.1 | SUSTENTADO, com ressalvas |

**Ressalvas de 24.1:**
- `MemoryBenchmark.model` mede todos os campos pedidos, mas o "pico" é uma leitura por ciclo após o uso, não o máximo contínuo.
- No teste instrumentado o "modelo" é um bloco `SharedMemory`. Os tempos de carga, fria e quente não são de inferência, e o relatório precisa dizer isso.
- Não executei esse teste no Android.

## Veredito por componente

Critérios físicos excluídos.

| Componente | Veredito |
|---|---|
| SR-01 | APROVADO |
| SR-02 | APROVADO |
| SR-03 | APROVADO |
| SR-04 | APROVADO |
| SR-05 | APROVADO |
| SR-06 | **REPROVADO** (06.1) |
| SR-07 | APROVADO, com N7 BAIXO aberto |
| SR-17 | APROVADO |
| SR-18 | **REPROVADO** (18.1) |
| SR-19 | APROVADO |
| SR-20 | APROVADO |
| SR-21 | APROVADO |
| SR-22 | APROVADO |
| SR-23 | APROVADO, com N9 BAIXO aberto |
| SR-24 | **PENDENTE**: 24.1 e 24.2 sustentados; 24.3 depende do relatório publicado, que não está neste commit |

**SR-25.4** também não pode ser afirmado enquanto N1 estiver aberto. Corrigido N1, basta conferir esse teste, os do coordenador e os de `MemoryHost`; os demais vereditos não dependem dele.

## Limitações

- Prazo de 4 minutos, com foco no diff do meu escopo. Não revisei as mudanças em `cache/`, `model/` e `tensor/`.
- Não rodei `:memory`, emulador, aparelho nem o roteiro em Python.
- Os componentes não afetados pelo diff mantêm o resultado da segunda conferência, com as limitações declaradas nela.
