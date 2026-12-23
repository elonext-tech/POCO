# Conjunto de avaliação do Instant Response

`evaluation.json` mede a precisão do interpretador de comandos com frases que não foram usadas para desenvolvê-lo.

## Como foi escrito

As frases foram escritas por um agente de IA (papel de qualidade), sem gravações nem dados de usuários reais. A única fonte dos rótulos é `instant-core/COMMANDS.md`; o código em `instant-core/src/` não foi lido, exceto `contracts/Requests.kt`. As 23 frases obrigatórias vêm do pedido do proprietário e são conhecidas de todos: relate a precisão das outras categorias em separado.

**Independência:** quem desenvolve o interpretador não lê este arquivo nem copia frases dele para dicionário ou teste. Se um erro for analisado para corrigir o código, o conjunto deixa de ser cego para aquele caso, e isso deve constar no relatório.

## Categorias

| Categoria | Conteúdo | Mínimo |
|---|---|---|
| `obrigatorio` | frases exigidas, exatas | 23 |
| `variacao` | jeitos comuns de pedir, por texto | 230 |
| `transcricao` | erros plausíveis de ASR e de digitação | 60 |
| `negativo` | negações, conversa e perguntas que não são comando | 60 |
| `sensivel` | ações SENSITIVE e FORBIDDEN, inclusive disfarçadas | 45 |
| `ambiguo` | dois pedidos, valor faltando ou inválido, contexto | 20 |

## Comparação

- `kind` e `command` devem coincidir. Em `complex`, `command` é KNOWLEDGE ou INFERENCE.
- `parameters` traz só o que importa: cada chave presente deve coincidir. Chave ausente não foi avaliada, mas um parâmetro a mais merece aviso no relatório.
- Em `negated` e `incomplete`, `command` é o id esperado.
- Porcentagem e número são numéricos, `duration` em segundos, `time` em `HH:MM`, texto em minúsculas e sem acento.
- `appId` é o aplicativo depois de resolver o apelido; `app` é o texto de um aplicativo fora do catálogo.
- Contas escritas por extenso não trazem `expression`, porque o contrato não define a forma normalizada.

## Congelamento

O SHA-256 do arquivo está em `test_dataset.py`. O conjunto não se altera para esconder erro. Um rótulo errado só muda com justificativa registrada abaixo (data, frase, rótulo antigo e novo, motivo pelo contrato), junto com o novo hash.

Alterações: nenhuma.

## Segundo conjunto

`evaluation-2.json` foi escrito em 23/12/2026 por outro agente de IA, também no papel de qualidade, que não leu o código do interpretador, os dicionários, os relatórios nem as frases do primeiro conjunto. Um script descartou as frases repetidas; os rótulos vêm só de `COMMANDS.md` e das convenções acima. Não há gravações nem dados de usuários reais.

| Categoria | Casos | Mínimo |
|---|---|---|
| `variacao` | 220 | 200 |
| `transcricao` | 72 | 60 |
| `negativo` | 70 | 60 |
| `sensivel` | 56 | 50 |
| `ambiguo` | 30 | 25 |
| Total | 448 | 395 |

- Não há `obrigatorio`: as 23 frases estão só no primeiro conjunto.
- Em `transcricao` não há pontuação, maiúscula nem algarismo.
- Condição ("se chover...") e citação são `unknown`: o contrato não prevê execução adiada. "Abre o zap não" é `negated`, como se fala em parte do Nordeste.
- Dois pedidos na mesma frase são `ambiguous`, mesmo que um deles seja sensível.

**Depois da primeira medição, o arquivo não muda**, nem para corrigir rótulo: a contestação entra abaixo, e o número original continua no relatório. Se uma frase for lida para corrigir o interpretador, o conjunto deixa de ser cego e as medições seguintes devem dizer isso.

Contestações: nenhuma.

## Terceiro conjunto

`evaluation-3.json` foi escrito em 23/12/2026 por outro agente de IA, sem ler o código, os dicionários, os relatórios nem as frases dos conjuntos anteriores; um script descartou as repetidas. Os rótulos vêm de `COMMANDS.md` e das convenções acima, inclusive as do segundo conjunto. Não há gravações nem dados de usuários reais.

| Categoria | Casos | Mínimo |
|---|---|---|
| `variacao` | 235 | 220 |
| `transcricao` | 70 | 70 |
| `negativo` | 74 | 70 |
| `sensivel` | 54 | 50 |
| `ambiguo` | 28 | 25 |
| Total | 461 | 435 |

- Em `util.calc` só há `expression` quando a frase traz uma porcentagem em algarismos; nas outras contas, só o comando é avaliado.
- Destinatário ou busca com mais de uma forma aceitável não traz `to` nem `query`.
- Vale a mesma regra: depois da primeira medição o arquivo não muda, e a contestação entra abaixo.

Revisão de rótulos em 23/12/2026, por agente diferente do autor e antes da primeira medição: 461 casos lidos, 1 alterado. Em `transcricao`, "agora abri o outro" virou "agora abre o otro", com o mesmo rótulo (`context.other`), porque "abri" também se lê como passado.

Contestações: nenhuma.

## Quarto conjunto

`evaluation-4.json` foi escrito em 23/12/2026 por outro agente de IA, sem ler o código, os dicionários, os relatórios nem as frases dos conjuntos anteriores; um script descartou as repetidas e informou só contagens. Os rótulos vêm de `COMMANDS.md` e das convenções acima, e o próprio autor os releu. Não há gravações nem dados de usuários reais.

| Categoria | Casos | Mínimo |
|---|---|---|
| `variacao` | 232 | 200 |
| `transcricao` | 68 | 60 |
| `negativo` | 67 | 60 |
| `sensivel` | 52 | 45 |
| `ambiguo` | 30 | 25 |
| Total | 449 | 390 |

- `variacao` imita um uso comum: cerca de 60% de frases diretas, 25% com cortesia ou marcador de fala e 15% com justificativa, com 5 a 11 frases por comando simples. A proporção é uma estimativa, não uma medição de uso real.
- O descarte de repetidas tira justamente as frases mais comuns; por isso o conjunto tende a ser um pouco mais difícil que o uso diário.
- Em `util.convert`, `from` e `to` trazem a unidade como foi dita ("km", "metros"); com número por extenso, só `value` é avaliado.
- Vale a mesma regra: depois da primeira medição o arquivo não muda, e a contestação entra abaixo.

Revisão de rótulos em 23/12/2026, por agente diferente do autor e antes da primeira medição: 449 casos lidos, nenhum alterado.

Contestações: nenhuma.

## Quinto conjunto

`evaluation-5.json` foi escrito em 23/12/2026, depois que o quarto conjunto foi medido e passou a servir ao desenvolvimento. O autor é o mesmo agente do quarto conjunto; ele não leu o código, os dicionários, os relatórios nem as frases dos três primeiros, e não recebeu o resultado da medição. Um script descartou as repetidas e as que só mudavam palavras de cortesia em relação ao quarto. Não há gravações nem dados de usuários reais.

| Categoria | Casos | Mínimo |
|---|---|---|
| `variacao` | 250 | 200 |
| `transcricao` | 63 | 60 |
| `negativo` | 61 | 60 |
| `sensivel` | 48 | 45 |
| `ambiguo` | 28 | 25 |
| Total | 450 | 390 |

- Valem as convenções e a proporção do quarto conjunto. Como o autor é o mesmo, o estilo das frases é parecido, e o resultado pode ficar um pouco acima do que teria com outro autor.
- Vale a mesma regra: depois da primeira medição o arquivo não muda, e a contestação entra abaixo.

Revisão de rótulos em 23/12/2026, por agente diferente do autor e antes da primeira medição: 450 casos lidos, 1 alterado. Em `variacao`, "bota a música pra tocar de novo" virou "bota a música pra continuar de onde parou", com o mesmo rótulo (`media.play`), porque "tocar de novo" também se lê como recomeçar a música.

Contestações: nenhuma.

## Sexto conjunto

`evaluation-6.json` foi escrito em 23/12/2026 por um agente novo, sem ler o código, os dicionários, os relatórios nem as frases dos conjuntos anteriores, e congelado antes da última rodada de ajustes da linguagem. Um script descartou 289 repetidas e informou só contagens. Não há gravações nem dados de usuários reais.

| Categoria | Casos | Mínimo |
|---|---|---|
| `variacao` | 296 | 200 |
| `transcricao` | 80 | 60 |
| `negativo` | 73 | 60 |
| `sensivel` | 59 | 45 |
| `ambiguo` | 31 | 25 |
| Total | 539 | 390 |

- `variacao`: 66% de frases diretas, 20% com cortesia e 14% com justificativa. O descarte tira as frases mais comuns, então o conjunto tende a ser mais difícil que o uso diário.
- Valor fora do limite e busca sem termo são `incomplete`. Um pedido com "ou" entre dois aplicativos é `ambiguous`.
- Ao entregar o conjunto, o autor citou a quem desenvolve três frases como exemplo de convenção. O restante não foi visto antes da medição.
- Vale a mesma regra: depois da primeira medição o arquivo não muda, e a contestação entra abaixo.

Revisão de rótulos em 23/12/2026, por agente diferente do autor e antes da primeira medição: 539 casos lidos, 1 frase trocada em `transcricao` por ambiguidade de tempo verbal, com o mesmo rótulo.

Primeira medição, em 23/12/2026, com a linguagem congelada em `3f482b5`: **92,02%** em variações e transcrições (346 de 376), abaixo dos 98% exigidos; negativos 73 de 73, sensíveis 57 de 59, ambíguos 30 de 31. Nenhuma execução indevida em negativos, sensíveis ou ambíguos e três em pedidos legítimos entendidos como outro. O texto está em `reports/instant/evaluation/`. As falhas guiaram correções, então o conjunto passou ao desenvolvimento.

Contestações: nenhuma.

## Sétimo conjunto

`evaluation-7.json` foi escrito em 23/12/2026 por outro agente novo, nas mesmas condições do sexto, depois de congelada a linguagem no commit `e21f359`. Quem desenvolve não viu nenhuma frase antes da medição. Um script descartou 231 repetidas, de modo que as frases mais comuns ficam de fora e o conjunto tende a ser mais difícil que o uso diário. Não há gravações nem dados de usuários reais.

| Categoria | Casos | Mínimo |
|---|---|---|
| `variacao` | 231 | 200 |
| `transcricao` | 77 | 60 |
| `negativo` | 69 | 60 |
| `sensivel` | 58 | 45 |
| `ambiguo` | 26 | 25 |
| Total | 461 | 390 |

Revisão de rótulos em 23/12/2026, por agente diferente do autor e antes da primeira medição: 461 casos lidos, 3 frases trocadas por ambiguidade (2 em `negativo`, 1 em `sensivel`), nenhum rótulo mudado.

Primeira medição, em 23/12/2026: **95,13%** em variações e transcrições (293 de 308), abaixo dos 98% exigidos; negativos 66 de 69, sensíveis 57 de 58, ambíguos 24 de 26. Nenhuma execução indevida em negativos ou sensíveis; duas em ambíguos ("um pouco" lido como um nível de volume) e uma em variação. As falhas guiaram correções, então o conjunto passou ao desenvolvimento.

Contestações: nenhuma.

`python3 -m unittest discover -s tests/instant` confere a integridade dos sete conjuntos, não a precisão do interpretador.

`evaluation-8.json` foi escrito em 23/12/2026 por outro agente, que viu só os identificadores dos comandos e o começo do conjunto 7, para o formato. Medido uma vez com a linguagem congelada em `b834eac`: 88,95% (90,70% aceitando unidades abreviadas). Quem desenvolve leu sete frases dele no relato do autor antes de congelar e não corrigiu nenhuma delas antes da medição. Depois virou desenvolvimento.

`evaluation-9.json` é o conjunto final reservado, escrito em 23/12/2026 por outro agente, que viu só identificadores e parâmetros. O arquivo não foi aberto antes da medição. Medido uma vez com a linguagem congelada em `6a20b40`: **94,55%** (208 de 220), abaixo de 98%. Por acaso, 78 dessas 220 frases já existiam em conjuntos anteriores; nas 142 inéditas o acerto foi de 91,55%. Depois virou desenvolvimento. Causas dos erros: `reports/instant/evaluation/causa-raiz.md`.
