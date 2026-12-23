# Auditoria de segurança do Instant Response

Auditor: udp-security, só leitura. Texto do auditor sem alteração.

## Primeira rodada, commit `1eee92f` mais correções de linguagem em curso

AUDITORIA DE SEGURANÇA: PILAR 03 (INSTANT RESPONSE)

**Parecer: REPROVADO nesta rodada.** Não achei falha crítica nem alta: nada paga, apaga, envia, liga ou desbloqueia. Mas quatro barreiras prometidas em `docs/instant/SECURITY.md` ou `ARCHITECTURE.md` são furáveis (M1, M2, M3, M5).
**Método:** só leitura. Não executei nada (sem terminal), e as reproduções devem virar testes negativos. Não abri `tests/instant/*.json`.
Prefixos: CORE = `/home/user/POCO/instant-core/src/main/kotlin/com/elonext/poco/instant/`; AND = `/home/user/POCO/instant/src/main/kotlin/com/elonext/poco/instant/android/`; CMD = `/home/user/POCO/instant-core/src/main/resources/instant/commands.json`.

### Provado pela leitura

**M1 (média). Negação em outra hipótese de voz é ignorada quando a primeira falha.** CORE`InstantEngine.kt:224-226`
- Entrada: SPEECH, text="bzz grr trr", alternatives=["liga a lanterna", "não liga a lanterna"]. O ramo `Unknown` pega o primeiro `Command` SIMPLE sem procurar `Negated`; confiança 0,95, executa.
- Contradiz "negação em qualquer hipótese da voz também impede". O teste atual só cobre a primeira hipótese válida. Além disso, `take(4)` ignora negação da 5ª em diante.
- Correção: se qualquer hipótese for `Negated`, devolver `Unknown` antes do `when`, olhando a lista toda.

**M2 (média). "Sim" por voz confirma ação sensível sem olhar confiança nem alternativas.** `InstantEngine.kt:191` e `410-414`
- Sequência: "manda mensagem pro João dizendo oi"; depois SPEECH text="sim", alternatives=["não"], transcriptionConfidence=0.1. `reply()` lê só `request.text` e abre a composição. `choice()` (194) tem o mesmo defeito.
- Correção: em SPEECH, só aceitar "sim" com confiança suficiente e nenhuma alternativa negativa; na dúvida, perguntar de novo.

**M3 (média). Pacote externo contorna a confirmação.** Três caminhos:
- a) `CommandRegistry.kt:44,68` protege só NONE e MESSAGE, mas LINK aceita qualquer alvo (`ActionPlanner.kt:28`). Pacote: risk SIMPLE, executor LINK, arguments target="whatsapp_message" (ou "sms_message"), frase "recadinho {query}". Abre a mensagem sem confirmar e ainda entra no "repete".
- b) UTILITY e CONTROL retornam em `InstantEngine.kt:251-255`, antes da checagem de confirmação (267). Comando de pacote SENSITIVE com esses executores roda direto. Hoje o efeito é inofensivo, mas a ordem está errada.
- c) A frase repetida é comparada como texto (`CommandRegistry.kt:32-35`): "faz pix para {query}" SIMPLE/LINK vence "faz pix *" por ter mais palavras fixas. As palavras do pacote também saem do conjunto protegido (`PhraseGraph.kt:42`), liberando aproximação perto delas.
- Atenuante: só o aplicativo hospedeiro instala pacotes, e nada é enviado.
- Correção: exigir risco não SIMPLE para alvo `*_message`; checar confirmação antes do `when`; recusar pacote SIMPLE que use palavra protegida.

**M4 (média). Conta curta derruba `handle()` ou prende CPU e memória.** `Calculator.kt:93-100,125,134`
- "calcula ((((0,1^100)^100)^100)^100)^100": a escala do BigDecimal estoura e lança `ArithmeticException`. `calculate` só captura `CalculationException` (`InstantEngine.kt:327`) e `finish` só `IllegalArgumentException` (178). A exceção sai do motor e, na amostra, fecha o app (`InstantActivity.kt:67`, sem handler).
- Com um nível a menos, a escala chega a 10^8 e `format()` tenta calcular 10^(10^8), sem prazo nem cancelamento. A duração não foi medida.
- `check()` limita valor grande, não valor minúsculo. São 19 tokens, dentro de todos os limites.
- Correção: em `check()`, recusar ou zerar escala acima de ~100; converter `ArithmeticException` em `CalculationException`.

**M5 (média). Afirma sucesso sem prova em temporizador e alarme.** CMD `566` e `593`
- O executor só devolve DISPATCHED (AND`DeviceActions.kt:84-98`), mas a frase é "Temporizador de X iniciado." e "Alarme para X criado.". Se o relógio ignorar o pedido ou abrir um seletor, a pessoa confia em alarme inexistente. O estado está certo; a frase não.
- Correção: "Pedi ao relógio um alarme para X.". Rever também "Tocando." (462) e "Mensagem preparada." (769) em `dispatched`.

**M6 (média). A mensagem vai para aplicativo diferente do pedido, e a confirmação não avisa.** `ActionPlanner.kt:31`; CMD `769`
- "manda sms para o João dizendo oi", "manda mensagem no telegram para…" e "manda email…" abrem o WhatsApp. "sms" é classe de palavra, não parâmetro `app`, e não existe no dicionário: o destino SMS é inalcançável pelo catálogo de fábrica.
- A pergunta é só "Posso preparar a mensagem?", sem destino nem texto.
- Correção: dizer destino e texto na confirmação; recusar destino não suportado.

**M7 (média). Negação "num" se perde fora do início.** `LanguageNormalizer.kt:182` e `16`; `PhraseMatcher.kt:206`
- "mano num abre o zap", "por favor num abre o zap": vira "em", que é palavra pulada, e abre com confiança 0,96. "num abre o zap" sozinho está coberto por teste.
- Correção: decidir "num" depois de retirar a cortesia, ou tratar "num" + verbo do catálogo como negação.

**Baixas**
- B1. "instala o tiktok não" abre a loja: negação ignorada em LINK (`FastIntentEngine.kt:76,187`).
- B2. CONFIRMED por coincidência: AND`ScreenStarter.kt:69-71` aceita qualquer perda de foco em 1,5 s (Home, cortina de notificações, seletor) e responde "WhatsApp aberto.".
- B3. "Cancelado." pode ser falso: cancelar durante essa espera de 1,5 s não desfaz a tela já aberta (`InstantEngine.kt:292`).
- B4. SMS sai por intent implícita com o texto (`LinkOpener.kt:11`); outro app que atenda `smsto` pode recebê-lo se escolhido. Usar o app de SMS padrão. O documento diz "https", mas esse link é `smsto:`.
- B5. `Action.Dial`, `Parameter.Text` e `Interpretation.Command` são data class: `toString()` expõe número e frase se o hospedeiro registrar em log. `SafeLink` e `InstantResult` já mascaram.
- B6. Corridas:
  - pedido A ainda em interpretação pode criar pergunta depois de B tê-la descartado (192 contra 268);
  - `kit` lido antes da geração do cache (193/197) pode guardar resultado de apelido antigo;
  - `forget()` não impede que um pedido em curso grave contexto e histórico depois.
- B7. O mesmo id volta a executar após 64 ids novos (`DuplicateGuard.kt:20`); o documento diz "uma vez".
- B8. Falha do PackageManager em `installed()` não é capturada e sai de `handle()`.

### Suspeitas (exigem aparelho)
- S1. "raiz de 16" usa `BigDecimal.sqrt` (`Calculator.kt:112`). Pelo que lembro, a API só existe no Android 13+; com minSdk 27 e sem desugaring configurado, daria `NoSuchMethodError`. Testar em API 27 a 32; gravidade média se confirmada.
- S2. `unmute` descarta o resultado da espera e pode devolver CONFIRMED ainda mudo (`AudioControl.kt:90-93`).
- S3. Amostra: reabrir pelos Recentes pode reentregar o comando da homologação (`InstantActivity.kt:54`).

### Barreiras que resistiram
- FORBIDDEN e NONE: recusados antes de qualquer executor, inclusive por cache, contexto e confirmação.
- Aproximação: nunca gera SENSITIVE/FORBIDDEN (`PhraseMatcher.kt:177`, `ConfidenceEngine.kt:18`); palavras coladas também não.
- Token: aleatório, uso único sob trava, com prazo; dois "sim" simultâneos executam uma vez. "Sim" parcial (final=false) sai antes de tudo.
- "Repete", "mais", "outro" e cache passam de novo pela autorização e não guardam sensível de fábrica. Dois pedidos viram pergunta.
- Mesmo id em concorrência: atômico, dentro dos 64 últimos.
- DeepLinks: não achei injeção de parâmetro, usuário@host, porta, fragmento, `intent:`, `/redirect` nem `..`. `validate()` não tem chamador em produção.
- Discador: `*` e `#` não chegam; só ACTION_DIAL. "disca #123#" apenas preenche 123.
- 1 MB: a leitura para em 1.024 caracteres (sobram cópias lineares). Não achei regex catastrófica.
- Android: biblioteca sem componente exportado, sem PendingIntent, receiver NOT_EXPORTED na API 33+ e avisos protegidos antes. O atalho da amostra exige DUMP, e a tela aberta diretamente ignora os extras. Diagnóstico e dump sem frase, app ou número.

### Risco residual para aceite humano
- App fora do dicionário (ex.: vários bancos) é aberto pelo rótulo, que pode ser imitado.
- "Não, abre o zap" (com vírgula) executa por decisão de projeto.

**Não verificado:** execução de testes, comportamento em aparelho/HyperOS, dependências, CI e R8.
**Ordem sugerida:** M1, M2, M4, M3, M5, M7, M6, cada um com teste negativo; depois S1 em API 27 a 32.
