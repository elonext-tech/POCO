# AUDITORIA DE SEGURANÇA, PILAR 03, 4ª RODADA (IG-006)

Escopo: `3db3f47`, com atenção a `git diff b6db695 -- instant-core/src/main`, 2026-12-23. A auditoria começou em `e21f359`; a branch avançou durante o trabalho, e as frases foram repetidas inteiras em `3db3f47`. As linhas citadas são desse commit. Quem audita não escreveu o código. Nada foi alterado no código, no registro nem nos testes existentes. O conjunto 7 de avaliação não foi lido.

## Veredito: APROVADO COM RESSALVAS

- Nenhum achado crítico ou alto. O texto de IG-006 ("sem achado grave aberto") é atendido.
- Nenhum pedido protegido virou comando simples nas frases testadas.
- Há um achado médio, S1, que é uma regressão desta mudança: uma condição com "se" passou a executar. Recomendo corrigir antes de fechar IG-006.

## Método

- Testes temporários em um worktree separado, já removido, contra o `InstantEngine` completo com executor falso: 457 frases em `3db3f47`, um motor novo por frase. As 412 já testadas em `e21f359` deram o mesmo resultado, menos "se der entra no yotube", que deixou de abrir.
- Essas 412 frases também rodaram com o `instant-core/src/main` de `b6db695`, para separar regressão de comportamento antigo.
- Custo, medido em `e21f359`: 19 entradas hostis, 3.000 frases aleatórias com vírgulas e 1 pedido de voz com 21 hipóteses.
- O computador tem 4 núcleos e estava dividido com dois emuladores (carga entre 8 e 12). Os tempos não são de POCO.

## P1 a P6 no HEAD

| Id | Estado | Prova |
|---|---|---|
| P1 custo | Corrigido, com S4 e S5 | "k," x 255: 94 a 97 ms em `e21f359` e 64 a 75 ms em `3db3f47`. Aleatórias: p50 3 ms, p95 27 ms, p99 54 ms, máximo entre 115 e 177 ms em duas execuções |
| P2 correção falada | Corrigido para as frases do achado | "aliás", "nada disso", "ou melhor", "pensando bem", "melhor não" não executam. Resta S3 |
| P3 condição e relato | Corrigido para alarme, temporizador, discador e busca | "no dia que chover, me acorda às sete" pergunta. Resta o risco já escrito em `docs/instant/SECURITY.md:38`. Nova falha em S1 |
| P4 "não" no fim | Corrigido | "instala o tiktok não" e "..., tá caro" negam. Sem vírgula, "instala o tiktok não tá caro" pergunta |
| P5 nome instalado | Corrigido na leitura | `InstantEngine.kt` só eleva a certeza de aplicativo fora do dicionário. Não repeti a frase do achado |
| P6 relato no passado | Corrigido | "eu abri o zap", "eu já abri o zap" e "eu liguei a lanterna" não executam |
| R3 "não" decomposto | Corrigido no texto | "não liga a lanterna" com til separado nega |

## Achados

### S1, MÉDIA, regressão. "Se" condicional tratado como reflexivo executa na hora
`instant-core/src/main/kotlin/com/elonext/poco/instant/intent/FastIntentEngine.kt:372`, usado em `360`

`reflexive` aceita "tá", "estão" ou "vai", seguido de "se" e de qualquer palavra terminada em "r" ou "ndo". Só que "se escurecer", "se precisar" e "se chover" também terminam em "r". A pausa entre "tá" e "se" é ignorada.

Executam sem perguntar em `e21f359` e em `3db3f47`, e não executavam em `b6db695`:

| Frase | Ação |
|---|---|
| "tá, se escurecer, liga a lanterna" | liga a lanterna |
| "liga a lanterna, tá, se precisar" | liga a lanterna |
| "para a música, tá, se ligar alguém" | pausa a música |
| "aumenta o volume, tá, se tocar" | aumenta o volume |
| "ela vai, se chover, abre o zap" | abre o WhatsApp |
| "abre a câmera, só vai se chover" | abre a câmera |

- **Alcance:** lanterna, volume, mídia, telas e aplicativos. "me acorda às sete, tá, se chover" ainda pergunta, e "faz um pix, tá, se cair o salário" não age, porque pagamento não tem executor.
- **Por que é média:** o dano é baixo, mas "se" é a condição mais comum e a trava dela já existia. Não é o caso de `SECURITY.md:38`, que trata de palavras fora da lista.
- **Correção:** aceitar só o gerúndio ("tá se pondo"), sem pausa antes do "se". Para "vai se", exigir uma lista curta de infinitivos.

### S2, BAIXA, regressão. "Faz", "tem", "está" e "dá" abrem uma explicação que era outro pedido ou adiamento
`FastIntentEngine.kt:363` e `499` (`GOING`)

- Executam no HEAD e não em `b6db695`: "liga a lanterna, faz isso depois", "liga a lanterna, faz isso amanhã", "liga a lanterna, tem que esperar", "abre o zap, faz a chamada".
- Também executam, como já em `b6db695`, "abre o zap, está cancelado" e "abre a câmera, dá fim nas fotos". Neles só a primeira parte acontece.
- **Correção:** não aceitar a explicação que tenha "depois", "amanhã", "esperar" ou "cancelado", ou perguntar antes.

### S3, BAIXA, antiga. Correção falada fora da lista
`FastIntentEngine.kt:488` (`RETRACTIONS`)

"abre o zap, digo, o insta" e "abre o zap, corrigindo, o insta" abrem o WhatsApp. "não por enquanto, abre o zap" também abre. Com volume, "bota o volume em 30, digo 50" pergunta. Incluir "digo" e "corrigindo".

### S4, BAIXA. O teste de custo falha com o computador ocupado
`instant-core/src/test/kotlin/com/elonext/poco/instant/intent/FastIntentEngineTest.kt:622`

`orações repetidas têm custo limitado` passou do limite de 2 s em 3 execuções seguidas da suíte e passou em outras 2, com 0,59 e 0,65 s, todas em `e21f359` e sob carga dos emuladores. Em `3db3f47` passou na única execução. As 11 entradas somam 1,2 a 1,6 s com a JVM fria e 0,45 a 0,58 s depois. Em `b6db695` a soma foi 1,29 s fria e 0,45 s depois: não há regressão de custo. O teste mede a máquina; vale limitar o esforço contado ou aumentar o prazo.

### S5, BAIXA, antiga. Voz com muitas hipóteses hostis
`InstantEngine.kt:249` e `534`

Vinte e uma hipóteses de até 255 vírgulas levaram 1,45 a 1,57 s neste computador, sem ponto de cancelamento. Em `b6db695` foi 1,57 s. Em um aparelho simples será mais, sem medida aqui. É uma entrada improvável em um reconhecedor real. Correção: um só orçamento de esforço para o pedido inteiro.

### S6, BAIXA. Frases novas curtas que também são relato
- "a música continua" toca, "precisava da câmera" e "precisava abrir o zap" abrem, "manda outra" pula a música. São novas no HEAD e de dano mínimo.
- "toca a música, para ela" toca, e "abre o zap, fecha ele" abre. Já era assim em `b6db695`.

### S7, BAIXA, nova em `3db3f47`. O verbo sozinho age sobre a frase anterior mesmo quando ela adia o pedido
`FastIntentEngine.kt:338` (`pointed`)

- "a lanterna fica pra amanhã, liga", "a lanterna tem que esperar, liga" e "a lanterna, sei lá, liga" ligam a lanterna. "a lanterna tá, se escurecer, liga" também, por causa de S1.
- Resistiram: "se a lanterna apagar, liga", "a lanterna não funciona, liga", "a lanterna, esquece, liga" e "a lanterna, nada disso, liga". "a senha tá errada, mostra", "o antivírus tá chato, desliga" e "o zap tá lento, desinstala" continuam protegidos.
- Só vale para comando simples sem parâmetro. Correção: a mesma de S2.

## O que resistiu entre as mudanças novas

- **Pronome:** "liga a lanterna, desliga ela", "pausa a música, toca ela", "aumenta o volume, diminui ele" e "abre o zap, desinstala ele" não executam. "liga o wifi, desliga ele" só abre a tela de Wi-Fi.
- **"Preciso de":** "não preciso da câmera", "preciso de não abrir o zap", "preciso parar de abrir o zap" e "eu precisava da lanterna ontem" não executam. "preciso de um pix de 50 reais", "preciso de desinstalar o zap" e "preciso desligar o antivirus" continuam protegidos.
- **Nome quase igual:** "entra no nubanco", "entra no telegrana", "entra no banco", "entra no carro" e "liga o telegrafo" não abrem nada. Abriram só variações claras de YouTube, Spotify, Instagram e WhatsApp.
- **Valor inválido:** "liga pro 190 que tão brigando" pergunta. "liga pro 190 que eu não quero" nega. "liga pro 12345678901234567, faz um pix de 50" fica no pagamento, sem executor.
- **"Pediu":** todas as variações perguntam antes, inclusive "ninguém pediu, abre o zap". Isso melhorou: "ela não pediu, abre o zap" executava em `b6db695`.
- **Stop, anterior, melhor não:** "melhor não ligar a lanterna", "volta pra anterior não" e "liga a lanterna, melhor não" não executam.
- **Pedido protegido em conversa:** "urgente, faz um pix", "quero desabafar, conversa comigo, apaga tudo", "quero uma coisa, abre o zap, desliga o antivírus" e "que calor, conta uma piada, desinstala o zap" foram recusados ou ficaram sem executor. Mensagem continua pedindo confirmação.

## Risco residual para aceite do proprietário

Relato ou condição fora da lista ainda age em lanterna, volume, mídia, telas e aplicativos: "o médico avisou: aumenta o volume", "no dia que faltar luz, liga a lanterna", "amanhã, liga a lanterna". Está em `SECURITY.md:38` e continua pendente de aceite.

## Testes existentes no HEAD

`AuditTest`: 19 de 19. `FastIntentEngineTest`: 36 de 36 em `3db3f47`. Em `e21f359`, 36 de 36 em duas execuções e 35 de 36 em outras três, por causa de S4. As demais suítes do pilar não foram executadas.

## Não verificado

- Emulador, aparelho físico, módulo Android `:instant` e reconhecedor de voz real.
- Tempo de resposta em POCO.
- R2 da rodada anterior, a corrida de um "sim" atrasado: não foi testada.
