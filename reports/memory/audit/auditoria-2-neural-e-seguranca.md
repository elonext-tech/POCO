# Segunda conferência do Pilar 05: SR-08 a SR-16 e segurança (commit ede81f2)

**Resultado:** M1 a M4 estão corrigidos. **B5 não está**, e a correção não tem efeito. Há 5 defeitos provados: 2 MÉDIOS novos, 2 BAIXOS novos e o próprio B5. Nenhum é GRAVE.
- **Componentes:** ainda **REPROVADOS**, por SR-16.3 (N4) e pelos dois MÉDIOS (N1 e N2).
- **Segurança:** **APROVADA**.

A suíte `:memory-core:test` do commit passou: 213 testes, 0 falhas, 0 pulados. Depois escrevi 5 testes, e os 5 falham na asserção esperada: `<cópia da auditoria>/aud4/memory-core/src/test/kotlin/com/elonext/poco/memory/audit/SecondAuditTest.kt`. Não alterei produção nem fiz commit.

## 1. Situação de cada achado

| Achado | Situação | Observação |
|---|---|---|
| M1, prazo de ociosidade | **Corrigido** | `wakeUp` chama `expire()`. Em NORMAL a conferência é a cada 30 s, então o modelo pode sair até cerca de 30 s depois do prazo |
| M2, limite antigo | **Corrigido** | Entrega por sequência, sem trava durante a chamada. A solução criou o N2 |
| M3, reserva gratuita presa | **Corrigido** | Blocos de comando local não ficam no pool. MODEL, KV_CACHE e CACHE deixaram de ser gratuitos |
| M4, tarefa suspensa | **Corrigido** | A sonda de 0 byte criou o N3. Resta uma janela entre as duas travas de `acquire`: um buffer devolvido nesse intervalo escapa da sonda (não provado) |
| B1, regravar o mesmo valor | **Corrigido no uso sequencial** | Falha com regravação concorrente: N4 |
| B2, perda acumulada | **Corrigido** | `root` trata cadeia incompleta e em círculo. "Maior é melhor" agora está no KDoc |
| B3, `NativeSlot` | **Corrigido pelo KDoc** | Ver abaixo |
| B4, cópias de tokens | **Corrigido** | Conferido no código; não há teste que o prove |
| B5, cópia direta | **NÃO CORRIGIDO** | Ver abaixo |

**Troca do teste do B3: legítima.** O achado era uma promessa falsa no KDoc. Recurso em uso não pode ser destruído, e as duas reservas contam. Falta uma asserção: o teste compara `peak * mb` com `heldBytes`, mas não exige `peak == 2`. Sem isso, ele passaria mesmo que os dois nunca coexistissem.

**B5: por que não funciona.** `model/MappedModelRepository.kt`, em `fromSource`: o objeto devolvido por `ByteBuffer.allocateDirect` também é `MappedByteBuffer` na JVM. O teste passou uma cópia direta de 1.000 bytes; ela foi aceita, sem nota e sem usar o carregamento alternativo. Até onde sei, o Android usa a mesma hierarquia, mas não conferi em aparelho.
- **Correção:** não inspecionar o tipo. `MappedSource` deveria devolver o descritor de arquivo com início e tamanho, e o repositório faria o `map`. Se preferirem manter a interface, retirem o comentário que promete a detecção.
- **Teste:** `copia em memoria direta e recusada`

## 2. Defeitos novos

### MÉDIO

**N1. Um buffer parado mantém leituras periódicas para sempre.** `MemoryController.kt`, `nextWaitMs` e `wakeUp`; `TensorPool`, `KvCacheManager` e `CostAwareCache` não implementam `expire()`
- **Cenário:** NORMAL, um buffer de 1 KB devolvido ao pool. A reserva dele continua contada, então o controlador reagenda a cada 30 s sem fim.
- **Efeito:** 2.880 leituras em 24 h ociosas. Contraria o KDoc de `SamplingPlanner` ("em repouso nada é agendado") e põe em dúvida o critério da linha 131 de `requirements.json`, que está fora do meu escopo. `ARCHITECTURE.md` ressalva "sem reserva", mas com pool, KV ou cache registrados essa condição pode nunca voltar a valer.
- **Correção:** implementar `expire()` nos três com prazo de ociosidade, ou agendar só quando houver algo com vencimento.
- **Teste:** `buffer parado nao mantem o aparelho acordando`

**N2. Uma exceção não prevista deixa o consumidor sem limites para sempre.** `MemoryController.kt`, `Registered.deliver`, com `safely`
- **Cenário:** `safely` só captura `RuntimeException`. Se `limits()` lança `IOException` (por exemplo, um `onDropped` que fecha arquivo), `busy` fica `true` e nenhuma entrega posterior acontece.
- **Efeito:** com o aparelho em CRITICAL, o consumidor continuava com o limite NORMAL. A exceção também interrompe `evaluate()`, e os consumidores seguintes ficam sem aquela entrega. `SECURITY.md` afirma que "a falha é registrada e os outros seguem", o que não vale nesse caso. O alcance curto de `safely` já existia; o travamento permanente é novo.
- **Correção:** `safely` deve capturar `Exception`, e `deliver` deve liberar `busy` em `finally`.
- **Teste:** `falha de um consumidor nao o deixa sem limites para sempre`

### BAIXO

**N3. Reaproveitar buffer conta como ultrapassagem na fila.** `tensor/TensorPool.kt`, `suspended`; `AllocationCoordinator.reserveNow`, `passed`
- **Cenário:** com um pedido grande esperando, 8 reaproveitamentos fazem 8 sondas de 0 byte, e cada uma soma uma ultrapassagem.
- **Efeito:** um pedido novo de 1 KB é recusado com "Há pedido na frente", embora ninguém tenha gasto memória. Dura até o grande ser atendido ou vencer o prazo.
- **Correção:** não chamar `passed` para pedido de 0 byte, ou consultar as tarefas permitidas sem reservar.
- **Teste:** `reaproveitar buffer nao conta como ultrapassagem na fila`

**N4. Regravação concorrente descarta valor em uso.** `cache/CostAwareCache.kt`, `put`, linha `if (!stored && renewed) onDropped(value)`
- **Cenário:** A regrava `v` e solta a trava para falar com o coordenador. B guarda e fixa o mesmo `v`. A não consegue entrar e chama `onDropped(v)`.
- **Efeito:** o valor é fechado enquanto está guardado e em uso. Exige o mesmo objeto, a mesma chave e concorrência.
- **Correção:** conferir sob a trava, antes de descartar, se alguma entrada ainda guarda esse objeto.
- **Teste:** `regravar em paralelo nao descarta valor em uso` (reproduz a intercalação de forma determinística, dentro do `tryReserve`)

Sem defeito novo encontrado em `VariantSelector.root`, `KvCacheManager.append`, `SmartModelLoader.expire` e `AllocationCoordinator.quick`.

## 3. Segurança

- **SG-003: SUSTENTADO.** O diff não traz permissão, manifesto nem dependência. Os `gradle.lockfile` continuam iguais aos de `thermal`, salvo o comentário da linha 4. O relatório de vulnerabilidades não mudou: 0 em execução e 7 só em desenvolvimento, que precisam constar como limitação. Não refiz a consulta, por falta de rede.
- **SG-006: SUSTENTADO.** Nenhum achado grave aberto. O diff não acrescenta log de produção, rede, reflexão nem encerramento de outros aplicativos. O estado salvo mantém os mesmos campos; agora também é gravado no `start()`.
- **S1 (TOCTOU no mapa):** continua. Está documentado em `SECURITY.md`, mas o código ainda aceita qualquer diretório. BAIXO.
- **S2 (tokens no heap):** corrigido junto com o B4.
- **S3 (`held()` expõe `owner`):** continua. BAIXO.
- **Texto a corrigir em `SECURITY.md`:** a linha "Consumidor com defeito na emergência", por causa do N2.

**Veredito de segurança: APROVADO.**

## 4. Critérios SR-08 a SR-16

SR-11.4 foi ignorado por exigir aparelho físico.

| Critério | Situação | Motivo ou ressalva |
|---|---|---|
| SR-08.1 | SUSTENTADO | O pico medido só existe se alguém chamar `recordPeak`; em produção ninguém chama |
| SR-08.2 | SUSTENTADO | |
| SR-08.3 | SUSTENTADO | |
| SR-08.4 | SUSTENTADO | |
| SR-09.1 | SUSTENTADO | |
| SR-09.2 | SUSTENTADO | |
| SR-09.3 | SUSTENTADO | |
| SR-09.4 | SUSTENTADO | |
| SR-10.1 | SUSTENTADO | |
| SR-10.2 | SUSTENTADO | A demanda prevista é o uso recente com decaimento |
| SR-10.3 | SUSTENTADO | Agora cobrado, com atraso de até cerca de 30 s em NORMAL |
| SR-10.4 | SUSTENTADO | |
| SR-11.1 | SUSTENTADO | Vale para o mapeamento do próprio repositório; uma `MappedSource` que copie não é detectada (B5) |
| SR-11.2 | SUSTENTADO | Vale no instante da conferência (S1) |
| SR-11.3 | SUSTENTADO | |
| SR-12.1 | SUSTENTADO | |
| SR-12.2 | SUSTENTADO | Supõe métrica em que maior é melhor, agora documentado |
| SR-12.3 | SUSTENTADO | |
| SR-12.4 | SUSTENTADO | |
| SR-13.1 | SUSTENTADO | |
| SR-13.2 | SUSTENTADO | Falta teste para a limpeza das cópias de tokens |
| SR-13.3 | SUSTENTADO | |
| SR-13.4 | SUSTENTADO | |
| SR-14.1 | SUSTENTADO | |
| SR-14.2 | SUSTENTADO | A segunda devolução é ignorada em silêncio, não recusada com erro |
| SR-14.3 | SUSTENTADO | |
| SR-14.4 | SUSTENTADO | Sem pressão, os parados não vencem (N1) |
| SR-15.1 | SUSTENTADO | |
| SR-15.2 | SUSTENTADO | |
| SR-15.3 | SUSTENTADO | Com o anterior em uso, a liberação ocorre no fim desse uso |
| SR-15.4 | SUSTENTADO | Por `NativeResources.leaks()`; o relatório exportado omite o dono de propósito |
| SR-16.1 | SUSTENTADO | |
| SR-16.2 | SUSTENTADO | |
| SR-16.3 | **NÃO SUSTENTADO** | Uma entrada em uso pode receber `onDropped` em regravação concorrente (N4) |
| SR-16.4 | SUSTENTADO | M2 corrigido; se `onDropped` lançar exceção que não seja `RuntimeException`, reduções seguintes se perdem (N2) |

## Limitações
- Rodei só `:memory-core:test`. Não executei testes Android, lint, emulador nem os testes de política em Python.
- As mudanças de `MemoryHost`, `SystemReserve` e da fila do coordenador foram lidas só no que toca meu escopo e a segurança.
- "Sustentado" significa que o código e os testes apoiam o critério e que não achei contraexemplo; não é prova em aparelho.
