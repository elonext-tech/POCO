# Matriz dos componentes

Gerada por `python3 tools/report/matrix.py` a partir do registro. Não edite à mão.

Implementação e homologação são contagens separadas. Um critério que exige aparelho físico só conta com evidência do aparelho.

| Componente | Responsável | Depende de | Implementação | Homologação | Estado |
|---|---|---|---|---|---|
| IR-001 Instant Core | poco-master | 002, 014, 016, 017, 018, 021, 022, 023 | 4/4 | 4/4 | Validado |
| IR-002 Fast Intent Engine | software-engineer | 003, 006 | 3/4 | 3/4 | Bloqueado |
| IR-003 Language Normalizer | software-engineer | nenhum | 3/3 | 3/3 | Validado |
| IR-004 Alias Dictionary | software-engineer | 003 | 3/3 | 3/3 | Validado |
| IR-005 Fuzzy Matcher | software-engineer | 003 | 2/2 | 2/2 | Validado |
| IR-006 Command Registry | software-engineer | nenhum | 3/3 | 3/3 | Validado |
| IR-007 App Resolver | mobile-engineer | 004, 005 | 3/3 | 3/3 | Validado |
| IR-008 App Launcher | mobile-engineer | 007 | 3/4 | 3/4 | Bloqueado |
| IR-009 Device Action Engine | mobile-engineer | nenhum | 3/4 | 3/4 | Bloqueado |
| IR-010 Audio Control | mobile-engineer | nenhum | 4/4 | 4/4 | Validado |
| IR-011 Media Control | mobile-engineer | nenhum | 2/3 | 2/3 | Bloqueado |
| IR-012 Quick Utilities | poco-master | 014 | 3/3 | 3/3 | Validado |
| IR-013 Deep Link Engine | mobile-engineer | nenhum | 2/2 | 2/2 | Validado |
| IR-014 Parameter Extractor | software-engineer | 003 | 2/2 | 2/2 | Validado |
| IR-015 Context Resolver | poco-master | 001 | 3/3 | 3/3 | Validado |
| IR-016 Confidence Engine | poco-master | 002 | 2/2 | 2/2 | Validado |
| IR-017 Security Gate | poco-master | 006 | 4/4 | 4/4 | Validado |
| IR-018 Priority Scheduler | poco-master | nenhum | 3/3 | 3/3 | Validado |
| IR-019 Instant Cache | poco-master | 007 | 3/3 | 3/3 | Validado |
| IR-020 Startup Optimizer | poco-master | 006 | 3/3 | 3/3 | Validado |
| IR-021 Duplicate Prevention | poco-master | nenhum | 3/3 | 3/3 | Validado |
| IR-022 Response Engine | poco-master | nenhum | 4/4 | 4/4 | Validado |
| IR-023 Intelligent Fallback | poco-master | 002 | 2/2 | 2/2 | Validado |
| IR-024 Latency Benchmark | udp-testing | 001 | 2/4 | 2/4 | Bloqueado |
| IR-025 Instant Diagnostics | poco-master | 001 | 3/4 | 3/4 | Bloqueado |
| PG Portões do pilar |  | nenhum | 8/11 | 8/11 | Bloqueado |

## IR-001 Instant Core

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-001.1 Uma única interface pública recebe texto ou transcrição e devolve resultado com estado, tempo por etapa e erro tipado | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/InstantResult.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/InstantResponseFactory.kt` | `instant-core-unit::InstantEngineTest`<br>`instant-core-unit::AuditTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-001.2 O fluxo completo, do texto recebido à ação despachada, é validado por teste de integração | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/InstantResult.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/InstantResponseFactory.kt` | `instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-001.3 Nenhuma falha prevista escapa como exceção, e só o cancelamento de quem chamou é repassado | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/InstantResult.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/InstantResponseFactory.kt` | `instant-core-unit::InstantEngineTest`<br>`instant-core-unit::AuditTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-001.4 O pilar 03 usa os contratos do POCO Engine sem alterar o código dos pilares 01 e 02 | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/InstantResult.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/InstantResponseFactory.kt` | `instant-regression-core`<br>`instant-regression-engine`<br>`instant-regression-neural` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-002 Fast Intent Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-002.1 Os 23 comandos obrigatórios são todos interpretados corretamente | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/intent/FastIntentEngine.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseGraph.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseMatcher.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/ConceptReader.kt` | `instant-core-unit::FastIntentEngineTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-002.2 O mesmo texto sempre produz a mesma interpretação, sem modelo de linguagem, rede ou acaso | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/intent/FastIntentEngine.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseGraph.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseMatcher.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/ConceptReader.kt` | `instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-002.3 Entrada vazia, enorme ou hostil termina rápido e não executa nada | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/intent/FastIntentEngine.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseGraph.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseMatcher.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/ConceptReader.kt` | `instant-core-unit::FastIntentEngineTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-002.4 O conjunto independente de variações e transcrições atinge no mínimo 98% de acerto | Bloqueado | `instant-core/src/main/kotlin/com/elonext/poco/instant/intent/FastIntentEngine.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/FrameReader.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseGraph.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseMatcher.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/ConceptReader.kt` | nenhum | `reports/instant/evaluation/conjunto-5-primeira-medicao.txt`<br>`reports/instant/evaluation/conjunto-6-primeira-medicao.txt`<br>`reports/instant/evaluation/conjunto-7-primeira-medicao.txt`<br>`reports/instant/evaluation/conjunto-8-primeira-medicao.txt`<br>`reports/instant/evaluation/conjunto-9-primeira-medicao.txt` |

## IR-003 Language Normalizer

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-003.1 Acentos, caixa, pontuação, espaços e abreviações são normalizados sem perder o trecho original | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/language/LanguageNormalizer.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/language/SpokenNumbers.kt` | `instant-core-unit::LanguageNormalizerTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-003.2 Números falados, porcentagens, durações e horários viram valores corretos | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/language/LanguageNormalizer.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/language/SpokenNumbers.kt` | `instant-core-unit::LanguageNormalizerTest`<br>`instant-core-unit::FastIntentEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-003.3 Negações e valores sobrevivem à normalização: "não abre o WhatsApp" nunca vira abertura | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/language/LanguageNormalizer.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/language/SpokenNumbers.kt` | `instant-core-unit::LanguageNormalizerTest`<br>`instant-core-unit::FastIntentEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-004 Alias Dictionary

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-004.1 Zap, Whats, FF, efe efe, Insta, YT e config levam ao alvo correto | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/language/AliasDictionary.kt`<br>`instant-core/src/main/resources/instant/aliases.json` | `instant-core-unit::CriteriaTest`<br>`instant-core-unit::NamesTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-004.2 O usuário acrescenta apelidos próprios sem recompilar | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/language/AliasDictionary.kt`<br>`instant-core/src/main/resources/instant/aliases.json` | `instant-core-unit::NamesTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-004.3 Todo nome de pacote do dicionário é real e conferido em fonte pública | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/language/AliasDictionary.kt`<br>`instant-core/src/main/resources/instant/aliases.json` | `instant-core-unit::NamesTest` | `reports/instant/packages.md`<br>`reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-005 Fuzzy Matcher

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-005.1 Erros comuns de transcrição e digitação são corrigidos sem trocar uma intenção por outra | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/language/FuzzyMatcher.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseMatcher.kt` | `instant-core-unit::FastIntentEngineTest`<br>`instant-core-unit::NamesTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-005.2 Aproximação de texto nunca autoriza sozinha uma ação sensível | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/language/FuzzyMatcher.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/PhraseMatcher.kt` | `instant-core-unit::EvaluationTest`<br>`instant-core-unit::DecisionTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-006 Command Registry

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-006.1 Cada comando registra identificador, frases, parâmetros, permissões, risco, executor, compatibilidade, dependências e respostas | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/registry/CommandRegistry.kt`<br>`instant-core/src/main/resources/instant/commands.json` | `instant-core-unit::CommandRegistryTest`<br>`instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-006.2 Um pacote novo de comandos funciona sem reconstruir o núcleo | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/registry/CommandRegistry.kt`<br>`instant-core/src/main/resources/instant/commands.json` | `instant-core-unit::CommandRegistryTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-006.3 Catálogo inválido, duplicado ou que rebaixe o risco de um comando é recusado | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/registry/CommandRegistry.kt`<br>`instant-core/src/main/resources/instant/commands.json` | `instant-core-unit::CommandRegistryTest`<br>`instant-core-unit::AuditTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-007 App Resolver

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-007.1 Só devolve aplicativo realmente instalado, e distingue variantes como WhatsApp Business e Free Fire MAX | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/apps/AppResolver.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/AndroidAppCatalog.kt` | `instant-core-unit::AppResolverTest`<br>`instant-android-unit::AndroidAppCatalogTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-007.2 Instalação, remoção, atualização e desativação são percebidas sem reiniciar | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/apps/AppResolver.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/AndroidAppCatalog.kt` | `instant-core-unit::AppResolverTest`<br>`instant-android-unit::AndroidAppCatalogTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-007.3 Não usa QUERY_ALL_PACKAGES nem guarda a lista de aplicativos | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/apps/AppResolver.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/AndroidAppCatalog.kt` | `instant-android-unit::AndroidAppCatalogTest`<br>`instant-policy` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-008 App Launcher

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-008.1 Trata aplicativo instalado, ausente, desativado e com várias opções, cada um com resposta própria | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/AppLauncher.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/ScreenStarter.kt` | `instant-core-unit::CriteriaTest`<br>`instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-008.2 Despachado e efetivamente aberto são estados diferentes, e o segundo exige evidência | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/AppLauncher.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/ScreenStarter.kt` | `instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-008.3 Abertura barrada em segundo plano é informada, sem fingir sucesso | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/AppLauncher.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/ScreenStarter.kt` | `instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-008.4 Abre aplicativos e jogos reais em aparelho POCO com HyperOS | Bloqueado: exige aparelho físico | `instant/src/main/kotlin/com/elonext/poco/instant/android/AppLauncher.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/ScreenStarter.kt`<br>`tools/homologation/instant_physical.py` | nenhum | nenhum |

## IR-009 Device Action Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-009.1 Lanterna, câmera, configurações, Wi-Fi, Bluetooth, alarme, temporizador e discador usam só interfaces oficiais | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/DeviceActions.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/AndroidActionExecutor.kt` | `instant-android-unit::AndroidActionExecutorTest`<br>`instant-policy` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-009.2 Quando o Android exige a pessoa, a tela oficial é aberta e o resultado diz isso | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/DeviceActions.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/AndroidActionExecutor.kt` | `instant-core-unit::CriteriaTest`<br>`instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-009.3 Recurso ausente ou versão incompatível devolve o motivo, sem travar | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/DeviceActions.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/AndroidActionExecutor.kt` | `instant-core-unit::CriteriaTest`<br>`instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-009.4 Lanterna, câmera, alarme e temporizador comprovados em aparelho POCO | Bloqueado: exige aparelho físico | `instant/src/main/kotlin/com/elonext/poco/instant/android/DeviceActions.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/AndroidActionExecutor.kt`<br>`tools/homologation/instant_physical.py` | nenhum | nenhum |

## IR-010 Audio Control

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-010.1 Aumenta, diminui, define e silencia respeitando mínimo e máximo reais | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/AudioControl.kt` | `instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-010.2 Mídia, chamada, notificação e alarme são controlados separadamente | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/AudioControl.kt` | `instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-010.3 Volume fixo ou protegido por Não perturbe é informado e não é contornado | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/AudioControl.kt` | `instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-010.4 O volume confirmado é o valor lido do sistema depois da ação | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/AudioControl.kt` | `instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-011 Media Control

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-011.1 Reproduzir, pausar, próxima e anterior usam mecanismos oficiais | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/MediaControl.kt` | `instant-android-unit::AndroidActionExecutorTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-011.2 Sem sessão de mídia, o motivo é informado | Validado | `instant/src/main/kotlin/com/elonext/poco/instant/android/MediaControl.kt` | `instant-android-unit::AndroidActionExecutorTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-011.3 Controle de mídia comprovado com reprodutor real em aparelho POCO | Bloqueado: exige aparelho físico | `instant/src/main/kotlin/com/elonext/poco/instant/android/MediaControl.kt`<br>`tools/homologation/instant_physical.py` | nenhum | nenhum |

## IR-012 Quick Utilities

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-012.1 Cálculos, porcentagens, conversões, datas e diferenças entre datas dão o resultado exato | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/utility/Calculator.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/utility/QuickUtilities.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/utility/Units.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/utility/Dates.kt` | `instant-core-unit::QuickUtilitiesTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-012.2 Expressão é analisada por gramática fechada e nunca executada como código | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/utility/Calculator.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/utility/QuickUtilities.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/utility/Units.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/utility/Dates.kt` | `instant-core-unit::QuickUtilitiesTest`<br>`instant-core-unit::AuditTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-012.3 Divisão por zero, estouro e data inválida viram resposta clara | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/utility/Calculator.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/utility/QuickUtilities.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/utility/Units.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/utility/Dates.kt` | `instant-core-unit::QuickUtilitiesTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-013 Deep Link Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-013.1 Só abre destinos de uma lista fechada, com parâmetros codificados | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/deeplink/DeepLinks.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/LinkOpener.kt` | `instant-core-unit::DeepLinksTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-013.2 Esquemas perigosos, destino disfarçado e link de terceiros são recusados | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/deeplink/DeepLinks.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/LinkOpener.kt` | `instant-core-unit::DeepLinksTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-014 Parameter Extractor

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-014.1 Porcentagem, quantidade, horário, duração e expressão são extraídos da fala natural | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/intent/ValueParser.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/TextRules.kt` | `instant-core-unit::FastIntentEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-014.2 Valor ausente, malformado ou fora da faixa gera pedido de correção, nunca um palpite | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/intent/ValueParser.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/TextRules.kt` | `instant-core-unit::FastIntentEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-015 Context Resolver

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-015.1 "Agora abre o outro", "aumenta mais" e "repete" usam o contexto recente | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/memory/ContextMemory.kt` | `instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-015.2 O contexto expira, tem tamanho fixo, fica só em memória e pode ser apagado | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/memory/ContextMemory.kt` | `instant-core-unit::MemoryTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-015.3 Ação sensível nunca é repetida pelo contexto | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/memory/ContextMemory.kt` | `instant-core-unit::InstantEngineTest`<br>`instant-core-unit::AuditTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-016 Confidence Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-016.1 Alta confiança executa, intermediária pede esclarecimento e baixa não executa | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/decision/ConfidenceEngine.kt` | `instant-core-unit::DecisionTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-016.2 A confiança nunca substitui a autorização de uma ação sensível | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/decision/ConfidenceEngine.kt` | `instant-core-unit::DecisionTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-017 Security Gate

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-017.1 Comandos simples autorizados executam sem confirmação repetida | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/decision/SecurityGate.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt` | `instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-017.2 Ação sensível exige confirmação única, ligada ao pedido e com prazo | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/decision/SecurityGate.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt` | `instant-core-unit::InstantEngineTest`<br>`instant-core-unit::AuditTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-017.3 Desbloqueio, senha, comando de sistema e desativação de proteção são sempre recusados | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/decision/SecurityGate.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt` | `instant-core-unit::DecisionTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-017.4 Nenhuma execução indevida no conjunto independente de casos negativos e sensíveis | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/decision/SecurityGate.kt`<br>`instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt` | `instant-core-unit::EvaluationTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-018 Priority Scheduler

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-018.1 Fila curta e concorrência limitada pela política do POCO Engine | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/runtime/PriorityScheduler.kt` | `instant-core-unit::PrioritySchedulerTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-018.2 Cancelamento e interrupção passam à frente e interrompem o que está em curso | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/runtime/PriorityScheduler.kt` | `instant-core-unit::PrioritySchedulerTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-018.3 Sem demanda não há thread, temporizador nem atividade do pilar | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/runtime/PriorityScheduler.kt` | `instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-019 Instant Cache

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-019.1 Interpretações e aplicativos resolvidos são reutilizados, com tamanho máximo por perfil | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/memory/InstantCache.kt` | `instant-core-unit::MemoryTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-019.2 Mudança de aplicativo, apelido ou catálogo invalida o que depende dela | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/memory/InstantCache.kt` | `instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-019.3 Comando sensível e texto livre não são guardados | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/memory/InstantCache.kt` | `instant-core-unit::MemoryTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-020 Startup Optimizer

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-020.1 Criar o motor não lê arquivo nem inicia thread; o catálogo carrega no primeiro uso ou no aquecimento pedido | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/InstantResponseFactory.kt` | `instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-020.2 Inicialização fria e quente medidas no emulador e identificadas como tal | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/InstantResponseFactory.kt` | `instant-sample-r8` | `reports/instant/instrumented/a27-38c3d81/summary.json`<br>`reports/instant/instrumented/a30-38c3d81/summary.json`<br>`reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-020.3 O pilar acrescenta menos de 2 MB ao pacote compilado, medido no APK com R8 | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt`<br>`instant/src/main/kotlin/com/elonext/poco/instant/android/InstantResponseFactory.kt` | `instant-sample-r8` | `reports/instant/size.json`<br>`reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-021 Duplicate Prevention

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-021.1 O mesmo identificador de requisição executa uma única vez, inclusive em concorrência | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/runtime/DuplicateGuard.kt` | `instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-021.2 Repetição de transcrição em sequência imediata não executa de novo | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/runtime/DuplicateGuard.kt` | `instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-021.3 Repetição intencional do usuário é executada | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/runtime/DuplicateGuard.kt` | `instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-022 Response Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-022.1 Respostas curtas em português natural para sucesso, limitação, erro e esclarecimento | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/response/ResponseEngine.kt` | `instant-core-unit::InstantEngineTest`<br>`instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-022.2 A resposta só afirma sucesso depois do resultado, e "abrindo" difere de "aberto" | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/response/ResponseEngine.kt` | `instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-022.3 Função implementada e disponível nunca é descrita como inexistente | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/response/ResponseEngine.kt` | `instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-022.4 Há interface para o Voice Engine falar a resposta | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/response/ResponseEngine.kt` | `instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-023 Intelligent Fallback

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-023.1 Comando local nunca chega ao Neural Engine nem à Knowledge Central | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt` | `instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-023.2 Pedido complexo vai ao especialista certo, e a ausência dele é informada | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt` | `instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |

## IR-024 Latency Benchmark

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-024.1 Mede normalização, reconhecimento, resolução de aplicativo, autorização, despacho, confirmação e total, com P50, P95 e P99 | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/benchmark/InstantBenchmark.kt` | `instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-024.2 Reconhecimento e despacho ficam separados do tempo de voz e do aplicativo aberto, e o ambiente é sempre identificado | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/benchmark/InstantBenchmark.kt` | `instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-024.3 No ambiente de teste, reconhecimento P95 até 100 ms e despacho P95 até 300 ms | Bloqueado | `instant-core/src/main/kotlin/com/elonext/poco/instant/benchmark/InstantBenchmark.kt` | nenhum | `reports/instant/instrumented/a27-38c3d81/summary.json`<br>`reports/instant/instrumented/a30-38c3d81/summary.json`<br>`reports/instant/instrumented/a30-38c3d81/abertura.json` |
| IR-024.4 Em aparelho POCO, reconhecimento P95 até 100 ms e despacho P95 até 300 ms, com pico de RAM | Bloqueado: exige aparelho físico | `instant-core/src/main/kotlin/com/elonext/poco/instant/benchmark/InstantBenchmark.kt`<br>`tools/homologation/instant_physical.py` | nenhum | nenhum |

## IR-025 Instant Diagnostics

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-025.1 Registra comando, motor, estado, tempo por etapa, erros, recusas, compatibilidade e fallbacks em histórico limitado | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/diagnostics/InstantDiagnostics.kt` | `instant-core-unit::CriteriaTest`<br>`instant-core-unit::InstantEngineTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-025.2 Transcrição, nomes, números e textos do usuário não são guardados nem exportados | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/diagnostics/InstantDiagnostics.kt` | `instant-core-unit::InstantEngineTest`<br>`instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-025.3 O diagnóstico é exportável em JSON e pode ser apagado | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/diagnostics/InstantDiagnostics.kt` | `instant-core-unit::InstantEngineTest`<br>`instant-core-unit::CriteriaTest` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md`<br>`reports/instant/tests/core-unit.txt` |
| IR-025.4 Consumo do pilar medido em aparelho POCO | Bloqueado: exige aparelho físico | `instant-core/src/main/kotlin/com/elonext/poco/instant/diagnostics/InstantDiagnostics.kt`<br>`tools/homologation/instant_physical.py` | nenhum | nenhum |

## PG Portões do pilar

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IG-001 O conjunto de avaliação é independente do desenvolvimento e congelado por hash | Validado | `tests/instant/test_dataset.py` | `instant-dataset` | `reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md` |
| IG-002 SBOM, licenças e vulnerabilidades conferidos, sem dependência nova desnecessária | Validado | `reports/instant/sbom.cdx.json` | `instant-supply-chain` | `reports/instant/vulnerabilities.json`<br>`reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md` |
| IG-003 A execução instrumentada passa no Android 8.1, 11 e 16 | Validado | `instant/build.gradle.kts` | `instant-instrumented-api27`<br>`instant-instrumented-api30`<br>`instant-instrumented-api36` | `reports/instant/instrumented/a27-38c3d81/instrumentation.txt`<br>`reports/instant/instrumented/a30-38c3d81/instrumentation.txt`<br>`reports/instant/instrumented/a36d-38c3d81/instrumentation.txt`<br>`reports/instant/audit/pilar-4.md` |
| IG-004 O pacote minificado com R8 executa comandos reais no emulador | Validado | `instant-sample/build.gradle.kts` | `instant-sample-r8` | `reports/instant/instrumented/a27-38c3d81/summary.json`<br>`reports/instant/instrumented/a30-38c3d81/summary.json`<br>`reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md` |
| IG-005 Matriz de compatibilidade das famílias C, M, X e F publicada, separando comprovado de previsto | Validado | `pillars/03-instant-response/compatibility.json`<br>`docs/instant/COMPATIBILITY.md` | `instant-docs` | `docs/instant/COMPATIBILITY.md`<br>`reports/instant/audit/pilar-4.md` |
| IG-006 Auditoria de segurança do Instant Response sem achado grave aberto | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt` | `instant-policy`<br>`instant-core-unit::AuditTest` | `docs/instant/SECURITY.md`<br>`reports/instant/audit/pilar-3.md`<br>`reports/instant/audit/pilar-4.md` |
| IG-007 Nenhum pilar anterior regrediu | Validado | `instant-core/src/main/kotlin/com/elonext/poco/instant/InstantEngine.kt` | `instant-regression-core`<br>`instant-regression-engine`<br>`instant-regression-neural` | `reports/instant/audit/pilar-4-encerramento.md` |
| IG-008 Revisão independente do pilar aprovada | Não iniciado | nenhum | nenhum | nenhum |
| IG-009 Os documentos obrigatórios estão completos | Validado | nenhum | nenhum | nenhum |
| IG-010 Homologação física em ao menos um aparelho de cada família C, M, X e F | Bloqueado: exige aparelho físico | nenhum | nenhum | nenhum |
| IG-011 Pilares 01 e 02 aprovados, com homologação física concluída | Bloqueado: exige aparelho físico | nenhum | nenhum | nenhum |
