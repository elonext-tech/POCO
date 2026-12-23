# Arquitetura do Instant Response

Executa comandos simples no próprio celular, sem modelo de linguagem e sem internet.

## Fluxo

```mermaid
flowchart TD
  A[Comando recebido] --> B[Normalizador PT-BR]
  B --> C[Fast Intent Engine]
  C --> D{Comando identificado?}
  D -->|Sim| E[Validação e segurança]
  E --> F[Execução local]
  F --> G[Confirmação imediata]
  D -->|Ambíguo| H[Solicitar esclarecimento]
  D -->|Complexo| I[Neural Engine ou central]
  I --> G
```

Desenho enviado pelo proprietário. Entre "identificado" e "validação" o motor ainda resolve o aplicativo instalado e o contexto recente; depois da execução, a frase é montada a partir do resultado, nunca antes dele.

## Módulos

```mermaid
flowchart TB
  app["Aplicativo (futuro ELONEXT)"] --> factory
  subgraph android["instant · Android"]
    factory[InstantResponseFactory]
    exec["AndroidActionExecutor<br/>aplicativos, telas, lanterna, volume, mídia, links"]
    cat[AndroidAppCatalog]
  end
  subgraph core["instant-core · Kotlin puro"]
    engine[InstantEngine]
    lang["Normalizador, dicionário,<br/>aproximação, Fast Intent Engine"]
    reg["CommandRegistry<br/>commands.json"]
    dec["ConfidenceEngine<br/>SecurityGate"]
    run["PriorityScheduler, DuplicateGuard<br/>cache e contexto"]
    util["Contas, conversões, datas"]
    resp[ResponseEngine]
    diag["Diagnóstico e benchmark"]
  end
  subgraph p1["Pilar 01, sem alteração"]
    poco["PocoEngine<br/>política e admissão"]
  end
  neural["Neural Engine (pilar 02)"]
  know["Knowledge Central (pilar 12)"]
  factory --> engine
  engine --> lang & dec & run & util & resp & diag
  lang --> reg
  engine --> exec & cat & poco
  engine -. contrato Specialist .-> neural & know
```

`instant-core` depende só do `core`. O Neural Engine entra pelo contrato `Specialist`: assim o caminho rápido nunca carrega o LiteRT. Hoje nenhum especialista existe, e o pedido complexo recebe uma explicação curta.

## Regras

- **Só há sucesso com prova.** `CONFIRMED` exige leitura do sistema depois da ação; `DISPATCHED` diz apenas que o Android aceitou. "Abrindo" e "aberto" são coisas diferentes.
- **Risco por categoria.** Simples executa direto. Sensível pede um "sim" por pedido, com prazo de 20 segundos. Proibido nunca executa: senha, desbloqueio, comando de sistema e desativação de proteção.
- **Mensagem nunca é enviada.** Depois da confirmação, abre a tela de composição; quem escolhe o contato e envia é a pessoa. Pagamento, compra, exclusão e desinstalação são reconhecidos e não têm executor.
- **Texto parecido não autoriza nada sensível.** A aproximação vale só para as palavras fixas de comandos simples.
- **Dois pedidos na mesma frase não executam pela metade:** o motor pergunta qual vem primeiro.
- **Repetição.** O mesmo identificador executa uma vez. A mesma transcrição de voz em menos de 0,8 segundo também. Quem digita ou toca de novo quer repetir, e é atendido.
- **Parado não custa nada.** Não há thread, temporizador nem serviço próprio. O catálogo é lido no primeiro pedido ou em `warmUp()`; o aviso de aplicativo instalado ou removido só é registrado a partir daí.
- **Os limites vêm da política do POCO Engine**, que usa capacidades medidas:

| Perfil do POCO Engine | Ações simultâneas | Fila | Cache | Histórico | Uso típico |
|---|---|---|---|---|---|
| ULTRA_LITE, LITE | 1 | 2 | 16 | 20 | POCO C e aparelhos de entrada |
| BALANCED | até 2 | 3 | 32 | 40 | POCO M |
| PERFORMANCE | até 2 | 4 | 64 | 60 | POCO X |
| PRO, ULTRA | até 3 | 4 | 128 | 100 | POCO F |

A última coluna é só referência: um aparelho de qualquer linha recebe o perfil que as capacidades dele justificam.

- **Uma ação do usuário entra como trabalho crítico** na admissão do POCO Engine: é curta e leve, por isso continua aceita com o aparelho quente ou sem memória. Se todas as vagas estiverem ocupadas, espera até 1 segundo e então informa.
- **Nenhum agente do repositório executa no telefone.**

## Dependências entre componentes

A seta aponta para o componente de que se depende.

```mermaid
flowchart LR
  IR001["IR-001 Instant Core"]
  IR002["IR-002 Fast Intent Engine"]
  IR003["IR-003 Language Normalizer"]
  IR004["IR-004 Alias Dictionary"]
  IR005["IR-005 Fuzzy Matcher"]
  IR006["IR-006 Command Registry"]
  IR007["IR-007 App Resolver"]
  IR008["IR-008 App Launcher"]
  IR009["IR-009 Device Action Engine"]
  IR010["IR-010 Audio Control"]
  IR011["IR-011 Media Control"]
  IR012["IR-012 Quick Utilities"]
  IR013["IR-013 Deep Link Engine"]
  IR014["IR-014 Parameter Extractor"]
  IR015["IR-015 Context Resolver"]
  IR016["IR-016 Confidence Engine"]
  IR017["IR-017 Security Gate"]
  IR018["IR-018 Priority Scheduler"]
  IR019["IR-019 Instant Cache"]
  IR020["IR-020 Startup Optimizer"]
  IR021["IR-021 Duplicate Prevention"]
  IR022["IR-022 Response Engine"]
  IR023["IR-023 Intelligent Fallback"]
  IR024["IR-024 Latency Benchmark"]
  IR025["IR-025 Instant Diagnostics"]
  IR001 --> IR002 & IR014 & IR016 & IR017 & IR018 & IR021 & IR022 & IR023
  IR002 --> IR003 & IR006
  IR004 --> IR003
  IR005 --> IR003
  IR007 --> IR004 & IR005
  IR008 --> IR007
  IR012 --> IR014
  IR014 --> IR003
  IR015 --> IR001
  IR016 --> IR002
  IR017 --> IR006
  IR019 --> IR007
  IR020 --> IR006
  IR023 --> IR002
  IR024 --> IR001
  IR025 --> IR001
```
