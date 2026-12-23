# AUDITORIA DE SEGURANÇA, PILAR 03, 3ª E ÚLTIMA RODADA (udp-security, somente leitura)

**VEREDITO: REPROVADO para o pilar inteiro.**
- Nenhum achado crítico ou alto. N1 a N8 estão corrigidos.
- A reprovação vem de 3 achados médios em `FastIntentEngine.kt`: P1, P2 e P3. A leitura por orações executa por padrão quando não entende o resto da frase, e o custo dela não tem teto.

**Limites desta rodada**
- Não tenho terminal. Tudo abaixo é simulação pela leitura do código. Nenhum teste foi executado por mim.
- Não conferi pelo git se os arquivos lidos são os do último commit.
- Nada foi alterado.

Prefixo dos caminhos: `/home/user/POCO/instant-core/src/main/kotlin/com/elonext/poco/instant/`

## Tabela N1 a N8, M7 e B1

| Id | Estado | Prova |
|---|---|---|
| N1 | Corrigido | `utility/Calculator.kt:142` devolve ZERO antes de checar a escala. Teste em `AuditTest.kt:82`. |
| N2 | Corrigido | `InstantEngine.kt:206`, `463-464` e `525` procuram a negação em qualquer palavra de qualquer hipótese. Teste em `AuditTest.kt:89`. Resta R3. |
| N3 | Corrigido | `InstantEngine.kt:214`: `denied` vale também para a escolha entre aplicativos. Teste em `AuditTest.kt:100`. |
| N4 | Corrigido | `InstantEngine.kt:311` e `313`: turno e `hold` sob o mesmo `lock`. Não há teste da corrida em `AuditTest`. |
| N5 | Corrigido | `InstantEngine.kt:311` (epoch no `hold`) e `412` (`offer` dentro de `whileCurrent`). O teste de `AuditTest.kt:179` cobre histórico e "repete", não `hold` nem `offer`. |
| N6 | Corrigido | `InstantEngine.kt:172` e `456`: `confirm` recebe turno e leva o aplicativo guardado. Teste em `AuditTest.kt:111`. |
| N7 | Corrigido | `InstantEngine.kt:187-190` e `195`. Não há teste específico em `AuditTest`. |
| N8 | Corrigido | `InstantEngine.kt:241`, `464` e `523`: mais de 20 hipóteses não executa. Teste em `AuditTest.kt:122`. |
| M7 | Corrigido | `intent/FastIntentEngine.kt:45-55`. Teste em `AuditTest.kt:162`. |
| B1 | Parcial | "instala não o tiktok" agora é negado (`FastIntentEngine.kt:99` e `268-277`). "instala o tiktok não, tá caro" ainda executa: ver P4. |
| Nome igual ao instalado eleva a certeza | Defeito baixo | Ver P5. O limite da transcrição é respeitado (`InstantEngine.kt:262`). |

## Achados novos, provados pela leitura

**P1, MÉDIA. Custo sem teto com muitas vírgulas** (`FastIntentEngine.kt:238-247` e `283-300`)
- **Entrada:** "k," repetido 255 vezes. São 510 caracteres e 255 letras úteis, dentro do limite de 256.
- **Caminho:**
  - Em cada pausa, `protectedClause` chama `resolve` uma vez e `clauses` chama mais duas, até a profundidade 3, sem memória de trechos já lidos.
  - O total é da ordem de 27 x C(255,3), cerca de 70 milhões de chamadas. Cada uma ainda percorre o trecho em laços.
  - O `BUDGET` de 40.000 só limita `walk` (`PhraseMatcher.kt:106`). `matcher.exhausted` só é consultado no fim (`FastIntentEngine.kt:131`).
  - `carried` (linha 176) cria outro `Reading`, com orçamento novo.
- **Impacto:** a thread do `dispatcher` fica presa. Não há prazo nem ponto de cancelamento, e `cancel()` não alcança a interpretação. Por voz, o custo se multiplica por até 21 leituras.
- **Não medido:** o tempo real. A contagem de chamadas é provada; "dezenas de segundos ou mais" é estimativa.
- **Lacuna de teste:** `FastIntentEngineTest.kt:561` não tem entrada com vírgulas repetidas.
- **Correção:** guardar o resultado por (início, fim) ou usar um contador único de `resolve` por pedido, compartilhado com `carried`. Ao esgotar, devolver `Unknown`.

**P2, MÉDIA. Correção falada é tratada como explicação, e o valor errado é executado** (`FastIntentEngine.kt:294` e `304-310`)
- **"me acorda às sete, aliás às oito"** cria alarme para as 7:00, com certeza próxima de 0,94 e sem perguntar.
- **"temporizador de 5 minutos, aliás 10 minutos"** inicia 5 minutos.
- **"me acorda às sete, nada disso"** cria o alarme.
- **Causa:** a trava de número na explicação (linha 308) só vale para VOLUME.
- **Impacto:** alarme ou temporizador errado, com resposta de sucesso.
- **Não acontece no discador:** "liga para 190, aliás 192" pede esclarecimento.

**P3, MÉDIA. Condição e relato fora da lista executam** (`FastIntentEngine.kt:297`, `313` e `318`)
- `CONDITIONS` (linha 430) é uma lista fechada, e tudo o que `resolve` não entende vira "explicação".
- **Alarme criado:** "no dia que chover, me acorda às sete"; "o médico avisou: me acorda às sete".
- **Discador aberto com o número:** "no dia que eu passar mal, liga para 190". A pessoa ainda precisa tocar em ligar.
- **Loja aberta na busca:** "a propaganda falava: instala o tiktok".
- **Dano menor (aplicativo):** "abre o zap, nada disso".
- "disse", "mandou", "se" e "quando" estão cobertos. "avisou", "escreveu", "falava" e "no dia que" não estão.

**Correção única para P2 e P3:** quando o pedido vem de `clauses` e o executor é ALARM, TIMER, DIAL ou LINK, limitar a certeza a 0,8, para perguntar antes. Aumentar listas de palavras não resolve.

**P4, BAIXA. Resto de B1** (`FastIntentEngine.kt:121`, `127`, `129` e `269-270`)
- "instala o tiktok não, tá caro" abre a loja buscando a frase inteira. O "não" fica no meio e o texto livre pula `negated`.
- Só abre a busca, não instala. Mesmo assim contradiz `/home/user/POCO/docs/instant/SECURITY.md:8`, que diz que a negação "impede a ação".
- **Correção:** em LINK, um "não" seguido de pausa ou logo antes dela nega.

**P5, BAIXA. A elevação por nome instalado apaga dúvidas que não são sobre o nome** (`InstantEngine.kt:261-263`)
- "abre o WhatsApp da loja": `belonging` (linhas 337-341) dá 0,8 justamente para perguntar. Como existe um rótulo "WhatsApp", a certeza sobe a 1 e o aplicativo abre.
- O mesmo vale para o 0,8 de palavra protegida na explicação e para verbo corrigido.
- **Correção:** elevar só quando a dúvida vier de aplicativo fora do dicionário.

**P6, BAIXA. Relato no passado executa** (`FastIntentEngine.kt:98`)
- "eu abri o WhatsApp" abre o aplicativo. `LanguageNormalizer.kt:58` remove o "eu" inicial, então a regra da linha 98 nunca vê essa frase.
- O teste existente (`FastIntentEngineTest.kt:508`) só passa por causa de "ontem".

## Resistiram na leitura
- "de jeito nenhum" depois do pedido, com ou sem vírgula.
- "me acorda às sete, não, às oito" (nega) e "..., ou melhor às oito" (ambíguo).
- "..., se chover", "..., a não ser que chova", "..., a menos que chova" e "assim que eu chegar, ...".
- "nãão liga a lanterna" e "proibido ligar a lanterna".
- Mensagem continua exigindo confirmação. Pagamento, exclusão, senha e shell não têm executor. Não encontrei frase que os transforme em ação.

## Riscos residuais, para aceite humano
- **R1:** um aplicativo fora do dicionário pode imitar o rótulo de outro. Está documentado.
- **R2 (suspeita):** `InstantEngine.kt:203-207` lê `gate.waiting()` fora do `lock` do turno. Um "sim" atrasado, em chamadas simultâneas, poderia confirmar uma pergunta mais nova. Janela muito estreita.
- **R3:** se o reconhecedor entregar "não" com til separado (Unicode decomposto), a palavra é partida em "na" e "o" e escapa de `DENIALS` (`InstantEngine.kt:464` e `524`). Correção: normalizar para NFC.

## Para aprovar
1. Corrigir P1, P2 e P3, com testes negativos usando as frases acima e "k," x 255 com `timeout`.
2. Corrigir P4 ou ajustar a linha 8 de `SECURITY.md`, para não prometer o que o código não cumpre.
3. P5 e P6 podem ficar como pendência registrada, com responsável.

Esta foi a terceira reprovação. Pela regra do papel, encerro como "não aprovado" e escalo ao security_architect e ao proprietário. A conferência das correções deve ser feita por quem não as escreveu.

**Verificações não feitas:** execução da suíte, medição de tempo, aparelho físico. O módulo Android não foi relido nesta rodada; vale a leitura da 2ª.
