# HANDOFF

Gerado por `python3 -m orchestration handoff` (evento 421, 2026-12-24T21:51:20Z). Não edite à mão.

| Campo | Valor |
|---|---|
| Pilar | 01 POCO Engine (IN_PROGRESS) |
| Branch | `claude/pilar-07-voice-engine` |
| Commit na geração | `58e5c98 Pilar 07: registra percentis de CPU do processo, reservas dos modelos e falhas por turno` |
| Última atividade | 2026-12-24T21:51:20Z |
| Implementação | 91.4% (85/93 obrigatórios) |
| Homologação | 90.3% (84/93 obrigatórios) |

## Próxima ação

Pilares 01 a 06 consolidados na main em 24/12/2026: criar os próximos branches a partir dela. Novo merge exige ordem do proprietário. Pilar 06: rodar tools/homologation/battery_physical.py com um POCO ligado e o roteiro manual de docs/battery/TESTS.md (8 critérios aguardam aparelho; calibrar os perfis só com medições). O proprietário precisa conferir o texto dos 25 componentes e 100 critérios: a lista original se perdeu com a sessão anterior. Achados baixos abertos: docs/battery/SECURITY.md. O roteiro do pilar 05 (memory_physical.py) aprova aparelho fora do catálogo POCO: corrigir como em battery_physical.py antes de usar. Pilar 05: rodar tools/homologation/memory_physical.py com um POCO ligado (8 critérios aguardam aparelho; calibrar os perfis de RAM só com medições). Achados baixos abertos: docs/memory/SECURITY.md. Pilar 04: rodar tools/homologation/thermal_physical.py com um POCO ligado (10 critérios aguardam aparelho; calibrar os perfis C, M, X e F só com medições). Achados baixos abertos: N1, S1, S2 e S3 (docs/thermal/SECURITY.md). Pilar 03, IR-002.4: 94,55% no conjunto 9 (91,55% nas frases inéditas); seguir pelas causas de reports/instant/evaluation/causa-raiz.md e só medir em conjunto novo com autorização do proprietário. IR-024.3: medir o despacho em aparelho. Pilar 02, BUG-0001: 3 rodadas frias válidas na API 36 com o LiteRT no orçamento (COLD=1 scripts/neural_sample.sh). BUG-0002: auditoria independente da prova pelo plano (10 de 10 aberturas na API 36) e repetição nas APIs 27 e 30. Reauditar as correções de linguagem de fce5a83. Repetir os instrumentados Android: o código mudou depois de 38c3d81. Com um POCO ligado: tools/homologation/physical.py, neural_physical.py e instant_physical.py. Merge, assinatura e aprovação dos pilares dependem do proprietário.

## Em andamento

Nenhuma tarefa em andamento.

## Tarefas em espera

Nenhuma.

## Bloqueios e bugs abertos

- B-0001 [obrigatório] Homologação física exige um POCO X8 Pro com depuração USB; nenhum aparelho disponível nesta sessão
- PE-010.1 BLOCKED: Exige aparelho HyperOS físico. Procedimento pronto: tools/homologation/physical.py.
- PE-015.2 BLOCKED: Exige medição em POCO físico. Procedimento pronto: tools/homologation/physical.py.
- PE-020.2 BLOCKED: Exige medição de CPU e bateria em aparelho físico. Procedimento pronto: tools/homologation/physical.py.
- PE-025.1 BLOCKED: Só se cumpre quando os 6 critérios físicos tiverem evidência.
- PG-001 BLOCKED: Exige tempo medido em POCO físico. Procedimento pronto: tools/homologation/physical.py.
- PG-002 BLOCKED: Exige P95 medido em POCO físico. Procedimento pronto: tools/homologation/physical.py.
- PG-009 BLOCKED: Exige o POCO X8 Pro. Procedimento pronto: tools/homologation/physical.py.

## Aprovado

- PE-001.1 Todos os modelos do catálogo são identificados corretamente pelos campos do Build
- PE-001.2 Nenhuma identificação é inventada: sem prova suficiente o resultado é desconhecido
- PE-001.3 Modelo não cadastrado é tratado sem travamento
- PE-001.4 Funciona integralmente offline
- PE-001.5 Nomes comerciais parecidos, variantes regionais e aparelhos rebatizados são distinguidos; ROM modificada é sinalizada sem presumir autenticidade
- PE-001.6 IMEI, número de série, MAC e identificadores pessoais nunca são coletados
- PE-002.1 HardwareProfile versionado e consistente entre consultas
- PE-002.2 Informação que não pode ser consultada aparece como desconhecida, nunca com valor falso
- PE-002.3 Cada recurso distingue informado pelo fabricante, detectado, testado, indisponível e desconhecido
- PE-002.4 Câmera e microfone nunca são abertos na identificação básica
- PE-003.1 Os SoCs cadastrados são reconhecidos
- PE-003.2 SoC desconhecido recebe perfil conservador
- PE-003.3 Nenhuma capacidade é declarada apenas pela marca do SoC
- PE-004.1 Zero falhas por instrução inválida nos caminhos otimizados
- PE-004.2 Fallback genérico funciona quando a instrução não existe
- PE-004.3 Recursos detectados são consistentes com o que o sistema informa
- PE-004.4 Testes executados em arquitetura ARM, com o ambiente usado declarado
- PE-005.1 GPU detectada sem travar aparelhos incompatíveis
- PE-005.2 Todos os recursos gráficos são liberados, inclusive nos caminhos de erro
- PE-005.3 Anunciado, disponível, inicialização OK, teste OK e falha de driver são estados distintos
- PE-006.1 Classificação em disponível, indisponível, desconhecido e verificado
- PE-006.2 Nenhum falso positivo: sem prova de execução não há estado verificado
- PE-006.3 Hardware presente, interface acessível e execução comprovada são três fatos separados
- PE-007.1 Perfis corretos para aparelhos de entrada, intermediários e avançados
- PE-007.2 Situação de pouca memória é detectada e muda o perfil
- PE-007.3 RAM virtual não é contada como RAM física
- PE-008.1 Espaço insuficiente é detectado antes da escrita
- PE-008.2 Falhas de escrita são evitadas ou tratadas sem deixar arquivo parcial
- PE-008.3 Nenhuma permissão de armazenamento desnecessária é declarada
- PE-009.1 Nenhum acesso a API incompatível na versão mínima suportada
- PE-009.2 Nenhum acesso a API incompatível ou removida nas versões atuais
- PE-009.3 minSdk definido por levantamento real dos aparelhos POCO, com a fonte registrada
- PE-010.2 Limitações do HyperOS documentadas
- PE-010.3 Resultado UNKNOWN quando a versão não pode ser detectada
- PE-011.1 Versões conhecidas da MIUI são identificadas
- PE-011.2 Comportamento seguro quando a versão da MIUI não é identificável
- PE-011.3 MIUI e HyperOS implementam a interface comum OemAdapter
- PE-012.1 Nenhuma biblioteca nativa incompatível com as ABIs declaradas
- PE-012.2 Bibliotecas compatíveis com páginas de memória de 4 KB e 16 KB
- PE-012.3 Impacto de tamanho medido para cada ABI
- PE-013.1 Todos os componentes consultam o registro, sem detecção duplicada
- PE-013.2 Atualização atômica sob concorrência
- PE-013.3 Snapshots entregues aos consumidores são imutáveis
- PE-013.4 Esquema do registro é versionado
- PE-014.1 Cobertura integral dos modelos POCO encontrados nas fontes adotadas
- PE-014.2 Divergências entre fontes registradas
- PE-014.3 Nenhum modelo fictício: toda entrada tem fonte rastreável
- PE-014.4 A base pode ser atualizada de forma independente do código
- PE-015.3 Medição em desktop ou emulador é rotulada e nunca apresentada como desempenho em POCO
- PE-016.1 Configuração consistente em todos os cenários testados
- PE-016.2 Aparelhos desconhecidos e de entrada recebem configuração segura
- PE-016.3 Histerese impede oscilação entre configurações
- PE-016.4 Cada decisão informa o motivo
- PE-017.1 Nenhuma política permite execução ilimitada de threads, memória ou tempo
- PE-017.2 Nenhuma política permite execução incompatível com as capacidades do aparelho
- PE-017.3 Combinações extremas de entrada continuam dentro dos limites
- PE-018.1 Mesma entrada produz sempre a mesma escolha
- PE-018.2 Somente backend compatível é escolhido
- PE-018.3 Falha do backend leva ao fallback correto
- PE-019.1 Testes de injeção de falhas passam sem travamento
- PE-019.2 Nenhum estado inconsistente permanece depois da falha
- PE-019.3 A cadeia de fallback sempre termina em uma opção segura
- PE-020.1 Nenhum monitoramento contínuo em repouso
- PE-020.3 Todos os observadores são encerrados quando não há consumidor
- PE-021.1 Inicialização completa sem permissões sensíveis
- PE-021.2 Comportamento seguro quando o usuário nega uma permissão
- PE-021.3 Estado das permissões informado sem abrir solicitação ao usuário
- PE-022.1 Cada provedor pode ser substituído sem mudar os consumidores
- PE-022.2 Cada provedor é testável de forma isolada
- PE-022.3 Cada provedor pode ser integrado de forma independente
- PE-023.1 Toda falha prevista tem código de diagnóstico identificável
- PE-023.2 Cada diagnóstico indica uma ação
- PE-023.3 O diagnóstico não expõe dados pessoais
- PE-024.1 Modelo não cadastrado segue fluxo seguro
- PE-024.2 Modelo não cadastrado nunca é marcado como homologado
- PE-024.3 Atualização do catálogo só é aceita com assinatura válida
- PE-024.4 Atualização do catálogo não executa código
- PE-025.2 Inconsistências entre componentes são detectadas
- PE-025.3 A validação falha quando falta evidência
- PG-003 SBOM gerado e conferido
- PG-004 Licenças das dependências conferidas
- PG-005 Verificação de vulnerabilidades das dependências executada
- PG-006 Build reproduzível: duas compilações limpas geram o mesmo artefato
- PG-008 Os 15 documentos obrigatórios estão completos

## Pendências por componente

- PE-010: BLOCKED 1
- PE-015: TESTED 1; BLOCKED 2
- PE-020: BLOCKED 2
- PE-025: BLOCKED 1
- PG: BLOCKED PG-001, PG-002, PG-009; NOT_STARTED PG-007

## Pilar 02 Neural Engine: desenvolvimento antecipado

O proprietário autorizou antecipar o desenvolvimento. A aprovação continua dependendo do pilar 01.

- Implementação: 88.4% (84/95 obrigatórios)
- Homologação: 88.4% (84/95 obrigatórios)
- Tarefas em andamento: nenhuma
- Bloqueios abertos: B-0002 Homologação física do Neural Engine depende de aparelhos POCO das famílias C, M, X e F e da aprovação do pilar 01; BUG-0001 Com menos de 3 GB de memória, a primeira abertura da biblioteca do LiteRT pode vencer o prazo do pedido e segurar a única vaga; BUG-0002 N2: sob carga, o motor não obtém a prova de delegação ao XNNPACK (API 36 em 144 de 144 execuções, API 30 em 74 de 144 na 3ª rodada); o resultado dos modelos não muda

Pendências por componente:

- NE-004: BLOCKED 3
- NE-005: BLOCKED 5
- NE-006: BLOCKED 4
- NE-007: BLOCKED 4
- NE-008: BLOCKED 3
- NE-009: BLOCKED 4
- NE-016: BLOCKED 4
- NE-022: BLOCKED 4
- PG: NOT_STARTED NG-007; BLOCKED NG-009, NG-010

## Pilar 03 Instant Response: desenvolvimento antecipado

O proprietário autorizou antecipar o desenvolvimento. A aprovação continua dependendo do pilar 01.

- Implementação: 88.9% (80/90 obrigatórios)
- Homologação: 88.9% (80/90 obrigatórios)
- Tarefas em andamento: nenhuma
- Bloqueios abertos: B-0003 IR-002.4: acurácia de 93,29%, 92,02% e 95,13% em três conjuntos inéditos, abaixo de 98%; falta ampliar a linguagem e medir uma vez em conjunto novo; B-0004 IR-024.3: despacho P95 de 364 ms na API 30 e de 1.045 ms ao abrir telas, acima de 300 ms no emulador; causa não isolada; B-0005 Homologação física do Instant Response depende de aparelhos POCO das famílias C, M, X e F e da aprovação dos pilares 01 e 02

Pendências por componente:

- IR-002: FAILED 4
- IR-008: BLOCKED 4
- IR-009: BLOCKED 4
- IR-011: BLOCKED 3
- IR-024: FAILED 3; BLOCKED 4
- IR-025: BLOCKED 4
- PG: NOT_STARTED IG-008; BLOCKED IG-010, IG-011

## Pilar 04 Thermal Control: desenvolvimento antecipado

O proprietário autorizou antecipar o desenvolvimento. A aprovação continua dependendo do pilar 01.

- Implementação: 89.1% (98/110 obrigatórios)
- Homologação: 89.1% (98/110 obrigatórios)
- Tarefas em andamento: nenhuma
- Bloqueios abertos: BUG-0006 S1 a S3 e N1: achados baixos em aberto, descritos em docs/thermal/SECURITY.md e auditoria-2.md; B-0006 Homologação física do Thermal Control: 10 critérios dependem de aparelhos POCO das famílias C, M, X e F

Pendências por componente:

- TC-02: BLOCKED 4
- TC-04: BLOCKED 4
- TC-05: BLOCKED 4
- TC-09: BLOCKED 4
- TC-10: BLOCKED 4
- TC-13: BLOCKED 4
- TC-15: BLOCKED 4
- TC-20: BLOCKED 4
- TC-22: BLOCKED 4
- TC-24: BLOCKED 4
- PG: BLOCKED TG-009, TG-010

## Pilar 05 Smart RAM: desenvolvimento antecipado

O proprietário autorizou antecipar o desenvolvimento. A aprovação continua dependendo do pilar 01.

- Implementação: 90.9% (100/110 obrigatórios)
- Homologação: 90.9% (100/110 obrigatórios)
- Tarefas em andamento: nenhuma
- Bloqueios abertos: B-0007 Homologação física do Smart RAM: 8 critérios e 2 gates aguardam POCO real (tools/homologation/memory_physical.py); BUG-0015 Achados baixos abertos da auditoria do Smart RAM, listados em docs/memory/SECURITY.md

Pendências por componente:

- SR-02: BLOCKED 4
- SR-03: BLOCKED 4
- SR-05: BLOCKED 4
- SR-07: BLOCKED 4
- SR-11: BLOCKED 4
- SR-21: BLOCKED 4
- SR-23: BLOCKED 4
- SR-24: BLOCKED 4
- PG: BLOCKED SG-009, SG-010

## Pilar 06 Battery Intelligence: desenvolvimento antecipado

O proprietário autorizou antecipar o desenvolvimento. A aprovação continua dependendo do pilar 01.

- Implementação: 90.9% (100/110 obrigatórios)
- Homologação: 90.9% (100/110 obrigatórios)
- Tarefas em andamento: nenhuma
- Bloqueios abertos: nenhum

Pendências por componente:

- BI-02: BLOCKED 4
- BI-06: BLOCKED 4
- BI-07: BLOCKED 4
- BI-08: BLOCKED 4
- BI-09: BLOCKED 4
- BI-13: BLOCKED 4
- BI-15: BLOCKED 4
- BI-24: BLOCKED 4
- PG: BLOCKED BG-009, BG-010

## Pilar 07 Voice Engine: desenvolvimento antecipado

O proprietário autorizou antecipar o desenvolvimento. A aprovação continua dependendo do pilar 01.

- Implementação: 62.7% (69/110 obrigatórios)
- Homologação: 0.0% (0/110 obrigatórios)
- Tarefas em andamento: nenhuma
- Bloqueios abertos: B-0010 Uso comercial bloqueado até comprovar licença dos pesos Kroko PT e CAM++ e cumprir as obrigações de distribuição dos modelos.; B-0011 Validação independente de voz sem corpus local e pesos ASR. Hugging Face retornou HTTP 403. Faltam precisão final e latência desde o fim da fala.; B-0012 Auditoria atual de dependências bloqueada pelo HTTP 403 para metadados Maven e OSV. Reexecutar tools/security/supply_chain.py --voice.

Pendências por componente:

- VE-01: TESTED 1, 2, 3, 4
- VE-02: TESTED 1, 2, 3; BLOCKED 4
- VE-03: TESTED 1, 2, 3; BLOCKED 4
- VE-04: TESTED 1, 2; BLOCKED 3, 4
- VE-05: TESTED 1, 3, 4; BLOCKED 2
- VE-06: TESTED 1, 3; BLOCKED 2, 4
- VE-07: BLOCKED 1, 2; TESTED 3, 4
- VE-08: TESTED 1, 2, 4; BLOCKED 3
- VE-09: TESTED 1, 2, 3; BLOCKED 4
- VE-10: BLOCKED 1, 2; NOT_STARTED 3; TESTED 4
- VE-11: TESTED 1, 3, 4; BLOCKED 2
- VE-12: TESTED 1, 4; BLOCKED 2, 3
- VE-13: TESTED 1, 2, 3, 4
- VE-14: TESTED 1, 3, 4; BLOCKED 2
- VE-15: TESTED 1, 2, 3, 4
- VE-16: TESTED 1, 3, 4; BLOCKED 2
- VE-17: TESTED 1, 2, 3, 4
- VE-18: TESTED 1, 2, 3; BLOCKED 4
- VE-19: TESTED 1, 2, 3; BLOCKED 4
- VE-20: TESTED 1, 4; BLOCKED 2, 3
- VE-21: TESTED 1, 2; NOT_STARTED 3; BLOCKED 4
- VE-22: TESTED 1, 2, 3; BLOCKED 4
- VE-23: TESTED 1, 2, 3; BLOCKED 4
- VE-24: TESTED 1, 2, 3; BLOCKED 4
- VE-25: NOT_STARTED 1, 3; TESTED 2; BLOCKED 4
- PG: NOT_STARTED VG-001, VG-002, VG-003, VG-004, VG-005, VG-006, VG-007, VG-008, VG-009, VG-010

## Testes (última execução registrada)

- core-unit: 321 ok, 0 falhas, 0 pulados (2026-12-23T03:05:26Z)
- android-unit: 231 ok, 0 falhas, 0 pulados (2026-12-23T03:05:26Z)
- catalog: 25 ok, 0 falhas, 0 pulados (2026-12-23T03:05:26Z)
- orchestration: 42 ok, 0 falhas, 0 pulados (2026-12-23T03:05:26Z)
- native-arm: 23 ok, 0 falhas, 0 pulados (2026-12-23T03:05:27Z)
- supply-chain: 1 ok, 0 falhas, 0 pulados (2026-12-23T02:55:05Z)
- reproducible-build: 2 ok, 0 falhas, 0 pulados (2026-12-23T03:05:27Z)
- policy: 4 ok, 0 falhas, 0 pulados (2026-12-23T03:05:27Z)
- homologation: 8 ok, 0 falhas, 0 pulados (2026-12-23T03:05:27Z)
- elf: 2 ok, 0 falhas, 0 pulados (2026-12-23T03:05:27Z)
- instrumented-api37: 10 ok, 0 falhas, 0 pulados (2026-12-23T04:45:24Z)
- instrumented-api36: 10 ok, 0 falhas, 0 pulados (2026-12-23T04:45:23Z)
- instrumented-api27: 10 ok, 0 falhas, 0 pulados (2026-12-23T04:45:23Z)
- instrumented-api30: 10 ok, 0 falhas, 0 pulados (2026-12-23T04:45:23Z)
- instrumented-api36-atd: 10 ok, 0 falhas, 0 pulados (2026-12-23T04:45:24Z)
- sample-api27: 3 ok, 0 falhas, 0 pulados (2026-12-23T04:45:24Z)
- sample-api30: 3 ok, 0 falhas, 0 pulados (2026-12-23T04:45:24Z)
- sample-api36: 3 ok, 0 falhas, 0 pulados (2026-12-23T04:45:25Z)
- sample-api37: 3 ok, 0 falhas, 0 pulados (2026-12-23T04:45:25Z)
- sample-api36-atd: 3 ok, 0 falhas, 0 pulados (2026-12-23T04:45:25Z)
- neural-core-unit: 158 ok, 0 falhas, 0 pulados (2026-12-23T18:14:42Z)
- neural-android-unit: 32 ok, 0 falhas, 0 pulados (2026-12-23T18:14:44Z)
- neural-lint: 1 ok, 0 falhas, 0 pulados (2026-12-23T15:42:01Z)
- neural-native-arm: 19 ok, 0 falhas, 0 pulados (2026-12-23T10:33:17Z)
- neural-supply-chain: 1 ok, 0 falhas, 0 pulados (2026-12-23T12:25:57Z)
- neural-instrumented-api27: 10 ok, 0 falhas, 0 pulados (2026-12-23T17:21:12Z)
- neural-instrumented-api30: 10 ok, 0 falhas, 0 pulados (2026-12-23T17:21:15Z)
- neural-instrumented-api36: 11 ok, 0 falhas, 0 pulados (2026-12-23T18:26:09Z)
- neural-sample-r8: 6 ok, 0 falhas, 0 pulados (2026-12-23T17:21:18Z)
- neural-docs: 1 ok, 0 falhas, 0 pulados (2026-12-23T17:30:22Z)
- neural-homologation-tools: 27 ok, 0 falhas, 0 pulados (2026-12-23T12:38:41Z)
- neural-rehearsal-api30: 2 ok, 0 falhas, 0 pulados (2026-12-23T12:38:42Z)
- instant-core-unit: 153 ok, 0 falhas, 0 pulados (2026-12-23T18:17:30Z)
- instant-android-unit: 24 ok, 0 falhas, 0 pulados (2026-12-23T15:41:50Z)
- instant-dataset: 60 ok, 0 falhas, 0 pulados (2026-12-23T15:41:51Z)
- instant-policy: 8 ok, 0 falhas, 0 pulados (2026-12-23T15:41:52Z)
- instant-homologation-tools: 34 ok, 0 falhas, 0 pulados (2026-12-23T15:41:53Z)
- instant-lint: 1 ok, 0 falhas, 0 pulados (2026-12-23T15:41:54Z)
- instant-supply-chain: 1 ok, 0 falhas, 0 pulados (2026-12-23T15:41:55Z)
- instant-regression-core: 321 ok, 0 falhas, 0 pulados (2026-12-23T15:41:57Z)
- instant-regression-engine: 231 ok, 0 falhas, 0 pulados (2026-12-23T15:41:58Z)
- instant-regression-neural: 181 ok, 0 falhas, 0 pulados (2026-12-23T15:42:02Z)
- instant-instrumented-api27: 9 ok, 0 falhas, 0 pulados (2026-12-23T17:21:11Z)
- instant-instrumented-api30: 9 ok, 0 falhas, 0 pulados (2026-12-23T17:21:13Z)
- neural-cold-cache-r8: 7 ok, 0 falhas, 0 pulados (2026-12-23T17:21:17Z)
- instant-instrumented-api36: 9 ok, 0 falhas, 0 pulados (2026-12-23T17:25:19Z)
- instant-sample-r8: 2 ok, 0 falhas, 0 pulados (2026-12-23T17:25:21Z)
- instant-rehearsal: 46 ok, 6 falhas, 0 pulados (2026-12-23T17:25:22Z)
- instant-docs: 1 ok, 0 falhas, 0 pulados (2026-12-23T17:27:30Z)
- thermal-core-unit: 192 ok, 0 falhas, 0 pulados (2026-12-23T19:16:41Z)
- thermal-android-unit: 32 ok, 0 falhas, 0 pulados (2026-12-23T19:16:43Z)
- thermal-regression-core: 321 ok, 0 falhas, 0 pulados (2026-12-23T19:18:14Z)
- thermal-regression-engine: 231 ok, 0 falhas, 0 pulados (2026-12-23T19:18:17Z)
- thermal-regression-neural-core: 158 ok, 0 falhas, 0 pulados (2026-12-23T19:18:19Z)
- thermal-regression-neural: 32 ok, 0 falhas, 0 pulados (2026-12-23T19:18:22Z)
- thermal-regression-instant-core: 153 ok, 0 falhas, 0 pulados (2026-12-23T19:18:25Z)
- thermal-regression-instant: 24 ok, 0 falhas, 0 pulados (2026-12-23T19:18:28Z)
- thermal-policy: 10 ok, 0 falhas, 0 pulados (2026-12-23T19:18:30Z)
- thermal-homologation-tool: 39 ok, 0 falhas, 0 pulados (2026-12-23T19:18:33Z)
- thermal-instrumented-api27: 4 ok, 0 falhas, 0 pulados (2026-12-23T19:20:03Z)
- thermal-instrumented-api36: 4 ok, 0 falhas, 0 pulados (2026-12-23T19:20:05Z)
- thermal-instrumented-api30: 4 ok, 0 falhas, 0 pulados (2026-12-23T19:34:32Z)
- memory-core-unit: 237 ok, 0 falhas, 0 pulados (2026-12-23T21:00:25Z)
- memory-android-unit: 100 ok, 0 falhas, 0 pulados (2026-12-23T21:00:29Z)
- memory-instrumented-api27: 10 ok, 0 falhas, 0 pulados (2026-12-23T23:19:59Z)
- memory-instrumented-api36: 10 ok, 0 falhas, 0 pulados (2026-12-23T23:20:09Z)
- memory-policy: 12 ok, 0 falhas, 0 pulados (2026-12-23T21:12:24Z)
- memory-homologation-script: 43 ok, 0 falhas, 0 pulados (2026-12-23T21:12:29Z)
- memory-regression-core: 321 ok, 0 falhas, 0 pulados (2026-12-23T21:12:34Z)
- memory-regression-engine: 231 ok, 0 falhas, 0 pulados (2026-12-23T21:12:39Z)
- memory-regression-neural-core: 158 ok, 0 falhas, 0 pulados (2026-12-23T21:12:44Z)
- memory-regression-neural: 32 ok, 0 falhas, 0 pulados (2026-12-23T21:12:50Z)
- memory-regression-instant-core: 153 ok, 0 falhas, 0 pulados (2026-12-23T21:12:54Z)
- memory-regression-instant: 24 ok, 0 falhas, 0 pulados (2026-12-23T21:12:59Z)
- memory-regression-thermal-core: 192 ok, 0 falhas, 0 pulados (2026-12-23T21:13:03Z)
- memory-regression-thermal: 32 ok, 0 falhas, 0 pulados (2026-12-23T21:13:07Z)
- memory-instrumented-api30: 10 ok, 0 falhas, 0 pulados (2026-12-23T23:20:04Z)
- battery-core-unit: 188 ok, 0 falhas, 0 pulados (2026-12-24T04:09:54Z)
- battery-android-unit: 60 ok, 0 falhas, 0 pulados (2026-12-24T04:09:58Z)
- battery-policy: 15 ok, 0 falhas, 0 pulados (2026-12-24T04:10:03Z)
- battery-homologation-script: 49 ok, 0 falhas, 0 pulados (2026-12-24T04:10:08Z)
- battery-instrumented-api27: 7 ok, 0 falhas, 0 pulados (2026-12-24T04:10:13Z)
- battery-instrumented-api30: 7 ok, 0 falhas, 0 pulados (2026-12-24T04:10:17Z)
- battery-instrumented-api36: 7 ok, 0 falhas, 0 pulados (2026-12-24T04:10:22Z)
- battery-regression-core: 321 ok, 0 falhas, 0 pulados (2026-12-24T04:10:27Z)
- battery-regression-engine: 231 ok, 0 falhas, 0 pulados (2026-12-24T04:10:32Z)
- battery-regression-neural-core: 158 ok, 0 falhas, 0 pulados (2026-12-24T04:10:38Z)
- battery-regression-neural: 32 ok, 0 falhas, 0 pulados (2026-12-24T04:10:43Z)
- battery-regression-instant-core: 153 ok, 0 falhas, 0 pulados (2026-12-24T04:10:48Z)
- battery-regression-instant: 24 ok, 0 falhas, 0 pulados (2026-12-24T04:10:52Z)
- battery-regression-thermal-core: 192 ok, 0 falhas, 0 pulados (2026-12-24T04:10:57Z)
- battery-regression-thermal: 32 ok, 0 falhas, 0 pulados (2026-12-24T04:11:02Z)
- battery-regression-memory-core: 237 ok, 0 falhas, 0 pulados (2026-12-24T04:11:06Z)
- battery-regression-memory: 100 ok, 0 falhas, 0 pulados (2026-12-24T04:11:11Z)
- voice-local: 220 ok, 0 falhas, 2 pulados (2026-12-24T21:50:56Z)
- voice-python: 40 ok, 1 falhas, 0 pulados (2026-12-24T21:46:42Z)
- voice-regression: 1728 ok, 0 falhas, 0 pulados (2026-12-24T21:46:59Z)
- voice-policy: 18 ok, 0 falhas, 0 pulados (2026-12-24T21:47:08Z)
- voice-corpus: 14 ok, 0 falhas, 0 pulados (2026-12-24T21:48:42Z)

## Evidências

- `THIRD_PARTY_LICENSES.md` (document)
- `catalog/poco/discrepancies.json` (static)
- `docs/DEVICE_COMPATIBILITY.md` (document)
- `docs/OEM_LIMITATIONS.md` (document)
- `docs/instant/COMPATIBILITY.md` (testes instant-docs)
- `docs/neural/COMPATIBILITY.md` (testes neural-docs)
- `reports/audit/revisao-2.md` (audit)
- `reports/battery/instrumented/api27/instrumentacao.txt` (testes battery-instrumented-api27)
- `reports/battery/instrumented/api30/instrumentacao.txt` (testes battery-instrumented-api30)
- `reports/battery/instrumented/api36/instrumentacao.txt` (testes battery-instrumented-api36)
- `reports/battery/tests/android-unit.txt` (testes battery-android-unit)
- `reports/battery/tests/core-unit.txt` (testes battery-core-unit)
- `reports/battery/tests/python.txt` (testes battery-homologation-script)
- `reports/battery/tests/python.txt` (testes battery-policy)
- `reports/battery/tests/regressao.txt` (testes battery-regression-core)
- `reports/battery/tests/regressao.txt` (testes battery-regression-engine)
- `reports/battery/tests/regressao.txt` (testes battery-regression-instant)
- `reports/battery/tests/regressao.txt` (testes battery-regression-instant-core)
- `reports/battery/tests/regressao.txt` (testes battery-regression-memory)
- `reports/battery/tests/regressao.txt` (testes battery-regression-memory-core)
- `reports/battery/tests/regressao.txt` (testes battery-regression-neural)
- `reports/battery/tests/regressao.txt` (testes battery-regression-neural-core)
- `reports/battery/tests/regressao.txt` (testes battery-regression-thermal)
- `reports/battery/tests/regressao.txt` (testes battery-regression-thermal-core)
- `reports/elf.txt` (static)
- `reports/elf.txt` (testes elf)
- `reports/emulator/instrumented-api27.txt` (emulator)
- `reports/emulator/instrumented-api27.txt` (testes instrumented-api27)
- `reports/emulator/instrumented-api30.txt` (emulator)
- `reports/emulator/instrumented-api30.txt` (testes instrumented-api30)
- `reports/emulator/instrumented-api36-atd.txt` (testes instrumented-api36-atd)
- `reports/emulator/instrumented-api36.txt` (emulator)
- `reports/emulator/instrumented-api36.txt` (testes instrumented-api36)
- `reports/emulator/instrumented-api37.txt` (emulator)
- `reports/emulator/instrumented-api37.txt` (testes instrumented-api37)
- `reports/emulator/sample-api27.json` (testes sample-api27)
- `reports/emulator/sample-api30.json` (testes sample-api30)
- `reports/emulator/sample-api36-atd.json` (testes sample-api36-atd)
- `reports/emulator/sample-api36.json` (testes sample-api36)
- `reports/emulator/sample-api37.json` (testes sample-api37)
- `reports/instant/instrumented/a27-38c3d81/instrumentation.txt` (testes instant-instrumented-api27)
- `reports/instant/instrumented/a27-38c3d81/summary.json` (testes instant-rehearsal)
- `reports/instant/instrumented/a30-38c3d81/instrumentation.txt` (testes instant-instrumented-api30)
- `reports/instant/instrumented/a30-38c3d81/summary.json` (testes instant-sample-r8)
- `reports/instant/instrumented/a36d-38c3d81/instrumentation.txt` (testes instant-instrumented-api36)
- `reports/instant/tests/android-unit.txt` (testes instant-android-unit)
- `reports/instant/tests/core-regression.txt` (testes instant-regression-core)
- `reports/instant/tests/core-unit-3.txt` (testes instant-core-unit)
- `reports/instant/tests/dataset.txt` (testes instant-dataset)
- `reports/instant/tests/engine-regression.txt` (testes instant-regression-engine)
- `reports/instant/tests/homologation.txt` (testes instant-homologation-tools)
- `reports/instant/tests/lint.txt` (testes instant-lint)
- `reports/instant/tests/neural-regression.txt` (testes instant-regression-neural)
- `reports/instant/tests/policy.txt` (testes instant-policy)
- `reports/instant/vulnerabilities.json` (testes instant-supply-chain)
- `reports/memory/instrumented/api27/instrumentacao.txt` (testes memory-instrumented-api27)
- `reports/memory/instrumented/api30/instrumentacao.txt` (testes memory-instrumented-api30)
- `reports/memory/instrumented/api36/instrumentacao.txt` (testes memory-instrumented-api36)
- `reports/memory/tests/android-unit.txt` (testes memory-android-unit)
- `reports/memory/tests/core-unit.txt` (testes memory-core-unit)
- `reports/memory/tests/python.txt` (testes memory-homologation-script)
- `reports/memory/tests/python.txt` (testes memory-policy)
- `reports/memory/tests/regressao.txt` (testes memory-regression-core)
- `reports/memory/tests/regressao.txt` (testes memory-regression-engine)
- `reports/memory/tests/regressao.txt` (testes memory-regression-instant)
- `reports/memory/tests/regressao.txt` (testes memory-regression-instant-core)
- `reports/memory/tests/regressao.txt` (testes memory-regression-neural)
- `reports/memory/tests/regressao.txt` (testes memory-regression-neural-core)
- `reports/memory/tests/regressao.txt` (testes memory-regression-thermal)
- `reports/memory/tests/regressao.txt` (testes memory-regression-thermal-core)
- `reports/native.json` (static)
- `reports/native.json` (testes native-arm)
- `reports/neural/instrumented/a27-38c3d81/instrumentation.txt` (testes neural-instrumented-api27)
- `reports/neural/instrumented/a30-38c3d81/instrumentation.txt` (testes neural-instrumented-api30)
- `reports/neural/instrumented/a36d-38c3d81/LEIA.md` (testes neural-cold-cache-r8)
- `reports/neural/instrumented/a36d-38c3d81/frio-1/rodada-1/logcat-homologation.txt` (testes neural-sample-r8)
- `reports/neural/instrumented/a36d-5585f83/instrumentation.txt` (testes neural-instrumented-api36)
- `reports/neural/native-arm.json` (testes neural-native-arm)
- `reports/neural/rehearsal/api30.json` (testes neural-rehearsal-api30)
- `reports/neural/tests/android-unit-5.txt` (testes neural-android-unit)
- `reports/neural/tests/core-unit-4.txt` (testes neural-core-unit)
- `reports/neural/tests/homologation.txt` (testes neural-homologation-tools)
- `reports/neural/tests/lint-3.txt` (testes neural-lint)
- `reports/neural/vulnerabilities.json` (testes neural-supply-chain)
- `reports/reproducible.txt` (static)
- `reports/reproducible.txt` (testes reproducible-build)
- `reports/sbom.cdx.json` (static)
- `reports/tests/android-unit.txt` (testes android-unit)
- `reports/tests/android-unit.txt` (unit)
- `reports/tests/catalog.txt` (static)
- `reports/tests/catalog.txt` (testes catalog)
- `reports/tests/core-unit.txt` (testes core-unit)
- `reports/tests/core-unit.txt` (unit)
- `reports/tests/homologation.txt` (testes homologation)
- `reports/tests/orchestration.txt` (static)
- `reports/tests/orchestration.txt` (testes orchestration)
- `reports/tests/policy.txt` (static)
- `reports/tests/policy.txt` (testes policy)
- `reports/thermal/instrumented/api27/instrumentacao.txt` (testes thermal-instrumented-api27)
- `reports/thermal/instrumented/api30/instrumentacao.txt` (testes thermal-instrumented-api30)
- `reports/thermal/instrumented/api36/instrumentacao.txt` (testes thermal-instrumented-api36)
- `reports/thermal/tests/android-unit.txt` (testes thermal-android-unit)
- `reports/thermal/tests/core-unit.txt` (testes thermal-core-unit)
- `reports/thermal/tests/regressao.txt` (testes thermal-homologation-tool)
- `reports/thermal/tests/regressao.txt` (testes thermal-policy)
- `reports/thermal/tests/regressao.txt` (testes thermal-regression-core)
- `reports/thermal/tests/regressao.txt` (testes thermal-regression-engine)
- `reports/thermal/tests/regressao.txt` (testes thermal-regression-instant)
- `reports/thermal/tests/regressao.txt` (testes thermal-regression-instant-core)
- `reports/thermal/tests/regressao.txt` (testes thermal-regression-neural)
- `reports/thermal/tests/regressao.txt` (testes thermal-regression-neural-core)
- `reports/vulnerabilities.json` (static)
- `reports/vulnerabilities.json` (testes supply-chain)

## Reproduzir

```bash
./gradlew :core:test :engine:testDebugUnitTest :engine:assembleRelease
python3 -m unittest discover -s tests/orchestration
bash scripts/verify.sh
python3 -m orchestration validate
python3 -m orchestration gate
```
