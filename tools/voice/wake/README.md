# Detector leve de nomes: como refazer

Arquivos do aplicativo: `app/src/main/assets/wake/embed.onnx` (descreve o som) e `names.bin` (nomes treinados aqui). Código: `LightWakeSpotter`.

Numa pasta de trabalho vazia, crie ligações: `work` (esta pasta), `modelos` (Kokoro, Supertonic 3 e Piper pt-BR), `voz` (Common Voice pt em `cv/`, FLEURS em `multi/pt_br`, ruído do DEMAND em `corpus/noise`), `tsv` (listas do Common Voice), `corpus-projeto` (`reports/voice/corpus`), `noise` (outros ruídos do DEMAND em 16 kHz) e `dl` (voz `en_US-libritts_r-medium` do Piper). Em `gse` ponha o `model.onnx` original. Crie também `tts` e `cv`. Python com numpy, scipy, soundfile, onnx, onnxruntime, sherpa-onnx, phonemizer-fork e espeakng-loader.

1. `export_embed.py`: tira do modelo do Google só a parte que recebe o log-mel.
2. `gen.py piperpt|libri|super|kokoro`: vozes sintéticas. `lists.py` diz que voz treina, ajusta e testa.
3. `cvload.py train 14`, `cvload.py dev 10` e `negstream.py dev`, `cvload.py test 10`: fala sem os nomes, com locutores separados. Os locutores das listas finais do projeto ficam fora.
4. `build.py` e `build.py train kokoro|super N`: exemplos com sala, volume, tom e ruído sorteados.
5. `run_heads.py CAMADAS 10 PASSOS NOME [SEMENTE]` três vezes, `ens.py final A B C` junta, `run_eval.py final .1 kokoro,piperpt,super` escolhe os limiares no ajuste e mede no teste.
6. `run_custom.py kokoro,piperpt,super treina`: nome gravado pela pessoa.
7. `export.py`: grava `names.bin` e o gabarito que o teste em Java confere.

`pk.py` e `Julga.java` medem o reconhecedor completo nos mesmos sons.

As vozes que dizem os nomes são sintéticas. O resultado não prova o acerto com pessoas nem no celular.
