# AUDITORIA DO INSTANT RESPONSE, 2ª RODADA

**Veredito das partes congeladas: REPROVADO.** Não há falha crítica nem alta. Mas três furos médios continuam em arquivos congelados, e cada um desmente uma linha de `docs/instant/SECURITY.md`: N1 (conta), N2 (o "sim") e N3 (escolha "Qual deles?"). As correções são de poucas linhas.
**Método:** só leitura; não executei nenhum teste, nem o `AuditTest`. `intent/` e `language/` foram vistos só no desenho.
Prefixos: CORE = `/home/user/POCO/instant-core/src/main/kotlin/com/elonext/poco/instant/`; AND = `/home/user/POCO/instant/src/main/kotlin/com/elonext/poco/instant/android/`; CMD = `/home/user/POCO/instant-core/src/main/resources/instant/commands.json`. "IE" = CORE`InstantEngine.kt`.

## Estado dos achados

| Item | Estado | Prova |
|---|---|---|
| M1 negação nas hipóteses | Parcial | IE:239-241 olha todas as hipóteses; `choice()` em IE:213 roda antes e as ignora (N3) |
| M2 "sim" por voz | Parcial | IE:205 e 450-451 exigem confiança ≥ 0,6; o filtro de "não" é furável (N2) |
| M3a mensagem como LINK | Corrigido | `CommandRegistry.kt:80`, `ActionPlanner.kt:29` |
| M3b UTILITY/CONTROL sensível | Corrigido | IE:270-275; não entra no "repete" (IE:363) |
| M3c frase protegida | Corrigido | `CommandRegistry.kt:42-50`; na consulta, `PhraseMatcher.kt:79-85` |
| M4 conta hostil | Parcial | `Calculator.kt:143` e 55 barram os casos relatados; o zero escapa (N1) |
| M5 alarme/temporizador | Corrigido | CMD:611 e 638: "Pedi ao relógio…" |
| M6 destino da mensagem | Corrigido | IE:308-315; `ResponseEngine.kt:49-53` mostra destino e texto |
| M7 "num" | Corrigido no desenho | `FastIntentEngine.kt:43-53`; reexaminar |
| B1 negação em LINK | Parcial | `FastIntentEngine.kt:111-114` cobre só o "não" final (ver Desenho) |
| B2 sucesso por perda de foco | Corrigido | AND`ScreenStarter.kt:70`; o resto está documentado |
| B3 "Cancelado" falso | Corrigido | IE:331 e 374; `ResponseEngine.kt:18` |
| B4 SMS implícito | Corrigido | AND`LinkOpener.kt:14` |
| B5 `toString` | Corrigido | `Requests.kt:30`, `Actions.kt:16` |
| B6 corridas | Parcial | cache (IE:211) e histórico/contexto (IE:107, 193) corrigidos; ver N4 e N5 |
| B7 id repetido | Corrigido como limite | `DuplicateGuard.kt:31` (256) e documento; o KDoc em `Requests.kt:14` ainda diz "nunca executa duas vezes" |
| B8 exceção do sistema | Corrigido | IE:188-191; sobra N7 |
| S1 raiz em Android antigo | Corrigido | `Calculator.kt:25-34`, sem `BigDecimal.sqrt` |
| S2 `unmute` | Corrigido | AND`AudioControl.kt:90` |
| S3 Recentes | Corrigido | `InstantActivity.kt:76` (amostra); não conferido em aparelho |

## Achados novos

**N1 (média). Zero com casas decimais ainda prende CPU e memória.** `Calculator.kt:143`, `26`
- Entrada: "calcula raiz de ((((0,0^100)^100)^100)^100)".
- `check()` só mede a escala quando `signum() != 0`. O zero chega à raiz com escala 10^8, e `toBigInteger()` tenta montar 10^(10^8). Com mais um `^100`, a escala satura perto de 2 bilhões: risco de `OutOfMemoryError`, que `catch RuntimeException` não pega.
- Roda sem prazo nem cancelamento. O caminho no código está provado; o comportamento do `BigDecimal` é conhecimento meu do JDK, e a duração não foi medida.
- Correção: em `check()`, devolver `BigDecimal.ZERO` quando `signum() == 0`. Acrescentar o caso ao teste M4.

**N2 (média). "Não" com vírgula entre as hipóteses não impede o "sim".** IE:451
- Mensagem pendente; SPEECH text="pode", confiança 0,9, alternatives=["não, pode não"]. `substringBefore(' ')` devolve "não," (com vírgula), que não está no conjunto. A composição abre.
- Também passam "nem pensar", "num pode", "cancela" e "pode não".
- Correção: separar por não letras e recusar se qualquer palavra for negação ou cancelamento.

**N3 (média). A resposta a "Qual deles?" ignora negação nas hipóteses.** IE:213 e 460-465
- "abre o free fire" com os dois instalados gera a pergunta. Depois, SPEECH text="free fire max", alternatives=["não abre o free fire max"]: abre.
- Eu já havia apontado `choice()` em M2; só a confiança foi tratada.
- Correção: passar `choice()` pelo mesmo filtro corrigido de N2.

**N4 (baixa). A corrida da pergunta antiga diminuiu, mas existe.** IE:202, 209, 303
- `turns.incrementAndGet()` e `gate.drop()` ficam fora do `lock`. Se o pedido B fizer os dois entre a comparação e o `gate.hold` de A, a pergunta de A sobrevive.
- Correção: incrementar e descartar dentro do mesmo `synchronized(lock)`.
- O teste B6 promete no nome "não deixa pergunta pendente", mas só testa `forget()`.

**N5 (baixa). `forget()` não alcança tudo que está em curso.** IE:402 e 303
- `context.offer` e `hold` não conferem `epoch`. Um pedido em andamento pode gravar a lista de aplicativos (2 min) ou o texto da mensagem (20 s) depois do `forget()`.
- Correção: conferir `epoch` nos dois pontos.

**N6 (baixa, funcional; falha para o lado seguro).** `confirm(token)` não completa mensagem de certeza média. IE:170 e 303
- SPEECH de mensagem com confiança 0,5 gera "Quis dizer…?". `confirm(token)` cria um `Trace` com `turn = 0`; a segunda pergunta não é guardada e volta "Cancelado.". Dizer "sim" funciona.
- Correção: dar um turno novo em `confirm()`.
- Parecido: em "o segundo" com certeza média, o "sim" resolve de novo pelo rótulo e, com nomes iguais, repete a pergunta em vez de abrir o escolhido.

**N7 (baixa).** `speech.speak()` (IE:194) está fora do `try`: falha da voz sai de `handle()` depois da ação executada. `IllegalArgumentException` do executor vira "Não consegui carregar os comandos." (IE:186).

**N8 (baixa).** `alternatives` não tem mais limite (IE:239), e cada hipótese custa uma interpretação completa. Pôr teto alto e, acima dele, não executar.

## SECURITY.md contra o código
- Linha 8 ("negação em qualquer hipótese também impede"): falsa em N3 e em parte de B1.
- Linha 10 ("um 'não' entre as hipóteses repete a pergunta"): falsa em N2. "Um pedido novo a descarta": quase sempre (N4).
- Linha 13 (limite de casas decimais): falsa para zero (N1).
- Linha 30 ("`forget()` apaga tudo"): falsa para pedido em curso (N5).
- Linha 9: a pergunta diz "o WhatsApp", mas sem ele instalado abre o WhatsApp Business (`LinkOpener.kt:17`). Documentar ou avisar.
- Não achei divergência nas linhas 7, 11, 12, 14 a 16, 18 e 36 a 40.

## Desenho de intent/ e language/ (não aprovado, exame posterior)
- Decidir "num" pelo contexto e negar na dúvida é um bom desenho. Recusar em empate com comando protegido também.
- Ainda aberto: "instala não o tiktok" abre a loja, porque LINK é tratado como texto livre (`FastIntentEngine.kt:116-117`).

## Tentei furar e resistiu
Pacote com `{query}` genérico ou "faz {query} joao" não toma o lugar do protegido; destino `*_message` por LINK; Telegram ou e-mail caindo no WhatsApp; comando sensível no cache ou no "repete"; reuso do código; "sim" parcial ou com confiança NaN.

**Para aprovar as partes congeladas:** corrigir N1, N2 e N3 com teste negativo de cada um, e ajustar as linhas do documento. N4 a N8 podem ficar registrados com responsável.
**Não verificado:** execução dos testes, aparelho físico, dependências, CI e R8.
