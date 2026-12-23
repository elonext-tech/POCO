# Auditoria do Pilar 05: SR-08 a SR-16 e segurança do pilar (commit 89af905)

**Resultado:** nenhum achado GRAVE, 4 MÉDIOS e 8 BAIXOS. Os componentes SR-08 a SR-16 ficam **REPROVADOS** até corrigir M1 a M4. A segurança fica **APROVADA**, com veredito próprio na Parte 2.

Os testes estão em `<cópia da auditoria>/aud2/memory-core/src/test/kotlin/com/elonext/poco/memory/audit/ResourcesAuditTest.kt`. São 8 testes, e os 8 falham na asserção que prova o defeito. Não alterei código de produção. Os caminhos abaixo são relativos a `memory-core/src/main/kotlin/com/elonext/poco/memory/`.

## Parte 1: componentes SR-08 a SR-16

### MÉDIO

**M1. O prazo de inatividade dos modelos nunca é cobrado.** `model/SmartModelLoader.kt:319-327, 375-385`; `MemoryController.kt:468-477`
- **Cenário:** aparelho em NORMAL, modelo usado uma vez e devolvido. `releaseIdle()` só roda em `limits()`, que só é chamado quando os limites mudam. O tempo que ele devolve ("em quantos ms o próximo vence") não é usado por nenhum código de produção; fora do carregador, só testes o chamam.
- **Efeito:** com prazo de 180 s, o modelo continuava carregado depois de 24 h simuladas. Memória e reserva ficam presas até haver pressão ou mudança de limite.
- **Correção:** agendar um despertar único ao ficar ocioso. Pode ser o controlador incluindo no `schedule()` o próximo vencimento dos consumidores, ou o carregador com escopo próprio. Sem modelo ocioso, nada fica agendado.
- **Teste:** `modelo ocioso vence sozinho no nivel normal`

**M2. Limite antigo pode sobrescrever o mais novo nos consumidores.** `MemoryController.kt:409-417` (entrega em 412); recebido em `CostAwareCache.limits`, `TensorPool.limits`, `SmartModelLoader.limits` e `KvCacheManager.limits`
- **Cenário:** a thread A calcula limites NORMAL e atrasa na entrega. A thread B calcula CRITICAL e entrega. Depois A entrega NORMAL. `publish()` protege o estado pela sequência, mas a entrega aos consumidores não tem essa proteção.
- **Efeito:** com o estado em CRITICAL (teto de cache zero), o cache voltou a aceitar 1 MB. O valor relaxado fica até a próxima mudança de limite. O carregador também passaria a usar o prazo do nível antigo. O coordenador continua limitando quem reserva nele, por isso não é GRAVE. Um `CostAwareCache` sem `broker` não tem essa segunda barreira.
- **Correção:** serializar a entrega e descartar sequência menor que a última entregue a cada consumidor. Chamar os consumidores fora da trava `lock`. `register()` (linha 282) lê e entrega os limites sem ordem do mesmo modo (não provado à parte).
- **Teste:** `limite antigo nao substitui o mais novo no consumidor`

**M3. Reserva gratuita de comando local fica presa no pool e fura o orçamento.** `tensor/TensorPool.kt:75-80, 120-130`, combinado com `governor/AllocationCoordinator.kt:116-117, 141-142`
- **Cenário a:** 8 buffers pedidos como `LOCAL_COMMAND` são devolvidos e ficam parados, ainda ocupando as 8 vagas gratuitas (`MAX_LOCAL`). Com o orçamento cheio, um comando local de 1 KB é recusado com `OVER_BUDGET`. `MemoryController.admit` (linha 334) devolve a recusa de comando local sem tentar liberar memória.
- **Cenário b:** um buffer de 4 MB criado por comando local é reaproveitado por CONVERSATION com orçamento de 1 MB. Ele é entregue, e `heldBytes` informa 0.
- **Efeito:** quebra a regra fixa de que comandos simples continuam em qualquer nível, e a contagem fica abaixo do real. Pela leitura do código, `CostAwareCache.put(priority = LOCAL_COMMAND)` com até 4 MB por entrada tem o mesmo problema (não provado).
- **Correção:** não guardar no pool blocos com reserva gratuita, ou refazer a reserva pelas regras comuns ao guardar e ao reaproveitar. Reservas de `kind` CACHE nunca devem ser gratuitas.
- **Testes:** `buffer parado de comando local nao tira a vaga dos comandos` e `buffer de comando local reaproveitado por conversa conta no orcamento`

**M4. Tarefa suspensa recebe buffer reaproveitado.** `tensor/TensorPool.kt:75-80`
- **Cenário:** VISION está fora das tarefas permitidas (como em ELEVATED). Um pedido novo é recusado. Se houver um buffer parado do mesmo tamanho, tipo e alinhamento, ele é entregue sem consultar o coordenador.
- **Efeito:** a suspensão por nível é contornada. A reserva também mantém a classe do primeiro dono, então o diagnóstico informa a tarefa errada.
- **Correção:** o pool deve guardar `limits.tasks` e recusar antes de reaproveitar, ou o coordenador deve oferecer a troca de tarefa da reserva.
- **Teste:** `tarefa suspensa nao recebe buffer reaproveitado`

### BAIXO

- **B1. Regravar o mesmo objeto o descarta.** `cache/CostAwareCache.kt:92-97, 130-142`. `put(k, v)` seguido de `put(k, v)` com custo novo chama `onDropped(v)`, e o cache continua servindo `v`. Se `onDropped` fecha ou recicla, entrega recurso fechado. Correção: não descartar quando `old.value === value`. Teste: `guardar de novo o mesmo valor nao o fecha`.
- **B2. A perda de qualidade não acumula na cadeia de variantes.** `model/VariantSelector.kt:63-68`. Com f32 0,90, f16 0,86 e i8 0,82 (origem declarada: f16), limite de 0,05, o i8 é escolhido com perda real de 0,08. Correção: seguir `baseline` até a raiz. Teste: `perda acumulada na cadeia de variantes respeita o limite`. O cálculo também supõe que métrica maior é melhor; uma taxa de erro inverteria a decisão (não provado).
- **B3. KDoc falso em `NativeSlot`.** `resource/NativeResources.kt:165-168`. Diz que a troca impede os dois recursos de ocupar memória juntos. Se o anterior estiver em uso, os dois coexistem. As duas reservas são contadas, então o orçamento é respeitado. Correção: esperar o último uso ou corrigir o texto. Teste: `troca nao deixa os dois recursos juntos`.
- **B4. Cópias antigas dos tokens não são apagadas.** `model/KvCacheManager.kt:102, 115`. `copyOf` deixa no heap o vetor anterior com tokens da conversa, e `dispose()` só zera o atual. Correção: `fill(0)` no antigo. Visto no código, sem teste.
- **B5. Cópia direta passa por mapeamento.** `model/MappedModelRepository.kt:84`. Só o buffer no heap é recusado; uma `MappedSource` que devolva `allocateDirect` é aceita sem nota. Correção: exigir `MappedByteBuffer`. Visto no código, sem teste.
- **B6. Buffer direto no Android pode contar no heap Java (não provado).** Pelo que conheço do ART, `ByteBuffer.allocateDirect` usa memória não móvel do heap gerenciado. TENSOR e KV_CACHE não passam pela conferência de `JAVA_HEAP` do coordenador. O estouro é contido (`OutOfMemoryError` vira recusa), mas a decisão chega tarde. Conferir em aparelho.
- **B7. A reserva volta antes da memória real (não provado).** Pool, KV e mapas dependem do coletor para sair. `release()` informa bytes soltos que o sistema pode ainda não ter de volta. Merece constar no KDoc.
- **B8. Limpeza na thread principal (não provado).** Os avisos do Android executam ali a leitura de `/proc/meminfo`, a zeragem do KV e o `close()` dos modelos (`MemoryController.kt:345-362`). O custo não foi medido.

### Conferido sem defeito encontrado
- **Carregador:** carga única compartilhada, cancelamento, substituição por prioridade, fechamento durante a carga, ordem de limpeza e devolução única.
- **Recursos nativos:** contagem de usos e liberação em cada caminho de saída.
- **KV:** isolamento por sessão e `endSession` durante a abertura.
- **Cache:** aritmética do teto e entradas em uso.
- **Travas:** nos componentes do escopo, não encontrei código de terceiros chamado com trava. O `NativeSlot` mantém o `Mutex` de troca durante `create`.

### Veredito dos componentes: REPROVADO

| Critério não sustentado | Motivo |
|---|---|
| SR-10.3 | O prazo é calculado e cai com a pressão, mas nada o cobra em nível estável (M1) |
| SR-12.2 | Perda acumulada acima do limite é aceita (B2); depende de "perda" ser contra a origem direta ou o modelo original |
| SR-14.1 | O critério literal (tamanho, tipo e alinhamento) está sustentado; o reaproveitamento ignora orçamento e suspensão (M3, M4) |
| SR-16.4 | A redução pode ser desfeita por entrega atrasada (M2) |

**Sustentados com ressalva:**
- **SR-11.1:** B5.
- **SR-13.2:** os buffers são apagados; restam cópias dos tokens (B4).
- **SR-14.2:** devolver duas vezes é ignorado em silêncio, não "recusado".
- **SR-15.4:** dono e tamanho aparecem em `NativeResources.leaks()`, mas não em `MemoryDiagnostics.report()/export()`, que omite o dono de propósito. Definir a qual diagnóstico o critério se refere.
- **SR-08.1:** `recordPeak` não tem chamador de produção; o pico fica ausente, o que é honesto, até alguém medi-lo.

## Parte 2: segurança do pilar inteiro (SG-006 e SG-003)

| Item | Resultado |
|---|---|
| Permissões | `memory` não tem `AndroidManifest.xml`: nenhuma permissão ou componente. Não conferi o manifesto mesclado do AAR |
| Segredos | Nenhum encontrado na busca em `memory`, `memory-core`, `reports/memory` e no roteiro de homologação |
| Diagnóstico | Sem nome do dono; só tipo, tarefa, bytes e idade. As falhas usam rótulos fixos |
| Estado salvo | Só versão, hora, nível, até 8 ids validados e `cleanStop`. Fica em `noBackupFilesDir`, com gravação atômica, teto de 4 KB e descarte se corrompido, antigo ou futuro |
| Logs | Nenhum em produção; `Log.i` só no teste instrumentado |
| Caminhos | Nome por lista permitida, `..` recusado e caminho canônico dentro do diretório; link simbólico para fora é recusado |
| SHA-256 | Calculado sobre o próprio mapa entregue. Conteúdo divergente dá `MODEL_UNTRUSTED` e não cai no carregamento alternativo, que também confere o hash |
| Outros aplicativos | Nenhum encerramento. `getHistoricalProcessExitReasons(null, …)` lê só o próprio pacote |
| Chamadas proibidas | Nenhum `System.gc`, `exec`, rede, reflexão, root ou carga de código. Há teste de política cobrindo isso |
| Dependências | `gradle.lockfile` de `memory-core` e `memory` idênticos aos de `thermal-core` e `thermal`; só muda o comentário da linha 4. Nada novo nem pago |
| Vulnerabilidades | O relatório de 23/12/2026 traz 0 em execução e 7 avisos só em desenvolvimento (guava, commons-lang3, httpclient, bouncycastle). Sem rede, não refiz a consulta |

**Achados de segurança (todos BAIXO):**
- **S1. TOCTOU no mapa** (`MappedModelRepository.kt:25-26, 54-59, 87-93`). O hash vale só no instante da conferência. Quem reescrever o arquivo no lugar muda o modelo já aprovado, e truncar causa SIGBUS. O KDoc declara isso e exige diretório privado, mas o código aceita qualquer diretório, inclusive armazenamento externo. Correção: no módulo Android, só construir a partir de `filesDir` ou `noBackupFilesDir`. Não escrevi teste, porque é limite documentado.
- **S2. Tokens da conversa deixados no heap:** é o B4.
- **S3. `AllocationCoordinator.held()` é público e expõe `owner`**, que o próprio código admite poder conter texto da pessoa. `MemoryRequest` e `KvKey` são `data class`, então `toString()` inclui dono e sessão. Não há vazamento hoje; o risco é um aplicativo registrar isso em log.

### Veredito de segurança: APROVADO
- **SG-006:** sustentado, sem achado grave aberto.
- **SG-003:** sustentado para o que vai ao usuário. O texto diz "nenhuma vulnerabilidade conhecida", e há 7 em ferramentas de desenvolvimento; registrem isso como limitação do critério.

## Limitações da auditoria
- Rodei só os testes de `audit`; não executei a suíte completa, os testes Android, o lint nem emulador.
- Revisei governor, recovery e controlador pelo que toca meu escopo e a segurança. Não revisei a fundo sensing, profile, policy e benchmark.
- Não há prova em aparelho para mmap, buffer direto no ART (B6) nem custo na thread principal (B8).
- Critérios físicos (SR-11.4, SG-009, SG-010) ficaram de fora.
