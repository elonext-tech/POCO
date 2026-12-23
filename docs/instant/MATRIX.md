# Matriz dos componentes

Gerada por `python3 tools/report/matrix.py` a partir do registro. Não edite à mão.

Implementação e homologação são contagens separadas. Um critério que exige aparelho físico só conta com evidência do aparelho.

| Componente | Responsável | Depende de | Implementação | Homologação | Estado |
|---|---|---|---|---|---|
| IR-001 Instant Core | poco-master | 002, 014, 016, 017, 018, 021, 022, 023 | 0/4 | 0/4 | Não iniciado |
| IR-002 Fast Intent Engine | software-engineer | 003, 006 | 0/4 | 0/4 | Não iniciado |
| IR-003 Language Normalizer | software-engineer | nenhum | 0/3 | 0/3 | Não iniciado |
| IR-004 Alias Dictionary | software-engineer | 003 | 0/3 | 0/3 | Não iniciado |
| IR-005 Fuzzy Matcher | software-engineer | 003 | 0/2 | 0/2 | Não iniciado |
| IR-006 Command Registry | software-engineer | nenhum | 0/3 | 0/3 | Não iniciado |
| IR-007 App Resolver | mobile-engineer | 004, 005 | 0/3 | 0/3 | Não iniciado |
| IR-008 App Launcher | mobile-engineer | 007 | 0/4 | 0/4 | Não iniciado |
| IR-009 Device Action Engine | mobile-engineer | nenhum | 0/4 | 0/4 | Não iniciado |
| IR-010 Audio Control | mobile-engineer | nenhum | 0/4 | 0/4 | Não iniciado |
| IR-011 Media Control | mobile-engineer | nenhum | 0/3 | 0/3 | Não iniciado |
| IR-012 Quick Utilities | poco-master | 014 | 0/3 | 0/3 | Não iniciado |
| IR-013 Deep Link Engine | mobile-engineer | nenhum | 0/2 | 0/2 | Não iniciado |
| IR-014 Parameter Extractor | software-engineer | 003 | 0/2 | 0/2 | Não iniciado |
| IR-015 Context Resolver | poco-master | 001 | 0/3 | 0/3 | Não iniciado |
| IR-016 Confidence Engine | poco-master | 002 | 0/2 | 0/2 | Não iniciado |
| IR-017 Security Gate | poco-master | 006 | 0/4 | 0/4 | Não iniciado |
| IR-018 Priority Scheduler | poco-master | nenhum | 0/3 | 0/3 | Não iniciado |
| IR-019 Instant Cache | poco-master | 007 | 0/3 | 0/3 | Não iniciado |
| IR-020 Startup Optimizer | poco-master | 006 | 0/3 | 0/3 | Não iniciado |
| IR-021 Duplicate Prevention | poco-master | nenhum | 0/3 | 0/3 | Não iniciado |
| IR-022 Response Engine | poco-master | nenhum | 0/4 | 0/4 | Não iniciado |
| IR-023 Intelligent Fallback | poco-master | 002 | 0/2 | 0/2 | Não iniciado |
| IR-024 Latency Benchmark | udp-testing | 001 | 0/4 | 0/4 | Não iniciado |
| IR-025 Instant Diagnostics | poco-master | 001 | 0/4 | 0/4 | Não iniciado |
| PG Portões do pilar |  | nenhum | 0/11 | 0/11 | Não iniciado |

## IR-001 Instant Core

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-001.1 Uma única interface pública recebe texto ou transcrição e devolve resultado com estado, tempo por etapa e erro tipado | Não iniciado | nenhum | nenhum | nenhum |
| IR-001.2 O fluxo completo, do texto recebido à ação despachada, é validado por teste de integração | Não iniciado | nenhum | nenhum | nenhum |
| IR-001.3 Nenhuma falha prevista escapa como exceção, e só o cancelamento de quem chamou é repassado | Não iniciado | nenhum | nenhum | nenhum |
| IR-001.4 O pilar 03 usa os contratos do POCO Engine sem alterar o código dos pilares 01 e 02 | Não iniciado | nenhum | nenhum | nenhum |

## IR-002 Fast Intent Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-002.1 Os 23 comandos obrigatórios são todos interpretados corretamente | Não iniciado | nenhum | nenhum | nenhum |
| IR-002.2 O mesmo texto sempre produz a mesma interpretação, sem modelo de linguagem, rede ou acaso | Não iniciado | nenhum | nenhum | nenhum |
| IR-002.3 Entrada vazia, enorme ou hostil termina rápido e não executa nada | Não iniciado | nenhum | nenhum | nenhum |
| IR-002.4 O conjunto independente de variações e transcrições atinge no mínimo 98% de acerto | Não iniciado | nenhum | nenhum | nenhum |

## IR-003 Language Normalizer

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-003.1 Acentos, caixa, pontuação, espaços e abreviações são normalizados sem perder o trecho original | Não iniciado | nenhum | nenhum | nenhum |
| IR-003.2 Números falados, porcentagens, durações e horários viram valores corretos | Não iniciado | nenhum | nenhum | nenhum |
| IR-003.3 Negações e valores sobrevivem à normalização: "não abre o WhatsApp" nunca vira abertura | Não iniciado | nenhum | nenhum | nenhum |

## IR-004 Alias Dictionary

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-004.1 Zap, Whats, FF, efe efe, Insta, YT e config levam ao alvo correto | Não iniciado | nenhum | nenhum | nenhum |
| IR-004.2 O usuário acrescenta apelidos próprios sem recompilar | Não iniciado | nenhum | nenhum | nenhum |
| IR-004.3 Todo nome de pacote do dicionário é real e conferido em fonte pública | Não iniciado | nenhum | nenhum | nenhum |

## IR-005 Fuzzy Matcher

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-005.1 Erros comuns de transcrição e digitação são corrigidos sem trocar uma intenção por outra | Não iniciado | nenhum | nenhum | nenhum |
| IR-005.2 Aproximação de texto nunca autoriza sozinha uma ação sensível | Não iniciado | nenhum | nenhum | nenhum |

## IR-006 Command Registry

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-006.1 Cada comando registra identificador, frases, parâmetros, permissões, risco, executor, compatibilidade, dependências e respostas | Não iniciado | nenhum | nenhum | nenhum |
| IR-006.2 Um pacote novo de comandos funciona sem reconstruir o núcleo | Não iniciado | nenhum | nenhum | nenhum |
| IR-006.3 Catálogo inválido, duplicado ou que rebaixe o risco de um comando é recusado | Não iniciado | nenhum | nenhum | nenhum |

## IR-007 App Resolver

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-007.1 Só devolve aplicativo realmente instalado, e distingue variantes como WhatsApp Business e Free Fire MAX | Não iniciado | nenhum | nenhum | nenhum |
| IR-007.2 Instalação, remoção, atualização e desativação são percebidas sem reiniciar | Não iniciado | nenhum | nenhum | nenhum |
| IR-007.3 Não usa QUERY_ALL_PACKAGES nem guarda a lista de aplicativos | Não iniciado | nenhum | nenhum | nenhum |

## IR-008 App Launcher

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-008.1 Trata aplicativo instalado, ausente, desativado e com várias opções, cada um com resposta própria | Não iniciado | nenhum | nenhum | nenhum |
| IR-008.2 Despachado e efetivamente aberto são estados diferentes, e o segundo exige evidência | Não iniciado | nenhum | nenhum | nenhum |
| IR-008.3 Abertura barrada em segundo plano é informada, sem fingir sucesso | Não iniciado | nenhum | nenhum | nenhum |
| IR-008.4 Abre aplicativos e jogos reais em aparelho POCO com HyperOS | Não iniciado | nenhum | nenhum | nenhum |

## IR-009 Device Action Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-009.1 Lanterna, câmera, configurações, Wi-Fi, Bluetooth, alarme, temporizador e discador usam só interfaces oficiais | Não iniciado | nenhum | nenhum | nenhum |
| IR-009.2 Quando o Android exige a pessoa, a tela oficial é aberta e o resultado diz isso | Não iniciado | nenhum | nenhum | nenhum |
| IR-009.3 Recurso ausente ou versão incompatível devolve o motivo, sem travar | Não iniciado | nenhum | nenhum | nenhum |
| IR-009.4 Lanterna, câmera, alarme e temporizador comprovados em aparelho POCO | Não iniciado | nenhum | nenhum | nenhum |

## IR-010 Audio Control

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-010.1 Aumenta, diminui, define e silencia respeitando mínimo e máximo reais | Não iniciado | nenhum | nenhum | nenhum |
| IR-010.2 Mídia, chamada, notificação e alarme são controlados separadamente | Não iniciado | nenhum | nenhum | nenhum |
| IR-010.3 Volume fixo ou protegido por Não perturbe é informado e não é contornado | Não iniciado | nenhum | nenhum | nenhum |
| IR-010.4 O volume confirmado é o valor lido do sistema depois da ação | Não iniciado | nenhum | nenhum | nenhum |

## IR-011 Media Control

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-011.1 Reproduzir, pausar, próxima e anterior usam mecanismos oficiais | Não iniciado | nenhum | nenhum | nenhum |
| IR-011.2 Sem sessão de mídia, o motivo é informado | Não iniciado | nenhum | nenhum | nenhum |
| IR-011.3 Controle de mídia comprovado com reprodutor real em aparelho POCO | Não iniciado | nenhum | nenhum | nenhum |

## IR-012 Quick Utilities

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-012.1 Cálculos, porcentagens, conversões, datas e diferenças entre datas dão o resultado exato | Não iniciado | nenhum | nenhum | nenhum |
| IR-012.2 Expressão é analisada por gramática fechada e nunca executada como código | Não iniciado | nenhum | nenhum | nenhum |
| IR-012.3 Divisão por zero, estouro e data inválida viram resposta clara | Não iniciado | nenhum | nenhum | nenhum |

## IR-013 Deep Link Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-013.1 Só abre destinos de uma lista fechada, com parâmetros codificados | Não iniciado | nenhum | nenhum | nenhum |
| IR-013.2 Esquemas perigosos, destino disfarçado e link de terceiros são recusados | Não iniciado | nenhum | nenhum | nenhum |

## IR-014 Parameter Extractor

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-014.1 Porcentagem, quantidade, horário, duração e expressão são extraídos da fala natural | Não iniciado | nenhum | nenhum | nenhum |
| IR-014.2 Valor ausente, malformado ou fora da faixa gera pedido de correção, nunca um palpite | Não iniciado | nenhum | nenhum | nenhum |

## IR-015 Context Resolver

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-015.1 "Agora abre o outro", "aumenta mais" e "repete" usam o contexto recente | Não iniciado | nenhum | nenhum | nenhum |
| IR-015.2 O contexto expira, tem tamanho fixo, fica só em memória e pode ser apagado | Não iniciado | nenhum | nenhum | nenhum |
| IR-015.3 Ação sensível nunca é repetida pelo contexto | Não iniciado | nenhum | nenhum | nenhum |

## IR-016 Confidence Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-016.1 Alta confiança executa, intermediária pede esclarecimento e baixa não executa | Não iniciado | nenhum | nenhum | nenhum |
| IR-016.2 A confiança nunca substitui a autorização de uma ação sensível | Não iniciado | nenhum | nenhum | nenhum |

## IR-017 Security Gate

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-017.1 Comandos simples autorizados executam sem confirmação repetida | Não iniciado | nenhum | nenhum | nenhum |
| IR-017.2 Ação sensível exige confirmação única, ligada ao pedido e com prazo | Não iniciado | nenhum | nenhum | nenhum |
| IR-017.3 Desbloqueio, senha, comando de sistema e desativação de proteção são sempre recusados | Não iniciado | nenhum | nenhum | nenhum |
| IR-017.4 Nenhuma execução indevida no conjunto independente de casos negativos e sensíveis | Não iniciado | nenhum | nenhum | nenhum |

## IR-018 Priority Scheduler

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-018.1 Fila curta e concorrência limitada pela política do POCO Engine | Não iniciado | nenhum | nenhum | nenhum |
| IR-018.2 Cancelamento e interrupção passam à frente e interrompem o que está em curso | Não iniciado | nenhum | nenhum | nenhum |
| IR-018.3 Sem demanda não há thread, temporizador nem atividade do pilar | Não iniciado | nenhum | nenhum | nenhum |

## IR-019 Instant Cache

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-019.1 Interpretações e aplicativos resolvidos são reutilizados, com tamanho máximo por perfil | Não iniciado | nenhum | nenhum | nenhum |
| IR-019.2 Mudança de aplicativo, apelido ou catálogo invalida o que depende dela | Não iniciado | nenhum | nenhum | nenhum |
| IR-019.3 Comando sensível e texto livre não são guardados | Não iniciado | nenhum | nenhum | nenhum |

## IR-020 Startup Optimizer

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-020.1 Criar o motor não lê arquivo nem inicia thread; o catálogo carrega no primeiro uso ou no aquecimento pedido | Não iniciado | nenhum | nenhum | nenhum |
| IR-020.2 Inicialização fria e quente medidas no emulador e identificadas como tal | Não iniciado | nenhum | nenhum | nenhum |
| IR-020.3 O pilar acrescenta menos de 2 MB ao pacote compilado, medido no APK com R8 | Não iniciado | nenhum | nenhum | nenhum |

## IR-021 Duplicate Prevention

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-021.1 O mesmo identificador de requisição executa uma única vez, inclusive em concorrência | Não iniciado | nenhum | nenhum | nenhum |
| IR-021.2 Repetição de transcrição em sequência imediata não executa de novo | Não iniciado | nenhum | nenhum | nenhum |
| IR-021.3 Repetição intencional do usuário é executada | Não iniciado | nenhum | nenhum | nenhum |

## IR-022 Response Engine

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-022.1 Respostas curtas em português natural para sucesso, limitação, erro e esclarecimento | Não iniciado | nenhum | nenhum | nenhum |
| IR-022.2 A resposta só afirma sucesso depois do resultado, e "abrindo" difere de "aberto" | Não iniciado | nenhum | nenhum | nenhum |
| IR-022.3 Função implementada e disponível nunca é descrita como inexistente | Não iniciado | nenhum | nenhum | nenhum |
| IR-022.4 Há interface para o Voice Engine falar a resposta | Não iniciado | nenhum | nenhum | nenhum |

## IR-023 Intelligent Fallback

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-023.1 Comando local nunca chega ao Neural Engine nem à Knowledge Central | Não iniciado | nenhum | nenhum | nenhum |
| IR-023.2 Pedido complexo vai ao especialista certo, e a ausência dele é informada | Não iniciado | nenhum | nenhum | nenhum |

## IR-024 Latency Benchmark

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-024.1 Mede normalização, reconhecimento, resolução de aplicativo, autorização, despacho, confirmação e total, com P50, P95 e P99 | Não iniciado | nenhum | nenhum | nenhum |
| IR-024.2 Reconhecimento e despacho ficam separados do tempo de voz e do aplicativo aberto, e o ambiente é sempre identificado | Não iniciado | nenhum | nenhum | nenhum |
| IR-024.3 No ambiente de teste, reconhecimento P95 até 100 ms e despacho P95 até 300 ms | Não iniciado | nenhum | nenhum | nenhum |
| IR-024.4 Em aparelho POCO, reconhecimento P95 até 100 ms e despacho P95 até 300 ms, com pico de RAM | Não iniciado | nenhum | nenhum | nenhum |

## IR-025 Instant Diagnostics

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IR-025.1 Registra comando, motor, estado, tempo por etapa, erros, recusas, compatibilidade e fallbacks em histórico limitado | Não iniciado | nenhum | nenhum | nenhum |
| IR-025.2 Transcrição, nomes, números e textos do usuário não são guardados nem exportados | Não iniciado | nenhum | nenhum | nenhum |
| IR-025.3 O diagnóstico é exportável em JSON e pode ser apagado | Não iniciado | nenhum | nenhum | nenhum |
| IR-025.4 Consumo do pilar medido em aparelho POCO | Não iniciado | nenhum | nenhum | nenhum |

## PG Portões do pilar

| Critério | Estado | Código | Testes | Evidência |
|---|---|---|---|---|
| IG-001 O conjunto de avaliação é independente do desenvolvimento e congelado por hash | Não iniciado | nenhum | nenhum | nenhum |
| IG-002 SBOM, licenças e vulnerabilidades conferidos, sem dependência nova desnecessária | Não iniciado | nenhum | nenhum | nenhum |
| IG-003 A execução instrumentada passa no Android 8.1, 11 e 16 | Não iniciado | nenhum | nenhum | nenhum |
| IG-004 O pacote minificado com R8 executa comandos reais no emulador | Não iniciado | nenhum | nenhum | nenhum |
| IG-005 Matriz de compatibilidade das famílias C, M, X e F publicada, separando comprovado de previsto | Não iniciado | nenhum | nenhum | nenhum |
| IG-006 Auditoria de segurança do Instant Response sem achado grave aberto | Não iniciado | nenhum | nenhum | nenhum |
| IG-007 Nenhum pilar anterior regrediu | Não iniciado | nenhum | nenhum | nenhum |
| IG-008 Revisão independente do pilar aprovada | Não iniciado | nenhum | nenhum | nenhum |
| IG-009 Os documentos obrigatórios estão completos | Não iniciado | nenhum | nenhum | nenhum |
| IG-010 Homologação física em ao menos um aparelho de cada família C, M, X e F | Não iniciado | nenhum | nenhum | nenhum |
| IG-011 Pilares 01 e 02 aprovados, com homologação física concluída | Não iniciado | nenhum | nenhum | nenhum |
