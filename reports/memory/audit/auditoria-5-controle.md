# Fechamento do N1, commit 705d0c9: a, b e c corrigidos, mas há uma regressão MÉDIA nova

Rodei 48 testes direcionados: 46 passam, incluindo os 3 da quarta rodada, sem alteração. Falham 2 novos meus, em `<cópia da auditoria>/aud8/memory-core/src/test/kotlin/com/elonext/poco/memory/audit/FifthControlAuditTest.kt`. Não alterei produção nem fiz commit.

## N1

| Caso | Situação |
|---|---|
| a. Recusa de outro pedido | CORRIGIDO |
| b. Duas admissões pendentes | CORRIGIDO |
| c. Outro modelo já aberto | CORRIGIDO |

## Defeitos novos

Nenhum GRAVE encontrado.

### MÉDIO 1: o mesmo modelo é recusado ao ser readmitido (regressão deste diff)

- **Cenário provado:** 700 MB livres e modelo de 400 MB. O pedido é admitido, devolve a vaga e pede de novo. Resposta: "400 MB pedidos, 300 livres". Ele é barrado pela própria pendência, que dura até 10 s.
- **Por que importa:** pela leitura do código, o `NeuralEngine` faz isso no uso normal. Quando a biblioteca do motor ainda não está pronta, `seats.lend()` devolve a vaga e `seats.take()` pede outra (`NeuralEngine.kt` ~303-306). Trocar de CPU para acelerador também passa por aí.
- **Efeito:** um modelo que ocupe mais da metade do livre pode ser recusado na primeira carga, ou esperar parte do prazo do pedido. O mesmo vale para nova tentativa em menos de 10 s após cancelamento.
- **Alcance da prova:** usei host, controlador e engine reais, com a admissão pedida direto ao host. Não rodei a inferência completa.
- **Regressão confirmada:** o mesmo teste passa em f995432.
- **Correção:** uma pendência por modelo, e não por pedido. Se já houver uma do mesmo `owner`, usar o maior valor e renovar o prazo, como já é feito com `HOST_WORK`. Uma recusa só pode desfazer o que aquele pedido acrescentou.
- **Teste:** `readmitir o mesmo modelo nao conta duas vezes`.

### MÉDIO 2: modelo com arquivo carregado conta como sessão aberta

- **Causa:** `openModels()` usa `loadedModels`, que vem de `loader.loadedIds`: arquivos carregados, não sessões. Em `opened()`, toda pendência desses modelos sai, sem comparar com o crescimento informado.
- **Cenário provado no coordenador:** A e B admitidos com 400 MB cada, os dois arquivos carregados, só uma sessão registrada. A conta cai para 400 MB, e deveria ser 800.
- **Alcance da prova:** a janela vai do arquivo carregado até o registro da segunda sessão, e inclui a espera na fila do agendador. Não reproduzi com duas inferências reais nem medi a duração.
- **Correção:** usar os modelos com sessão registrada. `SessionManager.modelIds` tem essa informação, mas ela pertence ao pilar 02. Sem acesso a ela, remover pendências só até o total do crescimento, com preferência para os modelos citados.
- **Teste:** `arquivo carregado sem sessao nao encerra a admissao`.

### Limitações aceitáveis, se documentadas (BAIXO)

- Trabalho do hospedeiro sem sessão conta pelo maior valor e por 10 s. Dois trabalhos simultâneos são subestimados.
- Carga que demore mais de 10 s até registrar a sessão deixa de contar.

## Fechamento

| Item | Resultado |
|---|---|
| SR-06.1 | **NÃO SUSTENTADO**: conta em dobro na readmissão (MÉDIO 1) e a menos no MÉDIO 2 |
| SR-18.1 | **NÃO SUSTENTADO**: o critério exige que nenhuma reserva seja contada duas vezes, e o MÉDIO 1 é exatamente isso |
| SR-06 | **REPROVADO** |
| SR-18 | **REPROVADO** |
| SR-25.4 | **NÃO pode ser afirmado**: há dois MÉDIOS abertos |

O MÉDIO 1 deve ser corrigido antes de fechar, porque atinge o uso normal. As duas correções são locais, em `AllocationCoordinator`. Para fechar, basta conferir os dois testes novos, os da quarta rodada, `MemoryHostTest` e `PillarIntegrationTest`.

**Limitações:** prazo de 3 minutos, sem suíte completa, `:memory` nem Android. Para comparar com o commit anterior, deixei uma cópia do primeiro teste em `<cópia da auditoria>/aud7` (não versionada).
