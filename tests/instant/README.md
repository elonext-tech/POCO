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

`python3 -m unittest discover -s tests/instant` confere a integridade do conjunto, não a precisão do interpretador.
