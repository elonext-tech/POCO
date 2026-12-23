# Revisão independente do Smart RAM

Quem revisou não escreveu código de produção. Dois agentes de auditoria trabalharam em cópias separadas do repositório; os relatórios originais estão nesta pasta. São agentes da mesma sessão de trabalho, não uma auditoria externa contratada. A aprovação do pilar continua sendo do proprietário.

## Veredito por componente

| Componente | Implementou | Revisou | Veredito | Fora do veredito (exige POCO) | Relatório |
|---|---|---|---|---|---|
| SR-01 | poco-master | quality-auditor (controle e Android) | APROVADO | nenhum | `auditoria-7-controle.md` |
| SR-02 | mobile-engineer | quality-auditor (controle e Android) | APROVADO | SR-02.4 | `auditoria-7-controle.md` |
| SR-03 | mobile-engineer | quality-auditor (controle e Android) | APROVADO | SR-03.4 | `auditoria-7-controle.md` |
| SR-04 | mobile-engineer | quality-auditor (controle e Android) | APROVADO | nenhum | `auditoria-7-controle.md` |
| SR-05 | mobile-engineer | quality-auditor (controle e Android) | APROVADO | SR-05.4 | `auditoria-7-controle.md` |
| SR-06 | poco-master | quality-auditor (controle e Android) | APROVADO | nenhum | `auditoria-7-controle.md` |
| SR-07 | poco-master | quality-auditor (controle e Android) | APROVADO | SR-07.4 | `auditoria-7-controle.md` |
| SR-08 | software-engineer | quality-auditor (neural e segurança) | APROVADO | nenhum | `auditoria-3-neural-e-seguranca.md` |
| SR-09 | software-engineer | quality-auditor (neural e segurança) | APROVADO | nenhum | `auditoria-3-neural-e-seguranca.md` |
| SR-10 | software-engineer | quality-auditor (neural e segurança) | APROVADO | nenhum | `auditoria-3-neural-e-seguranca.md` |
| SR-11 | software-engineer | quality-auditor (neural e segurança) | APROVADO | SR-11.4 | `auditoria-3-neural-e-seguranca.md` |
| SR-12 | software-engineer | quality-auditor (neural e segurança) | APROVADO | nenhum | `auditoria-3-neural-e-seguranca.md` |
| SR-13 | software-engineer | quality-auditor (neural e segurança) | APROVADO | nenhum | `auditoria-3-neural-e-seguranca.md` |
| SR-14 | software-engineer | quality-auditor (neural e segurança) | APROVADO | nenhum | `auditoria-3-neural-e-seguranca.md` |
| SR-15 | software-engineer | quality-auditor (neural e segurança) | APROVADO | nenhum | `auditoria-3-neural-e-seguranca.md` |
| SR-16 | software-engineer | quality-auditor (neural e segurança) | APROVADO | nenhum | `auditoria-3-neural-e-seguranca.md` |
| SR-17 | poco-master | quality-auditor (controle e Android) | APROVADO | nenhum | `auditoria-7-controle.md` |
| SR-18 | poco-master | quality-auditor (controle e Android) | APROVADO | nenhum | `auditoria-7-controle.md` |
| SR-19 | poco-master | quality-auditor (controle e Android) | APROVADO | nenhum | `auditoria-7-controle.md` |
| SR-20 | poco-master | quality-auditor (controle e Android) | APROVADO | nenhum | `auditoria-7-controle.md` |
| SR-21 | poco-master | quality-auditor (controle e Android) | APROVADO | SR-21.4 | `auditoria-7-controle.md` |
| SR-22 | poco-master | quality-auditor (controle e Android) | APROVADO | nenhum | `auditoria-7-controle.md` |
| SR-23 | mobile-engineer | quality-auditor (controle e Android) | APROVADO | SR-23.4 | `auditoria-7-controle.md` |
| SR-24 | poco-master | quality-auditor (controle e Android) | APROVADO em 24.1 e 24.2; 24.3 conferido em `auditoria-8-provas.md` | SR-24.4 | `auditoria-7-controle.md` |
| SR-25 | udp-testing e poco-master | quality-auditor (controle e Android) | conferido em `auditoria-8-provas.md` | nenhum | `auditoria-8-provas.md` |

## Cenários obrigatórios

O udp-testing escreveu os cenários 1 a 22 na pasta `scenario/`, a partir dos contratos e dos critérios, sem ver a implementação.

| Nº | Cenário | Onde | Testes | Autor |
|---|---|---|---|---|
| 1 | Memória disponível | `PressureScenariosTest` | 2 | udp-testing |
| 2 | Memória desconhecida | `PressureScenariosTest` | 2 | udp-testing |
| 3 | Pressão moderada | `PressureScenariosTest` | 1 | udp-testing |
| 4 | Pressão elevada | `PressureScenariosTest` | 2 | udp-testing |
| 5 | Pressão crítica | `PressureScenariosTest` | 2 | udp-testing |
| 6 | Carregamento simultâneo | `ModelScenariosTest` | 1 | udp-testing |
| 7 | Modelo duplicado | `ModelScenariosTest` | 2 | udp-testing |
| 8 | Falha na inicialização | `ModelScenariosTest` | 2 | udp-testing |
| 9 | Cancelamento durante carregamento | `ModelScenariosTest` | 3 | udp-testing |
| 10 | Liberação após exceção | `ResourceScenariosTest` | 2 | udp-testing |
| 11 | Descarregamento seguro | `ModelScenariosTest` | 2 | udp-testing |
| 12 | Troca de backend | `ModelScenariosTest` | 2 | udp-testing |
| 13 | Corrida de concorrência | `ConcurrencyScenariosTest` | 3 | udp-testing |
| 14 | Fila saturada | `ConcurrencyScenariosTest` | 4 | udp-testing |
| 15 | Limite térmico reduzido | `PressureScenariosTest` | 2 | udp-testing |
| 16 | Cache cheio | `ResourceScenariosTest` | 3 | udp-testing |
| 17 | Buffer incompatível | `ResourceScenariosTest` | 2 | udp-testing |
| 18 | Memória nativa | `ResourceScenariosTest` | 2 | udp-testing |
| 19 | Reinício do processo | `ResourceScenariosTest` | 2 | udp-testing |
| 20 | Aplicativo em segundo plano | `PressureScenariosTest` | 3 | udp-testing |
| 21 | Comandos rápidos sob pressão | `PressureScenariosTest` | 1 | udp-testing |
| 22 | Ciclos repetidos de carga e descarga | `ModelScenariosTest`, `ResourceScenariosTest` | 2 | udp-testing |
| 23 | Compatibilidade Android | `reports/memory/instrumented/api{27,30,36}/` e `AndroidMemoryPlatformTest` | 10 por versão | poco-master e mobile-engineer; conferido pelo auditor |
| 24 | Regressão dos pilares anteriores | `reports/memory/tests/regressao.txt` | suítes dos pilares 01 a 04 | testes já existentes, sem alteração |
| 25 | Auditoria de segurança | `auditoria-1` a `auditoria-3-neural-e-seguranca.md` | três rodadas | quality-auditor |

## Repetição, falhas injetadas e corridas

- Cenário 13: 10 sementes fixas, em threads reais. As entradas se repetem; a ordem entre as threads, não. Ele mostra que os limites valeram nas ordens que ocorreram nessas execuções, não em todas as possíveis.
- As corridas achadas pela auditoria têm teste com ordem forçada em `audit/`, e por isso se repetem sempre igual.
- Tempo e níveis usam relógio controlado. As exceções são os testes que medem custo e os que usam threads reais.
- Falhas injetadas: leitura ausente ou impossível, abertura que falha, falta de memória ao abrir, destruição que lança erro, estado gravado corrompido, consumidor com defeito, cancelamento antes, durante e depois da carga.
- Repetições: 200 ciclos de carga e descarga de modelo e 500 ciclos nativos, de buffer e de cache.
- Não houve estresse com inferências reais simultâneas.

## Achados graves e médios

| Rodada | Commit revisado | Graves | Médios | Situação depois da rodada seguinte |
|---|---|---|---|---|
| 1, controle | 89af905 | 3 | 10 | corrigidos; os restos viraram N1 a N6 |
| 1, neural e segurança | 89af905 | 0 | 4 | corrigidos |
| 2, controle | ede81f2 | 0 | 6 (N1 a N6) | N2 a N6 corrigidos; N1 em parte |
| 2, neural e segurança | ede81f2 | 0 | 2 (N1 e N2) | corrigidos; componentes aprovados na rodada 3 |
| 3, controle | 247c41a | 0 | 1 (N1) | em parte |
| 4, controle | f995432 | 0 | 1 (N1, três casos) | os três casos corrigidos |
| 5, controle | 705d0c9 | 0 | 2, criados pela correção anterior | corrigidos |
| 6, controle | 3d21c74 | 0 | 1, criado pela correção anterior | corrigido |
| 7, controle | 0243ea1 | 0 | 0 | aprovado |

Cada um tem teste em `memory-core/src/test/kotlin/com/elonext/poco/memory/audit/`. Quatro testes escritos pelos auditores foram ajustados depois de entregues; os auditores leram cada mudança e a consideraram legítima. O último, na rodada 4, usava o mesmo modelo onde o caso exigia dois (`auditoria-6-controle.md`).

Os achados baixos abertos estão em `docs/memory/SECURITY.md`.

Os relatórios originais citam BUG-0016; ele foi substituído por BUG-0017 só para corrigir o título. Os achados e a correção do parecer sobre as suítes estão em `auditoria-10-api30.md`. Depois disso, a causa dos reinícios do emulador foi identificada em execuções posteriores, e os 10 testes passaram nas três versões, com o mesmo APK. A conferência está em `auditoria-11-instrumentados.md`.
