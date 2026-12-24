# Auditoria do pilar 06, 2ª rodada: BI-01 a 08, 10 a 13 e 22

**Veredito: APROVADO COM RESSALVAS, por leitura do código.** C1 a C9 estão resolvidos. Há 4 achados novos, todos baixos. A execução dos testes segue **não comprovada** por mim.

**Execução:**
- Continuo sem terminal e não reexecutei nada. "Falharia no código antigo" é conclusão por leitura.
- **Contagem:** o código-fonte tem **180** testes no núcleo (17 arquivos), o que confirma a sua correção. No Android são 10 testes × 6 versões = **60**.
- A mensagem do commit 4f46c23 diz 181. Registre 180 na evidência, sem reescrever o histórico.
- **Falta a saída:** os XML em `build/test-results` são os mesmos da 1ª rodada (03:08 e 03:09 UTC, antes de 912ec5c). Ainda mostram a falha antiga de `HostScenariosTest` e não há XML de `FirstAuditTest`.

## 1. Achados anteriores

| Id | Situação | Trecho que prova | O teste novo falharia no código antigo? |
|---|---|---|---|
| C1 | resolvido | `BatteryController.kt:376-378`: sem porcentagem (`blind`), `cautious` nunca fica abaixo do nível atual | Sim: antes viraria BAIXO após 30 s |
| C2 | resolvido | `AndroidBatteryPlatform.kt:114-121`: cada campo mantém a última resposta | Sim: antes voltaria tudo null. Não há teste com o controlador junto |
| C3 | resolvido | `EnergyScheduler.kt:136` segura tudo quando parado; `BatteryController.kt:218` fecha a fila antes de parar | Sim no caso `stop()`. No caso `close()`, **não**: o trabalho seria cancelado antes de o despachante de teste rodar |
| C4 | resolvido | `BatteryController.kt:359-367`: só reestima com mais carga | Sim: 39,9% dava STANDARD e 39,0% dava COMPACT |
| C5 | resolvido | `BatteryController.kt:403` e `waiting()` na linha 159 | Sim, nos três casos (classe de uso, carregador fraco, sem ouvinte) |
| C6 | resolvido para o nível crítico | `BatteryController.kt:261`: `ensureActive()` antes do bloco. Ver D1 para o nível baixo | Sim: o bloco rodava |
| C7 | resolvido | `BatteryController.kt:310, 324-325`: leitura com número de ordem | Sim: ficaria `deviceIdle=false` |
| C8 | resolvido | `BatteryController.kt:401, 411` | Sim: havia uma leitura por minuto |
| C9 | resolvido | `LevelStateMachine.kt:30` com `doubtful` | Sim, nos dois casos |

## 2. Achados novos

| Id | Gravidade | Arquivo:linha | Passos que provocam | Correção sugerida |
|---|---|---|---|---|
| D1 | baixo | `BatteryController.kt:253-263` | **`heavy()` começa com nível BAIXO já conhecido.** 1) Leitura de 50% há 40 s, então `freshen()` não relê. 2) A bateria real está em 10%. 3) `begin()` relê e publica BAIXO, com `maxHeavy=0`. 4) Só o CRÍTICO cancela, então `ensureActive()` passa e o bloco roda. O agendador confere de novo depois de `begin()`; `heavy()` não. | Conferir `limits().maxHeavy == 0` logo após `begin()` e devolver `refused`. Testar 50% → 10% com 40 s. |
| D2 | baixo | `BatteryController.kt:403, 426` | **A fila relê mais do que o próprio limite do pilar.** 1) 4%, fora da tomada, um item CHARGING na fila. 2) Há leitura a cada 5 min enquanto ele esperar, mesmo por dias. 3) O nível CRÍTICO declara `minWakeMs` de 15 min. Ligar o carregador já tem aviso quando o ouvinte funciona. | Usar o maior valor entre `QUEUE_MS` e `limits.minWakeMs`. |
| D3 | baixo | `BatteryController.kt:363` | **Uma estimativa errada em 100% vale até o processo acabar.** 1) Com 100%, o contador informa 6.000.000 µAh: perfil AMPLE. 2) O contador recalibra para 4.450.000, caso que o `ConsumptionMeter` já prevê. 3) Nenhuma leitura passa de 100%, então o perfil nunca é refeito, nem com `stop()` e `start()`. O nível de atenção começa em 25% em vez de 35%. | Zerar `estimatedAt` ao começar uma nova carga ou em `stop()`, ou aceitar com a mesma porcentagem uma estimativa menor. |
| D4 | baixo, BI-16 (outro auditor) | `EnergyScheduler.kt:96, 165-170` | **Um item pode esperar sem motivo.** 1) "A" roda por 1 h. 2) `submit(x, CHARGING)` ocupa a 2ª vaga. 3) Outra thread envia "y" e recebe "Limite de trabalhos simultâneos". 4) `begin()` descobre que a carga está caindo e "x" volta à fila. 5) Nesse caminho não há `pump()`: "y" só anda quando "A" termina ou algo muda. | Chamar `pump()` depois de devolver "x" à fila em `submit`. |

**Procurado e não encontrado:**
- **Trava cruzada:** `hooks.waiting()` só é chamado fora da trava do agendador, e o controlador lê `hasQueue` (volátil) sem pegá-la. Os cancelamentos também saem fora das travas.
- **Aviso de fila perdido:** se a espera já existe, a próxima avaliação encontra `hasQueue`.
- **Fila solta ao reiniciar:** `begin()` relê as condições antes de o bloco começar.
- **Nível que nunca melhora:** com leitura válida, a espera de 30 s volta a contar, inclusive após C1 e C9. Se a consulta da economia falhar sempre, o nível fica no último valor. É cauteloso e aparece como limitação.

## 3. Veredito por componente (por leitura)

| Componente | Veredito | Observação |
|---|---|---|
| BI-01 | aprovado | |
| BI-02 | aprovado | 02.4 bloqueado (aparelho) |
| BI-03 | aprovado com ressalva | D2. Quem usa só o `host` precisa abrir `begin()`, como diz `INTEGRATION.md` |
| BI-04 | aprovado | C1 e C9 resolvidos |
| BI-05 | aprovado | Antes reprovado; 05.2 e 05.3 cobertos pelos testes C1 e C4 |
| BI-06 | aprovado | 06.4 bloqueado |
| BI-07 | aprovado | 07.4 bloqueado |
| BI-08 | aprovado | 08.4 bloqueado |
| BI-10 | aprovado com ressalva | D3 |
| BI-11 | aprovado com ressalva | D1. A falha antiga de `HostScenariosTest` ainda precisa de execução nova registrada |
| BI-12 | aprovado | Antes reprovado; nenhum teste em emulador liga a economia |
| BI-13 | aprovado | Antes reprovado; 13.4 bloqueado |
| BI-22 | aprovado | 22.3 agora usa o `InstantEngine` real em 80, 25, 12 e 4%, sem ler a bateria |

## 4. Veredito do escopo

**APROVADO COM RESSALVAS**, sem achado grave ou médio aberto no meu escopo. Este parecer não substitui a evidência de execução. Antes de usá-lo no registro:
1. Guardar a saída completa da suíte no commit final: 180 no núcleo e 60 no Android, com `HostScenariosTest` e `FirstAuditTest` visíveis.
2. Corrigir D1 a D4 ou registrar o aceite do responsável. Recomendo corrigir D1, que é uma linha e um teste.
3. Fortalecer a metade `close()` do teste de C3, rodando o despachante antes do fechamento ou usando thread real.
4. Manter 02.4, 06.4, 07.4, 08.4 e 13.4 bloqueados até haver aparelho POCO.
