# Auditoria de critérios do pilar 01 (POCO Engine)

Data: 2026-12-23. Código auditado na rodada 6: HEAD 7f6d9d0, com fonte de produção igual à de 056d2c9. Auditor independente, que não escreveu este código.

**Resultado atual: 85 critérios avaliados, 83 VERIFIED e 2 NOT_VERIFIED** (PE-009.2 e PE-025.1). Rodada 1 (ee280bc): 74 e 11. Rodada 2 (7e5c9c3): 79 e 6. Rodada 3 (3ea4651): 81 e 4. Rodada 4 (e0d23dd): 83 e 2. Rodada 5 (299f3b6): 82 e 3. Fora do escopo: os físicos bloqueados (PE-010.1, PE-015.2, PE-020.2, PG-001, PG-002, PG-009) e PG-007 e PG-008.

A tabela mostra o parecer atual. "Achados" e "Os 11 achados da revisão 1" são o registro da rodada 1; as linhas de código citadas ali são de ee280bc.

## Como foi conferido na rodada 1

- Executado nesta auditoria: `tests/catalog` (25 OK), `tests/orchestration` (40 OK), `build_catalog.py --check` (reproduzível) e `check_elf.py` sobre o AAR (OK).
- Lido, não reexecutado: XML do JUnit do core (304 testes, 0 falhas, 0 pulados) e do Robolectric (171, 0, 0), `reports/native.json`, SBOM, licenças, vulnerabilidades e `reports/reproducible.txt`. O Gradle e o adb estavam em uso por outro processo.
- Quatro defeitos foram reproduzidos em programas avulsos, fora do repositório, com as classes já compiladas (marcados como **reproduzido**). Os demais vêm de leitura do código.
- **Condicional** = o parecer depende da nova execução instrumentada. Às 01:31 UTC, `instrumented-api36.xml` registrava uma falha, "No compatible devices connected": nenhum teste rodou na API 36. Os XML das APIs 27 (01:17) e 30 (01:12) têm 10 testes e 0 falhas, mas são anteriores ao commit ee280bc (01:21).
- Emulador, QEMU, Robolectric e host não são desempenho nem homologação de POCO.

## Critérios

| ID | Parecer | Evidência conferida | Ressalva |
|---|---|---|---|
| PE-001.1 | VERIFIED | RealCatalogModelTest, RealCatalogTest | |
| PE-001.2 | VERIFIED | DeviceDetectorTest, FactTest | |
| PE-001.3 | VERIFIED | DeviceDetectorTest (entradas inválidas), FutureDeviceTest | |
| PE-001.4 | VERIFIED | Manifesto do AAR sem INTERNET, nenhuma API de rede no código, PocoEngineTest | |
| PE-001.5 | VERIFIED | DeviceDetectorTest, RealCatalogTest | |
| PE-001.6 | VERIFIED | `buildFieldsAreReadWithoutPersonalIdentifiers`, ProviderContractTest, busca no código | |
| PE-002.1 | VERIFIED | SnapshotCodecTest, PocoEngineTest (cache), `secondStartUsesCacheAndSnapshotRoundTrips` | 10/10 nas APIs 27, 30 e 37 em 056d2c9. Falhou nos dois ensaios lentos, sem causa registrada (R6-6) |
| PE-002.2 | VERIFIED | `leitura que falha fica desconhecida...`, `sem leitura do Build a versao fica desconhecida...`, `BuildInfo vazio fica totalmente desconhecido`; perfil inteiro comparado com 11 leituras falhando |  |
| PE-002.3 | VERIFIED | FactTest, CapabilityRegistryTest, GpuAnalyzerTest | |
| PE-002.4 | VERIFIED | Busca no código, `inicializacao nunca aciona drivers`, `peripheralsNeverOpen...` | O teste instrumentado só confere estados |
| PE-003.1 | VERIFIED | SocDetectorTest, RealCatalogTest | |
| PE-003.2 | VERIFIED | SocDetectorTest, RealCatalogTest | |
| PE-003.3 | VERIFIED | SocDetectorTest, NeuralProfileTest, AdaptiveConfigurationTest | |
| PE-004.1 | VERIFIED | `tests/native/test_main.cpp` em 8 modelos arm64 e 3 arm32 no QEMU; controle negativo dá SIGILL (132) | |
| PE-004.2 | VERIFIED | test_main.cpp, RuntimeExecutorTest | |
| PE-004.3 | VERIFIED | test_main.cpp (biblioteca igual ao HWCAP), CpuAnalyzerTest | |
| PE-004.4 | VERIFIED | `reports/native.json`: ABI e modelo de CPU declarados | |
| PE-005.1 | VERIFIED | PocoEngineTest, EngineDeviceTest, `vulkan-mock` com endereço não mapeado | 10/10 nas APIs 27, 30 e 37 em 056d2c9. Endereço mapeado sem permissão de escrita ainda derrubaria o processo. Vulkan com sucesso neste código só no host (R6-5) |
| PE-005.2 | VERIFIED | `vulkan-mock`: 28 casos, falha por etapa e contagem de vivos; `gpuDiagnosisReleasesResources` | 10/10 nas APIs 27, 30 e 37 em 056d2c9, FD zero. Após travamento, 6 objetos ficam com o driver uma única vez por processo. Erros do EGL conferidos só por leitura |
| PE-005.3 | VERIFIED | GpuAnalyzerTest, `unwritableMarkerIsNotADriverFailure` | AVAILABLE e INITIALIZED existem no enum, sem asserção própria; ambos viram DETECTED |
| PE-006.1 | VERIFIED | NeuralProfileTest | |
| PE-006.2 | VERIFIED | NeuralProfileTest, `onlyRealAcceleratorsCountAsNpu` | |
| PE-006.3 | VERIFIED | NeuralProfileTest, NNAPI simulada com falhas injetadas e `live()==0` | |
| PE-007.1 | VERIFIED | MemoryAnalyzerTest, AdaptiveConfigurationTest | |
| PE-007.2 | VERIFIED | `memoryPressureFollowsActivityManager`, AdaptiveConfigurationTest | |
| PE-007.3 | VERIFIED | MemoryAnalyzerTest, `blockedProcFileLeavesSwapUnknown` | |
| PE-008.1 | VERIFIED | StorageAnalyzerTest | `admit` é contrato para os módulos; as gravações do próprio motor não o chamam |
| PE-008.2 | VERIFIED | `interruptedWriteKeepsThePreviousProfile`, `failedWriteKeepsThePreviousProfile...`, `markerThatCannotBeWrittenIsNotLeftBehind` | O caso de falha só do `sync` foi conferido por leitura |
| PE-008.3 | VERIFIED | Manifesto do AAR: só ACCESS_NETWORK_STATE | |
| PE-009.1 | VERIFIED | Robolectric 27; `reports/emulator/instrumented-api27.txt`: 10/10 em 299f3b6 |  |
| PE-009.2 | **NOT_VERIFIED** | Robolectric até 36; instrumentados 10/10 nas APIs 27, 30 e 37 | Na API 36 com este código só há o ensaio lento, com 3 falhas em 10. Condição na rodada 6 |
| PE-009.3 | VERIFIED | `docs/DEVICE_COMPATIBILITY.md:112` (POCO F1, API 27) e catálogo | API inicial do C31 desconhecida |
| PE-010.2 | VERIFIED | `docs/OEM_LIMITATIONS.md`, HyperOsAdapterTest | |
| PE-010.3 | VERIFIED | HyperOsAdapterTest | |
| PE-011.1 | VERIFIED | MiuiAdapterTest | |
| PE-011.2 | VERIFIED | MiuiAdapterTest, GenericFallbackTest | |
| PE-011.3 | VERIFIED | MiuiAdapterTest, HyperOsAdapterTest, GenericFallbackTest | |
| PE-012.1 | VERIFIED | `check_elf.py` no AAR, AbiAnalyzerTest | |
| PE-012.2 | VERIFIED | `elf.txt` e compilação própria: arm64 alinhado a 16384, arm32 a 4096; x86_64 carregou e calculou em sistema de 16384 B | O ensaio de 16 KB terminou com 3 falhas em outros testes. A arm64 não foi carregada em sistema de 16 KB |
| PE-012.3 | VERIFIED | `reports/elf.txt`: arm64 43208 B, arm32 27724 B; conferido de novo no AAR |  |
| PE-013.1 | VERIFIED | `politica e configuracao so conhecem o registro`, `diagnostico relata o que esta no registro`, `cada deteccao ocorre uma vez...` | NPU, memória e espaço livre no diagnóstico ainda vêm do perfil, que é a origem do registro |
| PE-013.2 | VERIFIED | `publicacao e atomica...`, PocoEngineTest | |
| PE-013.3 | VERIFIED | `snapshot publicado nao pode ser alterado nem por codigo Java` (mapa e listas) |  |
| PE-013.4 | VERIFIED | SchemaMigrationsTest, CapabilityRegistryTest | |
| PE-014.1 | VERIFIED | test_catalog.py: 104 linhas POCO do Google Play cobertas; RealCatalogTest | |
| PE-014.2 | VERIFIED | test_catalog.py: 59 divergências registradas | |
| PE-014.3 | VERIFIED | test_catalog.py, RealCatalogTest | |
| PE-014.4 | VERIFIED | SignedCatalogUpdateTest, `catalogo assinado sobrevive...` | Ver achado 11 |
| PE-015.1 | VERIFIED | `sample-api27/30/37.json` em 056d2c9: 3 execuções distintas cada, com mediana, P95 e dispersão, rótulo EMULATOR | Variação registrada, mas muito alta: a mediana da CPU_BASIC varia 1961% na API 37. `sample-api36.json` ainda é de 299f3b6 |
| PE-015.3 | VERIFIED | `measurementIsLabelledByWhatTheDeviceReallyIs` e regra do core |  |
| PE-016.1 | VERIFIED | AdaptiveConfigurationTest | |
| PE-016.2 | VERIFIED | AdaptiveConfigurationTest, FutureDeviceTest | |
| PE-016.3 | VERIFIED | AdaptiveConfigurationTest | |
| PE-016.4 | VERIFIED | AdaptiveConfigurationTest | |
| PE-017.1 | VERIFIED | ResourcePolicyTest | |
| PE-017.2 | VERIFIED | ResourcePolicyTest, RuntimeSelectorTest | |
| PE-017.3 | VERIFIED | ResourcePolicyTest, SystemStateTest | |
| PE-018.1 | VERIFIED | RuntimeSelectorTest | |
| PE-018.2 | VERIFIED | RuntimeSelectorTest | |
| PE-018.3 | VERIFIED | RuntimeExecutorTest | O caso em que a própria CPU básica falha está em PE-019.3 |
| PE-019.1 | VERIFIED | PocoEngineTest (matriz de falhas), SafeFallbackTest | |
| PE-019.2 | VERIFIED | `falha passageira...`, `backend desativado em uso...`, `rotina basica com falhas em uso...`, `cancelar durante a gravacao nao separa registro e snapshot` |  |
| PE-019.3 | VERIFIED | `rotina basica nunca sai da cadeia mesmo depois de estourar o tempo` |  |
| PE-020.1 | VERIFIED | Dois testes `monitor...` no AndroidProvidersTest; nenhum polling no código | 10/10 nas APIs 27, 30 e 37 em 056d2c9 |
| PE-020.3 | VERIFIED | Testes `monitor...`: receptor, rede, térmico, configuração e activity | 10/10 nas APIs 27, 30 e 37 em 056d2c9 |
| PE-021.1 | VERIFIED | Manifesto, `basicInitializationIsConsistentAndAsksNothing` | 10/10 nas APIs 27, 30 e 37 em 056d2c9 |
| PE-021.2 | VERIFIED | `revokedNetworkPermissionDoesNotBreakTheEngine`, PermissionTest | |
| PE-021.3 | VERIFIED | `permissionsAreOnlyInspected`, busca no código | |
| PE-022.1 | VERIFIED | ProviderContractTest, matriz por provedor no PocoEngineTest | ProviderContractTest sozinho só troca o de memória |
| PE-022.2 | VERIFIED | AndroidProvidersTest, por provedor | |
| PE-022.3 | VERIFIED | ProviderContractTest, PocoEngineTest | Trocar um provedor da fábrica exige remontar todo o `EngineProviders` |
| PE-023.1 | VERIFIED | `queda anterior do driver tem codigo proprio`, `backend desativado em uso...`, `todo codigo de falha e emitido...` | O último teste procura o uso no código, não a emissão em execução |
| PE-023.2 | VERIFIED | DiagnosticEngineTest: todo código tem ação | |
| PE-023.3 | VERIFIED | Testes do Redactor | Caminhos de cartão SD (`/storage/XXXX-XXXX/`) não são mascarados |
| PE-024.1 | VERIFIED | FutureDeviceTest | |
| PE-024.2 | VERIFIED | FutureDeviceTest, RealCatalogTest | |
| PE-024.3 | VERIFIED | SignedCatalogUpdateTest | |
| PE-024.4 | VERIFIED | SignedCatalogUpdateTest, CatalogTest | |
| PE-025.1 | **NOT_VERIFIED** | Registro | Os 6 critérios físicos obrigatórios estão bloqueados, sem evidência |
| PE-025.2 | VERIFIED | ValidationEngineTest `incoerencias deliberadas` | |
| PE-025.3 | VERIFIED | test_registry `verified_needs_every_proof`, test_management (gate) | |
| PG-003 | VERIFIED | SBOM comparado com os lockfiles: 203 componentes, mais cpu_features | |
| PG-004 | VERIFIED | 12 componentes de execução, todos Apache-2.0; nenhuma licença desconhecida | |
| PG-005 | VERIFIED | Consulta de 2026-12-23: 0 em execução, 8 em ferramentas de desenvolvimento | cpu_features é distribuída e fica fora da base Maven consultada |
| PG-006 | VERIFIED | `reports/reproducible.txt` em 056d2c9: AAR e jar IGUAL; fonte de HEAD idêntica | Lido, não reexecutado. As bibliotecas compiladas por mim têm o tamanho de `elf.txt` |

## Achados da rodada 1

1. **PE-002.2: valores falsos (reproduzido).** Com armazenamento e CPU falhando, o perfil informa `scopedStorage=true` (constante em `PocoEngine.kt:442`, falsa na API 27) e `process64Bit=false` (`PocoEngine.kt:306`). Com `sysconf` devolvendo -1, `Analyzers.kt:238` publica tamanho de página -1 como DETECTED com confiança HIGH. Correção: usar `Fact<Boolean>`, filtrar `> 0` como na linha 51 e testar com os provedores falhando.
2. **PE-005.2: liberação em erro.** `vulkan_probe.cpp:257` e `:262` abandonam de propósito dispositivo, memória e instância se a espera falha ou esgota 2 s. Cada novo diagnóstico pode vazar outra vez. Correção: `libvulkan` simulada com falha em cada etapa e contagem de objetos vivos, e bloqueio de nova tentativa no processo após o abandono.
3. **PE-008.2: arquivo que sobra.** Em `Persistence.kt:75`, a gravação do marcador fica fora do `try`. Se `sync` falhar, o arquivo permanece e o próximo diagnóstico acusa uma queda que não houve. Correção: apagar o marcador na falha e testar gravação interrompida nos dois armazenamentos e no marcador.
4. **PE-013.1: registro não é a fonte de todos.** AdaptiveRules, ResourcePolicyEngine e DiagnosticEngine leem HardwareProfile diretamente. Não encontrei detecção duplicada. Correção: alimentá-los com CapabilitySnapshot e criar um teste de arquitetura.
5. **PE-013.3: snapshot alterável (reproduzido).** `items` é um LinkedHashMap; `remove` e `clear` chamados em Java mudaram o registro atual sem mudar a revisão. Correção: `Collections.unmodifiableMap` em `Capability.kt:81` e `:90`, com teste.
6. **PE-015.1: sem repetições registradas.** Correção: gravar em `reports/` pelo menos 3 execuções reais com mediana, P95 e dispersão, rotuladas EMULATOR.
7. **PE-015.3: classificador sem teste.** `PocoEngineFactory.measurementContext` decide emulador, físico e POCO. Correção: teste Robolectric com valores de Build de emulador, de aparelho de outra marca e de POCO.
8. **PE-019.2: estado inconsistente (reproduzido).** `PocoEngine.kt:369` desativa o backend de forma definitiva em qualquer falha, até passageira. No diagnóstico seguinte, o registro marcou CPU_OPTIMIZED como VERIFIED e o seletor continuou recusando com "Desativado após falhas", até reiniciar o processo. Correção: desativar só quando o resultado estiver errado e reativar após nova comprovação, com teste.
9. **PE-019.3: sem opção segura (reproduzido).** Dois tempos esgotados na CPU_BASIC abrem o disjuntor, e a chamada pequena seguinte devolve BACKEND_NONE. A linha 369 também pode desativar a CPU_BASIC de vez. Correção: isentar a CPU_BASIC do disjuntor, com teste.
10. **PE-023.1: códigos não emitidos.** GPU_PREVIOUS_CRASH (PE-GPU-003) só aparece como texto de um detalhe, publicado como PE-GPU-002. BACKEND_DISABLED (PE-RUN-002) não é usado fora da declaração. Correção: emitir os dois e testar que todo código previsto tem emissor.
11. **Outros defeitos, por leitura.**
    - O encerramento do processo durante o diagnóstico (usuário ou falta de memória) conta como queda do driver e bloqueia GPU ou NPU naquele build do sistema, sem forma de limpar.
    - `installCatalog` (`PocoEngine.kt:252`) ignora a falha ao gravar: a atualização vale na sessão e some ao reiniciar.
    - Um arquivo de atualização corrompido não é apagado e força nova detecção a cada início.
12. **PE-025.1: evidência ainda não registrada.** Registrar pelo CLI e avaliar por último. Pela redação ("todos os obrigatórios"), depende também dos físicos hoje bloqueados.

## Os 11 achados da revisão 1

| Nº | Código | Teste | Observação |
|---|---|---|---|
| 1 | Sim | Sim | O `hostRevision` real da fábrica não tem teste Android |
| 2 | Sim | Sim | |
| 3 | Sim | Sim | |
| 4 | Sim | **Parcial** | O JSON físico tem teste. Não achei teste para "o código mudou depois da auditoria" nem para "evidência alterada" (`orchestration/rules.py`) |
| 5 | Sim | Sim | |
| 6 | Sim | Sim | |
| 7 | Sim | **Parcial** | Testado com sentinela falsa; a falha de `sync` ainda deixa o marcador (achado 3) |
| 8 | Sim | **Parcial** | Regra do core testada; classificador da fábrica sem teste (achado 7) |
| 9 | Sim | **Não** | `cached=False` está no código, sem teste automatizado |
| 10 | Sim | Sim | |
| 11 | Sim | **Não** | O diagnóstico completo só roda pelo alias `.Homologation`, protegido por DUMP; intent direta à activity faz só a inicialização. Conferido por leitura |

## Rodada 2 (commit 7e5c9c3)

### Como foi conferido

- Executado: `tests/orchestration` (42 OK), `tests/policy` (4 OK), `check_elf.py` no AAR (OK) e `vulkan_host --failures` com a biblioteca simulada, compilado fora do repositório (26 casos, 0 falhas). Removi a destruição da fence em uma cópia e o teste acusou 5 falhas, portanto ele detecta vazamento.
- Lido: JUnit do core (317 testes, 0 falhas, 0 pulados) e do Robolectric (231, 0, 0), mais novos que as fontes; `instrumented-api36.txt` (10/10 em 5820c29; core e engine não mudaram até 7e5c9c3).
- Às 02:00 UTC, `instrumented-api30.txt` só tinha o cabeçalho e o da API 27 não existia. Os XML antigos foram ignorados.
- R2-1, R2-3 e R2-4 foram reproduzidos em programa avulso, com as classes já compiladas.

### O que continua aberto

- **R2-1, PE-002.2.** Se `providers.device.read()` falhar, `BuildInfo()` entra com `sdkInt = 0` (`PocoEngine.kt:157`). O perfil publica API 0, `supported=false`, 12 recursos `android.*` e 13 permissões como UNAVAILABLE (`Analyzers.kt:199-203`, `CapabilityMapper.kt:61`). Isso pode ocorrer porque a leitura inclui `getPackageInfo`, uma chamada ao sistema. Não percebi este caso na rodada 1. Correção: tratar `sdkInt <= 0` como desconhecido e isolar a falha de `hostRevision`, com teste.
- **R2-2, PE-013.1.** O critério diz "todos os componentes". DiagnosticEngine não consulta o registro, e o seletor recebe a ABI do perfil (`PocoEngine.kt:299`). Não há detecção duplicada, e isso agora tem teste. Correção: ler `abi.selected` e os estados já mapeados no registro, e incluir `diagnostics` no teste de arquitetura.
- **R2-3, PE-013.3.** `Capability.restrictions` é um ArrayList (`CapabilityMapper.kt:72`). Um cast alterou `device.identity` no registro atual sem mudar a revisão. Correção: copiar as listas como somente leitura ao publicar e ampliar o teste.
- **R2-4, PE-019.2.** Depois de um backend ser desativado em uso, `initialize()` lê o cache e volta a marcar VERIFIED (`PocoEngine.kt:355`), enquanto o seletor o recusa com "Desativado após falhas". A degradação some e `validate()` não acusa nada. Só a próxima `dotI8` corrige. Correção: ao restaurar, rebaixar os backends com disjuntor DISABLED, ou salvar o perfil em `withdraw()`, com teste.
- **R2-7, PG-006.** Repetir a verificação de build reproduzível no commit final.
- **PE-025.1.** Continua dependente dos critérios físicos bloqueados.

### Defeitos introduzidos pela correção

- **R2-5, `harmlessExitSince` (`PocoEngineFactory.kt:63-73`), por leitura.** Pode liberar o teste depois de uma queda real, e o driver derrubaria o app outra vez:
  1. só os 8 encerramentos mais recentes são lidos; se a queda já saiu da lista, o mais antigo restante pode ser inofensivo;
  2. a folga de 1 s aceita o encerramento do processo anterior (fechar e reabrir logo em seguida);
  3. o encerramento de outro processo do mesmo pacote também conta.

  Correção única: gravar o PID no marcador e aceitar somente o registro desse PID. Não muda parecer: a detecção básica não aciona drivers.
- **Corrida em `withdraw()`, por leitura.** `assemble` publica no registro antes de `publish` emitir o snapshot. Um `withdraw()` nesse intervalo deixa o registro em ERROR e o snapshot em VERIFIED. A checagem de DISABLED também ocorre fora do lock (`PocoEngine.kt:277`), então pode rebaixar um backend que o diagnóstico acabou de reabilitar. Correção: conferir o disjuntor dentro do lock e publicar com `registry.current`.
- **R2-6, rastreabilidade.** `sample-api36.json` declara o commit 5820c29, mas o aplicativo foi compilado às 01:53 com a correção que só entrou em 5dec910. Correção: os scripts devem marcar árvore modificada (`-dirty`) ou recusar a execução.
- `CircuitBreaker.reset()` está correto: só ocorre após nova comprovação com resultado igual à referência.

### Controle de descritores EGL

É honesto e não enfraquece PE-005.2, desde que as APIs 27 e 30 passem com controle zero. O ciclo mínimo destrói superfície e contexto, libera a thread e encerra o display; portanto a perda que resta é do driver. O engine ainda falha se perder mais de 5 descritores além do controle em 35 ciclos. Duas melhorias: comparar por tipo de descritor, e não pela soma, e gravar "FD crescimento/controle" no `.txt`, pois hoje um PASS não mostra se o controle foi zero.

### Condicionais às APIs 27 e 30

- PE-009.1: `instrumented-api27.txt` com 10/10.
- PE-005.2: 10/10 nas APIs 27 e 30, com controle zero no log.
- PE-015.1 não depende delas: a API 36 já traz três repetições.

### Outros defeitos da rodada 1

| Defeito | Situação |
|---|---|
| Encerramento comum contado como queda do driver | Corrigido na API 30+, com o defeito R2-5. Nas APIs 27 a 29 o bloqueio permanece, por falta de informação do sistema |
| `installCatalog` ignorava falha ao gravar | Corrigido e testado (devolve Degraded) |
| Atualização corrompida nunca apagada | Corrigido e testado |
| Marcador deixado por falha de `sync` | Corrigido |
| Revisão 1, nº 4, 8, 9 e 11 sem teste completo | Agora têm teste (nº 11: o manifesto; a comparação do nome do alias, só por leitura) |
| `PERFORMANCE_REPORT.md` inexistente | Criado |

## Rodada 3 (commit 3ea4651)

### Como foi conferido

- Executado: `tests/orchestration` e `tests/policy` (OK) e um programa avulso, fora do repositório, com as classes já compiladas do commit atual.
- Lido: JUnit do core (319 testes, 0 falhas, 0 pulados) e do Robolectric (231, 0, 0), mais novos que as fontes.
- API 30 neste commit: 10/10, com `FD engine={} controle={}`. As APIs 27 e 36 ainda não tinham resultado; o arquivo da API 36 é de 5820c29, anterior a esta mudança.

### O que continua aberto

- **R3-1, PE-002.2 (reproduzido).** Se a leitura do Build falhar, `DeviceDetector.kt:36` devolve NOT_POCO, `isPoco` fica false e o diagnóstico emite PE-DEV-005 com `BRAND=null MODEL=null`. Um POCO é declarado como não sendo POCO. Eu deveria ter apontado isso na rodada 2. Sobram dois casos menores: `permissions.apiLevel` fica 0, e `cpu.clusters` aparece como BLOCKED mesmo quando a CPU nem foi lida. Correção: criar `MatchKind.UNKNOWN` para marca, modelo e codename vazios, tornar `PermissionMatrix.apiLevel` anulável, publicar `clusters` como UNKNOWN sem leitura, e testar.
  Comparei o perfil inteiro com cada uma das 11 leituras falhando, uma de cada vez, e não encontrei outros valores falsos.
- **R3-2, PE-019.2 (reproduzido, introduzido nesta mudança).** `reconcile()` (`PocoEngine.kt:287`) percorre todos os backends, inclusive a CPU_BASIC. Depois de falhas repetidas, o disjuntor dela fica DISABLED. No `initialize()` seguinte, o registro passa a ERROR e surge PE-RUN-002, mas o seletor continua a usá-la e ela responde certo. Só um novo diagnóstico corrige. Correção: excluir CPU_BASIC em `reconcile()` ou não registrar falhas dela no disjuntor, com teste.
- **PG-006.** Pendente da nova verificação no commit final.
- **PE-025.1.** Continua dependente dos critérios físicos bloqueados.

### Itens da rodada 2

| Item | Situação |
|---|---|
| R2-1, API 0 e recursos ausentes | Corrigido e testado; resta R3-1 |
| R2-2, registro como fonte | Corrigido e testado |
| R2-3, listas alteráveis | Corrigido e testado; nenhuma lista do registro aceitou alteração |
| R2-4, cache restaurava VERIFIED | Corrigido e testado |
| R2-5, `harmlessExit` | Corrigido e testado: PID no marcador, sem limite de registros; marcador vazio mantém o bloqueio |
| Corrida em `withdraw()` | Corrigida, por leitura: a conferência ocorre dentro do lock e em toda publicação |
| R2-6, rastreabilidade | Parcial, ver abaixo |
| Controle EGL | Agora por tipo de descritor, sempre executado e gravado no `.txt`. Honesto |

### Outros defeitos

- **`-dirty` não distingue código de relatório.** `instrument.sh` trunca o próprio `.txt`, que é versionado, antes de chamar `git describe`. Por isso a execução atual registra `3ea4651-dirty` com o código limpo. Além disso, só `repeat_sample.sh` grava o hash do APK. Correção: calcular a versão antes de abrir a saída, ignorar `reports/` e gravar o hash também em `instrument.sh`.
- **Snapshot misto passageiro, por leitura.** Se uma `dotI8` com falha ocorrer entre `replaceAll` e `publish`, `reconcile(old)` (`PocoEngine.kt:277`) publica o hardware antigo com as capacidades novas. A publicação seguinte corrige. Não muda parecer.

### Condicionais

- PE-009.1: API 27 com 10/10. PE-009.2: API 36 com 10/10.
- PE-005.2: 10/10 nas APIs 27 e 36, com controle vazio na 27 (a 30 já cumpriu).
- PE-002.1, PE-005.1, PE-020.1, PE-020.3 e PE-021.1: já passaram na API 30; falta confirmar que não falham nas APIs 27 e 36.
- PE-015.1: `sample-api*.json` com três repetições neste commit.

## Rodada 4 (commit e0d23dd)

Escopo: só as correções dos achados da rodada 3. Li o diff e o JUnit atual (core 320, Android 231, sem falhas nem pulados) e repeti as demonstrações fora do repositório, com as classes já compiladas.

| Item | Situação |
|---|---|
| R3-1, PE-002.2 | Corrigido e testado. Sem leitura do Build: `NOT_READ`, `isPoco` nulo, `permissions.apiLevel` nulo e PE-SYS-003 no lugar de PE-DEV-005. `cpu.clusters` fica UNKNOWN sem leitura da CPU. Repeti a comparação do perfil inteiro com as 11 leituras falhando: nenhum valor falso |
| R3-2, PE-019.2 | Corrigido e testado. Depois das falhas, a CPU_BASIC segue VERIFIED no registro, selecionável e sem PE-RUN-002 |
| Snapshot misto passageiro | Corrigido, por leitura: `dotI8` não publica se o registro for mais novo que o snapshot |
| `-dirty` e hash do APK | Corrigido: o cabeçalho é calculado antes de abrir o arquivo, e os dois scripts gravam o hash |

### O que continua aberto

- **PG-006.** `reports/reproducible.txt` ainda é de ee280bc; repetir no commit final.
- **PE-025.1.** Depende dos critérios físicos bloqueados.
- **Ressalva de PE-019.2, por leitura.** Se a chamada for cancelada durante `save()` (`PocoEngine.kt:162` e `:213`), `publish` não ocorre e o registro fica mais novo que o snapshot. Nesse estado, `dotI8` deixa de ajustar o registro (`PocoEngine.kt:278`) até o próximo `initialize()`. O seletor continua escolhendo certo, porque consulta o registro e o disjuntor. Correção sugerida: executar `save` e `publish` sem cancelamento, ou publicar antes de gravar.
- **Ressalva dos scripts.** `-dirty` só observa `core`, `engine`, `sample` e `catalog`, e não vê arquivos novos nem mudanças em `gradle/` e nos arquivos de build da raiz. O hash do APK compensa em parte.

### Condicionais

A execução da API 30 neste commit estava em andamento; as APIs 27 e 36 ainda não tinham resultado novo.

- PE-009.1: API 27 com 10/10. PE-009.2: API 36 com 10/10.
- PE-002.1, PE-005.1, PE-005.2, PE-020.1, PE-020.3 e PE-021.1: 10/10 nas três APIs. Para PE-005.2, também controle vazio nas APIs 27 e 30.
- PE-015.1: `sample-api*.json` com três repetições neste commit.

## Rodada 5 (commit 299f3b6)

### Cancelamento durante a gravação

Corrigido e testado. `publishAndSave()` publica antes de gravar, dentro do mesmo mutex. O teste `cancelar durante a gravacao nao separa registro e snapshot` passou no JUnit atual (core 321, Android 231, sem falhas nem pulados). Pela leitura, a ordem antiga o faria falhar, porque o snapshot continuaria nulo. Não encontrei regressão no diff.

### Execuções em emulador

O hash do APK registrado confere com os arquivos em disco, e todos os resultados citam 299f3b6.

| Arquivo | Resultado |
|---|---|
| `instrumented-api27.txt` | 10/10, `FD engine={} controle={}` |
| `instrumented-api30.txt` | 10/10, `FD engine={} controle={}` |
| `instrumented-api36.txt` | **Só o cabeçalho. Nenhum PASS, nenhum OK, nenhuma linha FD** |
| `sample-api27.json` | **Só 2 execuções distintas, embora declare 3** |
| `sample-api30.json` | 3 execuções distintas, validação 23 PASS, 2 não avaliados, 0 FAIL |
| `sample-api36.json` | 3 execuções distintas, validação 21 PASS, 4 não avaliados, 0 FAIL |

- **R5-1, API 36 sem resultado.** O motivo não aparece, porque `instrument.sh` descarta as mensagens que não reconhece, como `INSTRUMENTATION_FAILED` ou a queda do processo. Os 10/10 anteriores na API 36 são de 5820c29, e o engine mudou depois. Por isso PE-009.2 volta a NOT_VERIFIED. Correção: repetir na API 36 e fazer o script gravar a saída bruta quando não houver `OK (`.
- **R5-2, repetição duplicada na API 27.** As execuções 1 e 2 são idênticas nas 9 séries, em nanossegundos: o arquivo da primeira foi lido de novo. Correção: apagar o JSON remoto antes de cada execução, recusar séries repetidas, refazer a API 27 e gerar de novo `PERFORMANCE_REPORT.md`, que afirma três processos por versão.
  Durante esta rodada, `scripts/repeat_sample.sh` já tinha uma correção ainda sem commit que apaga o JSON, recusa resultado repetido e grava os componentes não avaliados. Pela leitura ela resolve o defeito, mas os três JSON atuais são anteriores a ela.
- **API 36, dois componentes a mais sem avaliação** do que em 5820c29 (4 contra 2), nas três execuções. O JSON não diz quais. Uma hipótese, não confirmada, é leitura com tempo esgotado, pois o diagnóstico levou de 16 a 25 s. Correção: gravar os nomes dos componentes não avaliados.
- **Medição instável.** A CPU_BASIC e a "referência Kotlin" são a mesma rotina, e na mesma execução da API 36 diferiram 15 vezes (294901 e 19342 ns). Isso sugere aquecimento insuficiente ou máquina ocupada. O critério pede variação registrada, não um limite, então mantenho PE-015.1; os números não servem para comparar rotinas.

### Condicionais e pendências

- **PG-006.** A verificação de build reproduzível estava em execução; `reproducible.txt` ainda citava ee280bc.
- **API 36.** PE-009.2 depende dela. PE-002.1, PE-005.1, PE-005.2, PE-020.1, PE-020.3 e PE-021.1 já passaram nas APIs 27 e 30 e só mudam se a nova execução mostrar falha.
- **PE-025.1.** Depende dos critérios físicos bloqueados.

## Rodada 6 (HEAD 7f6d9d0, código de 056d2c9)

**Resultado: 83 VERIFIED e 2 NOT_VERIFIED (PE-009.2 e PE-025.1).** PG-006 passou a VERIFIED. `git diff 056d2c9 HEAD` é vazio em `core`, `engine`, `sample`, `catalog`, `gradle` e nos arquivos de build da raiz. Entre 299f3b6 e 056d2c9, o único arquivo de produção alterado é `vulkan_probe.cpp`.

### Como foi conferido

- **Executado:** sonda Vulkan com driver simulado, ASan e UBSan (original e dois mutantes); compilação da biblioteca por CMake, sem Gradle; `tests/catalog` (25 OK), `tests/policy` (4), `tests/orchestration` (42), `tests/homologation` (8); `build_catalog.py --check`; chamadas diretas a `conclusions`, `rules.evidence` e `results.tests`.
- **Só lido:** `reports/tests/*.txt` (321 do core e 231 do Android, 0 falhas, 0 pulados), `native.json` (23 PASS), execuções em emulador, `reproducible.txt` e os scripts que usam adb. Os APKs dessas execuções não estão nesta máquina, então o hash deles não foi comparado.

### `isMapped`

Correto. Os 28 casos passam; sem a checagem há SIGSEGV; conferindo só a primeira página também. O tamanho de página vem do sistema. Limite: endereço mapeado sem permissão de escrita ainda derruba o processo.

### Achados

| Nº | Onde | Cenário | Efeito |
|---|---|---|---|
| R6-1 | `tools/homologation/physical.py:240`, `:258` e `:259` | São 5 diagnósticos, mas validação e GPU vêm só do último. `repeat_sample.sh` termina com sucesso mesmo com FAIL na validação | **Aprovação falsa** de PE-010.1 e PG-009 se as execuções 1 a 4 falharem e a 5 passar. Por leitura |
| R6-2 | `orchestration/rules.py:283` | JSON com `environment=PHYSICAL_DEVICE`, `isPoco=false` e `criteria.PG-001=FAIL` foi aceito como evidência física | **Reproduzido.** O registro não confere o resultado nem se o aparelho é POCO; resta só o verificador |
| R6-3 | `tools/report/results.py:21` | O filtro `instrumented-api*.txt` inclui os `-lento.txt` e olha só o cabeçalho | **Reproduzido.** O próximo `TEST_REPORT.md` dirá que a biblioteca "carregou e passou" em 16 KB, citando um ensaio com 3 falhas |
| R6-4 | `tools/homologation/physical.py:74` | ROM com TEST_KEYS que se declara HyperOS | **Reproduzido.** PE-010.1 sai PASS; PG-009 sai FAIL. Exigir `romSignals` vazio também em PE-010.1 |
| R6-5 | `reports/emulator` | Em 056d2c9 o Vulkan ficou UNAVAILABLE (27 e 37) ou DRIVER_FAILURE (30) | O caminho de sucesso com `isMapped` só foi provado no host (llvmpipe). A nova `sample-api36.json` deve mostrar OPERATION_VERIFIED |
| R6-6 | `*-lento.txt` | A lentidão é declarada, não medida | Falhas compatíveis com tempo esgotado (catálogo `none`, FRESH em vez de CACHE), mas a causa não está no arquivo |
| R6-7 | `scripts/repeat_sample.sh` | A versão adotada perdeu `notEvaluated` e `degradations`, que f16a8a9 gravava | Não se sabe por que a API 37 teve 3 componentes não avaliados em duas execuções e 2 em outra |
| R6-8 | `scripts/instrument.sh` e `repeat_sample.sh` | O commit gravado vem do Git, não do APK. Uso avulso com APK antigo recebe o commit atual. A saída não reconhecida continua descartada | `physical.py` evita o primeiro caso, porque recompila |
| R6-9 | `tools/homologation/physical.py:196` | Os registros `*.log` ficam na pasta que o guia manda enviar, e o adb costuma citar o número de série em mensagens de erro | Possível vazamento, contra a regra do projeto e o guia. Não executado; retirar o serial dos registros |

Outras aprovações falsas procuradas em `physical.py` e não encontradas: emulador, ensaio, outra marca, limite estourado, monitor curto ou inválido, resultado repetido e origem errada. Dois limites para quem verificar: o tempo de PG-001 começa dentro do aplicativo, sem a criação do processo; e PE-020.2 aceita 0 mAh como medida e não confirma que o monitor emitiu estados.

### `revisao-2.md`

- **Confirmados por teste ou pelos arquivos:** a correção do Vulkan, C1, C2, C4, C5, C7, C9, D1 e D6 (commit no `native.json`). **Só por leitura:** C3, C6, C10, C11, C12, C13, D4 e D5.
- **Parcial, C8:** vale para `physical.py`, não para os dois scripts usados sozinhos (R6-8).
- **Não confirmado:** a conferência de vínculo nos 84 critérios, que é relato sem registro do que foi visto.

### O que falta

- **PE-009.2:** um `instrumented-api36*.txt` com `api 36`, commit 056d2c9 sem `-dirty`, dez PASS, `OK (10 tests)` e linha FD com o engine até 5 acima do controle. Pode ser a imagem comum ou a de 16 KB, desde que seja API 36. A execução no Android 15 não serve para este critério. A API 37 não substitui a 36, que é uma das versões atuais e teve falhas sem causa registrada.
- **PE-012.2:** não está condicionado. O arquivo de 16 KB já mostra a página de 16384 e os testes da biblioteca em PASS. Uma execução 10/10 com `pagina 16384` retira a ressalva do ensaio com falhas. Se a biblioteca falhar ao carregar, o critério volta a NOT_VERIFIED.
- **PE-025.1:** depende dos 6 critérios físicos bloqueados.
- Falha na nova execução da API 36 reabre o critério do teste que falhar.
