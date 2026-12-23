# Auditoria independente do pilar 04 (commit 87470fe)

**Veredito: não aprovar ainda.** Há 3 achados graves e 8 médios.

**Como auditei**
- Li todo o `src/main` dos dois módulos, os `docs/thermal` e os 100 critérios. Dos testes, li parte do código e a lista completa de nomes.
- Escrevi 15 provas em uma cópia, já removida, e rodei só essas provas. O repositório não foi editado.
- 13 provas falharam, confirmando defeitos. 2 passaram, e digo quais nos achados M4 e B2.
- **[P]** = reproduzido em teste. **[L]** = confirmado só por leitura.
- Não rodei a suíte existente, o módulo Android nem os testes em aparelho. A última forma das provas (só M4 e B2) está em `/tmp/claude-0/s/417590030290/scratchpad/AuditTest2.kt`. As demais estão descritas abaixo e são fáceis de recriar com `Bench`.

Caminhos relativos a `/home/user/poco/thermal-core/src/main/kotlin/com/elonext/poco/thermal/`.

## 1. Achados

### GRAVES

**G1 [P] Consulta de estado antiga apaga um evento SEVERE mais novo.** `ThermalController.kt:256-259`
- **Causa:** `readStatus()` chama `platform.status()` e só depois lê o relógio.
- **Cenário:** `refresh()` lê NONE; antes de gravar, o ouvinte entrega SEVERE; o NONE entra com horário mais novo e vence. Com ouvinte ativo o estado não expira, então o aparelho segue SEVERE enquanto o controlador guarda NONE e desce até NORMAL após a histerese.
- **Prova:** `status()` que chama o ouvinte com SEVERE e devolve NONE. Resultado: esperado SEVERE, obtido NONE.
- **Correção:** ler `clock.monotonicNs()` antes de `platform.status()`. O NONE vira OUT_OF_ORDER e é descartado.

**G2 [P] Falta de leitura é tratada como esfriamento.** `ThermalStateMachine.kt:34-41`, `ThermalController.kt:291`
- **Causa:** UNKNOWN tem severidade 2 e conta como "melhora" diante de ELEVATED, CRITICAL ou EMERGENCY.
- **Cenário 1:** sem ouvinte, CRITICAL, e o serviço para de responder. Em 5 minutos sem nenhuma leitura o nível vai a UNKNOWN, `maxHeavy` volta a 1 e `heavy()` executa.
- **Cenário 2:** controlador parado em CRITICAL. Cada `begin().close()` ou `suspendGpu()` chama `evaluate` e desce um nível a cada 30 s, até UNKNOWN com `maxHeavy=1`. Isso contradiz o KDoc de `stop()` ("o nível não relaxa", linha 169).
- **Os testes fixam o comportamento errado:** `ThermalStateMachineTest`, "perder o sensor nao relaxa na hora", exige CRITICAL→ELEVATED→UNKNOWN só com UNKNOWN.
- **Correção:** risco UNKNOWN não inicia nem avança a descida quando o nível é maior que MODERATE; zerar `lowerSinceNs`. Não chamar `machine.update` com `running == false`. Ajustar o teste. Se quiserem uma saída para sensor perdido para sempre, ela precisa ser longa, explícita e documentada.

**G3 [P] Evento de estado desconhecido é engolido e o nível fica NORMAL.** `ThermalController.kt:237-240`, `SensorReliability.kt:32-37`
- **Causa:** `accept(Status(UNKNOWN))` apaga o estado anterior, mas devolve `false`, e o controlador só reavalia com `true`. Em repouso NORMAL não há espera agendada.
- **Prova:** `emit(UNKNOWN)` e 1 hora depois o nível ainda é NORMAL, com orçamento cheio.
- **Relacionado [L]:** `readStatus` (linha 258) ignora UNKNOWN; com ouvinte registrado, uma falha do serviço mantém o estado antigo válido para sempre.
- **Correção:** reavaliar sempre após `accept`, mesmo com sinal rejeitado, e entregar UNKNOWN de `readStatus` ao `reliability`.

### MÉDIAS

**M1 [P] GPU e NPU voltam no início da recuperação, não depois.** `ThermalBudgetGovernor.kt:52-53`
- SEVERE→NONE, 30 s depois: MODERATE, recuperação na etapa 1 (40%) e `gpuAllowed=true`. TC-14.1 diz "volta só depois da recuperação".
- **Também sem etapas [L]:** contexto, geração, lote, prazo, pausa e prioridades voltam junto com o nível.
- **Correção:** acelerador que saiu por nível só volta com `!recovery.active`, preservando a monotonicidade.

**M2 [P] Parar e iniciar com o aparelho frio pune o orçamento.** `ThermalController.kt:155`, `CooldownManager.kt:43-54`
- **Causa:** `stop()` leva NORMAL→UNKNOWN, contado como alta. No `start()` a máquina é zerada, mas o `cooldown` não (`known=true`), e UNKNOWN→NORMAL vira recuperação.
- **Prova:** um `stop/start` a frio dá 40% de orçamento por cerca de 90 s. Seis ciclos de 20 s deixam o nível em UNKNOWN com recuperação ativa. Pela leitura, reinícios seguidos também contam como recaída e alongam as etapas.
- `INTEGRATION.md` manda iniciar "na tela visível", então isso acontece no uso normal.
- **Correção:** não registrar como alta a passagem causada por `stop()`, e zerar o `cooldown` junto com a máquina na linha 155.

**M3 [P] Redução aplicada duas vezes no caminho recomendado.** `docs/thermal/INTEGRATION.md:9-13,24`, `ThermalHost.kt:88`, `neural-core/.../NeuralBudget.kt:83`
- O guia manda usar `guard(engine)` e também `BudgetControls(thermal = control)`. A política do host já vem reduzida e o Neural Engine reduz de novo.
- **Prova em MODERATE:** memória 614 → 368 MB; prazo 8000 → 6400 ms. O contrato publicado (60% e 80%) vira 36% e 64%.
- `NeuralIntegrationTest` usa os dois juntos, mas só confere "diminuiu".
- **Correção:** documentar um só caminho ou tornar o ajuste idempotente, e testar o valor exato.

**M4 [P] A sondagem recusa comando rápido de outro hospedeiro.** `ThermalHost.kt:72-86`
- **Causa:** a sondagem ocupa vagas reais do POCO Engine. A trava é por `ThermalHost`, não por controlador.
- **Prova:** perfil C, base de 4 vagas, dois `guard(base)`, 3 threads pedindo trabalho no primeiro. O segundo recusou 6.017 de 500.000 comandos CRITICAL. Com um único host, 0 recusas.
- Pela leitura, quem usa o engine direto sofre o mesmo.
- **Correção:** trava única por controlador ou um host por engine cobre só os `ThermalHost`. A solução completa é o pilar 01 oferecer admissão com teto atômico.

**M5 [P] `heavy()` perde a interrupção se o bloco responder ao cancelamento com outro erro.** `ThermalController.kt:226-231`
- Um bloco que traduz o cancelamento em `IOException` faz `heavy()` lançar `IOException` em vez de devolver `Interrupted`.
- **Correção:** com `interrupted` verdadeiro e o chamador ativo, devolver `Interrupted` para qualquer exceção.

**M6 [P] Suspensão de GPU com o controlador parado não se desfaz para o host.** `ThermalController.kt:202-204,317`
- `schedule()` retorna sem agendar. Após 60 s de uma suspensão de 5 s, `limits()` libera a GPU, mas `host.policy` continua sem ela. O KDoc diz "volta sozinha".
- [L] A fila do coordenador também não é avisada.
- `accelerators.suspendGpu()` é público e pula avaliação e aviso mesmo com o controlador rodando; é essa via que o cenário 13 usa.
- **Correção:** agendar o vencimento da suspensão mesmo parado e tornar os métodos do governador internos.

**M7 [P] Coletores de `state` rodam sob a trava do controlador.** `ThermalController.kt:299`
- `_state.value = after` está dentro de `synchronized(lock)`. Um coletor em `Dispatchers.Unconfined` roda ali.
- **Prova:** o coletor esperou outra thread que chamou `begin()`, e ela ficou bloqueada por 1 s, o limite da espera. Sem limite, é impasse.
- O comentário da linha 279 ("Callbacks de terceiros rodam depois, fora da trava") é falso nesse caso. O mesmo padrão está em `ThermalHost.kt:37`.
- **Correção:** publicar fora da trava com número de versão, para não inverter a ordem.

**M8 [L] Avisos de emergência podem chegar fora de ordem.** `ThermalController.kt:301-307`, `EmergencyGuard.kt:29-32`
- A thread A desce para ELEVATED e pausa antes de `onLevel`; B sobe para EMERGENCY e avisa; A então chama `onLevel(ELEVATED)` e apaga a trava `emergency`. Um `register` que leu os limites antes entra sem receber cancelamento.
- Janela muito estreita; não tentei reproduzir.
- **Correção:** `onLevel` usar o nível atual do controlador ou um número de sequência.

### BAIXAS

- **B1 [P]** `ThermalController.kt:221-230`: pedido ainda na fila devolve `Interrupted` ("Começou e foi interrompido") sem o bloco ter rodado. Deveria ser `Refused`.
- **B2 [L]** `ThermalController.kt:183-188`: um `start()` entre `stop()` e `closed = true` registraria o ouvinte e ninguém o removeria. Não reproduzi em 20.000 tentativas. Marcar `closed` primeiro.
- **B3 [L]** `ThermalController.kt:207-209`: cada `guard()` cria uma corrotina e uma entrada em `hosts` até `close()`; `ThermalHost` não pode ser fechado. Depois de `close()`, `ThermalHost.policy` congela e ignora reduções novas do pilar 01.
- **B4 [L]** `ThermalController.kt:320`: com recuperação ativa e nível ELEVATED ou maior, a etapa está congelada, mas `remainingMs` agenda um despertar inútil a cada 30 a 120 s.
- **B5 [L]** `ThermalController.kt:123,250`: `failures` nunca é limpo; uma falha passageira fica nas limitações para sempre.
- **B6 [L]** `SensorReliability.kt:52-58`: a previsão antiga fica guardada e marca STALE sem fim depois que o ritmo rápido acaba, inclusive em repouso saudável.
- **B7 [L]** `ThermalDiagnostics.kt:60`: `headroom` exporta a previsão no lugar da margem atual, sem dizer.
- **B8 [L]** `ThermalHost.kt:47`: grava o motor *selecionado*; `ThermalDiagnostics.kt:50` diz "que atendeu à última inferência".
- **B9 [L]** `ThermalHost.kt:73`: mesmo frio, a última vaga é recusada com "Limite térmico de trabalho simultâneo". O motivo real é a reserva para comandos.
- **B10 [L]** `ThermalBenchmark.kt:126-131`: se nunca aqueceu, `recoveryMs` sai perto de 0, como se tivesse havido recuperação. Deveria ser null.
- **B11 [L]** `SECURITY.md` diz que "o manifesto do módulo está vazio"; `thermal/src/main` não tem manifesto no código-fonte.
- **B12 [L]** `CpuGovernor.kt:27`: `preferEfficiency` é decidido só na criação da sessão e não acompanha mudança de nível.

**Procurei e não achei defeito:** margem a menos de 10 s; API acima do minSdk 27 sem proteção; dado pessoal na exportação; redução silenciosa em `tune`; laço ocupado; vazamento de recurso no coordenador; orçamento que cresce com o risco.

## 2. Vereditos (só critérios executáveis)

| TC | Veredito |
|---|---|
| 01 | REPROVADO: G2 (relaxa parado), M2 |
| 02 | APROVADO |
| 03 | REPROVADO: G1, G3 |
| 04 | APROVADO |
| 05 | APROVADO |
| 06 | PARCIAL: B4 |
| 07 | REPROVADO: G1, G3 |
| 08 | APROVADO |
| 09 | APROVADO |
| 10 | APROVADO |
| 11 | REPROVADO: G2 (11.3) |
| 12 | PARCIAL: 12.1 a 12.4 valem, mas M3 distorce o valor |
| 13 | APROVADO, ressalva B12 |
| 14 | REPROVADO: M1 (14.1), M6 (14.3) |
| 15 | APROVADO |
| 16 | APROVADO |
| 17 | PARCIAL: 17.2 falha com dois hospedeiros (M4) |
| 18 | APROVADO |
| 19 | APROVADO |
| 20 | PARCIAL: M1, M2 |
| 21 | PARCIAL: 21.2 cai com G2; M5, M8 |
| 22 | APROVADO |
| 23 | PARCIAL: B5, B7, B8 |
| 24 | PARCIAL: B10 |
| 25 | PENDENTE: 25.4 exige corrigir graves e médios e conferir de novo |

**Aguardando homologação em aparelho físico:** 02.4, 04.4, 05.4, 09.4, 10.4, 13.4, 15.4, 20.4, 22.4 e 24.4.

## 3. Critérios não comprovados pelos testes existentes

| Critério | Motivo |
|---|---|
| 01.4 | Nenhum teste confere o orçamento depois de `stop/start` a frio (M2) |
| 03.4 | A tradução é testada; o efeito de um evento desconhecido no nível, não (G3) |
| 07.1 | Testado só no `SensorReliability` com horários manuais; o controlador grava o horário errado (G1) |
| 07.4 | Os testes partem sem leitura; nenhum perde a leitura por evento a partir de NORMAL (G3) |
| 11.3 | O teste aceita ausência de leitura como estabilidade (G2) |
| 14.1 | Só a saída da GPU no nível é testada; a volta não é cruzada com a recuperação (M1) |
| 14.3 | Testado só com o controlador rodando (M6) |
| 17.2 | Um único hospedeiro e sem concorrência real (M4) |
| 17.3 | O teste conta consultas a sensor; não achei teste de "não carrega modelo" no caminho rápido |
| 20.1 | Confere que houve alguma etapa, não quais recursos voltam em cada uma |
| 21.2 | Não cobre perda de leitura durante a condição (G2) |
| 21.4 | Não achei teste; vale por leitura do código. Sugiro verificação estática |
| 24.1 | "Recuperação" é medida sem nunca ter aquecido (B10) |
| 25.3 | A sequência sorteada roda em uma só thread; a corrida entre consulta e evento não é exercitada (G1) |

**Ordem sugerida:** G1, G3, G2, M1, M2, M3 e M4, depois os demais. Cada correção com teste de regressão e nova conferência por quem não corrigiu.
