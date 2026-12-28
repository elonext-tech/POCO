# Avaliação independente (T30 intenção, T34 RAG)

Esta pasta recebe perguntas inéditas escritas pelo proprietário ou por uma pessoa indicada por ele (BLOCKERS B9). Elas medem o ELONEXT sem contaminar os conjuntos de treino e de desenvolvimento. Nenhum agente lê, edita ou treina com esses arquivos. O executor mostra só números agregados.

## 1. Quem escreve e como

- Escreva frases como você falaria com o ELONEXT no dia a dia: com gírias, erros de digitação e frases incompletas.
- Não copie frases dos documentos do repositório nem de respostas anteriores do ELONEXT.
- Não mostre o arquivo a nenhum agente antes da avaliação. Também não o cole no chat: o chat é lido pelo agente.
- Quantidade mínima: 150 frases de intenção (pelo menos 6 por intenção) e 60 perguntas de RAG (pelo menos 15 sem resposta nos documentos).

## 2. Formato

Arquivos de texto UTF-8. Uma linha por frase, com os campos separados por TAB. Linhas que começam com `#` são comentários.

### Intenção: `intents-AAAAMMDD-blind.tsv`

```
intencao<TAB>frase
```

Intenções válidas:
- `chat`: conversa livre ou pergunta geral sem fonte;
- `math`: conta;
- `convert`: conversão de unidade;
- `datetime`: data e hora;
- `memory_store`: guardar algo;
- `memory_recall`: perguntar algo guardado;
- `memory_forget`: esquecer;
- `reminder`: lembrete;
- `translate`: tradução;
- `summarize`: resumo;
- `knowledge`: pergunta de conhecimento;
- `device_action`: comando do aparelho;
- `greeting`: cumprimento;
- `thanks`: agradecimento;
- `feedback_negative`: crítica à resposta;
- `feedback_positive`: elogio à resposta;
- `identity`: quem é você ou quem sou eu;
- `cancel`: cancelar ou desistir.

### RAG: `rag-AAAAMMDD-blind.tsv` com a pasta `rag-AAAAMMDD-corpus/`

```
documento_esperado<TAB>pergunta
```

- `documento_esperado` é o nome do arquivo, dentro de `rag-AAAAMMDD-corpus/`, que responde à pergunta.
- Use `-` quando nenhum documento responde: o certo é o ELONEXT dizer que não encontrou.
- A pasta do corpus aceita `.txt` e `.md`, escritos ou escolhidos por você, sem dados sensíveis.

## 3. Entrega sem contaminação

1. Coloque os arquivos nesta pasta, num clone seu do repositório.
2. Rode `python3 scripts/independent-eval.py freeze test-fixtures/independent/<arquivo>`. O script confere o formato e grava o SHA-256, a quantidade de linhas e a data em `MANIFEST.json`. A saída mostra só contagens.
3. Faça um commit com o arquivo, o corpus e o `MANIFEST.json`, com a mensagem `avaliação independente: <arquivo>`, e envie.
4. Na conversa, diga apenas: "avalie o conjunto <arquivo>".

O agente roda `python3 scripts/independent-eval.py run <arquivo>`. Esse comando:
- recusa avaliar com mudanças sem commit no código, para o resultado apontar um commit exato;
- confere que o hash é o do congelamento; arquivo alterado depois não é avaliado;
- exclui e conta, sem mostrar, as frases quase iguais (Jaccard ≥ 0,75) a qualquer frase de treino ou de desenvolvimento;
- mede o modelo do commit atual e mostra só os números: acurácia, precisão nas respostas confiantes e acertos por intenção; no RAG, acerto do documento, abstenção correta e precisão;
- grava em `MANIFEST.json` o commit avaliado e o resultado, e o agente o copia em `docs/INDEPENDENT_EVAL.md`.

## 4. Regras depois da medição

- Uma avaliação por conjunto. Depois de qualquer mudança feita por causa do resultado, o mesmo conjunto deixa de ser independente. Uma nova medição nele é registrada como "reavaliação, não independente".
- Nenhuma frase do conjunto vira semente, exemplo, regra ou limiar.
- As metas (95 %) só contam como atingidas num conjunto avaliado uma única vez.
- Resultado de host não é resultado no aparelho.

## 5. Proteções

- O hook `protect-files.sh` bloqueia edição de `*blind*`. O hook `protect-independent.sh` bloqueia que as ferramentas Read e Grep do agente abram esta pasta. Só este README fica liberado.
- O executor `IndependentEvalTest` só imprime agregados. Sem `-Delx.independent` ele pula e não conta como aprovado.
- Detalhes do que é medido: [docs/INDEPENDENT_EVAL.md](../../docs/INDEPENDENT_EVAL.md).
