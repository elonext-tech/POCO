# Arquitetura

```
┌──────────────────────── app-android (tech.elonext.ai) ────────────────────────┐
│ MainActivity (9 telas)   BridgeService (Binder/AIDL)   Reminders (alarme)     │
│        │                        │ uid → pacote + certificado                 │
│        └──────────── Core (raiz de composição, 1 por processo) ──────────────┤
│   AndroidDb (SQLite)  Engines (LlmProvider + LazyEmbedder)  DeviceMonitor     │
└────────┬───────────────────────────┬──────────────────────────────────────────┘
         │                           │ exec (processo filho, stdin/stdout)
┌────────▼──────── intelligence-core (Java puro, testado no JVM) ┐  ┌──────────────┐
│ Intelligence (orquestrador)                                    │  │ elxengine    │
│  normalizar → ensinar → "lembre que" → classificar → planejar  │  │ llama.cpp    │
│  → determinístico (contas, unidades, datas, memória, lembretes)│  │ b4db4ebf     │
│  → delegar ação → abster-se sem evidência → gerar com contexto │  │ GEN / EMBED  │
│ memory/ (MemoryStore, KnowledgeGraph)  rag/ (FTS4, vetores,RRF)│  │ checkpoints  │
│ knowledge/  learning/  agent/  models/  governor/  security/   │  └──────────────┘
│ bridge/ClientRegistry    neural-core (Router, Executor, CB)    │
└────────────────────────────────────────────────────────────────┘
```

## Princípios
- **Uma inteligência, várias interfaces.** O mesmo `Intelligence` atende a interface própria e a ponte; não há motor duplicado.
- **Determinístico primeiro.** Contas, conversões, datas, memória e lembretes têm resposta exata e verificável; o LLM só gera o que exige linguagem livre.
- **Abster-se em vez de inventar.** Memória e biblioteca têm portões de relevância calibrados; sem evidência, a resposta diz que não sabe.
- **Modelos sob demanda.** No máximo um modelo generativo e um de embeddings residentes; o de embeddings sai se não couber no orçamento junto com o generativo.
- **Isolamento de falhas nativas.** Cada modelo roda em processo próprio; um travamento do motor não derruba o app, e o Guardian impede laços de reinício.
- **Dados como dados.** Tudo o que vem de memória, documento ou ferramenta entra no prompt rotulado com a fonte e sem tokens de controle.

## Módulos
| Módulo | Conteúdo |
|---|---|
| `third_party/neural-core` | Neural Core reutilizado (Router, Executor, CircuitBreaker, Backoff, contratos de ferramenta) |
| `intelligence-core` | Toda a lógica, compilada contra a API Java 8 para rodar no Android 8+ |
| `native-runtime` | `elxengine.cpp`, revisão do llama.cpp, script de build ARM64 e procedência |
| `app-android` | Adaptadores Android e interface |
| `android-sdk` | AAR público com AIDL e `ElonextClient` |
| `demo-client` | Cliente independente que usa só o SDK |

## Fluxo de uma pergunta
1. `Normalizer` expande gírias/abreviações e vocabulário ensinado.
2. Ensino (`quando eu disser…`) e memória explícita (`lembre que…`) são tratados antes da classificação.
3. `IntentClassifier` (Naive Bayes incremental) dá intenção, confiança e margem.
4. `Planner` divide pedidos compostos; o plano só é aceito se todos os passos forem determinísticos.
5. Camada determinística; depois delegação de ação (somente para cliente com `device.delegate`).
6. Pergunta de conhecimento sem evidência → abstenção.
7. Geração: `Router` escolhe o modelo pelo orçamento; memória e evidências entram como dados; histórico em bytes idênticos permite reaproveitar o prefixo (KV/estado).
