"""Separa os pesos do codificador do Kroko em um arquivo à parte, sem alterar nenhum valor.

Uso: python -I kroko_mapeado.py encoder.onnx pasta-nova

Com os pesos separados e OnnxTuning(compact=true), o ONNX Runtime os mapeia do disco: eles deixam de ocupar memória própria do processo e o
Android pode recolhê-los. O resultado é obra derivada do modelo Kroko e segue a licença CC-BY-SA dele. Requer o pacote onnx 1.24.0.
"""
import hashlib
import pathlib
import sys

import onnx

source, folder = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
folder.mkdir(parents=True, exist_ok=False)
model = onnx.load(str(source))
onnx.save_model(model, str(folder / "encoder.onnx"), save_as_external_data=True, all_tensors_to_one_file=True, location="encoder.weights", size_threshold=1024)
for file in sorted(folder.iterdir()):
    print(file.name, file.stat().st_size, hashlib.sha256(file.read_bytes()).hexdigest())
