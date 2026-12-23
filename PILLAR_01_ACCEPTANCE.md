# Aceite do pilar 01: POCO Engine

> Gerado por `tools/report/acceptance.py` a partir do registro. Não edite à mão.

**Situação: não aprovado.** Faltam 11 itens; o pilar 02 continua bloqueado.

- Implementação: 91.4% (85 de 93 critérios obrigatórios)
- Homologação: 90.3% (84 de 93)

## O que falta

- [requisito] PE-010.1 BLOCKED: Compatibilidade comprovada em aparelho HyperOS físico disponível
- [requisito] PE-015.1 TESTED: Resultados reproduzíveis, com variação registrada
- [requisito] PE-015.2 BLOCKED: Medições reais obtidas em aparelho POCO físico
- [requisito] PE-020.2 BLOCKED: Sobrecarga mínima de CPU e bateria medida em aparelho físico
- [requisito] PE-025.1 BLOCKED: Todos os requisitos obrigatórios têm evidência rastreável
- [requisito] PG-001 BLOCKED: Perfil básico concluído em até 1 s em aparelho POCO físico
- [requisito] PG-002 BLOCKED: Consulta em cache com P95 de até 50 ms em aparelho POCO físico
- [requisito] PG-009 BLOCKED: Homologação física no POCO X8 Pro
- [auditoria] auditoria independente do pilar não registrada
- [bloqueio] B-0001: Homologação física exige um POCO X8 Pro com depuração USB; nenhum aparelho disponível nesta sessão
- [proprietário] aprovação do proprietário não registrada

## Componentes

| ID | Componente | Critérios | Verificados | Bloqueados |
|---|---|---|---|---|
| PE-001 | Device Detector | 6 | 6 | - |
| PE-002 | Hardware Profiler | 4 | 4 | - |
| PE-003 | SoC Detector | 3 | 3 | - |
| PE-004 | CPU Profiler | 4 | 4 | - |
| PE-005 | GPU Detector | 3 | 3 | - |
| PE-006 | NPU Detector | 3 | 3 | - |
| PE-007 | RAM Profiler | 3 | 3 | - |
| PE-008 | Storage Profiler | 3 | 3 | - |
| PE-009 | Android Detector | 3 | 3 | - |
| PE-010 | HyperOS Adapter | 3 | 2 | PE-010.1 |
| PE-011 | MIUI Adapter | 3 | 3 | - |
| PE-012 | ABI Manager | 3 | 3 | - |
| PE-013 | Capability Registry | 4 | 4 | - |
| PE-014 | Compatibility Database | 4 | 4 | - |
| PE-015 | Performance Profiler | 3 | 1 | PE-015.2 |
| PE-016 | Adaptive Configuration | 4 | 4 | - |
| PE-017 | Resource Policy Engine | 3 | 3 | - |
| PE-018 | Runtime Selector | 3 | 3 | - |
| PE-019 | Safe Fallback | 3 | 3 | - |
| PE-020 | System Monitor | 3 | 2 | PE-020.2 |
| PE-021 | Permission Detector | 3 | 3 | - |
| PE-022 | Hardware Abstraction | 3 | 3 | - |
| PE-023 | Diagnostic Engine | 3 | 3 | - |
| PE-024 | Future Device Support | 4 | 4 | - |
| PE-025 | Validation Engine | 3 | 2 | PE-025.1 |

## Critérios

| ID | Critério | Estado | Testes | Evidência | Limitação |
|---|---|---|---|---|---|
| PE-001.1 | Todos os modelos do catálogo são identificados corretamente pelos campos do Build | VERIFIED | core-unit::DeviceDetectorTest, core-unit::RealCatalogModelTest, core-unit::RealCatalogTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-001.2 | Nenhuma identificação é inventada: sem prova suficiente o resultado é desconhecido | VERIFIED | core-unit::DeviceDetectorTest, core-unit::FactTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-001.3 | Modelo não cadastrado é tratado sem travamento | VERIFIED | core-unit::DeviceDetectorTest, core-unit::FutureDeviceTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-001.4 | Funciona integralmente offline | VERIFIED | core-unit::PocoEngineTest, policy | `reports/tests/core-unit.txt` (unit), `reports/tests/policy.txt` (static), `reports/audit/revisao-2.md` (audit) | - |
| PE-001.5 | Nomes comerciais parecidos, variantes regionais e aparelhos rebatizados são distinguidos; ROM modificada é sinalizada sem presumir autenticidade | VERIFIED | core-unit::DeviceDetectorTest, core-unit::RealCatalogTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-001.6 | IMEI, número de série, MAC e identificadores pessoais nunca são coletados | VERIFIED | android-unit::AndroidProvidersTest, policy, core-unit::ProviderContractTest | `reports/tests/android-unit.txt` (unit), `reports/tests/policy.txt` (static), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-002.1 | HardwareProfile versionado e consistente entre consultas | VERIFIED | core-unit::SnapshotCodecTest, core-unit::PocoEngineTest, instrumented-api27, instrumented-api30, instrumented-api36 | `reports/tests/core-unit.txt` (unit), `reports/emulator/instrumented-api27.txt` (emulator), `reports/emulator/instrumented-api30.txt` (emulator), `reports/emulator/instrumented-api36.txt` (emulator), `reports/audit/revisao-2.md` (audit) | - |
| PE-002.2 | Informação que não pode ser consultada aparece como desconhecida, nunca com valor falso | VERIFIED | core-unit::AuditRegressionTest, core-unit::DeviceDetectorTest, android-unit::AndroidProvidersTest | `reports/tests/core-unit.txt` (unit), `reports/tests/android-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-002.3 | Cada recurso distingue informado pelo fabricante, detectado, testado, indisponível e desconhecido | VERIFIED | core-unit::FactTest, core-unit::CapabilityRegistryTest, core-unit::GpuAnalyzerTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-002.4 | Câmera e microfone nunca são abertos na identificação básica | VERIFIED | android-unit::AndroidProvidersTest, core-unit::PocoEngineTest, policy, instrumented-api27, instrumented-api30, instrumented-api36 | `reports/tests/android-unit.txt` (unit), `reports/tests/core-unit.txt` (unit), `reports/tests/policy.txt` (static), `reports/emulator/instrumented-api27.txt` (emulator), `reports/emulator/instrumented-api30.txt` (emulator), `reports/emulator/instrumented-api36.txt` (emulator), `reports/audit/revisao-2.md` (audit) | - |
| PE-003.1 | Os SoCs cadastrados são reconhecidos | VERIFIED | core-unit::SocDetectorTest, core-unit::RealCatalogTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-003.2 | SoC desconhecido recebe perfil conservador | VERIFIED | core-unit::SocDetectorTest, core-unit::RealCatalogTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-003.3 | Nenhuma capacidade é declarada apenas pela marca do SoC | VERIFIED | core-unit::SocDetectorTest, core-unit::NeuralProfileTest, core-unit::AdaptiveConfigurationTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-004.1 | Zero falhas por instrução inválida nos caminhos otimizados | VERIFIED | native-arm | `reports/native.json` (static), `reports/audit/revisao-2.md` (audit) | Execução em QEMU, não em ARM físico. |
| PE-004.2 | Fallback genérico funciona quando a instrução não existe | VERIFIED | native-arm, core-unit::RuntimeExecutorTest | `reports/native.json` (static), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-004.3 | Recursos detectados são consistentes com o que o sistema informa | VERIFIED | native-arm, core-unit::CpuAnalyzerTest | `reports/native.json` (static), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-004.4 | Testes executados em arquitetura ARM, com o ambiente usado declarado | VERIFIED | native-arm | `reports/native.json` (static), `reports/audit/revisao-2.md` (audit) | Execução em QEMU, não em ARM físico. |
| PE-005.1 | GPU detectada sem travar aparelhos incompatíveis | VERIFIED | core-unit::PocoEngineTest, native-arm, instrumented-api27, instrumented-api30, instrumented-api36 | `reports/tests/core-unit.txt` (unit), `reports/native.json` (static), `reports/emulator/instrumented-api27.txt` (emulator), `reports/emulator/instrumented-api30.txt` (emulator), `reports/emulator/instrumented-api36.txt` (emulator), `reports/audit/revisao-2.md` (audit) | Um defeito desconhecido do driver ainda pode encerrar o aplicativo uma vez; depois o marcador impede a repetição. A abertura normal não aciona drivers. |
| PE-005.2 | Todos os recursos gráficos são liberados, inclusive nos caminhos de erro | VERIFIED | native-arm, instrumented-api27, instrumented-api30, instrumented-api36 | `reports/native.json` (static), `reports/emulator/instrumented-api27.txt` (emulator), `reports/emulator/instrumented-api30.txt` (emulator), `reports/emulator/instrumented-api36.txt` (emulator), `reports/audit/revisao-2.md` (audit) | Após travamento do driver, 6 objetos ficam retidos uma única vez por processo. |
| PE-005.3 | Anunciado, disponível, inicialização OK, teste OK e falha de driver são estados distintos | VERIFIED | core-unit::GpuAnalyzerTest, android-unit::AndroidProvidersTest | `reports/tests/core-unit.txt` (unit), `reports/tests/android-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-006.1 | Classificação em disponível, indisponível, desconhecido e verificado | VERIFIED | core-unit::NeuralProfileTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-006.2 | Nenhum falso positivo: sem prova de execução não há estado verificado | VERIFIED | core-unit::NeuralProfileTest, android-unit::AndroidProvidersTest | `reports/tests/core-unit.txt` (unit), `reports/tests/android-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-006.3 | Hardware presente, interface acessível e execução comprovada são três fatos separados | VERIFIED | core-unit::NeuralProfileTest, native-arm | `reports/tests/core-unit.txt` (unit), `reports/native.json` (static), `reports/audit/revisao-2.md` (audit) | - |
| PE-007.1 | Perfis corretos para aparelhos de entrada, intermediários e avançados | VERIFIED | core-unit::MemoryAnalyzerTest, core-unit::AdaptiveConfigurationTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-007.2 | Situação de pouca memória é detectada e muda o perfil | VERIFIED | android-unit::AndroidProvidersTest, core-unit::MemoryAnalyzerTest, core-unit::AdaptiveConfigurationTest | `reports/tests/android-unit.txt` (unit), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-007.3 | RAM virtual não é contada como RAM física | VERIFIED | core-unit::MemoryAnalyzerTest, android-unit::AndroidProvidersTest | `reports/tests/core-unit.txt` (unit), `reports/tests/android-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-008.1 | Espaço insuficiente é detectado antes da escrita | VERIFIED | core-unit::StorageAnalyzerTest, android-unit::AndroidProvidersTest | `reports/tests/core-unit.txt` (unit), `reports/tests/android-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-008.2 | Falhas de escrita são evitadas ou tratadas sem deixar arquivo parcial | VERIFIED | android-unit::AndroidProvidersTest | `reports/tests/android-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-008.3 | Nenhuma permissão de armazenamento desnecessária é declarada | VERIFIED | policy | `reports/tests/policy.txt` (static), `reports/audit/revisao-2.md` (audit) | - |
| PE-009.1 | Nenhum acesso a API incompatível na versão mínima suportada | VERIFIED | android-unit::AndroidProvidersTest, instrumented-api27 | `reports/tests/android-unit.txt` (unit), `reports/emulator/instrumented-api27.txt` (emulator), `reports/audit/revisao-2.md` (audit) | - |
| PE-009.2 | Nenhum acesso a API incompatível ou removida nas versões atuais | VERIFIED | android-unit::AndroidProvidersTest, instrumented-api36, instrumented-api37 | `reports/tests/android-unit.txt` (unit), `reports/emulator/instrumented-api36.txt` (emulator), `reports/emulator/instrumented-api37.txt` (emulator), `reports/audit/revisao-2.md` (audit) | API 37 executada só em emulador. |
| PE-009.3 | minSdk definido por levantamento real dos aparelhos POCO, com a fonte registrada | VERIFIED | catalog, core-unit::AndroidAnalyzerTest | `reports/tests/catalog.txt` (static), `reports/tests/core-unit.txt` (unit), `docs/DEVICE_COMPATIBILITY.md` (document), `reports/audit/revisao-2.md` (audit) | API de lançamento do POCO C31 desconhecida. |
| PE-010.1 | Compatibilidade comprovada em aparelho HyperOS físico disponível | BLOCKED | core-unit::HyperOsAdapterTest | - | Exige aparelho HyperOS físico. Procedimento pronto: tools/homologation/physical.py. |
| PE-010.2 | Limitações do HyperOS documentadas | VERIFIED | core-unit::HyperOsAdapterTest | `reports/tests/core-unit.txt` (unit), `docs/OEM_LIMITATIONS.md` (document), `reports/audit/revisao-2.md` (audit) | - |
| PE-010.3 | Resultado UNKNOWN quando a versão não pode ser detectada | VERIFIED | core-unit::HyperOsAdapterTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-011.1 | Versões conhecidas da MIUI são identificadas | VERIFIED | core-unit::MiuiAdapterTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-011.2 | Comportamento seguro quando a versão da MIUI não é identificável | VERIFIED | core-unit::MiuiAdapterTest, core-unit::GenericFallbackTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-011.3 | MIUI e HyperOS implementam a interface comum OemAdapter | VERIFIED | core-unit::MiuiAdapterTest, core-unit::HyperOsAdapterTest, core-unit::GenericFallbackTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-012.1 | Nenhuma biblioteca nativa incompatível com as ABIs declaradas | VERIFIED | elf, core-unit::AbiAnalyzerTest | `reports/elf.txt` (static), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-012.2 | Bibliotecas compatíveis com páginas de memória de 4 KB e 16 KB | VERIFIED | elf, instrumented-api30, instrumented-api36 | `reports/elf.txt` (static), `reports/emulator/instrumented-api30.txt` (emulator), `reports/emulator/instrumented-api36.txt` (emulator), `reports/audit/revisao-2.md` (audit) | A biblioteca x86_64 carregou em emulador de 16 KB; da arm64, só o alinhamento do ELF foi conferido. |
| PE-012.3 | Impacto de tamanho medido para cada ABI | VERIFIED | elf | `reports/elf.txt` (static), `reports/audit/revisao-2.md` (audit) | - |
| PE-013.1 | Todos os componentes consultam o registro, sem detecção duplicada | VERIFIED | core-unit::AuditRegressionTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-013.2 | Atualização atômica sob concorrência | VERIFIED | core-unit::CapabilityRegistryTest, core-unit::PocoEngineTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-013.3 | Snapshots entregues aos consumidores são imutáveis | VERIFIED | core-unit::AuditRegressionTest, core-unit::CapabilityRegistryTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-013.4 | Esquema do registro é versionado | VERIFIED | core-unit::SchemaMigrationsTest, core-unit::CapabilityRegistryTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-014.1 | Cobertura integral dos modelos POCO encontrados nas fontes adotadas | VERIFIED | catalog, core-unit::RealCatalogTest | `reports/tests/catalog.txt` (static), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-014.2 | Divergências entre fontes registradas | VERIFIED | catalog | `reports/tests/catalog.txt` (static), `catalog/poco/discrepancies.json` (static), `reports/audit/revisao-2.md` (audit) | - |
| PE-014.3 | Nenhum modelo fictício: toda entrada tem fonte rastreável | VERIFIED | catalog, core-unit::RealCatalogTest | `reports/tests/catalog.txt` (static), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-014.4 | A base pode ser atualizada de forma independente do código | VERIFIED | core-unit::SignedCatalogUpdateTest, core-unit::PocoEngineTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-015.1 | Resultados reproduzíveis, com variação registrada | TESTED | core-unit::BoundedBenchmarkTest, sample-api36 | - | Repetições em emulador; variação alta, sobretudo no P95. |
| PE-015.2 | Medições reais obtidas em aparelho POCO físico | BLOCKED | core-unit::BoundedBenchmarkTest | - | Exige medição em POCO físico. Procedimento pronto: tools/homologation/physical.py. |
| PE-015.3 | Medição em desktop ou emulador é rotulada e nunca apresentada como desempenho em POCO | VERIFIED | core-unit::BoundedBenchmarkTest, android-unit::AndroidProvidersTest | `reports/tests/core-unit.txt` (unit), `reports/tests/android-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-016.1 | Configuração consistente em todos os cenários testados | VERIFIED | core-unit::AdaptiveConfigurationTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-016.2 | Aparelhos desconhecidos e de entrada recebem configuração segura | VERIFIED | core-unit::AdaptiveConfigurationTest, core-unit::FutureDeviceTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-016.3 | Histerese impede oscilação entre configurações | VERIFIED | core-unit::AdaptiveConfigurationTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-016.4 | Cada decisão informa o motivo | VERIFIED | core-unit::AdaptiveConfigurationTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-017.1 | Nenhuma política permite execução ilimitada de threads, memória ou tempo | VERIFIED | core-unit::ResourcePolicyTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-017.2 | Nenhuma política permite execução incompatível com as capacidades do aparelho | VERIFIED | core-unit::ResourcePolicyTest, core-unit::RuntimeSelectorTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-017.3 | Combinações extremas de entrada continuam dentro dos limites | VERIFIED | core-unit::ResourcePolicyTest, core-unit::SystemStateTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-018.1 | Mesma entrada produz sempre a mesma escolha | VERIFIED | core-unit::RuntimeSelectorTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-018.2 | Somente backend compatível é escolhido | VERIFIED | core-unit::RuntimeSelectorTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-018.3 | Falha do backend leva ao fallback correto | VERIFIED | core-unit::RuntimeExecutorTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-019.1 | Testes de injeção de falhas passam sem travamento | VERIFIED | core-unit::PocoEngineTest, core-unit::SafeFallbackTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-019.2 | Nenhum estado inconsistente permanece depois da falha | VERIFIED | core-unit::PocoEngineTest, core-unit::AuditRegressionTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-019.3 | A cadeia de fallback sempre termina em uma opção segura | VERIFIED | core-unit::AuditRegressionTest, core-unit::SafeFallbackTest, core-unit::RuntimeExecutorTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-020.1 | Nenhum monitoramento contínuo em repouso | VERIFIED | android-unit::AndroidProvidersTest, instrumented-api27, instrumented-api30, instrumented-api36 | `reports/tests/android-unit.txt` (unit), `reports/emulator/instrumented-api27.txt` (emulator), `reports/emulator/instrumented-api30.txt` (emulator), `reports/emulator/instrumented-api36.txt` (emulator), `reports/audit/revisao-2.md` (audit) | - |
| PE-020.2 | Sobrecarga mínima de CPU e bateria medida em aparelho físico | BLOCKED | android-unit::AndroidProvidersTest | - | Exige medição de CPU e bateria em aparelho físico. Procedimento pronto: tools/homologation/physical.py. |
| PE-020.3 | Todos os observadores são encerrados quando não há consumidor | VERIFIED | android-unit::AndroidProvidersTest, instrumented-api27, instrumented-api30, instrumented-api36 | `reports/tests/android-unit.txt` (unit), `reports/emulator/instrumented-api27.txt` (emulator), `reports/emulator/instrumented-api30.txt` (emulator), `reports/emulator/instrumented-api36.txt` (emulator), `reports/audit/revisao-2.md` (audit) | - |
| PE-021.1 | Inicialização completa sem permissões sensíveis | VERIFIED | policy, instrumented-api27, instrumented-api30, instrumented-api36 | `reports/tests/policy.txt` (static), `reports/emulator/instrumented-api27.txt` (emulator), `reports/emulator/instrumented-api30.txt` (emulator), `reports/emulator/instrumented-api36.txt` (emulator), `reports/audit/revisao-2.md` (audit) | - |
| PE-021.2 | Comportamento seguro quando o usuário nega uma permissão | VERIFIED | android-unit::AndroidProvidersTest, core-unit::PermissionTest | `reports/tests/android-unit.txt` (unit), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-021.3 | Estado das permissões informado sem abrir solicitação ao usuário | VERIFIED | android-unit::AndroidProvidersTest | `reports/tests/android-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-022.1 | Cada provedor pode ser substituído sem mudar os consumidores | VERIFIED | core-unit::ProviderContractTest, core-unit::PocoEngineTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-022.2 | Cada provedor é testável de forma isolada | VERIFIED | android-unit::AndroidProvidersTest, core-unit::PocoEngineTest | `reports/tests/android-unit.txt` (unit), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-022.3 | Cada provedor pode ser integrado de forma independente | VERIFIED | core-unit::ProviderContractTest, core-unit::PocoEngineTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-023.1 | Toda falha prevista tem código de diagnóstico identificável | VERIFIED | core-unit::AuditRegressionTest, core-unit::DiagnosticEngineTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-023.2 | Cada diagnóstico indica uma ação | VERIFIED | core-unit::DiagnosticEngineTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-023.3 | O diagnóstico não expõe dados pessoais | VERIFIED | core-unit::DiagnosticEngineTest, core-unit::PocoEngineTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | Caminhos de cartão SD (/storage/XXXX-XXXX/) não são mascarados. |
| PE-024.1 | Modelo não cadastrado segue fluxo seguro | VERIFIED | core-unit::FutureDeviceTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-024.2 | Modelo não cadastrado nunca é marcado como homologado | VERIFIED | core-unit::FutureDeviceTest, core-unit::RealCatalogTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-024.3 | Atualização do catálogo só é aceita com assinatura válida | VERIFIED | core-unit::SignedCatalogUpdateTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-024.4 | Atualização do catálogo não executa código | VERIFIED | core-unit::SignedCatalogUpdateTest, core-unit::CatalogTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-025.1 | Todos os requisitos obrigatórios têm evidência rastreável | BLOCKED | orchestration | - | Só se cumpre quando os 6 critérios físicos tiverem evidência. |
| PE-025.2 | Inconsistências entre componentes são detectadas | VERIFIED | core-unit::ValidationEngineTest | `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PE-025.3 | A validação falha quando falta evidência | VERIFIED | orchestration, core-unit::ValidationEngineTest | `reports/tests/orchestration.txt` (static), `reports/tests/core-unit.txt` (unit), `reports/audit/revisao-2.md` (audit) | - |
| PG-001 | Perfil básico concluído em até 1 s em aparelho POCO físico | BLOCKED | core-unit::PocoEngineTest | - | Exige tempo medido em POCO físico. Procedimento pronto: tools/homologation/physical.py. |
| PG-002 | Consulta em cache com P95 de até 50 ms em aparelho POCO físico | BLOCKED | core-unit::PocoEngineTest | - | Exige P95 medido em POCO físico. Procedimento pronto: tools/homologation/physical.py. |
| PG-003 | SBOM gerado e conferido | VERIFIED | supply-chain | `reports/vulnerabilities.json` (static), `reports/sbom.cdx.json` (static), `reports/audit/revisao-2.md` (audit) | - |
| PG-004 | Licenças das dependências conferidas | VERIFIED | supply-chain | `reports/vulnerabilities.json` (static), `reports/sbom.cdx.json` (static), `THIRD_PARTY_LICENSES.md` (document), `reports/audit/revisao-2.md` (audit) | - |
| PG-005 | Verificação de vulnerabilidades das dependências executada | VERIFIED | supply-chain | `reports/vulnerabilities.json` (static), `reports/audit/revisao-2.md` (audit) | cpu_features fica fora da base Maven consultada; 8 avisos em ferramentas de desenvolvimento, nenhum no que é distribuído. |
| PG-006 | Build reproduzível: duas compilações limpas geram o mesmo artefato | VERIFIED | reproducible-build | `reports/reproducible.txt` (static), `reports/audit/revisao-2.md` (audit) | - |
| PG-007 | Revisão independente do pilar aprovada | NOT_STARTED | - | - | - |
| PG-008 | Os 15 documentos obrigatórios estão completos | VERIFIED | - | - | - |
| PG-009 | Homologação física no POCO X8 Pro | BLOCKED | homologation | - | Exige o POCO X8 Pro. Procedimento pronto: tools/homologation/physical.py. |
