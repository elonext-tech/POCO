# Integração do Instant Response

## Usar

```kotlin
class App : Application() {
    lateinit var executor: AndroidActionExecutor
    val poco by lazy { PocoEngineFactory.create(this) }
    val instant by lazy { InstantResponseFactory.create(this, poco, executor) }

    override fun onCreate() {
        super.onCreate()
        executor = AndroidActionExecutor(this)   // antes da primeira tela
    }
}

val result = app.instant.handle(InstantRequest("abre o zap"))
show(result.response)                            // "Abrindo o WhatsApp."
```

O executor nasce em `Application.onCreate` porque é acompanhando as telas que ele sabe se o Android permite abrir outro aplicativo e se a abertura aconteceu. Use uma instância de cada por processo. `warmUp()` lê o catálogo antes do primeiro pedido.

## Estados

| Estado | Significado |
|---|---|
| DONE | Efeito lido do sistema, ou pergunta respondida |
| DISPATCHED | O Android aceitou; não há prova do efeito |
| NEEDS_CONFIRMATION | Sensível: chame `confirm(token)` ou envie "sim" em até 20 segundos |
| NEEDS_CLARIFICATION | Faltou um valor, há várias opções ou a frase ficou em dúvida |
| NEEDS_USER | A tela oficial foi aberta para a pessoa concluir |
| REFUSED, UNAVAILABLE, FAILED | Recusado, impossível agora ou falhou; `error.reason` diz o motivo |
| CANCELLED, IGNORED | Interrompido; negação, repetição ou transcrição parcial |

## Voz (pilar 07)

O reconhecedor envia `InstantRequest(text, id, InputSource.SPEECH, alternatives, transcriptionConfidence, final)`:

- `id` identifica a fala: a mesma fala nunca executa duas vezes.
- `final = false` nunca executa.
- `alternatives` ajuda quando a primeira hipótese não é entendida. Se uma delas for uma negação, o motor não executa e pergunta.
- `SpeechOutput` recebe a resposta pronta para falar.

O tempo do reconhecimento de voz não entra nas medições deste pilar.

## Comandos e apelidos novos

```kotlin
instant.addAlias("verdinho", "whatsapp")
instant.addCommands(CommandPack(version = 1, commands = listOf(
    CommandDefinition("casa.brilho", listOf("mexer no brilho"), executor = ExecutorKind.PANEL, arguments = mapOf("panel" to "DISPLAY")),
)))
```

As frases são escritas já normalizadas: minúsculas, sem acento e sem cortesia ("quero", "por favor"). Um pacote inválido, repetido ou que rebaixe o risco é recusado inteiro, sem mudar nada. O pacote só pode vir do próprio aplicativo; não há download.

## Pedidos complexos

Implemente `Specialist` e passe em `neural` (criação, resumo, conversa) ou `knowledge` (perguntas). Sem ele, a pessoa ouve que o recurso ainda não está instalado. Hoje nenhum dos dois existe: o Neural Engine executa modelos, mas não tem modelo de linguagem.

## Homologação física

Instale o WhatsApp e o Free Fire, deixe uma música tocando, desbloqueie a tela, conecte um aparelho com depuração e rode:

```bash
python3 tools/homologation/instant_physical.py
```

O roteiro fala 26 comandos ao aplicativo de teste e confere pelo próprio Android qual tela abriu. Depois mede tempos e memória. Ele cria um alarme às 7h e um temporizador, que você apaga depois. O consumo só é medido com ADB por Wi-Fi e o aparelho fora da tomada. `--rehearsal` aceita emulador e nunca produz evidência física.

Se o WhatsApp ou o Free Fire não estiver instalado, IR-008.4 fica como não medido. Sem música tocando, IR-011.3 também.
