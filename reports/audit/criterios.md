# Auditoria de critérios do pilar 01 (POCO Engine)

Data: 2026-12-23. Código auditado: commit ee280bc (ac153b4 só muda documentos, registro, relatórios e ferramentas). Auditor independente, que não escreveu este código.

**Resultado: 85 critérios avaliados, 74 VERIFIED e 11 NOT_VERIFIED.** Fora do escopo: os físicos bloqueados (PE-010.1, PE-015.2, PE-020.2, PG-001, PG-002, PG-009) e PG-007 e PG-008.

## Como foi conferido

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
| PE-002.1 | VERIFIED | SnapshotCodecTest, PocoEngineTest (cache), `secondStartUsesCacheAndSnapshotRoundTrips` | Condicional |
| PE-002.2 | **NOT_VERIFIED** | `PocoEngine.kt:306` e `:442`, `Analyzers.kt:238` | Valores falsos quando a leitura falha (achado 1) |
| PE-002.3 | VERIFIED | FactTest, CapabilityRegistryTest, GpuAnalyzerTest | |
| PE-002.4 | VERIFIED | Busca no código, `inicializacao nunca aciona drivers`, `peripheralsNeverOpen...` | Condicional; o teste instrumentado só confere estados |
| PE-003.1 | VERIFIED | SocDetectorTest, RealCatalogTest | |
| PE-003.2 | VERIFIED | SocDetectorTest, RealCatalogTest | |
| PE-003.3 | VERIFIED | SocDetectorTest, NeuralProfileTest, AdaptiveConfigurationTest | |
| PE-004.1 | VERIFIED | `tests/native/test_main.cpp` em 8 modelos arm64 e 3 arm32 no QEMU; controle negativo dá SIGILL (132) | |
| PE-004.2 | VERIFIED | test_main.cpp, RuntimeExecutorTest | |
| PE-004.3 | VERIFIED | test_main.cpp (biblioteca igual ao HWCAP), CpuAnalyzerTest | |
| PE-004.4 | VERIFIED | `reports/native.json`: ABI e modelo de CPU declarados | |
| PE-005.1 | VERIFIED | PocoEngineTest, EngineDeviceTest | Condicional |
| PE-005.2 | **NOT_VERIFIED** | `gpuDiagnosisReleasesResources` e teste Vulkan no host só cobrem o sucesso | Caminhos de erro sem teste, e abandono no tempo esgotado (achado 2) |
| PE-005.3 | VERIFIED | GpuAnalyzerTest, `unwritableMarkerIsNotADriverFailure` | AVAILABLE e INITIALIZED existem no enum, sem asserção própria; ambos viram DETECTED |
| PE-006.1 | VERIFIED | NeuralProfileTest | |
| PE-006.2 | VERIFIED | NeuralProfileTest, `onlyRealAcceleratorsCountAsNpu` | |
| PE-006.3 | VERIFIED | NeuralProfileTest, NNAPI simulada com falhas injetadas e `live()==0` | |
| PE-007.1 | VERIFIED | MemoryAnalyzerTest, AdaptiveConfigurationTest | |
| PE-007.2 | VERIFIED | `memoryPressureFollowsActivityManager`, AdaptiveConfigurationTest | |
| PE-007.3 | VERIFIED | MemoryAnalyzerTest, `blockedProcFileLeavesSwapUnknown` | |
| PE-008.1 | VERIFIED | StorageAnalyzerTest | `admit` é contrato para os módulos; as gravações do próprio motor não o chamam |
| PE-008.2 | **NOT_VERIFIED** | `profileStoreIsAtomicAndClearable`, `Persistence.kt:75` | Nenhuma gravação interrompida testada; o marcador pode sobrar (achado 3) |
| PE-008.3 | VERIFIED | Manifesto do AAR: só ACCESS_NETWORK_STATE | |
| PE-009.1 | VERIFIED | Robolectric 27, EngineDeviceTest na API 27, lint com 0 erros | Condicional |
| PE-009.2 | VERIFIED | Robolectric até 36, lint com 0 erros | Condicional: a última execução na API 36 não rodou nenhum teste |
| PE-009.3 | VERIFIED | `docs/DEVICE_COMPATIBILITY.md:112` (POCO F1, API 27) e catálogo | API inicial do C31 desconhecida |
| PE-010.2 | VERIFIED | `docs/OEM_LIMITATIONS.md`, HyperOsAdapterTest | |
| PE-010.3 | VERIFIED | HyperOsAdapterTest | |
| PE-011.1 | VERIFIED | MiuiAdapterTest | |
| PE-011.2 | VERIFIED | MiuiAdapterTest, GenericFallbackTest | |
| PE-011.3 | VERIFIED | MiuiAdapterTest, HyperOsAdapterTest, GenericFallbackTest | |
| PE-012.1 | VERIFIED | `check_elf.py` no AAR, AbiAnalyzerTest | |
| PE-012.2 | VERIFIED | `check_elf.py`: arm64 alinhado a 16384, arm32 a 4096 | Só alinhamento; não foi carregada em sistema de 16 KB |
| PE-012.3 | VERIFIED | `reports/elf.txt`: arm64 43112 B, arm32 27564 B | A declaração cita `PERFORMANCE_REPORT.md`, que não existe: corrigir |
| PE-013.1 | **NOT_VERIFIED** | Só RuntimeSelector e parte do ValidationEngine consultam o registro | O critério diz "todos" (achado 4) |
| PE-013.2 | VERIFIED | `publicacao e atomica...`, PocoEngineTest | |
| PE-013.3 | **NOT_VERIFIED** | `Capability.kt:81` e `:90` | Snapshot alterável (achado 5, reproduzido) |
| PE-013.4 | VERIFIED | SchemaMigrationsTest, CapabilityRegistryTest | |
| PE-014.1 | VERIFIED | test_catalog.py: 104 linhas POCO do Google Play cobertas; RealCatalogTest | |
| PE-014.2 | VERIFIED | test_catalog.py: 59 divergências registradas | |
| PE-014.3 | VERIFIED | test_catalog.py, RealCatalogTest | |
| PE-014.4 | VERIFIED | SignedCatalogUpdateTest, `catalogo assinado sobrevive...` | Ver achado 11 |
| PE-015.1 | **NOT_VERIFIED** | Estatística testada só com relógio virtual | Não há repetições reais registradas (achado 6) |
| PE-015.3 | **NOT_VERIFIED** | `medicao fora de aparelho fisico nunca representa um POCO` | O classificador que decide o rótulo não tem teste (achado 7) |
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
| PE-019.2 | **NOT_VERIFIED** | `PocoEngine.kt:369` | Registro e seletor discordam depois da falha (achado 8, reproduzido) |
| PE-019.3 | **NOT_VERIFIED** | RuntimeExecutor, `PocoEngine.kt:369` | A cadeia pode terminar vazia (achado 9, reproduzido) |
| PE-020.1 | VERIFIED | Dois testes `monitor...` no AndroidProvidersTest; nenhum polling no código | Condicional |
| PE-020.3 | VERIFIED | Testes `monitor...`: receptor, rede, térmico, configuração e activity | Condicional |
| PE-021.1 | VERIFIED | Manifesto, `basicInitializationIsConsistentAndAsksNothing` | Condicional |
| PE-021.2 | VERIFIED | `revokedNetworkPermissionDoesNotBreakTheEngine`, PermissionTest | |
| PE-021.3 | VERIFIED | `permissionsAreOnlyInspected`, busca no código | |
| PE-022.1 | VERIFIED | ProviderContractTest, matriz por provedor no PocoEngineTest | ProviderContractTest sozinho só troca o de memória |
| PE-022.2 | VERIFIED | AndroidProvidersTest, por provedor | |
| PE-022.3 | VERIFIED | ProviderContractTest, PocoEngineTest | Trocar um provedor da fábrica exige remontar todo o `EngineProviders` |
| PE-023.1 | **NOT_VERIFIED** | `Errors.kt:89` e `:128`, `GraphicsProvider.kt:64` | Dois códigos previstos nunca são emitidos (achado 10) |
| PE-023.2 | VERIFIED | DiagnosticEngineTest: todo código tem ação | |
| PE-023.3 | VERIFIED | Testes do Redactor | Caminhos de cartão SD (`/storage/XXXX-XXXX/`) não são mascarados |
| PE-024.1 | VERIFIED | FutureDeviceTest | |
| PE-024.2 | VERIFIED | FutureDeviceTest, RealCatalogTest | |
| PE-024.3 | VERIFIED | SignedCatalogUpdateTest | |
| PE-024.4 | VERIFIED | SignedCatalogUpdateTest, CatalogTest | |
| PE-025.1 | **NOT_VERIFIED** | Registro: homologação 0/93 | Os obrigatórios ainda não têm evidência registrada (achado 12) |
| PE-025.2 | VERIFIED | ValidationEngineTest `incoerencias deliberadas` | |
| PE-025.3 | VERIFIED | test_registry `verified_needs_every_proof`, test_management (gate) | |
| PG-003 | VERIFIED | SBOM comparado com os lockfiles: 203 componentes, mais cpu_features | |
| PG-004 | VERIFIED | 12 componentes de execução, todos Apache-2.0; nenhuma licença desconhecida | |
| PG-005 | VERIFIED | Consulta de 2026-12-23: 0 em execução, 8 em ferramentas de desenvolvimento | cpu_features é distribuída e fica fora da base Maven consultada |
| PG-006 | VERIFIED | `reports/reproducible.txt`: AAR e jar iguais no commit ee280bc | |

## Achados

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
