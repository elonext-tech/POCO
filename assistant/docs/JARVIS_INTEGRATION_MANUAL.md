# Manual de integração JARVIS ↔ ELONEXT AI ULTRA (0.7.0, Neural Bridge revisão 4)

**Estado (21/12/2026, T58):** o proprietário autorizou a integração. Ela foi **implementada no JARVIS** na branch `agent/claude-elonext/integracao-elonext` de `elonext-tech/Javis-` (IT 3.4.0, versionCode 31), sem merge no tronco nem na main do JARVIS. O lado do IT está descrito em `INTEGRACAO_ELONEXT.md` daquele repositório. O APK do IT foi entregue **não assinado**, porque a chave oficial do JARVIS só existe no computador do proprietário; o script `scripts/sign-it.ps1` assina e confere. Nada foi testado no POCO X8 Pro: os passos estão na HOMOLOGACAO.md do JARVIS (§6) e na sessão 10 desta.

Arquivos citados:

| Arquivo | O que é |
|---|---|
| `elonext-sdk-0.7.0.aar` (módulo `android-sdk`) | SDK Android: `ElonextClient` e as interfaces AIDL compiladas |
| `android-sdk/src/main/aidl/tech/elonext/ai/sdk/IElonextBridge.aidl`, `IElonextCallback.aidl` | contrato AIDL, protocolo 1, revisão 4 |
| `integration/elonext-bridge.json` | configuração pública da integração (gerada do código e conferida por `IntegrationConfigTest`) |
| `integration/elonext-cert.pem` | certificado **público** de assinatura do ELONEXT |
| `demo-client` (`elonext-demo-client-0.2.0.apk`) | exemplo funcional, compilado, de cliente da ponte |
| `integration/jarvis/0001-elonext-brain.patch` | patch proposto para o JARVIS (revisão 3); substituído pela implementação na branch de integração do Javis- (seção 10) |

## 1. Arquitetura

- **Dois apps independentes.** O ELONEXT AI ULTRA (`tech.elonext.ai`) funciona sozinho. O JARVIS (`tech.elonext.chaves`) também. Nenhum dos dois depende do outro para abrir, falar ou executar comandos.
- **Um só cérebro carregado.** Os modelos ficam no ELONEXT, que carrega um LLM por vez num processo próprio (`elxengine`) e o descarrega quando ocioso ou sob pressão de memória (`onTrimMemory`). O JARVIS **não** carrega cópia desses modelos: pergunta pela ponte e recebe texto. O modelo local do JARVIS só carrega quando o ELONEXT não pode responder.
- **Comunicação local.** Binder do Android, dentro do aparelho. Nada passa pela internet; a ponte funciona offline.
- **Quem faz o quê.** O JARVIS mantém microfone, foco de áudio, fala, palavra de ativação e as ações que já executa. O ELONEXT recebe texto (e, com `vision`, uma imagem por descritor de arquivo) e devolve texto, fontes e, quando for o caso, uma ação sugerida. O IT 3.4.0 usa só o texto: nenhuma ação sugerida pelo ELONEXT é executada, e comandos de aparelho nunca passam pela ponte.

```
JARVIS (tech.elonext.chaves)                      ELONEXT AI ULTRA (tech.elonext.ai)
  voz, ações, modelo local reserva                   BridgeService (exportado)
        │  bindService(NEURAL_BRIDGE)                  │ identifica o chamador pelo uid do Binder
        │  hello / ask / cancel / health ───────────►  │ ClientRegistry: aprovação por capacidade
        │  ◄─────────── onPiece / onResult / onError   │ Intelligence: regras → ferramentas → memória → conhecimento → LLM
```

## 2. Identificação dos aplicativos e certificados públicos

| | ELONEXT AI ULTRA | JARVIS (IT) |
|---|---|---|
| Pacote | `tech.elonext.ai` | `tech.elonext.chaves` |
| Serviço | `tech.elonext.ai.app.BridgeService` | (cliente; não exporta serviço para a ponte) |
| Ação | `tech.elonext.ai.action.NEURAL_BRIDGE` | — |
| Certificado SHA-256 | `83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5` | `68cfe2041b0851bb2973f5028bda00c6dd8af5744683af1e170a340bc49ca29d` (chave nova de 21/12/2026; o IT até a 3.3.0 tinha `ae934569…a94e`) |
| Certificado SHA-1 | `53:49:E8:08:38:61:8D:55:48:CD:7A:E8:F8:78:3E:37:3F:0A:B8:24` | — |
| Chave pública SHA-256 | `1042b2b6c4c68c78b48dbe86bc4f5b222a32ec5f6f528fea7478e844f2d697c0` | — |
| Titular / validade | `O=ELONEXT, CN=ELONEXT AI`, RSA 4096, de 2026-12-20 a 2054-05-07 | `C=BR, O=ELONEXT, CN=JARVIS IT`, RSA 4096, de 2026-12-21 a 2126-11-27 |

- O certificado público do ELONEXT está em `integration/elonext-cert.pem`. É público: serve para conferir, não para assinar.
- O certificado do JARVIS também é público e está em `integration/jarvis-cert.pem`. Desde a 0.7.1 o ELONEXT o fixa (`IntegrationConfig.JARVIS_CERT`): o pacote `tech.elonext.chaves` com outro certificado é negado, não pode ser aprovado e perde qualquer aprovação anterior. O valor do chamador continua sendo lido do Android a cada chamada. Para ver o valor completo no computador, sobre o APK oficial do JARVIS:

  ```bash
  apksigner verify --print-certs JARVIS.apk
  ```

## 3. Autenticação: não há API key nem token

A arquitetura **não exige chave, token ou senha adicional**. A autenticação é feita nos dois sentidos pela identidade que o próprio Android garante:

1. **O JARVIS confere o ELONEXT antes de se ligar.** `ElonextClient.verifyService()` lê do Android o certificado do `tech.elonext.ai` instalado e só faz `bindService` se for `83d622d4…79a5`. Um app falso com o mesmo nome de pacote não recebe os pedidos.
2. **O ELONEXT confere o JARVIS em toda chamada.** `BridgeService` usa `Binder.getCallingUid()` → pacote único → SHA-256 do certificado atual. O cliente não informa quem é; não há campo que ele possa falsificar. Uid compartilhado e app com mais de um signatário são recusados.
3. **O proprietário autoriza.** A aprovação vale para o par pacote + certificado, capacidade por capacidade.

Inventar uma API key não acrescentaria segurança: ela ficaria dentro do APK do JARVIS, onde qualquer um a extrai, enquanto o certificado só pode ser usado por quem tem a chave privada do JARVIS. Por isso `integration/elonext-bridge.json` declara `"apiKey": false, "token": false`.

## 4. Pareamento e autorização

1. Instalar o ELONEXT 0.7.1 assinado (por cima da versão anterior, sem desinstalar).
2. No JARVIS (depois de aplicada a integração autorizada), ligar o interruptor “Cérebro ELONEXT”. Ele chama `hello([...capacidades, "rev:4"])` e fica **PENDING**, sem nenhuma capacidade.
3. No ELONEXT, abrir **Sistema › Integrações**. O pedido mostra pacote, certificado e capacidades pedidas. O cartão do JARVIS mostra “Certificado oficial do JARVIS conferido”; marcar só as capacidades desejadas e aprovar.
4. A partir daí, cada pedido é conferido contra as capacidades concedidas.

- **Revogar:** em Integrações, negar ou revogar tira todas as capacidades na hora; o próximo pedido recebe `not_approved`. Pedidos em andamento daquele cliente continuam até terminar ou ser cancelados.
- **Novo certificado:** o mesmo pacote com outra assinatura é outro cliente e começa de novo como PENDING. Para o JARVIS, só o certificado oficial é aceito; qualquer outro fica DENIED.
- **Auditoria:** registro, aprovação, negação, revogação e recusas ficam no log de auditoria do ELONEXT.
- **Sem aprovação:** `contract()`, `status()` e `health()` respondem só dados não pessoais; `ask`, `askImage`, `vocabulary` e `suggestVocabulary` são recusados.

## 5. Permissões individuais (capacidades)

| Capacidade | Permite | Recomendação para o JARVIS |
|---|---|---|
| `chat` | conversa e geração pelo modelo local do ELONEXT (inclui tradução) | recomendada |
| `knowledge.read` | Wikipédia offline e conhecimento adquirido, com fonte | recomendada |
| `vocabulary.read` | exportar o vocabulário ativo do proprietário (gírias, abreviações) | recomendada |
| `memory.read` | memórias do proprietário entram nas respostas | opcional |
| `memory.write` | gravar memórias; nunca sobrescreve uma memória do proprietário que a contradiga | opcional, desmarcada |
| `documents.read` | consultar a biblioteca de documentos, com citação | opcional |
| `reminders` | criar lembretes no ELONEXT | opcional |
| `vision` | `askImage`: descrever ou responder sobre uma imagem | opcional |
| `learning.write` | ensinar significados e sugerir vocabulário (fica como candidato até o proprietário confirmar) | opcional |
| `device.delegate` | o ELONEXT interpreta um comando de aparelho e devolve a ação para o JARVIS executar | opcional |

O aprendizado nunca muda permissões nem regras de segurança. Ações SENSITIVE pedem confirmação; FORBIDDEN não executa. Voz não é autenticação única para ação sensível.

## 6. Cobertura real de cada recurso pela ponte

Conferida no código (`Intelligence.java`, `BridgeService.java`) e registrada em `integration/elonext-bridge.json › resources`. “Parcial” e “só do proprietário” significam exatamente isso: não está disponível para o JARVIS.

| Recurso | Estado | Capacidade | Método | Observação |
|---|---|---|---|---|
| Inteligência conversacional | disponível | `chat` | `ask` | resposta em partes (`onPiece`) |
| Memória persistente | disponível | `memory.read`, `memory.write` | `ask` | em linguagem natural (“lembre que…”, “qual é meu…”); não há listagem estruturada |
| Contexto | disponível | aprovação | `ask` com `sessionId` | 24 turnos por app e sessão, em memória, separados da conversa do proprietário; somem quando o processo do ELONEXT encerra |
| Conhecimento da Wikipédia | disponível com pacote instalado | `knowledge.read` | `ask` | pacotes offline; a pesquisa online é só do proprietário |
| Biblioteca de documentos | disponível | `knowledge.read` + `documents.read` | `ask` | consulta com citação; importar documento pela ponte não existe |
| Aprendizado contínuo | **parcial** | `learning.write` | `ask`, `suggestVocabulary` | o app ensina significados e sugere vocabulário; aprendizado por estilo, avaliação e hábitos é só do proprietário |
| Gírias e abreviações | disponível | aprovação; `vocabulary.read` para exportar | `ask`, `vocabulary` | o vocabulário do proprietário expande o texto de todo pedido aprovado |
| Vocabulário compartilhado | disponível | `vocabulary.read`, `learning.write` | `vocabulary`, `suggestVocabulary` | JSON versionado; sugestão espera confirmação |
| Perfil e preferências | **parcial** | `memory.read` | `ask` | fatos do proprietário por pergunta; estilo de resposta e ajustes não saem pela ponte |
| Raciocínio | disponível | aprovação; `chat` para o modelo | `ask` | cálculos, datas e conversões sem modelo; o resto pelo modelo |
| Planejamento | **parcial** | a de cada passo | `ask` | pedidos compostos (“X e depois Y”) passo a passo; planos com confirmação, procedimentos, rotinas e automações são só do proprietário |
| Tradução | disponível | `chat` | `ask` | “traduz para o inglês: …”, sem histórico nem memórias |
| Visão computacional | disponível com modelo de visão instalado | `vision` | `askImage` | PNG, JPEG ou WebP até 16 MB, por descritor de arquivo; `contract().features.vision` diz se há modelo agora |
| Modelos locais | **uso indireto** | nenhuma para `health`/`status` | `ask`, `health`, `status` | o JARVIS usa o modelo que o ELONEXT carrega; não escolhe, baixa nem carrega modelos; sem API de embeddings |
| Lembretes | disponível | `reminders` | `ask` | o ELONEXT agenda e notifica |
| Comandos Android | **por delegação** | `device.delegate` | `ask` | rota `DELEGATE` com `action:{type:"device_action",utterance,normalized,confidence}`; o JARVIS executa com a confirmação dele; os comandos que o ELONEXT executa sozinho são só do proprietário |

“Disponível” aqui quer dizer implementado no código do ELONEXT. O comportamento pelo `ask` tem testes no host (TEST_REPORT.md); de `vocabulary()` e `suggestVocabulary()`, só o contrato e a ordem do AIDL são testados no host, e o comportamento depende do item 10.3. Nada disso está homologado no aparelho enquanto HOMOLOGACAO.md sessão 10 não tiver registro.

## 7. Métodos AIDL por revisão

Os métodos só são acrescentados ao fim (append-only): um cliente antigo mantém os códigos de transação.

| Revisão | Método | Precisa de |
|---|---|---|
| 1 | `protocolVersion()` → 1 | nada |
| 1 | `hello(List<String>)` → `{"state","granted","requested"}` | nada |
| 1 | `ask(sessionId, text, maxTokens, callback)` → id | aprovação + capacidade do pedido |
| 1 | `cancel(requestId)` | ser o dono do pedido |
| 1 | `status()` | nada (dados não pessoais) |
| 2 | `contract()` → protocolo, revisão, métodos, capacidades, recursos, limites | nada |
| 2 | `askImage(sessionId, question, pfd, mime, maxTokens, callback)` | `vision` |
| 3 | `health()` → `{"ok","busy","queued","loaded","installed","available","reason"?}` | nada |
| 3 | `capabilities()` → estado deste cliente | nada |
| 3 | `sessionStatus(sessionId)` → `{"session","open","limit"}` | nada |
| 4 | `vocabulary()` → `{"format","version","entries":[...]}` | `vocabulary.read` |
| 4 | `suggestVocabulary(form, meaning)` → `{"ok","state","reason"?}` | `learning.write` |

Callback (`oneway`): `onStage`, `onPiece`, `onResult(json)`, `onError(code, message)` e, na revisão 3, `onProgress(stage, fraction)` (só para quem declarou `rev:3` ou mais no `hello`). Cada pedido termina com exatamente um `onResult` ou um `onError`.

`onResult` traz: `requestId`, `route` (`RULE`, `TOOL`, `MEMORY`, `KNOWLEDGE`, `PLAN`, `GENERATIVE`, `DELEGATE`, `CLARIFY`, `REFUSE`, `ERROR`), `text`, `intent`, `confidence`, `sources`, `tools`, `action`, `model`, `latencyMs`, `engine` e `understood` (só quando o pedido foi lido diferente do texto enviado).

Códigos de erro: `not_approved`, `rate_limited`, `invalid`, `busy`, `timeout`, `cancelled`, `unavailable`, `internal`.

Limites: texto ≤ 4 000 caracteres, ≤ 1 024 tokens, 30 pedidos/minuto por cliente, 2 simultâneos por cliente e 8 no total, 120 s por pedido, imagem ≤ 16 MB, sessão `[A-Za-z0-9._-]{1,64}`.

## 8. Comunicação entre os apps

| Necessidade | Como está resolvida |
|---|---|
| Reconexão automática | `BIND_AUTO_CREATE`: se o processo do ELONEXT morrer, o Android religa e `onServiceConnected` chega de novo. Em `onBindingDied`, o `ElonextClient` desfaz e refaz a ligação **uma vez** (sem laço). |
| Descoberta de capacidades | `contract()` (revisão, métodos, recursos, limites) e `capabilities()` (o que este cliente pediu, recebeu e pode pedir). O SDK lê a revisão em `serviceRevision()`; chame um método só se a revisão for ≥ à dele. |
| Comunicação offline | Binder local; nenhuma rede. Pesquisa online não está disponível pela ponte. |
| Controle de permissões | aprovação por capacidade em Integrações; cada pedido é conferido. |
| Cancelamento | `cancel(requestId)`; só o dono do pedido cancela. Se o JARVIS morrer, `linkToDeath` cancela os pedidos dele. |
| Recuperação de falhas | erro sempre por `onError` com código; o JARVIS volta ao próprio modelo em `busy`, `timeout`, `unavailable`, `not_approved`, desconexão ou ELONEXT ausente/com outra assinatura. O Guardian do ELONEXT conta falhas do motor e para de tentar depois de falhas repetidas. |
| Gerenciamento de RAM | o ELONEXT mantém um LLM por vez, descarrega quando ocioso e em `onTrimMemory`. `health()` diz `busy`, `loaded`, `available` e `reason` antes de perguntar. O JARVIS só carrega o próprio modelo se o ELONEXT não responder **e** houver memória livre (o patch proposto exige ≥ 700 MB). |
| Revogação de acesso | Integrações › revogar; efeito imediato (`not_approved`). |
| Compatibilidade entre versões | protocolo 1 fixo; revisões só acrescentam métodos ao fim do AIDL e campos ao JSON. Cliente declara `rev:N` no `hello`; serviço antigo ignora. Um cliente da revisão 3 deve continuar funcionando com o serviço da revisão 4: a compatibilidade vem da ordem append-only, conferida por teste de ordem (`BridgeContractTest`); não houve teste de execução com um cliente antigo. |

## 9. Exemplo de conexão (lado do JARVIS)

O exemplo funcional e compilado é o `demo-client` (`DemoActivity.java`): conecta, verifica a assinatura, chama `hello`, `health`, `capabilities`, `ask`, `cancel`, `askImage`, `vocabulary` e `suggestVocabulary`. O trecho abaixo mostra o mesmo fluxo como o JARVIS o usaria:

```java
import tech.elonext.ai.sdk.ElonextClient;
import tech.elonext.ai.sdk.IElonextBridge;
import tech.elonext.ai.sdk.IElonextCallback;

final class ElonextBrainExample {
    static final String ELONEXT_CERT = "83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5";
    private final ElonextClient client;
    private volatile String current;

    ElonextBrainExample(android.content.Context ctx) { client = new ElonextClient(ctx, ELONEXT_CERT); }

    void start() {
        client.connect(new ElonextClient.Listener() {
            @Override public void onConnected(IElonextBridge b) {
                try {
                    // Pede o mínimo e declara a revisão que conhece. Fica PENDING até o proprietário aprovar.
                    String state = b.hello(java.util.Arrays.asList(ElonextClient.CHAT, ElonextClient.KNOWLEDGE_READ,
                        ElonextClient.VOCABULARY_READ, ElonextClient.DECLARE_REVISION));
                    android.util.Log.i("ElonextBrain", "hello: " + new org.json.JSONObject(state).optString("state"));
                } catch (Exception e) { android.util.Log.w("ElonextBrain", "hello falhou", e); }
            }
            @Override public void onDisconnected(String reason) { android.util.Log.i("ElonextBrain", reason); }
        });
    }

    /** Pergunta ao ELONEXT; em qualquer falha chama fallback (o modelo local do JARVIS). */
    void ask(String text, final java.util.function.Consumer<String> answer, final Runnable fallback) {
        IElonextBridge b = client.bridge();
        try {
            if (b == null || (client.serviceRevision() >= 3 && !new org.json.JSONObject(b.health()).optBoolean("available"))) { fallback.run(); return; }
            current = b.ask("jarvis", text, 512, new IElonextCallback.Stub() {
                @Override public void onStage(String id, String stage) { }
                @Override public void onPiece(String id, String piece) { /* mostrar enquanto chega */ }
                @Override public void onProgress(String id, String stage, float fraction) { }
                @Override public void onResult(String id, String json) {
                    current = null;
                    try { answer.accept(new org.json.JSONObject(json).optString("text")); } catch (org.json.JSONException e) { fallback.run(); }
                    // route DELEGATE traz "action": o JARVIS decide e executa com a confirmação dele. Texto nunca vira comando.
                }
                @Override public void onError(String id, String code, String message) { current = null; fallback.run(); }
            });
        } catch (Exception e) { fallback.run(); }
    }

    void cancel() { IElonextBridge b = client.bridge(); String id = current; if (b != null && id != null) try { b.cancel(id); } catch (android.os.RemoteException ignored) { } }
    void stop() { client.disconnect(); }
}
```

No manifesto do JARVIS basta:

```xml
<queries><package android:name="tech.elonext.ai"/></queries>
```

Nenhuma permissão nova. O SDK entra como dependência do AAR (`implementation files('libs/elonext-sdk-0.7.0.aar')`); como o JARVIS compila sem Gradle, o patch proposto traz as interfaces geradas pelo `aidl` (`IElonextBridge.java`, `IElonextCallback.java`).

## 10. O patch proposto e como levá-lo à revisão 4

> **Feito em 21/12/2026 (T58).** Os passos abaixo foram executados na branch `agent/claude-elonext/integracao-elonext` do Javis-. O passo 3 continua com o proprietário (assinar com `scripts/sign-it.ps1`). Além do patch, o IT 3.4.0 tem: indicador real de conexão, pedido e uso só das capacidades aprovadas, motor por pedido (memória pessoal fica no IT), `askImage`, envio de vocabulário com `suggestVocabulary` e o estado “consultando o ELONEXT” no núcleo 3D. Testes locais: `test.sh` e Robolectric 75/75.

`integration/jarvis/0001-elonext-brain.patch` (README ao lado) foi feito para a revisão 3, com `chat` e `knowledge.read`, interruptor `elonext_brain` desligado por padrão, volta ao modelo local em 20 s e verificação de ≥ 700 MB livres. Ele continua compatível com o ELONEXT 0.7.0 (revisões só acrescentam).

Depois da homologação e da autorização, numa branch autorizada do JARVIS:

1. Aplicar o patch (`git am`) e rodar os testes do JARVIS.
2. Para usar a revisão 4: regenerar `IElonextBridge.java` e `IElonextCallback.java` a partir dos `.aidl` da 0.7.0, acrescentar `vocabulary.read` (e, se o proprietário quiser, `learning.write`) ao `hello` com `rev:4`, e chamar `vocabulary()` só quando `serviceRevision() >= 4`.
3. Gerar o APK do JARVIS com a chave oficial do JARVIS (alias `jarvis`), no computador do proprietário. A assinatura do JARVIS não é tocada por este projeto.
4. No ELONEXT, aprovar o IT em Integrações com as capacidades escolhidas.

## 11. Homologação

Os passos físicos estão em HOMOLOGACAO.md, sessão 10 (10.3 cobre a ponte com o `demo-client` 0.2.0, inclusive os botões de vocabulário da revisão 4). Até lá, tudo acima é resultado de host (compilação, testes unitários, contrato), não medição no aparelho.
