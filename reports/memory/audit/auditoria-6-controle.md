# Fechamento, commit 3d21c74: M1 e M2 corrigidos, mas a recusa abriu uma corrida MÉDIA

Rodei 49 testes direcionados e 48 passam. O que falha é novo, em `<cópia da auditoria>/aud9/memory-core/src/test/kotlin/com/elonext/poco/memory/audit/SixthControlAuditTest.kt`. Os testes da quinta rodada estão idênticos aos meus. Não alterei produção nem fiz commit.

## Situação

- **MÉDIO 1 (readmissão do mesmo modelo): CORRIGIDO.**
- **MÉDIO 2 (arquivo carregado sem sessão): CORRIGIDO.**

**Mudança no meu teste da quarta rodada: LEGÍTIMA.** Usar o mesmo id nos dois pedidos foi erro meu. O caso que eu queria provar é o de dois modelos, e é isso que ele testa agora.

Um detalhe do comentário e da KDoc precisa de ajuste: a chave em `SessionManager` é modelo, hash **e motor**. O mesmo modelo pode ter duas sessões, uma por motor. A regra "uma por modelo" vale só para o mesmo motor. A subcontagem dura até a segunda sessão ser registrada, e o engine ainda confere o próprio orçamento ao abri-la. BAIXO, por leitura.

## Defeito novo: MÉDIO

**A recusa de um pedido apaga a admissão concedida a outro do mesmo modelo.** `AllocationCoordinator.withdraw()`.

- **Cenário provado, com 700 MB livres e modelo de 400 MB:**
  1. A passa no coordenador e soma 400.
  2. B, do mesmo modelo, passa no coordenador e soma 0, porque a conta já existe.
  3. B pega a última vaga disponível no hospedeiro.
  4. A é recusado por falta de vaga e retira os 400 que somou.
  5. B está admitido e a conta mostra **0**. Uma reserva direta de 600 MB passa: **1.000 sobre 700**.
- **É alcançável?** Sim, com dois pedidos simultâneos do mesmo modelo e poucas vagas. Exige que B entre entre a conferência de A no coordenador e a trava do `MemoryHost`, uma janela curta. Depois disso, B fica sem conta até a sessão dele ser registrada.
- **Alcance da prova:** `MemoryHost`, controlador e engine reais, com a ordem forçada numa só thread. Não reproduzi por estresse nem medi a frequência. Classifiquei como MÉDIO pelo mesmo critério usado na corrida da sonda (N3).
- **É novo?** Sim, por leitura: em 705d0c9 cada pedido tinha a própria pendência, e a recusa de A não tocava na de B. Não rodei este teste lá.
- **Correção:** guardar, por modelo, o valor de cada pedido ainda vivo e contar o maior deles. A recusa remove só a entrada daquele pedido. Alternativa mais simples: marcar a conta como confirmada quando o hospedeiro concede, e não retirar nada de conta confirmada.
- **Teste:** `recusa de um pedido nao desfaz a admissao concedida a outro do mesmo modelo`.

Não encontrei nenhum GRAVE.

## Fechamento

| Item | Resultado |
|---|---|
| SR-06.1 | **NÃO SUSTENTADO**: nessa ordem, uma admissão ativa fica fora da conta |
| SR-18.1 | **NÃO SUSTENTADO**: o critério trata de reservas concorrentes, e esta passa do disponível |
| SR-06 | **REPROVADO** |
| SR-18 | **REPROVADO** |
| SR-25.4 | **NÃO pode ser afirmado**: há um MÉDIO aberto |

O uso normal, sem essa corrida, está correto nos cenários que testei. É o único MÉDIO que conheço ainda aberto no meu escopo. Para fechar, basta conferir este teste, os da quarta e quinta rodadas, `MemoryHostTest` e `PillarIntegrationTest`.

**Limitações:** prazo de 3 minutos, sem suíte completa, `:memory` nem Android.
