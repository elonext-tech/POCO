# Modelos compactos do APK

Dois modelos entram no APK depois de compactados aqui. Nada foi treinado: só mudou a forma de guardar os pesos.

| Modelo | Origem | O que muda | Licença |
|---|---|---|---|
| `parakeet-v3-compacto` | `parakeet-tdt-0.6b-v3-int8` do catálogo (NVIDIA Parakeet TDT 0.6B v3) | encoder em blocos de 4 bits com poucos níveis, com compensação de erro; tabela de posição para até 100 s por fala | CC-BY-4.0 |
| `supertonic-3-compacto` | `supertonic-3-int8` do catálogo (Supertone) | pesos que ainda eram float32 em `text_encoder` e `vector_estimator` passam a int8 | OpenRAIL-M |

```bash
pip install onnx onnxruntime scipy threadpoolctl soundfile kaldi-native-fbank
python3 calibrar.py ENCODER_INT8 H fleurs/pt/dev:40 fleurs/en/dev:10 fleurs/es/dev:10 fleurs/fr/dev:10
python3 quantizar.py ENCODER_INT8 H encoder.int8.onnx NIVEIS_FF NIVEIS_ATENCAO NIVEIS_CONV   # a versão usada: 3 3 3
python3 enxugar_voz.py text_encoder.int8.onnx saida/text_encoder.int8.onnx
```

A calibração usa o FLEURS `dev` (CC-BY-4.0). As falas da prova nunca entram nela. Cada resultado só vale depois da
mesma prova do original: `HumanCommandsIT` para ouvir e `OwnVoicesIT` para falar. Medidas em `reports/app/`.

## As falas da calibração

`falas.txt` lista as 70 falas usadas, uma por uma; `requisitos.txt`, as versões das ferramentas. Com outras falas o modelo sai outro, com o mesmo tamanho e outro SHA-256. Conferido: com estas, as estatísticas saem idênticas às do modelo medido (12 camadas de 194, bit a bit).

## Por que existe um conserto

A mesma receita dá um arquivo com alguns milhares de valores diferentes, em 608 milhões, quando o processador muda (AVX-512 e AVX2 arredondam
diferente). A taxa de erro é a mesma, mas o arquivo deixa de ser o que foi medido. `encoder-conserto.npz` guarda somas do arquivo certo;
`conserto.py` acha os bytes trocados e os corrige. O catálogo não muda e o SHA-256 continua decidindo. Trocou o modelo, refaça com
`conserto.py fazer ENCODER_CERTO encoder-conserto.npz`.
