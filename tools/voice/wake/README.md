# Detector leve de nomes: como refazer

Arquivos do aplicativo: `app/src/main/assets/wake/embed.onnx` (descreve o som) e `names.bin` (nomes treinados aqui). Código: `LightWakeSpotter`.

Numa pasta de trabalho vazia, crie ligações: `work` (esta pasta), `modelos` (Kokoro e Supertonic 3), `voz` (Common Voice pt em `cv/`, FLEURS em `multi/pt_br`, ruído do DEMAND em `corpus/noise`), `tsv` (listas do Common Voice), `corpus-projeto` (`reports/voice/corpus`) e `noise` (outros ruídos do DEMAND em 16 kHz). Em `gse` ponha o `model.onnx` original. Crie também `tts` e `cv`. Python com numpy, scipy, soundfile, onnx, onnxruntime, sherpa-onnx, phonemizer-fork e espeakng-loader.

1. `export_embed.py`: tira do modelo do Google só a parte que recebe o log-mel.
2. `gen.py super|kokoro` e `gen2.py 1|2 1300` (misturas das vozes de treino do Kokoro): vozes sintéticas. `lists.py` diz que voz treina, ajusta e testa.
3. `cvload.py train 14`, `cvload.py dev 10` e `negstream.py dev`, `cvload.py test 10`: fala sem os nomes, com locutores separados. Os locutores das listas finais do projeto ficam fora.
4. `build.py` e `build.py train kokoro 12`, `super 9`, `mix1 10` e `mix2 10`: exemplos com sala, volume, tom e ruído sorteados.
5. `run_heads.py` três vezes (`96,48 10 6000 a 1`, `128,64 10 7000 b 1`, `96,48 10 6000 c 3`), `ens.py final a b c` junta, `run_eval.py final .1 kokoro,super` escolhe os limiares no ajuste e mede no teste.
6. `run_custom.py kokoro,super treina`: nome gravado pela pessoa.
7. `export.py`: grava `names.bin` e o gabarito que o teste em Java confere.

`pk.py` e `Julga.java` medem o reconhecedor completo nos mesmos sons.

As vozes que dizem os nomes são sintéticas. O resultado não prova o acerto com pessoas nem no celular.

Medida desta versão, em 65 falas de vozes que não treinaram, sem ruído / ruído a 10 dB: Elonext 100% / 98%, Jarvis 88% / 92%, Assistente 97% / 95%, IT 69% / 68% (nome curto acerta menos; a gravação de quem usa soma ao pronto). A versão anterior acertava Jarvis limpo em 92%: esta erra 3 falas a mais em 65. Falsos dos três nomes prontos em 12,3 h de fala: 0,24 por hora. Parte das falas de teste veio de duas vozes de outro sintetizador, usadas só para medir e que não estão nestes roteiros.
