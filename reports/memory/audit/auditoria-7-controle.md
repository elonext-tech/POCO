# Fechamento, commit 0243ea1: corrigido; SR-06 e SR-18 APROVADOS

Rodei 49 testes direcionados e os 49 passam: todos os `*ControlAuditTest`, `AllocationCoordinatorTest`, `MemoryHostTest` e `PillarIntegrationTest`. Os da terceira à sexta rodada estão idênticos aos da cópia anterior. Não alterei nada nem fiz commit.

## Situação

- **Corrida da recusa: CORRIGIDA.** Cada pedido tem sua própria entrada, e a recusa remove só a dele.
- **GRAVE ou MÉDIO novo:** não encontrei. Revisei o diff inteiro: maior valor entre os pedidos vivos, prazo por pedido, parte já aberta, limite de 64 e remoção na recusa.

| Item | Resultado |
|---|---|
| SR-06.1 | **SUSTENTADO** |
| SR-18.1 | **SUSTENTADO**, dentro das limitações abaixo |
| SR-06 | **APROVADO** |
| SR-18 | **APROVADO** |
| SR-25.4 | **Pode ser afirmado para o meu escopo**: todos os GRAVES e MÉDIOS que apontei foram corrigidos e conferidos |

Para afirmar SR-25.4 do pilar inteiro, falta a mesma confirmação de quem auditou SR-08 a SR-16. Não conferi os achados dessa auditoria.

## Veredito único do meu escopo, para SR-25.1 e SG-007

**APROVADO para SR-01 a SR-07 e SR-17 a SR-23.**

**SR-24: APROVADO em 24.1 e 24.2; 24.3 PENDENTE.** Não há relatório de custo em `reports/memory` neste commit. SR-24 só fecha quando ele for publicado com o conteúdo que listei na segunda conferência.

Os critérios físicos não foram avaliados. SG-007 é do pilar inteiro: este veredito cobre só a minha parte.

## BAIXOS e limitações que devem constar como abertos

1. **Contagem por até 10 s:** uma sessão que demore mais que isso para ser registrada deixa de contar. Trabalhos do hospedeiro sem sessão contam só pelo maior valor.
2. **Mesmo modelo em dois motores:** a segunda sessão só entra na conta depois de registrada.
3. **Arquivo carregado sem sessão:** `openModels()` ainda usa arquivos carregados. Se a pendência já venceu e outro modelo está aberto, a nova admissão pode não somar até a sessão ser registrada.
4. **N8:** carga que leve mais de 2 s para ocupar a memória pode parecer livre numa leitura intermediária.
5. **N9:** as sugestões salvas são regravadas com hora nova a cada `start()` e podem nunca vencer.
6. **B8:** consumidores podem fechar modelos na thread do aviso, que é a principal.
7. **B9:** `keepEssential()` não alcança um modelo de fala cuja reserva ainda está em curso.
8. **Espera pessimista:** depois de uma sessão abrir, um pedido em espera pode aguardar até 30 s em nível normal.

Os itens 1 a 8 vêm da leitura do código, sem teste que os prove.

## Limitações da auditoria

- As corridas foram provadas por ordem forçada, não por estresse com inferências reais simultâneas.
- Não rodei a suíte completa, `:memory`, emulador nem aparelho. Os números 237/0/0 são seus.
- Esta conferência cobriu só o diff de `memory-core/src/main`. Os demais componentes mantêm o resultado das rodadas anteriores.
