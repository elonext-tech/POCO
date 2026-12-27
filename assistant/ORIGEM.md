# Origem

`assistant/` e `app/` vieram de `elonext-tech/ELONEXT-AI-ULTRA`, do mesmo proprietário, no commit `d908e19ba115b4de95c3b4c27bdc805f457bc338` (versão 0.11.0). Aquele repositório não foi alterado.

- Ficaram de fora o servidor do computador (`knowledge-server`), o cliente de demonstração, os APKs e os relatórios históricos.
- `test-fixtures/*blind*` são conjuntos cegos: não treinar, não ajustar limiar e não editar.
- As bibliotecas nativas de `app/src/main/jniLibs` são as mesmas daquele commit. Fontes e receitas: `native-runtime/`.
- Licenças: `docs/MODEL_LICENSES.md`. A biblioteca do sherpa-onnx contém espeak-ng, GPL-3.0: uso pessoal não cria obrigação; distribuir a terceiros exige cumprir a GPL.
