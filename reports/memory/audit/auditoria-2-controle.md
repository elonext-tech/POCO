# Segunda conferência do Pilar 05, commit ede81f2: REPROVADO

- **Testes atuais:** a suíte `:memory-core:test` passa inteira (213 testes, 0 falhas), incluindo os meus 14.
- **Testes novos:** escrevi 7, e os 7 falham. Estão em `<cópia da auditoria>/aud3/memory-core/src/test/kotlin/com/elonext/poco/memory/audit/SecondControlAuditTest.kt`.
- Não alterei produção nem fiz commit.

Abreviações: AC = `governor/AllocationCoordinator.kt`, MC = `MemoryController.kt`, MH = `MemoryHost.kt`.

## Situação dos achados anteriores

A mudança em `aviso nao espera o disco` é **legítima**: a gravação de `start()` é síncrona e documentada para rodar fora da thread principal. O teste ainda prende a gravação do primeiro aviso e mede o segundo.

| Achado | Situação |
|---|---|
| G1, releitura com reserva ativa | Corrigido (`wake()` após a concessão) |
| G2, limite antigo depois do novo | Corrigido em `Registered.deliver`. Resta a origem do percentual (N5) |
| G3, sessão hospedada e disponível | **Parcial**. O crescimento informado já desconta, mas a admissão ainda não informada não conta em lugar nenhum (N1) |
| M1, pedido impossível bloqueia | **Parcial**. Corrigido por bytes, continua pelo limite de modelos pesados (N2) |
| M2, espera em NORMAL | Corrigido |
| M3, sonda derruba comando rápido | **Parcial**. Resta uma corrida no fim da sonda (N3) |
| M4, aviso espera o disco | Corrigido |
| M5, percentual térmico sobre o teto | Corrigido |
| M6, `cleanStop` | Corrigido |
| M7, aviso crítico apagado | **Parcial**. Corrigido para interface oculta e segundo plano; `onLowMemory` ainda rebaixa (N4) |
| M8, limpeza inútil | Corrigido para pedido maior que o orçamento e para "Há pedido na frente" |
| M9, temperatura sob trava | **Parcial**. O coordenador está limpo, mas `mode(GAME)` ainda chama sob a trava do controlador (N6) |
| M10, jogo e tarefa em andamento | Corrigido por classe. Uma tarefa CONVERSATION com `kind = MODEL` já em curso continua, porque `RunningTask` só guarda a classe (lido, sem teste) |
| B1, `run()` com 64 tarefas | Corrigido |
| B2, voz e fila cheia | Corrigido, com teste próprio |
| B3, queda causada pela própria IA | **Parcial** (N7). A janela de 600 pontos está correta |
| B4, histórico de quedas apagado | Corrigido, por leitura (`profiled`) |
| B5, reserva sem RAM física | Corrigido, por leitura |
| B6, espera de JAVA_HEAP | Corrigido, por leitura (`pendingWaits` chama `limitsChanged`) |
| B7, `close()` e `run()` | Corrigido, por leitura |

B8 e B9 não estavam na sua lista e continuam como estavam.

## Achados novos ou restantes

Não achei nenhum GRAVE novo.

### MÉDIO

**N1. A admissão hospedada some da conta ao fechar.** AC, `HeldLease.close()`.
- **Causa:** `open = false` vem antes de `hostedLeases()`, e `bytes` devolve 0 quando `!open`. A linha que manteria a sessão contada "até o Neural Engine informar de novo" não faz nada. O defeito já existia em 89af905 e eu não o vi; na primeira auditoria descrevi essa parte como se funcionasse.
- **Efeito:** entre a admissão e o registro da sessão, um pedido direto pode usar a mesma memória. A janela normal é curta, porque o engine registra a vaga antes de carregar.
- **Correção:** calcular antes de `open = false` e registrar também `grown`/`grownAtNs`. Sem isso, a informação seguinte do engine terá crescimento zero e G3 volta.
- **Teste:** `admissao hospedada segue contada ate o engine informar` (esperado 60 MB, veio 0).

**N2. Modelo barrado por `maxHeavy` segura todos os leves.** AC, final de `refusal()`.
- **Cenário:** conversa com MODEL de 10 MB na fila e `maxHeavy = 0`, que é o caso do nível elevado. Depois de 8 ultrapassagens, um pedido de 1 MB é recusado com zero bytes reservados, até o prazo do modelo.
- **Correção:** só dar a vez a quem está barrado apenas por memória. Pela leitura, vale também para espera de JAVA_HEAP.
- **Teste:** `modelo barrado pelo limite de pesados nao segura os leves`.

**N3. Comando rápido recusado quando a sonda acaba na hora errada.** MH `quick()`.
- **Cenário:** o comando é recusado porque a sonda ocupa a vaga. Antes de ele olhar `probes` e `probing`, a sonda termina. Ele encontra a fila vazia e `probing = false`, e devolve a recusa antiga com uma vaga livre.
- **Correção:** ler um contador de sondas antes da primeira tentativa e repetir se ele mudou, ou sempre repetir uma vez sob a trava depois de uma recusa.
- **Teste:** `comando rapido recusado pela sonda tenta de novo mesmo se ela acabou` (duas threads, ordem forçada).

**N4. `onLowMemory` rebaixa um aviso crítico válido.** MC `onSignal`.
- **Causa:** RUNNING_CRITICAL seguido de BACKGROUND_PRESSURE, que vale ELEVATED, substitui o crítico. Aos 25 s o nível já é ELEVATED.
- **Correção:** manter o prazo de cada aviso por gravidade e usar o maior ainda vivo.
- **Teste:** `onLowMemory nao rebaixa um aviso critico`.

**N5. Percentual térmico antigo substitui o novo.** MC `percent()`.
- **Causa:** a leitura de `temperature()` e a escrita em `percentNow` não são ordenadas. Quem leu 100 e atrasou grava por cima de 20.
- **Efeito:** o consumidor fica com 960 MB em vez de 192 MB até a próxima reavaliação. O próximo pedido pelo `broker` relê o percentual e se corrige; os consumidores, não.
- **Ressalva:** provado por reentrada, não por estresse.
- **Correção:** numerar as leituras e descartar a mais antiga, ou reler depois de gravar e repetir se mudou.
- **Teste:** `percentual antigo nao substitui o novo`.

**N6. Temperatura consultada com a trava do controlador em modo de jogo.** MC `mode()`.
- **Causa:** `cancel(...) { it !in limits().tasks }` roda o filtro dentro de `synchronized(lock)`, e `limits()` chama `percent()`. Introduzido por esta correção.
- **Correção:** `val allowed = limits().tasks` antes de `cancel`.
- **Teste:** `entrar em jogo nao consulta a temperatura com a trava do controlador`. Prova a chamada com trava; não há impasse com o Thermal atual.

### BAIXO

- **N7 (provado).** Sessão registrada antes de carregar parece queda de 500 MB do aparelho: `SystemReserve.observe`. Erra para o lado cauteloso, com teto de 10% da RAM. Teste `sessao registrada antes de carregar nao parece queda do aparelho`.

Só por leitura, **sem prova**:
- **N8.** Se uma leitura ocorre depois de a sessão ser registrada e antes de a memória ser alocada, `grown` é zerado e o disponível volta a parecer livre. Sessões não têm equivalente a `commit()`. Se confirmado de ponta a ponta, é MÉDIO.
- **N9.** `start()` regrava as sugestões antigas com hora nova, e o vencimento de 24 h nunca chega se o aplicativo abre todo dia.
- **N10.** `NeuralMemory.expire()` mede ociosidade só por execuções: um modelo pré-carregado depois de longa inatividade pode ser descarregado no despertar seguinte.

## Critérios

"Físico" foi ignorado, como pedido.

| Componente | Sustentado | Não sustentado |
|---|---|---|
| SR-01 | 01.1, 01.2, 01.3, 01.4 | nenhum |
| SR-02 | 02.1, 02.2, 02.3 | nenhum |
| SR-03 | 03.1, 03.2, 03.3 | nenhum |
| SR-04 | 04.2, 04.3, 04.4 | **04.1**: N4, o maior risco ainda válido não prevalece |
| SR-05 | 05.1, 05.2, 05.3 | nenhum |
| SR-06 | 06.2, 06.4 | **06.1**: N1, a admissão em curso não entra nas reservas ativas. **06.3**: N5, limite acima do térmico entregue a consumidor |
| SR-07 | 07.1, 07.2, 07.3 | nenhum |
| SR-17 | 17.1 | **17.2** e **17.4**: N3, recusa por corrida. **17.3**: N2 |
| SR-18 | 18.2, 18.3, 18.4 | **18.1**: N1 |
| SR-19 | 19.1, 19.2, 19.3, 19.4 | nenhum |
| SR-20 | 20.1, 20.2, 20.3, 20.4 | nenhum |
| SR-21 | 21.2, 21.3 | **21.1**: a tarefa de conversa com modelo pesado já em curso não é suspensa. Lido, sem teste; depende de o dono aceitar suspensão só por classe |
| SR-22 | 22.1, 22.2, 22.3, 22.4 | nenhum |
| SR-23 | 23.1, 23.2, 23.3 | nenhum. Ver N9 quanto a "antigo" |
| SR-24 | 24.2 | **24.1** e **24.3**, abaixo |
| SR-25 | nenhum ainda | **25.1** a **25.4**, abaixo |

Limites do que marquei como sustentado:
- 01.1, 19.4, 20.4, 21.3 e 22.4 vêm da leitura do código do meu escopo; não fiz varredura automática do repositório.
- 02.1, 02.3, 03.3 e 04.2 dependem também dos testes do módulo Android, que não executei.
- 24.2 está provado no computador, com 500 ciclos nativos, de buffer e de cache. Há ainda um teste de 200 ciclos de modelo, do qual só vi o nome. Crescimento real de memória só é medido no teste instrumentado, que não rodei.

**SR-24.1, por que não.** A ferramenta mede pico de **RSS**, não de PSS (`CycleReport` não tem PSS). Os heaps aparecem só numa leitura avulsa do diagnóstico, não por ciclo. Não há tempo de carga nem latência fria e quente de modelo. A memória após descarga e os ciclos existem, mas com `SharedMemory`, não com modelo.
- **O que falta:** PSS antes, no pico e depois; heap Java e nativo nos mesmos pontos; tempo de carga; primeira e segunda execução de um modelo real; e esses campos no JSON de `memory_physical.py`.

**SR-24.3, o que precisa constar:**
- Commit e ambiente explícito (computador, emulador ou aparelho) e SDK.
- Número de amostras, mediana e p95 de `limits`, `reserve`, `localCommand` e `refresh`.
- Memória residente antes e depois.
- Instant Response sem Smart RAM, com ele e em nível crítico, mais o acréscimo calculado.
- Aviso de que computador e emulador não representam um POCO.
- O arquivo gerado pela execução, não números copiados à mão.

**SR-25, o que precisa constar:**
- **25.1:** quem revisou, declaração de que não implementou, e um veredito para cada um dos 25 componentes. Hoje há vereditos por critério só do meu escopo.
- **25.2:** tabela cenário → teste → autor. Os arquivos de `scenario/` cobrem 01 a 22, mas o repositório não me mostrou quem os escreveu.
- **25.3:** quantas repetições, sementes e falhas injetadas. O cenário 13 usa 10 sementes, mas roda em threads reais: as entradas se repetem, a intercalação não. O relatório precisa dizer isso ou incluir ordem forçada, como nos testes de auditoria.
- **25.4:** **não pode ser afirmado agora**, com N1 a N6 abertos. Precisa listar cada achado, a correção, o teste e uma nova conferência.

## Limitações

- Prazo de 6 minutos. Não rodei os testes de `:memory`, nem emulador ou aparelho, nem o roteiro em Python.
- Do diff, não revisei a fundo `cache/`, `model/`, `resource/` e `tensor/`, que estão fora do meu escopo. De `ModelScenariosTest` vi só os nomes dos testes.
- Não sei quanto dura, na prática, a janela de N1 e de N3.
