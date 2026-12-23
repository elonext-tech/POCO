# Auditoria do Pilar 05: SR-01 a SR-07 e SR-17 a SR-24

Commit 89af905. Os 14 testes que escrevi falham no código atual. Todos estão em `<cópia da auditoria>/aud1/memory-core/src/test/kotlin/com/elonext/poco/memory/audit/ControlAuditTest.kt`. Não alterei o código de produção.

Caminhos relativos a `memory-core/src/main/kotlin/com/elonext/poco/memory/`: AC = `governor/AllocationCoordinator.kt`, MC = `MemoryController.kt`, MH = `MemoryHost.kt`. As linhas são aproximadas (±2).

## GRAVE

**G1. Reserva ativa em nível NORMAL não agenda releitura.** MC `schedule()` ~468, `admit` ~329, `limits()` ~191.
- **Cenário:** `start()` em NORMAL, reserva de 100 MB, e a memória disponível cai para 300 MB (limite do Android: 400 MB). Depois de 5 min o nível ainda é NORMAL.
- **Causa:** o `SamplingPlanner` promete releitura a cada 30 s com reserva ativa. Mas `schedule()` só roda em `evaluate()`, e a reserva é concedida depois dele.
- **Efeito:** se nenhum aviso ou pedido novo chegar, não há emergência com modelo em uso, e a leitura vencida segue publicada como NORMAL. Desde o Android 14 é pior, porque a pressão em uso só vem da leitura (o próprio código diz isso em `TRIM_REDUCED`).
- **Correção:** reagendar quando o número de reservas passar de 0 para 1, e quando a fila deixar de estar vazia.
- **Teste:** `reserva ativa em nivel normal tem releitura`.

**G2. Limite antigo entregue depois do novo.** MC `evaluate()` ~411-415.
- **Cenário:** uma avaliação NORMAL está avisando os consumidores. No meio, outra avaliação chega a CRITICAL e avisa todos. A primeira continua e entrega ao segundo consumidor os limites de NORMAL.
- **Efeito:** o consumidor fica com 175 MB de cache em nível crítico até a próxima mudança de limites. É relaxamento indevido.
- **Ressalva:** o teste provoca a ordem por reentrada, numa só thread. Com duas threads a janela é a mesma, por leitura do código.
- **Correção:** serializar a entrega e descartar a que tiver `sequence` antigo, ou entregar sempre `limits()` atual e repetir se mudou.
- **Teste:** `limite antigo nao chega depois do novo`.

**G3. A sessão do Neural Engine não desconta do disponível.** AC ~128 (`unseen`).
- **Cenário:** a leitura mostra 600 MB livres. Uma sessão hospedada de 500 MB abre depois dela. Um pedido direto de 400 MB é aceito: 900 MB sobre 600.
- **Causa:** `unseen` só soma as reservas em `held` e ignora o crescimento de `hostedBytes`. O orçamento também não barra, porque é `livre + reservado`. A janela é a validade da leitura (`freshMs`, 1 s).
- **Correção:** guardar o instante do aumento de `hostedBytes` e somar a `unseen` o que cresceu depois da leitura. Outra saída é forçar uma leitura quando ele crescer.
- **Teste:** `sessao hospedada aberta depois da leitura desconta do disponivel` (direto no coordenador).
- **Não provado:** entre `host.admit` e a abertura da sessão, `hosted()` pode sobrescrever `hostedBytes` com o valor antigo do engine. Nesse intervalo a admissão não estaria contada em lugar nenhum do coordenador.

## MÉDIO

**M1. Pedido impossível bloqueia os que cabem.** AC ~134.
- **Cenário:** orçamento de 100 MB e um pedido de 1000 MB na fila com prazo de 1 h. Depois de 8 ultrapassagens, todo pedido da mesma classe ou de classe inferior é recusado ("Há pedido na frente"), com zero bytes reservados.
- **Efeito:** o bloqueio dura até o prazo do pedido, e `timeoutMs` não tem teto.
- **Correção:** só dar a vez a quem cabe no orçamento vazio, recusar na hora quem excede o teto e limitar o prazo.
- **Teste:** `pedido que nunca cabe nao bloqueia os que cabem`.

**M2. Quem espera em NORMAL não percebe memória liberada.** MC ~468.
- **Causa:** o agendamento não considera a fila. Sem reserva ativa não há releitura, e a espera vai até o prazo mesmo com 6 GB livres.
- **Correção:** a mesma de G1.
- **Teste:** `espera em nivel normal percebe memoria liberada`.

**M3. A sonda de vagas derruba o comando rápido.** MH `fits()` ~81 e `admit` ~57.
- **Cenário:** com `maxConcurrency = 2`, a sonda ocupa as duas vagas do POCO Engine por um instante. Um comando CRITICAL de 1 MB, que passa sem a trava, recebe "Limite de 2 operações simultâneas".
- **Efeito:** um trabalho comum recusa um comando local.
- **Correção:** não sondar com vagas reais, ou fazer o comando rápido esperar a trava ou repetir depois dela.
- **Teste:** `comando rapido passa durante a sonda`.

**M4. O aviso do Android espera o disco.** MC `persist()` ~482-484.
- **Causa:** o comentário diz que "o disco fica para depois", mas `synchronized(saving) { ++saveTurn }` usa a trava que a gravação mantém durante a E/S.
- **Efeito:** o segundo aviso, na thread principal, fica preso enquanto a gravação durar (risco de ANR).
- **Correção:** `AtomicLong` para o turno.
- **Teste:** `aviso nao espera o disco`.

**M5. O percentual térmico não limita o teto do engine.** MC `limits()` ~209 e `MemoryBudget.kt` ~39.
- **Cenário:** engine com 200 MB e temperatura em 50%. O orçamento continua em 200 MB, porque o percentual só reduz o orçamento próprio e o teto entra por `min` depois.
- **Efeito:** as reservas diretas ultrapassam o limite que o Thermal Control aplica à mesma política (100 MB). A via do Neural Engine está correta, porque o `ThermalHost` aplica o percentual por fora.
- **Correção:** aplicar o percentual também ao teto.
- **Teste:** `teto termico vale sobre o teto do engine`.

**M6. `cleanStop` fica verdadeiro depois de uma morte.** MC `start()` ~225.
- **Cenário:** parada limpa, novo `start()`, processo morto. O reinício seguinte devolve `cleanStop = true`, porque `start()` não marca a execução como em curso.
- **Correção:** gravar `cleanStop = false` ao iniciar.
- **Teste:** `parada limpa anterior nao encobre encerramento posterior`.

**M7. "Interface oculta" apaga um aviso crítico ainda válido.** MC `onSignal` ~349.
- **Causa:** há um só campo `trim`. RUNNING_CRITICAL seguido de UI_HIDDEN perde o crítico, que deveria valer 30 s. Aos 25 s o nível já é ELEVATED.
- **Alcance:** Android 13 ou anterior, ao sair do aplicativo.
- **Correção:** manter o aviso mais grave até vencer; UI_HIDDEN e BACKGROUND não substituem.
- **Teste:** `interface oculta nao apaga aviso critico ainda valido`.

**M8. Pedido que nunca caberia esvazia tudo o que está ocioso.** MC `admit` ~334.
- **Cenário:** um pedido BACKGROUND maior que o orçamento descarrega caches e modelos ociosos e é recusado assim mesmo. Repetido, provoca recarga contínua.
- **Correção:** só liberar se o pedido couber no teto depois da liberação; pela mesma lógica, não liberar quando a recusa é "Há pedido na frente".
- **Teste:** `pedido impossivel nao esvazia o que esta ocioso`.

**M9. Código de terceiros chamado com trava.** MC `percent()` ~205, via AC ~111 e MC `snapshot()` em `evaluate()`.
- **Causa:** a função de `followTemperature` roda com a trava do coordenador e, por leitura, também com a do controlador.
- **Efeito:** se ela esperar uma trava de quem chama `reconsider()`, há impasse. O `ThermalController.limits()` atual não toma a trava do controlador térmico, então o impasse não ocorre hoje por esse caminho.
- **Correção:** ler o percentual antes de entrar nas travas e guardá-lo.
- **Teste:** `temperatura e consultada fora das travas` (prova a chamada com trava, não o impasse).

**M10. Modo de jogo não suspende tarefa pesada em andamento.** MC `mode()` ~267.
- **Causa:** só os pedidos novos são recusados. Uma tarefa REASONING já iniciada por `run()` continua. A KDoc diz "Jogo suspende a IA pesada".
- **Correção:** cancelar as tarefas fora de `limits.tasks`, ou corrigir a promessa e o critério. É decisão do dono.
- **Teste:** `jogo suspende tarefa pesada em andamento`.

## BAIXO

- **B1 (provado).** `run()` recusa comando local quando já há 64 tarefas: MC ~310. Teste `comando local por run passa com 64 tarefas`. Correção: isentar LOCAL_COMMAND.

Os seguintes vêm só da leitura do código, **sem prova**:
- **B2.** 32 esperas BACKGROUND enchem a fila e uma espera de VOZ recebe QUEUE_FULL: AC ~77.
- **B3.** A maior queda observada inclui o que a própria IA carregou, e isso aumenta a reserva: `SystemReserve.observe`. Além disso, 64 pontos a cada 2 s cobrem cerca de 2 min, não os 10 da janela.
- **B4.** Com perfil automático, se a leitura vencer e `reconsider()` rodar, a próxima leitura recria `SystemReserve` e apaga o histórico de quedas: MC ~370.
- **B5.** Sem RAM física informada, `SystemReserve.bytes` devolve só o limite do Android e ignora o modo de jogo.
- **B6.** Espera de JAVA_HEAP não é acordada quando só o heap Java melhora: AC `pump`.
- **B7.** `close()` do controlador faz `run()` lançar `CancellationException` a quem não foi cancelado.
- **B8.** `release()` dos consumidores (fechar modelos) roda na thread do aviso, que é a principal: MC `onSignal` ~358.
- **B9.** `VoiceMemoryPolicy.keepEssential()` não alcança um modelo SPEECH cuja reserva ainda está em curso.

## Ordem da emergência e contas do coordenador

- **Ordem da emergência:** correta (bloquear, cancelar, cache, buffers, modelo ocioso, reduzir). Os limites críticos já valem antes do primeiro passo, e cada vítima é cancelada uma vez. O cancelamento não é aguardado: modelo ainda em uso pela tarefa cancelada não sai no passo IDLE_MODEL e depende da descarga posterior do dono.
- **Devolução:** não achei devolução dupla nem reserva abandonada em prazo, cancelamento ou fechamento de `reserve()`.
- **Conta de orçamento:** `hosted`/`hostedBytes` não é contado em dobro. O defeito está no disponível (G3).

## Veredito: REPROVADO

**Critérios não sustentados:**

| Critério | Motivo |
|---|---|
| SR-04.1 | M7 |
| SR-04.3 | G1: leitura vencida mantém NORMAL |
| SR-04.4 | G1: o aumento não é percebido |
| SR-06.1 | G3 |
| SR-06.3 | M5 |
| SR-07.2 | B4, não provado |
| SR-07.3 | B5, não provado, só sem RAM física informada |
| SR-17.2 | M3, B1 |
| SR-17.3 | M1; os testes existentes não cobrem pedido maior que o orçamento |
| SR-17.4 | M3, sob concorrência |
| SR-18.1 | G3, quanto ao disponível no aparelho |
| SR-21.1 | M10, conforme a interpretação de "suspensa" |
| SR-22.3 | G2: um consumidor pode voltar a limite frouxo durante a pressão |
| SR-24.1 | `MemoryBenchmark` mede só limites, reserva, comando, releitura e memória residente. Não mede PSS de pico, heaps, carga, latência fria e quente nem memória após descarga. Há um teste instrumentado (`MemoryHomologationTest`) que não li por inteiro |
| SR-24.3 | Não achei resultado publicado em `reports/memory` (só licenças, SBOM e vulnerabilidades) |

M4 e M6 não violam a letra de nenhum critério, mas contrariam o comentário e o significado do campo.

## Limitações da auditoria

- O prazo era de 9 minutos: a leitura foi integral no escopo de `memory-core` e do módulo Android, mas não nos testes existentes, dos quais vi sobretudo os nomes.
- Não rodei a suíte completa, nem testes do módulo Android, em emulador ou em aparelho.
- As corridas foram provadas por intercalação forçada, sem teste de estresse.
- Modelos, KV, cache, tensores e recursos nativos estão fora deste escopo.
