# Segunda rodada, pilar 06 (energia e segurança), src/main de 912ec5c

**Limite:** continuo sem terminal e não reexecutei nada. Registro sua correção: 180 testes no núcleo e 60 no Android. Esses números são declaração de quem implementou. Neste diretório, os XML do núcleo ainda são os das 03:09, só dos cenários, e não há XML de `FirstAuditTest`. A coluna "Falharia antes" é minha leitura do teste contra o código de 37e60e0.

## 1. Achados anteriores

| Id | Situação | Trecho que prova | Teste novo falharia antes? |
|---|---|---|---|
| E1 | resolvido | `EnergyScheduler.start()` registra o pesado em `hooks.protect` e refaz `blocked()` depois de `begin()`, na mesma trava que cria o Job (l. 152-163) | Sim, os dois (`interrupted()` nem existia; pelo comportamento também falhariam) |
| E2 | resolvido | `ensureActive()` entre `begin` e `block()`; `started` só depois (`BatteryController.kt:259-264`) | Sim |
| E3 | resolvido | `QUEUE_MS` com `hasQueue` em `schedule()` e `hooks.waiting()` ao enfileirar. O teste não usa `emit()` | Sim |
| E4 | resolvido | `SchedulerView.running`: parado, `blocked()` segura tudo. `close()` fecha o agendador antes de `stop()` | Sim no caso `stop`. O caso `close` passaria também no código antigo, porque o despachante de teste não chega a rodar o trabalho |
| E5 | resolvido | `finished()` devolve à fila quem tem `began=false`; `interrupted()` expõe os ids | Sim |
| E6 | resolvido | `MeterPoint.busy/begun` e `insideActivity`; gap `SHARED`. Só enxerga quem abre `begin()`, `heavy()` ou a fila | Sim |
| E7 | **parcial** | (b) resolvido: `range()` filtra por nível e há `LEVEL_CHANGED`. (a) só com contador múltiplo exato do degrau: ver F2 | Sim, mas usa degrau redondo (10.000) e não cobre F2 |
| E8 | resolvido | Exige `device`, compara porcentagem, tomada, estado, tensão e contador, e apaga o resumo no início. Resíduo em F3 | Sim para aparelho e campos. Apagar o resumo não tem teste |
| E9 | resolvido | `if (!isActive) return@launch` antes de contar falha (l. 214) | Sim |
| E10 | resolvido | `point()` só aceita `atNs >= since` | Sim |
| E11 | resolvido | `check(running)` e `error(...)` na recusa | Sim |
| E12 | resolvido | `INTEGRATION.md:36` descreve as duas chamadas e confere com o código | Não se aplica |
| S1 | **parcial** | Instalação sem `check=True`, `TimeoutExpired` tratado, desinstalação em `finally`. Resta F4 | Sem teste |
| S2 | resolvido | O cabeçalho do roteiro declara instalação, remoção e limpeza do log | Não se aplica |

## 2. Achados novos

| Id | Gravidade | Onde | Passos que provocam | Correção sugerida |
|---|---|---|---|---|
| F1 | **médio** | `EnergyScheduler.kt:96, 151-169`; `BatteryController.kt:345-355` | Vaga devolvida sem chamar a fila. (1) Thread 1: `submit("A", CHARGING, heavy)` reserva `running[A]` e entra em `hooks.begin()`, que consulta o Android. (2) Thread 2: `submit("C", BATTERY_OK, heavy)` recebe `Deferred("Já há trabalho pesado")`. (3) A leitura de A vê o cabo fora: `changed()` chama `pump()`, mas C ainda está barrado por A. (4) `start(A)` devolve A à fila e `submit` retorna **sem `pump()`**. Agora `running` está vazio, C pode rodar e ninguém o chama. (5) A releitura de 5 min não resolve: sem mudança de conteúdo, `changed` é falso e `scheduler.changed()` não roda. C fica preso até mudar nível, fase ou condição, ou até outro trabalho terminar. A janela é curta, mas o efeito é o de E3. | Em `submit`, chamar `pump()` quando `start()` devolver motivo. Por segurança, a releitura com fila chamar `pump()` mesmo sem mudança. Teste: `begin` falso que submete C e tira o cabo. |
| F2 | **médio** | `TaskEnergyLedger.kt:92-109, 149` | O degrau é estimado pelo máximo divisor comum dos valores absolutos. Isso falha se o contador é derivado da porcentagem com arredondamento. Exemplo: capacidade 4.873.123 µAh. Em 80% lê 3.898.498; em 79%, 3.849.767. O degrau real é 48.731, mas o divisor comum é 1, e o erro vira quase zero. Três medições na CPU sem mover o contador (energia 0) e três na GPU em que uma cruza o degrau (cerca de 195 mWh): faixas 0 e 65 mWh por execução, e a CPU é **promovida com consumo real igual**. No código antigo o zero era descartado e esse caso não promovia. Fere BI-15.2. | Usar como degrau a menor diferença não nula entre leituras, que nunca fica abaixo do degrau real, e exigir alguns degraus percorridos no lado de referência. Teste com contador truncado. |
| F3 | baixo | `battery_physical.py:58` | `plug` ausente na leitura e aparelho na tomada: `None != "NONE"` é verdadeiro e o campo conta como igual. Hoje `BatteryDeviceTest` (`assertNotNull(sample.plug)`) barra antes. | Exigir `plug` não nulo e incluir o caso no teste. |
| F4 | baixo | `battery_physical.py:117-119`; `physical.py:95-99` | O cabo sai durante a medição. `adb.shell(check=False)` segue adiante, depois `adb.prop()` encerra com o `stderr` do adb, que cita o número de série ("device '…' not found"). Sai só no terminal, não no relatório. A função é compartilhada com o pilar 01. | Ler as propriedades antes da medição ou ocultar o número de série na mensagem. |

**Procurei e não encontrei:**
- **Trabalho duplicado:** `began` e `interrupted` mudam na mesma trava. Quem começou não volta à fila; quem volta não chegou a chamar o bloco.
- **Laço entre pump, start e requeue:** depois de `begin()` a visão já está atualizada, então `pump()` vê o mesmo bloqueio e sai. Só repetiria com o cabo alternando de verdade.
- **Vaga presa em `running`:** todos os caminhos de `start()` removem ou devolvem o trabalho, inclusive cancelado, encerrado e escopo morto. O defeito de F1 é não chamar a fila, não a vaga.
- **Proteção ou atividade aberta:** as duas são fechadas no caminho sem Job e no `invokeOnCompletion`, que vale também para Job nunca iniciado.
- **Trava cruzada:** `hooks.waiting()` é chamado sempre fora da trava do agendador. O controlador lê só `hasQueue`, volátil, e a visão lê `shared`, volátil. Não há ordem inversa.
- **Aviso perdido entre `hasQueue` e `schedule()`:** `waiting()` agenda se não houver espera; se houver, a próxima avaliação lê `hasQueue`.
- **Corrida entre requeue e cancel:** `cancelled` impede a volta. Já na fila, `cancel()` retira. Um id reenviado não é confundido, pois a comparação é por identidade.

## 3. Veredito por componente

| Componente | Veredito | Motivo |
|---|---|---|
| BI-09 | aprovado | E6 e E10 resolvidos. 09.4 bloqueado por aparelho |
| BI-14 | aprovado | sem mudança |
| BI-15 | **reprovado** | F2 (15.2 e 15.3). 15.1 aprovado, 15.4 bloqueado |
| BI-16 | **reprovado** | F1 (16.1). 16.2, 16.3 e 16.4 aprovados |
| BI-17 | aprovado | E5 resolvido |
| BI-18, 19, 20, 21 | aprovados | sem mudança |
| BI-23 | aprovado | E1 e E2 resolvidos, com testes que pegam o defeito |
| BI-24 | aprovado com ressalva | Ferramenta correta. 24.1 aguarda publicação, 24.4 bloqueado |
| BI-25 | **pendente** | ver abaixo |

- **BI-25.1:** da minha parte, atendido. Não implementei nada, e cada componente do meu escopo tem veredito próprio.
- **BI-25.4:** da minha parte, **ainda não atendido**. Os achados graves estão corrigidos e conferidos, mas restam dois médios: F1 e F2 (continuação de E7).

## 4. Vereditos finais

- **Segurança (BG-006): aprovado com ressalva.** Nenhum achado grave ou médio aberto. As correções não trouxeram permissão, componente, log, rede nem mudança de configuração. `interrupted()` devolve ids só a quem chama, e o diagnóstico continua levando apenas contagens. Resta F4, baixo.
- **Escopo: REPROVADO nesta rodada, por F1 e F2.** O grave e seis dos sete médios da primeira rodada estão resolvidos; E7 está parcial. As duas correções são pequenas e localizadas.
- **Para a próxima conferência:** um teste para F1 e outro para F2 que falhem no código atual, mais a saída completa das suítes (180 e 60, mais os novos). F3 e F4 podem ir junto ou ser aceitos pelo responsável.
- **Atenção ao limite do processo:** esta é a segunda reprovação do escopo. Uma terceira encerra como "não aprovado" e vai ao responsável humano.
