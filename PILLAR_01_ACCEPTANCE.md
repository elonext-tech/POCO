# Aceite do pilar 01: POCO Engine

> Gerado por `tools/report/acceptance.py` a partir do registro. Não edite à mão.

**Situação: não aprovado.** Faltam 94 itens; o pilar 02 continua bloqueado.

- Implementação: 0.0% (0 de 93 critérios obrigatórios)
- Homologação: 0.0% (0 de 93)

## O que falta

- [requisito] PE-001.1 NOT_STARTED: Todos os modelos do catálogo são identificados corretamente pelos campos do Build
- [requisito] PE-001.2 NOT_STARTED: Nenhuma identificação é inventada: sem prova suficiente o resultado é desconhecido
- [requisito] PE-001.3 NOT_STARTED: Modelo não cadastrado é tratado sem travamento
- [requisito] PE-001.4 NOT_STARTED: Funciona integralmente offline
- [requisito] PE-001.5 NOT_STARTED: Nomes comerciais parecidos, variantes regionais e aparelhos rebatizados são distinguidos; ROM modificada é sinalizada sem presumir autenticidade
- [requisito] PE-001.6 NOT_STARTED: IMEI, número de série, MAC e identificadores pessoais nunca são coletados
- [requisito] PE-002.1 NOT_STARTED: HardwareProfile versionado e consistente entre consultas
- [requisito] PE-002.2 NOT_STARTED: Informação que não pode ser consultada aparece como desconhecida, nunca com valor falso
- [requisito] PE-002.3 NOT_STARTED: Cada recurso distingue informado pelo fabricante, detectado, testado, indisponível e desconhecido
- [requisito] PE-002.4 NOT_STARTED: Câmera e microfone nunca são abertos na identificação básica
- [requisito] PE-003.1 NOT_STARTED: Os SoCs cadastrados são reconhecidos
- [requisito] PE-003.2 NOT_STARTED: SoC desconhecido recebe perfil conservador
- [requisito] PE-003.3 NOT_STARTED: Nenhuma capacidade é declarada apenas pela marca do SoC
- [requisito] PE-004.1 NOT_STARTED: Zero falhas por instrução inválida nos caminhos otimizados
- [requisito] PE-004.2 NOT_STARTED: Fallback genérico funciona quando a instrução não existe
- [requisito] PE-004.3 NOT_STARTED: Recursos detectados são consistentes com o que o sistema informa
- [requisito] PE-004.4 NOT_STARTED: Testes executados em arquitetura ARM, com o ambiente usado declarado
- [requisito] PE-005.1 NOT_STARTED: GPU detectada sem travar aparelhos incompatíveis
- [requisito] PE-005.2 NOT_STARTED: Todos os recursos gráficos são liberados, inclusive nos caminhos de erro
- [requisito] PE-005.3 NOT_STARTED: Anunciado, disponível, inicialização OK, teste OK e falha de driver são estados distintos
- [requisito] PE-006.1 NOT_STARTED: Classificação em disponível, indisponível, desconhecido e verificado
- [requisito] PE-006.2 NOT_STARTED: Nenhum falso positivo: sem prova de execução não há estado verificado
- [requisito] PE-006.3 NOT_STARTED: Hardware presente, interface acessível e execução comprovada são três fatos separados
- [requisito] PE-007.1 NOT_STARTED: Perfis corretos para aparelhos de entrada, intermediários e avançados
- [requisito] PE-007.2 NOT_STARTED: Situação de pouca memória é detectada e muda o perfil
- [requisito] PE-007.3 NOT_STARTED: RAM virtual não é contada como RAM física
- [requisito] PE-008.1 NOT_STARTED: Espaço insuficiente é detectado antes da escrita
- [requisito] PE-008.2 NOT_STARTED: Falhas de escrita são evitadas ou tratadas sem deixar arquivo parcial
- [requisito] PE-008.3 NOT_STARTED: Nenhuma permissão de armazenamento desnecessária é declarada
- [requisito] PE-009.1 NOT_STARTED: Nenhum acesso a API incompatível na versão mínima suportada
- [requisito] PE-009.2 NOT_STARTED: Nenhum acesso a API incompatível ou removida nas versões atuais
- [requisito] PE-009.3 NOT_STARTED: minSdk definido por levantamento real dos aparelhos POCO, com a fonte registrada
- [requisito] PE-010.1 NOT_STARTED: Compatibilidade comprovada em aparelho HyperOS físico disponível
- [requisito] PE-010.2 NOT_STARTED: Limitações do HyperOS documentadas
- [requisito] PE-010.3 NOT_STARTED: Resultado UNKNOWN quando a versão não pode ser detectada
- [requisito] PE-011.1 NOT_STARTED: Versões conhecidas da MIUI são identificadas
- [requisito] PE-011.2 NOT_STARTED: Comportamento seguro quando a versão da MIUI não é identificável
- [requisito] PE-011.3 NOT_STARTED: MIUI e HyperOS implementam a interface comum OemAdapter
- [requisito] PE-012.1 NOT_STARTED: Nenhuma biblioteca nativa incompatível com as ABIs declaradas
- [requisito] PE-012.2 NOT_STARTED: Bibliotecas compatíveis com páginas de memória de 4 KB e 16 KB
- [requisito] PE-012.3 NOT_STARTED: Impacto de tamanho medido para cada ABI
- [requisito] PE-013.1 NOT_STARTED: Todos os componentes consultam o registro, sem detecção duplicada
- [requisito] PE-013.2 NOT_STARTED: Atualização atômica sob concorrência
- [requisito] PE-013.3 NOT_STARTED: Snapshots entregues aos consumidores são imutáveis
- [requisito] PE-013.4 NOT_STARTED: Esquema do registro é versionado
- [requisito] PE-014.1 NOT_STARTED: Cobertura integral dos modelos POCO encontrados nas fontes adotadas
- [requisito] PE-014.2 NOT_STARTED: Divergências entre fontes registradas
- [requisito] PE-014.3 NOT_STARTED: Nenhum modelo fictício: toda entrada tem fonte rastreável
- [requisito] PE-014.4 NOT_STARTED: A base pode ser atualizada de forma independente do código
- [requisito] PE-015.1 NOT_STARTED: Resultados reproduzíveis, com variação registrada
- [requisito] PE-015.2 NOT_STARTED: Medições reais obtidas em aparelho POCO físico
- [requisito] PE-015.3 NOT_STARTED: Medição em desktop ou emulador é rotulada e nunca apresentada como desempenho em POCO
- [requisito] PE-016.1 NOT_STARTED: Configuração consistente em todos os cenários testados
- [requisito] PE-016.2 NOT_STARTED: Aparelhos desconhecidos e de entrada recebem configuração segura
- [requisito] PE-016.3 NOT_STARTED: Histerese impede oscilação entre configurações
- [requisito] PE-016.4 NOT_STARTED: Cada decisão informa o motivo
- [requisito] PE-017.1 NOT_STARTED: Nenhuma política permite execução ilimitada de threads, memória ou tempo
- [requisito] PE-017.2 NOT_STARTED: Nenhuma política permite execução incompatível com as capacidades do aparelho
- [requisito] PE-017.3 NOT_STARTED: Combinações extremas de entrada continuam dentro dos limites
- [requisito] PE-018.1 NOT_STARTED: Mesma entrada produz sempre a mesma escolha
- [requisito] PE-018.2 NOT_STARTED: Somente backend compatível é escolhido
- [requisito] PE-018.3 NOT_STARTED: Falha do backend leva ao fallback correto
- [requisito] PE-019.1 NOT_STARTED: Testes de injeção de falhas passam sem travamento
- [requisito] PE-019.2 NOT_STARTED: Nenhum estado inconsistente permanece depois da falha
- [requisito] PE-019.3 NOT_STARTED: A cadeia de fallback sempre termina em uma opção segura
- [requisito] PE-020.1 NOT_STARTED: Nenhum monitoramento contínuo em repouso
- [requisito] PE-020.2 NOT_STARTED: Sobrecarga mínima de CPU e bateria medida em aparelho físico
- [requisito] PE-020.3 NOT_STARTED: Todos os observadores são encerrados quando não há consumidor
- [requisito] PE-021.1 NOT_STARTED: Inicialização completa sem permissões sensíveis
- [requisito] PE-021.2 NOT_STARTED: Comportamento seguro quando o usuário nega uma permissão
- [requisito] PE-021.3 NOT_STARTED: Estado das permissões informado sem abrir solicitação ao usuário
- [requisito] PE-022.1 NOT_STARTED: Cada provedor pode ser substituído sem mudar os consumidores
- [requisito] PE-022.2 NOT_STARTED: Cada provedor é testável de forma isolada
- [requisito] PE-022.3 NOT_STARTED: Cada provedor pode ser integrado de forma independente
- [requisito] PE-023.1 NOT_STARTED: Toda falha prevista tem código de diagnóstico identificável
- [requisito] PE-023.2 NOT_STARTED: Cada diagnóstico indica uma ação
- [requisito] PE-023.3 NOT_STARTED: O diagnóstico não expõe dados pessoais
- [requisito] PE-024.1 NOT_STARTED: Modelo não cadastrado segue fluxo seguro
- [requisito] PE-024.2 NOT_STARTED: Modelo não cadastrado nunca é marcado como homologado
- [requisito] PE-024.3 NOT_STARTED: Atualização do catálogo só é aceita com assinatura válida
- [requisito] PE-024.4 NOT_STARTED: Atualização do catálogo não executa código
- [requisito] PE-025.1 NOT_STARTED: Todos os requisitos obrigatórios têm evidência rastreável
- [requisito] PE-025.2 NOT_STARTED: Inconsistências entre componentes são detectadas
- [requisito] PE-025.3 NOT_STARTED: A validação falha quando falta evidência
- [requisito] PG-001 NOT_STARTED: Perfil básico concluído em até 1 s em aparelho POCO físico
- [requisito] PG-002 NOT_STARTED: Consulta em cache com P95 de até 50 ms em aparelho POCO físico
- [requisito] PG-003 NOT_STARTED: SBOM gerado e conferido
- [requisito] PG-004 NOT_STARTED: Licenças das dependências conferidas
- [requisito] PG-005 NOT_STARTED: Verificação de vulnerabilidades das dependências executada
- [requisito] PG-006 NOT_STARTED: Build reproduzível: duas compilações limpas geram o mesmo artefato
- [requisito] PG-009 NOT_STARTED: Homologação física no POCO X8 Pro
- [auditoria] auditoria independente do pilar não registrada
- [documentação] documentos obrigatórios declarados: 0 de 15
- [proprietário] aprovação do proprietário não registrada

## Componentes

| ID | Componente | Critérios | Verificados | Bloqueados |
|---|---|---|---|---|
| PE-001 | Device Detector | 6 | 0 | - |
| PE-002 | Hardware Profiler | 4 | 0 | - |
| PE-003 | SoC Detector | 3 | 0 | - |
| PE-004 | CPU Profiler | 4 | 0 | - |
| PE-005 | GPU Detector | 3 | 0 | - |
| PE-006 | NPU Detector | 3 | 0 | - |
| PE-007 | RAM Profiler | 3 | 0 | - |
| PE-008 | Storage Profiler | 3 | 0 | - |
| PE-009 | Android Detector | 3 | 0 | - |
| PE-010 | HyperOS Adapter | 3 | 0 | - |
| PE-011 | MIUI Adapter | 3 | 0 | - |
| PE-012 | ABI Manager | 3 | 0 | - |
| PE-013 | Capability Registry | 4 | 0 | - |
| PE-014 | Compatibility Database | 4 | 0 | - |
| PE-015 | Performance Profiler | 3 | 0 | - |
| PE-016 | Adaptive Configuration | 4 | 0 | - |
| PE-017 | Resource Policy Engine | 3 | 0 | - |
| PE-018 | Runtime Selector | 3 | 0 | - |
| PE-019 | Safe Fallback | 3 | 0 | - |
| PE-020 | System Monitor | 3 | 0 | - |
| PE-021 | Permission Detector | 3 | 0 | - |
| PE-022 | Hardware Abstraction | 3 | 0 | - |
| PE-023 | Diagnostic Engine | 3 | 0 | - |
| PE-024 | Future Device Support | 4 | 0 | - |
| PE-025 | Validation Engine | 3 | 0 | - |

## Critérios

| ID | Critério | Estado | Testes | Evidência | Limitação |
|---|---|---|---|---|---|
| PE-001.1 | Todos os modelos do catálogo são identificados corretamente pelos campos do Build | NOT_STARTED | - | - | - |
| PE-001.2 | Nenhuma identificação é inventada: sem prova suficiente o resultado é desconhecido | NOT_STARTED | - | - | - |
| PE-001.3 | Modelo não cadastrado é tratado sem travamento | NOT_STARTED | - | - | - |
| PE-001.4 | Funciona integralmente offline | NOT_STARTED | - | - | - |
| PE-001.5 | Nomes comerciais parecidos, variantes regionais e aparelhos rebatizados são distinguidos; ROM modificada é sinalizada sem presumir autenticidade | NOT_STARTED | - | - | - |
| PE-001.6 | IMEI, número de série, MAC e identificadores pessoais nunca são coletados | NOT_STARTED | - | - | - |
| PE-002.1 | HardwareProfile versionado e consistente entre consultas | NOT_STARTED | - | - | - |
| PE-002.2 | Informação que não pode ser consultada aparece como desconhecida, nunca com valor falso | NOT_STARTED | - | - | - |
| PE-002.3 | Cada recurso distingue informado pelo fabricante, detectado, testado, indisponível e desconhecido | NOT_STARTED | - | - | - |
| PE-002.4 | Câmera e microfone nunca são abertos na identificação básica | NOT_STARTED | - | - | - |
| PE-003.1 | Os SoCs cadastrados são reconhecidos | NOT_STARTED | - | - | - |
| PE-003.2 | SoC desconhecido recebe perfil conservador | NOT_STARTED | - | - | - |
| PE-003.3 | Nenhuma capacidade é declarada apenas pela marca do SoC | NOT_STARTED | - | - | - |
| PE-004.1 | Zero falhas por instrução inválida nos caminhos otimizados | NOT_STARTED | - | - | - |
| PE-004.2 | Fallback genérico funciona quando a instrução não existe | NOT_STARTED | - | - | - |
| PE-004.3 | Recursos detectados são consistentes com o que o sistema informa | NOT_STARTED | - | - | - |
| PE-004.4 | Testes executados em arquitetura ARM, com o ambiente usado declarado | NOT_STARTED | - | - | - |
| PE-005.1 | GPU detectada sem travar aparelhos incompatíveis | NOT_STARTED | - | - | - |
| PE-005.2 | Todos os recursos gráficos são liberados, inclusive nos caminhos de erro | NOT_STARTED | - | - | - |
| PE-005.3 | Anunciado, disponível, inicialização OK, teste OK e falha de driver são estados distintos | NOT_STARTED | - | - | - |
| PE-006.1 | Classificação em disponível, indisponível, desconhecido e verificado | NOT_STARTED | - | - | - |
| PE-006.2 | Nenhum falso positivo: sem prova de execução não há estado verificado | NOT_STARTED | - | - | - |
| PE-006.3 | Hardware presente, interface acessível e execução comprovada são três fatos separados | NOT_STARTED | - | - | - |
| PE-007.1 | Perfis corretos para aparelhos de entrada, intermediários e avançados | NOT_STARTED | - | - | - |
| PE-007.2 | Situação de pouca memória é detectada e muda o perfil | NOT_STARTED | - | - | - |
| PE-007.3 | RAM virtual não é contada como RAM física | NOT_STARTED | - | - | - |
| PE-008.1 | Espaço insuficiente é detectado antes da escrita | NOT_STARTED | - | - | - |
| PE-008.2 | Falhas de escrita são evitadas ou tratadas sem deixar arquivo parcial | NOT_STARTED | - | - | - |
| PE-008.3 | Nenhuma permissão de armazenamento desnecessária é declarada | NOT_STARTED | - | - | - |
| PE-009.1 | Nenhum acesso a API incompatível na versão mínima suportada | NOT_STARTED | - | - | - |
| PE-009.2 | Nenhum acesso a API incompatível ou removida nas versões atuais | NOT_STARTED | - | - | - |
| PE-009.3 | minSdk definido por levantamento real dos aparelhos POCO, com a fonte registrada | NOT_STARTED | - | - | - |
| PE-010.1 | Compatibilidade comprovada em aparelho HyperOS físico disponível | NOT_STARTED | - | - | - |
| PE-010.2 | Limitações do HyperOS documentadas | NOT_STARTED | - | - | - |
| PE-010.3 | Resultado UNKNOWN quando a versão não pode ser detectada | NOT_STARTED | - | - | - |
| PE-011.1 | Versões conhecidas da MIUI são identificadas | NOT_STARTED | - | - | - |
| PE-011.2 | Comportamento seguro quando a versão da MIUI não é identificável | NOT_STARTED | - | - | - |
| PE-011.3 | MIUI e HyperOS implementam a interface comum OemAdapter | NOT_STARTED | - | - | - |
| PE-012.1 | Nenhuma biblioteca nativa incompatível com as ABIs declaradas | NOT_STARTED | - | - | - |
| PE-012.2 | Bibliotecas compatíveis com páginas de memória de 4 KB e 16 KB | NOT_STARTED | - | - | - |
| PE-012.3 | Impacto de tamanho medido para cada ABI | NOT_STARTED | - | - | - |
| PE-013.1 | Todos os componentes consultam o registro, sem detecção duplicada | NOT_STARTED | - | - | - |
| PE-013.2 | Atualização atômica sob concorrência | NOT_STARTED | - | - | - |
| PE-013.3 | Snapshots entregues aos consumidores são imutáveis | NOT_STARTED | - | - | - |
| PE-013.4 | Esquema do registro é versionado | NOT_STARTED | - | - | - |
| PE-014.1 | Cobertura integral dos modelos POCO encontrados nas fontes adotadas | NOT_STARTED | - | - | - |
| PE-014.2 | Divergências entre fontes registradas | NOT_STARTED | - | - | - |
| PE-014.3 | Nenhum modelo fictício: toda entrada tem fonte rastreável | NOT_STARTED | - | - | - |
| PE-014.4 | A base pode ser atualizada de forma independente do código | NOT_STARTED | - | - | - |
| PE-015.1 | Resultados reproduzíveis, com variação registrada | NOT_STARTED | - | - | - |
| PE-015.2 | Medições reais obtidas em aparelho POCO físico | NOT_STARTED | - | - | - |
| PE-015.3 | Medição em desktop ou emulador é rotulada e nunca apresentada como desempenho em POCO | NOT_STARTED | - | - | - |
| PE-016.1 | Configuração consistente em todos os cenários testados | NOT_STARTED | - | - | - |
| PE-016.2 | Aparelhos desconhecidos e de entrada recebem configuração segura | NOT_STARTED | - | - | - |
| PE-016.3 | Histerese impede oscilação entre configurações | NOT_STARTED | - | - | - |
| PE-016.4 | Cada decisão informa o motivo | NOT_STARTED | - | - | - |
| PE-017.1 | Nenhuma política permite execução ilimitada de threads, memória ou tempo | NOT_STARTED | - | - | - |
| PE-017.2 | Nenhuma política permite execução incompatível com as capacidades do aparelho | NOT_STARTED | - | - | - |
| PE-017.3 | Combinações extremas de entrada continuam dentro dos limites | NOT_STARTED | - | - | - |
| PE-018.1 | Mesma entrada produz sempre a mesma escolha | NOT_STARTED | - | - | - |
| PE-018.2 | Somente backend compatível é escolhido | NOT_STARTED | - | - | - |
| PE-018.3 | Falha do backend leva ao fallback correto | NOT_STARTED | - | - | - |
| PE-019.1 | Testes de injeção de falhas passam sem travamento | NOT_STARTED | - | - | - |
| PE-019.2 | Nenhum estado inconsistente permanece depois da falha | NOT_STARTED | - | - | - |
| PE-019.3 | A cadeia de fallback sempre termina em uma opção segura | NOT_STARTED | - | - | - |
| PE-020.1 | Nenhum monitoramento contínuo em repouso | NOT_STARTED | - | - | - |
| PE-020.2 | Sobrecarga mínima de CPU e bateria medida em aparelho físico | NOT_STARTED | - | - | - |
| PE-020.3 | Todos os observadores são encerrados quando não há consumidor | NOT_STARTED | - | - | - |
| PE-021.1 | Inicialização completa sem permissões sensíveis | NOT_STARTED | - | - | - |
| PE-021.2 | Comportamento seguro quando o usuário nega uma permissão | NOT_STARTED | - | - | - |
| PE-021.3 | Estado das permissões informado sem abrir solicitação ao usuário | NOT_STARTED | - | - | - |
| PE-022.1 | Cada provedor pode ser substituído sem mudar os consumidores | NOT_STARTED | - | - | - |
| PE-022.2 | Cada provedor é testável de forma isolada | NOT_STARTED | - | - | - |
| PE-022.3 | Cada provedor pode ser integrado de forma independente | NOT_STARTED | - | - | - |
| PE-023.1 | Toda falha prevista tem código de diagnóstico identificável | NOT_STARTED | - | - | - |
| PE-023.2 | Cada diagnóstico indica uma ação | NOT_STARTED | - | - | - |
| PE-023.3 | O diagnóstico não expõe dados pessoais | NOT_STARTED | - | - | - |
| PE-024.1 | Modelo não cadastrado segue fluxo seguro | NOT_STARTED | - | - | - |
| PE-024.2 | Modelo não cadastrado nunca é marcado como homologado | NOT_STARTED | - | - | - |
| PE-024.3 | Atualização do catálogo só é aceita com assinatura válida | NOT_STARTED | - | - | - |
| PE-024.4 | Atualização do catálogo não executa código | NOT_STARTED | - | - | - |
| PE-025.1 | Todos os requisitos obrigatórios têm evidência rastreável | NOT_STARTED | - | - | - |
| PE-025.2 | Inconsistências entre componentes são detectadas | NOT_STARTED | - | - | - |
| PE-025.3 | A validação falha quando falta evidência | NOT_STARTED | - | - | - |
| PG-001 | Perfil básico concluído em até 1 s em aparelho POCO físico | NOT_STARTED | - | - | - |
| PG-002 | Consulta em cache com P95 de até 50 ms em aparelho POCO físico | NOT_STARTED | - | - | - |
| PG-003 | SBOM gerado e conferido | NOT_STARTED | - | - | - |
| PG-004 | Licenças das dependências conferidas | NOT_STARTED | - | - | - |
| PG-005 | Verificação de vulnerabilidades das dependências executada | NOT_STARTED | - | - | - |
| PG-006 | Build reproduzível: duas compilações limpas geram o mesmo artefato | NOT_STARTED | - | - | - |
| PG-007 | Revisão independente do pilar aprovada | NOT_STARTED | - | - | - |
| PG-008 | Os 15 documentos obrigatórios estão completos | NOT_STARTED | - | - | - |
| PG-009 | Homologação física no POCO X8 Pro | NOT_STARTED | - | - | - |
