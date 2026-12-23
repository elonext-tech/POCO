# Modelos do Neural Engine

Modelos pequenos e reais usados para comprovar o engine. Treinados, exportados e medidos por `tools/models/build_models.py`
(semente fixa; duas execuções na mesma máquina geram arquivos idênticos). O catálogo é `catalog.json`.

- **Tarefa:** `digit-classification`. Entrada `[1, 8, 8, 1]` com a intensidade de 0 a 1; saída `[1, 10]` com a probabilidade de cada dígito.
- **Dados:** *Optical Recognition of Handwritten Digits*, E. Alpaydin e C. Kaynak, UCI Machine Learning Repository, CC BY 4.0,
  na cópia incluída no scikit-learn (`load_digits`, 1.797 imagens). 75% treino, 25% teste (450 imagens).
- **Licença dos modelos:** CC BY 4.0, com a atribuição acima.
- **Formato:** TFLite, esquema 3, lote fixo em 1.

## Qualidade medida

Interpretador oficial (LiteRT 2.3.0 para Python, XNNPACK) sobre as 450 imagens de teste. "Variação oficial" é a maior diferença de
probabilidade entre os três conjuntos de núcleos oficiais (XNNPACK, builtin e referência) para o mesmo arquivo.

| Modelo | Bytes | Acerto | Variação oficial | Limite aceito |
|---|---:|---:|---:|---:|
| digits-cnn-fp32 | 178.248 | 98,44% | 1,9e-6 | 0,001 |
| digits-cnn-fp16 | 92.904 | 98,44% | 2,3e-6 | 0,005 |
| digits-cnn-int8 | 52.736 | 98,44% | 0,074 | 0,079 |
| digits-cnn-int4 | 28.640 | 98,67% | 0,023 | 0,03 |
| digits-mlp-fp32 | 16.120 | 95,56% | 5,4e-7 | 0,001 |
| digits-mlp-int8 | 7.128 | 95,56% | 0,0039 | 0,039 |

A diferença de 0,2 ponto do INT4 é uma única imagem; não é um ganho de qualidade.

## De onde vêm os limites

A softmax converte um erro *e* no logit em no máximo 0,25·*e* de probabilidade.

- **FLOAT32:** cobre a ordem das somas, com folga; exige aritmética float32.
- **FLOAT16:** um backend pode calcular em meia precisão, em que um passo de um logit entre 16 e 32 vale 2⁻⁶ (0,0039).
- **INT8:** um passo do logit quantizado mais um passo da saída: 0,25·escala + 1/256, calculado para cada modelo. Os núcleos oficiais
  arredondam de formas diferentes e já consomem quase todo o limite em casos próximos do empate.
- **INT4:** pesos em 4 bits (a convolução em profundidade, 160 valores, permanece em float) e entradas de cada camada quantizadas durante a execução; o limite é a variação oficial com folga de 1,3 vez.

O erro médio também é limitado (de 0,0001 a 0,003), e a classe escolhida precisa coincidir em todos os casos.

## Referências (`.ref`)

São 24 casos por modelo: as 12 primeiras imagens de teste e as 12 em que o modelo de origem está menos seguro. São excluídas as
imagens em que os próprios núcleos oficiais escolhem classes diferentes, porque nelas não há resposta única a exigir.
As saídas vieram do interpretador oficial com XNNPACK, nunca de cálculo manual.

Little-endian: `"NEREF1\0\0"`, `int32` casos, `int32` entradas, `int32` saídas, um `int32` com o tamanho em bytes de cada entrada e
de cada saída e, por caso, os bytes das entradas seguidos dos bytes das saídas, nos tipos nativos do modelo.

## Modelos de um operador

`tools/models/build_op_goldens.py` gera, com o mesmo formato, os casos de teste por operador em `neural-core/src/test/resources/ops`.
