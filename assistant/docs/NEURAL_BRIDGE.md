# Neural Bridge

Serviço `BridgeService` (exportado, ação `tech.elonext.ai.action.NEURAL_BRIDGE`), protocolo 1, AIDL em `android-sdk/src/main/aidl`.

| Método | Função |
|---|---|
| `protocolVersion()` | 1 |
| `hello(capacidades)` | registra o cliente (pendente) e devolve estado, concedidas e pedidas |
| `ask(sessão, texto, maxTokens, callback)` | enfileira; eventos `onStage`, `onPiece`, `onResult(json)`, `onError(código, mensagem)` |
| `cancel(id)` | só o dono do pedido cancela |
| `status()` | dados não pessoais: versão, modelos, modelo carregado, perfil |

**Identidade:** sempre de `Binder.getCallingUid()` → pacote único (uid compartilhado é recusado) → SHA-256 do certificado de assinatura atual. O cliente não informa quem é.
**Autorização:** cliente novo fica PENDENTE sem capacidades; o proprietário aprova em Integrações escolhendo entre `chat`, `memory.read`, `memory.write`, `knowledge.read`, `reminders`, `learning.write`, `device.delegate`. Revogar é imediato. Mesmo pacote com outra assinatura é outro cliente.
**Isolamento:** cada cliente/sessão tem conversa própria; sem `memory.read` nenhuma memória entra no prompt. A continuidade da conversa ("e amanhã?", "ela", "não, às 9") também é por cliente/sessão: um pronome nunca é resolvido com nomes de outro cliente.
**Resultado:** `onResult(json)` traz `route`, `text`, `intent`, `confidence`, `sources`, `model`, `latencyMs`, `action` (quando houver) e `understood` (só quando o pedido foi lido diferente do texto enviado, por exemplo "e amanhã?" → "que dia é amanhã?"). Campo aditivo: clientes antigos o ignoram.
**Limites:** 30 pedidos/minuto por cliente, texto ≤ 4 000 caracteres, ≤ 1 024 tokens, sessão `[A-Za-z0-9._-]{1,64}`.
**Auditoria:** registro, aprovação, negação, revogação e rejeições.

## Revisão 2 (§18, 2026-12-20)

O `protocolVersion()` continua 1. Os métodos novos foram só acrescentados ao fim do AIDL, então os códigos de transação da revisão 1 não mudam e um cliente antigo segue funcionando. Um cliente novo diante de um serviço antigo vê `contract()` voltar vazio e entende que é a revisão 1 (`ElonextClient.serviceRevision()`).

| Método | Função |
|---|---|
| `contract()` | descoberta: protocolo, revisão, métodos, capacidades, recursos (streaming, cancelamento, tempo limite, visão instalada) e limites |
| `askImage(sessão, pergunta, ParcelFileDescriptor, mime, maxTokens, callback)` | uma imagem PNG, JPEG ou WebP de até 16 MB. O arquivo vai pelo descritor, sem cópia pelo buffer do Binder. Exige a capacidade `vision`. O tipo é conferido pelos primeiros bytes, então um arquivo renomeado é recusado. Pergunta vazia pede descrição. Nada é guardado |

- **Concorrência:** até 2 pedidos ao mesmo tempo por cliente e 8 no total; acima disso, `busy`.
- **Tempo limite:** 120 s por pedido. Ao estourar, o pedido é cancelado (fila ou geração em curso) e o cliente recebe `timeout`.
- **Cancelamento:** `cancel(id)` só vale para o dono do pedido e responde `cancelled`. Ele só interrompe o motor se aquele pedido estiver no motor naquele momento, nunca o pedido de outro cliente.
- **Queda do cliente:** `linkToDeath` no callback cancela os pedidos de um processo que morreu.
- **Um final por pedido:** cada pedido termina com exatamente um `onResult` ou um `onError`, mesmo quando conclusão, tempo limite, cancelamento e queda disputam entre si (`RequestTracker.finish`).
- **Reconexão (SDK):** depois de `onServiceDisconnected`, o Android religa sozinho. Depois de `onBindingDied`, o SDK desfaz a ligação e tenta de novo uma única vez, sem laço.
- **Códigos:** `not_approved`, `rate_limited`, `invalid`, `busy`, `timeout`, `cancelled`, `unavailable` (visão não instalada) e `internal`.

Testes no JVM: `BridgeContractTest` (contrato e ordem dos métodos da revisão 1, limites por cliente e total, tempo limite, queda, conferência da imagem pelo conteúdo).

Validação: lógica de registro e permissões testada no JVM (`BridgeRegistryTest`, `OrchestratorTest`); o serviço Binder foi compilado mas **não executado em aparelho**.

## Revisão 3 (0.6.0, 2026-12-21)
Só acréscimos no fim do AIDL: clientes das revisões 1 e 2 mantêm os códigos de transação (teste `aidlAppendsRevisionThreeAfterRevisionTwo`).
- `health()`: estado não pessoal (`busy`, `queued`, `loaded`, `installed`, `available` e o motivo quando não há modelo disponível).
- `capabilities()`: estado do próprio chamador (`state`, `granted`, `requested`, `offered`).
- `sessionStatus(sessão)`: pedidos abertos do chamador e o limite por cliente.
- Evento `onProgress(id, etapa, fração)`: a fração é −1 quando a etapa não tem progresso mensurável. Só vai a clientes que mandam `rev:3` no `hello()`.
- Capacidade nova `documents.read`. Ela cobre os documentos importados pelo dono (Biblioteca). `knowledge.read` sozinho passa a cobrir só as enciclopédias offline. Um cliente aprovado antes da 0.6.0 com `knowledge.read` mantém a biblioteca uma vez (migração marcada com `rev: 3`), e nada além disso é ampliado. Na tela de aprovação, `documents.read` e `memory.write` nunca vêm marcados.
- SDK: a classe `ElonextCallback` traz todos os eventos vazios. Um cliente que a estende continua compilando quando um evento novo é acrescentado.

## Revisão 4 (0.7.0, 2026-12-21)
Só acréscimos no fim do AIDL, depois de `sessionStatus`. O teste `aidlAppendsRevisionThreeAfterRevisionTwo` confere a ordem de todos os métodos até `suggestVocabulary` e que `onProgress` continua no fim do callback.
- `vocabulary()`: o vocabulário ativo do dono, em JSON versionado (`format`, `version`, `entries`). Exige a capacidade nova `vocabulary.read`.
- `suggestVocabulary(forma, significado)`: sugere um significado que o dono ensinou ao app cliente ("zap" = "whatsapp"). Exige `learning.write`. Nunca substitui o que o dono ensinou ao ELONEXT: a sugestão espera na tela de vocabulário até o dono confirmar. Responde `{"ok", "state": "candidate" | "exists" | "refused", "reason"?}`.
- SDK: `ElonextClient.REVISION` = 4 e a constante `VOCABULARY_READ`.
- Demo 0.2.0 (T57): botões "Vocabulário" e "Sugerir forma = significado"; o `hello` do demo pede `vocabulary.read` e `learning.write`. O comportamento não foi exercido num aparelho (HOMOLOGACAO 10.3).
- Assinaturas v2 e v3 no app e no demo (T57).

Manual completo para o JARVIS: [JARVIS_INTEGRATION_MANUAL.md](JARVIS_INTEGRATION_MANUAL.md). Configuração pública gerada do código: `integration/elonext-bridge.json` (`IntegrationConfig`, conferida por `IntegrationConfigTest`); certificado público: `integration/elonext-cert.pem`.
