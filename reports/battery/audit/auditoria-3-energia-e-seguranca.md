# Terceira conferência, pilar 06 (energia e segurança), src/main de 5178317

**Limite:** li o código e a evidência gravada, mas não reexecutei nada. `core-unit.txt` tem 186 aprovados (contei as linhas, todas as suítes presentes), `android-unit.txt` tem 60, sem falha nem pulado, ambos com data posterior ao commit. `python.txt` traz `BatteryPolicyTest` e `test_battery_physical` com ok. A execução contra 4f46c23 é declaração sua: pela leitura, F2, F1/D4 e D1 falhariam mesmo lá. Não conferi D2 e D3 nesse ponto.

## 1. Situação dos itens
| Id | Situação | Prova |
|---|---|---|
| F1 | resolvido | `submit` chama `pump()` depois de `start()` devolver o trabalho (`EnergyScheduler.kt:96-99`). O teste `F1 e D4…` reproduz a sequência exata. A garantia do temporizador (`BatteryController.kt:411-415`) está correta por leitura, mas nenhum teste a isola |
| F2 | resolvido | `CounterStep` usa quedas observadas, não o divisor comum. Sem três quedas, `range` devolve null e a ordem não muda. O teste usa o contador truncado de 4.873.123 µAh. Resíduo baixo em G1 |
| F3 | resolvido | `plug` nulo reprova (`battery_physical.py:58`), com o caso no teste |
| F4 | **parcial, baixo** | Resolvido depois da medição. Ver G2 |
| E7 | resolvido | Parte (a) por F2; parte (b) por nível e `LEVEL_CHANGED` |
| D1, D2 e ordem das leituras | corretos no que toca meu escopo | `return@async refused` fecha a atividade e o registro; o intervalo da fila respeita `minWakeMs`; `point()` continua recebendo leitura nova |

## 2. Achados novos (nenhum médio ou grave)
| Id | Gravidade | Onde | Passos | Sugestão |
|---|---|---|---|---|
| G1 | baixo | `TaskEnergyLedger.kt:115-127` | A terceira menor queda tolera duas recalibrações pequenas. Com três quedas de 7 µAh entre as últimas 64, o passo vira 7 e a promoção indevida de F2 volta. O próprio teste mudaria de resultado com `repeat(3)`. Exige contador atípico; não tenho prova de que um POCO faça isso | Usar a mediana das quedas ou exigir vários degraus no motor de referência. Conferir o passo real em BI-15.4 |
| G2 | baixo | `battery_physical.py:102-104`; `physical.py:95-99` | As propriedades são lidas depois da compilação, que leva minutos. Se o cabo soltar nesse intervalo, `adb.prop` mostra no terminal o erro do adb com o número de série. Não vai para o relatório | Ler antes de compilar ou ocultar o número em `Device.shell` |

**Procurei e não encontrei defeito em:**
- **Travas:** `observe()` pega a trava do registro dentro da trava do controlador. O caminho inverso não existe, pois `read()` roda sempre fora da trava do registro.
- **Temporizador:** `schedule()` cancela o próprio Job em curso, mas o resto não suspende, então `scheduler.changed()` roda. Os trabalhos são filhos do escopo, não dele.
- **Repetição:** `changed()` repetido não conta interrupção duas vezes nem inicia trabalho duplicado, e `pump()` após devolução não entra em laço.

## 3. Veredito por componente
| Componente | Veredito |
|---|---|
| BI-09 | aprovado; 09.4 bloqueado por aparelho |
| BI-14 | aprovado |
| BI-15 | aprovado com ressalva (G1); 15.4 bloqueado por aparelho |
| BI-16 | aprovado |
| BI-17, 18, 19, 20, 21 | aprovados |
| BI-23 | aprovado |
| BI-24 | 24.2 e 24.3 aprovados; **24.1 pendente** (`host.json`); 24.4 bloqueado por aparelho |
| BI-25 | 25.2 e 25.3 aprovados (não conferi a autoria dos cenários); 25.1 e 25.4 abaixo |

- **BI-25.1:** atendido da minha parte. Não implementei nada e dei veredito a cada componente do meu escopo.
- **BI-25.4:** atendido da minha parte. O achado grave e todos os médios (E1 a E8, F1, F2) estão corrigidos e conferidos. Falta o parecer do outro auditor.

## 4. Vereditos finais
- **Segurança (BG-006): aprovado com ressalva.** Nenhum achado grave ou médio aberto. Não há manifesto próprio, permissão, componente, log, rede, disco nem mudança de configuração no código de produção. Falha ao consultar economia ou sono agora mantém a última restrição, o que é o lado seguro. Resta G2, baixo.
- **Escopo: APROVADO COM RESSALVAS.** G1 e G2 devem ser corrigidos ou aceitos pelo responsável.
- **Este parecer não cobre:** BI-24.1, os instrumentados com o APK final (BG-002), os critérios físicos 09.4, 15.4 e 24.4, nem `docs/battery/TESTS.md`, citado pelo roteiro e ainda ausente. Nada disso deve ser registrado como aprovado com base neste texto.
- Se `src/main` mudar depois de 5178317, inclusive para corrigir G1, a mudança precisa de nova conferência.
