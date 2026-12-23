# Conferência final de N1 e N7, commit f995432: N7 corrigido, N1 só em parte

Rodei 42 testes direcionados: 39 passam, incluindo os dois da terceira rodada, sem alteração. Falham 3 novos meus, em `<cópia da auditoria>/aud7/memory-core/src/test/kotlin/com/elonext/poco/memory/audit/FourthControlAuditTest.kt`. Não alterei produção nem fiz commit.

## Situação

- **N7: CORRIGIDO.** A carga que atravessa duas leituras não vira mais queda do aparelho.
- **N1: PARCIAL.** O caso de uma única admissão, sem sessão já aberta, está corrigido. `pledge` é um valor único e global, não uma conta por admissão, e por isso falha em três casos.

## MÉDIO: o que resta de N1

Nos três há 700 MB livres.

| Caso | O que acontece | Teste |
|---|---|---|
| **a. Recusa de outro pedido** | A é admitido com 400 MB. B é recusado por falta de vaga e `hostRefused()` zera o `pledge` de A. Uma reserva direta de 600 MB passa: **1.000 sobre 700** | `recusa de outro pedido nao apaga a admissao pendente` |
| **b. Duas admissões pendentes** | Duas de 400 MB são concedidas, porque a segunda pesa `max(400, 400) - 400 = 0`: **800 sobre 700** | `duas admissoes pendentes nao passam do disponivel` |
| **c. Outro modelo já aberto** | Sessão de 300 MB aberta e admissão de 400 MB para outro modelo. O `pledge` fica em 400 no total, não 700. Uma reserva direta de 600 MB passa: **1.000 sobre 700** | `admissao de outro modelo soma a sessao ja aberta` |

**Alcance das provas:**
- (a) e (b) usam `NeuralEngine`, `NeuralMemory`, `MemoryHost` e controlador reais, com a admissão pedida direto ao host. Não rodei inferências simultâneas.
- (c) foi provado só no coordenador.
- Em (b), o engine ainda confere o próprio orçamento ao abrir a sessão e pode barrar a segunda. Não verifiquei.

**Correção sugerida:** uma conta por admissão, somando `memoryMb` das pendentes ao que o engine informa.
- `MemoryHost.admit` embrulha o `Admission.Granted`. Cada pendência sai quando a própria admissão fecha, quando o engine informa crescimento equivalente ou no prazo.
- Uma recusa remove só a pendência do próprio pedido.
- Para não contar duas vezes a reutilização de uma sessão aberta, o coordenador precisa saber se o modelo já está carregado. O `id` do pedido (`neural:<modelo>`) já traz isso.

## Regressões

Nenhuma regressão GRAVE ou MÉDIA encontrada neste diff. Os três testes também falham no commit anterior (247c41a), então são defeitos antigos que a correção não cobriu, não novos.

**BAIXO, não provado:** um trabalho admitido que nunca abre sessão deixa a memória contada por até 10 s ou até a conferência seguinte. Erra para o lado seguro.

## Fechamento

| Item | Resultado |
|---|---|
| SR-06.1 | **NÃO SUSTENTADO**: nem toda admissão em curso entra nas reservas ativas |
| SR-18.1 | **NÃO SUSTENTADO**: admissões e reservas simultâneas passam do disponível |
| SR-06 | **REPROVADO** |
| SR-07 | **APROVADO** |
| SR-18 | **REPROVADO** |
| SR-25.4 | **NÃO pode ser afirmado**: N1 continua aberto como MÉDIO |

No meu escopo, N1 é o único achado GRAVE ou MÉDIO ainda aberto. Se a decisão for aceitá-lo como limitação, ele precisa constar como MÉDIO aberto, e 06.1, 18.1 e 25.4 não podem ser marcados como aprovados.

**Limitações:** prazo de 3 minutos, sem suíte completa, `:memory` nem Android. Para comparar com o commit anterior, copiei o mesmo arquivo de teste para `<cópia da auditoria>/aud5` (não versionado).
