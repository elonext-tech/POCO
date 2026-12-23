#!/usr/bin/env python3
"""Treina, exporta e mede os modelos de prova do Neural Engine.

Uso: python tools/models/build_models.py [--out models]
Requer: tensorflow-cpu 2.22.1, ai-edge-litert 2.3.0, ai-edge-quantizer, scikit-learn.

Nada é estimado: a qualidade vem do interpretador oficial (LiteRT) no conjunto de teste inteiro e os
arquivos .ref guardam as saídas que ele produziu. O formato .ref está descrito em models/README.md.
"""
import argparse
import hashlib
import importlib.metadata as md
import json
import math
import os
import struct
import warnings
from pathlib import Path

os.environ.update(TF_ENABLE_ONEDNN_OPTS="0", TF_CPP_MIN_LOG_LEVEL="3", CUDA_VISIBLE_DEVICES="", PYTHONHASHSEED="0")
warnings.filterwarnings("ignore")

import numpy as np  # noqa: E402
import tensorflow as tf  # noqa: E402
from ai_edge_litert import interpreter as litert  # noqa: E402
from ai_edge_quantizer import quantizer, recipe  # noqa: E402
from sklearn.datasets import load_digits  # noqa: E402
from sklearn.model_selection import train_test_split  # noqa: E402
from tensorflow.python.framework.convert_to_constants import convert_variables_to_constants_v2  # noqa: E402

SEED = 20260201
VERSION = "1.0.0"
CASES = 24
DATASET = "UCI Optical Recognition of Handwritten Digits (scikit-learn load_digits), divisão de teste"
RESOLVERS = {
    "xnnpack": litert.OpResolverType.BUILTIN,
    "builtin": litert.OpResolverType.BUILTIN_WITHOUT_DEFAULT_DELEGATES,
    "referencia": litert.OpResolverType.BUILTIN_REF,
}
# Limites sobre a probabilidade de saída (0 a 1): (máximo, média, concordância). A inclinação máxima da softmax
# é 0,25, então um erro e no logit move a probabilidade em no máximo 0,25·e.
#   FLOAT32: aritmética float32 em qualquer ordem de soma; os núcleos oficiais variam ~2e-6.
#   FLOAT16: um backend pode calcular em meia precisão; 1 ulp de um logit entre 16 e 32 é 2^-6, logo 0,0039.
#   INT4: a entrada de cada camada é quantizada em tempo de execução; os núcleos oficiais variam ~0,024.
#   INT8: um passo do logit, 0,25·escala, mais um passo da saída (1/256): calculado para cada modelo.
TOLERANCES = {"FLOAT32": (1e-3, 1e-4, 1.0), "FLOAT16": (5e-3, 5e-4, 1.0), "INT4": (0.03, 0.003, 1.0)}

def data():
    digits = load_digits()
    x = (digits.images / 16.0).astype(np.float32)[..., None]
    return train_test_split(x, digits.target, test_size=0.25, random_state=SEED, stratify=digits.target)


def cnn():
    k = tf.keras.layers
    return tf.keras.Sequential([
        tf.keras.Input((8, 8, 1)),
        k.Conv2D(16, 3, padding="same", activation="relu"),
        k.DepthwiseConv2D(3, padding="same", activation="relu"),
        k.Conv2D(32, 1, activation="relu"),
        k.MaxPooling2D(2),
        k.Conv2D(32, 3, padding="same", activation="relu"),
        k.Flatten(),
        k.Dense(64, activation="relu"),
        k.Dense(10, activation="softmax"),
    ], name="cnn")


def mlp():
    k = tf.keras.layers
    return tf.keras.Sequential([
        tf.keras.Input((8, 8, 1)), k.Flatten(), k.Dense(48, activation="relu"), k.Dense(10, activation="softmax"),
    ], name="mlp")


def train(build, x, y, epochs):
    tf.keras.backend.clear_session()
    tf.keras.utils.set_random_seed(SEED)
    model = build()
    model.compile(tf.keras.optimizers.Adam(2e-3), "sparse_categorical_crossentropy")
    model.fit(x, y, batch_size=32, epochs=epochs, verbose=0)
    return model


def converter(model):
    # Lote fixo em 1 e pesos congelados: sem dimensões dinâmicas no arquivo exportado.
    fn = tf.function(lambda x: model(x, training=False)).get_concrete_function(tf.TensorSpec([1, 8, 8, 1], tf.float32, name="image"))
    return tf.lite.TFLiteConverter.from_concrete_functions([convert_variables_to_constants_v2(fn)])


def export_fp16(model):
    c = converter(model)
    c.optimizations = [tf.lite.Optimize.DEFAULT]
    c.target_spec.supported_types = [tf.float16]
    return c.convert()


def export_int8(model, x):
    c = converter(model)
    c.optimizations = [tf.lite.Optimize.DEFAULT]
    c.representative_dataset = lambda: ([sample[None]] for sample in x[:300])
    c.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS_INT8]
    c.inference_input_type = c.inference_output_type = tf.int8
    return c.convert()


def export_int4(float_model):
    q = quantizer.Quantizer(bytearray(float_model), recipe.dynamic_wi4_afp32())
    return bytes(q.quantize().quantized_model)


def run(content, inputs, resolver):
    """Executa caso a caso; devolve entradas e saídas nativas e as saídas em valores reais."""
    it = litert.Interpreter(model_content=content, experimental_op_resolver_type=RESOLVERS[resolver], num_threads=1)
    it.allocate_tensors()
    i, o = it.get_input_details()[0], it.get_output_details()[0]
    native_in, native_out, real = [], [], []
    for sample in inputs:
        value = sample[None]
        if i["dtype"] != np.float32:
            scale, zero = i["quantization"]
            limits = np.iinfo(i["dtype"])
            value = np.clip(np.round(value / scale) + zero, limits.min, limits.max).astype(i["dtype"])
        it.set_tensor(i["index"], value)
        it.invoke()
        out = it.get_tensor(o["index"]).copy()
        native_in.append(value)
        native_out.append(out)
        real.append(out if out.dtype == np.float32 else (out.astype(np.float32) - o["quantization"][1]) * np.float32(o["quantization"][0]))
    return native_in, native_out, np.concatenate(real)


def reference_file(ins, outs):
    """Formato NEREF1, little-endian."""
    blob = b"NEREF1\0\0" + struct.pack("<iiiii", len(ins), 1, 1, ins[0].nbytes, outs[0].nbytes)
    return blob + b"".join(a.tobytes() + b.tobytes() for a, b in zip(ins, outs))


def activation_bytes(content):
    it = litert.Interpreter(model_content=content, experimental_op_resolver_type=RESOLVERS["referencia"])
    it.allocate_tensors()
    return sum(int(np.prod(t["shape"])) * np.dtype(t["dtype"]).itemsize for t in it.get_tensor_details())


def tolerance(precision, content):
    if precision != "INT8":
        return TOLERANCES[precision]
    it = litert.Interpreter(model_content=content, experimental_op_resolver_type=RESOLVERS["referencia"])
    it.allocate_tensors()
    softmax = it._get_ops_details()[-1]
    assert softmax["op_name"] == "SOFTMAX"
    logit = next(t for t in it.get_tensor_details() if t["index"] == softmax["inputs"][0])
    return math.ceil((0.25 * logit["quantization"][0] + 1 / 256) * 1000) / 1000, 0.002, 1.0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=Path(__file__).resolve().parents[2] / "models")
    out = parser.parse_args().out
    out.mkdir(parents=True, exist_ok=True)
    tf.config.experimental.enable_op_determinism()

    x_train, x_test, y_train, y_test = data()
    versions = ", ".join(f"{p} {md.version(p)}" for p in ("tensorflow-cpu", "ai-edge-litert", "ai-edge-quantizer", "scikit-learn"))
    source = f"ELONEXT, tools/models/build_models.py, semente {SEED}; dados: UCI ML Repository, load_digits do scikit-learn; {versions}"

    big, small = train(cnn, x_train, y_train, 40), train(mlp, x_train, y_train, 40)
    big_float = converter(big).convert()
    variants = [
        ("digits-cnn-fp32", "FLOAT32", big_float, None),
        ("digits-cnn-fp16", "FLOAT16", export_fp16(big), "digits-cnn-fp32"),
        ("digits-cnn-int8", "INT8", export_int8(big, x_train), "digits-cnn-fp32"),
        ("digits-cnn-int4", "INT4", export_int4(big_float), "digits-cnn-fp32"),
        ("digits-mlp-fp32", "FLOAT32", converter(small).convert(), None),
        ("digits-mlp-int8", "INT8", export_int8(small, x_train), "digits-mlp-fp32"),
    ]
    # Os primeiros casos do teste mais os mais incertos do modelo de origem: perto da decisão, erro numérico aparece.
    margin = np.sort(run(big_float, x_test, "xnnpack")[2], axis=1)
    order = np.argsort(margin[:, -1] - margin[:, -2], kind="stable")
    candidates = list(dict.fromkeys([*range(CASES // 2), *order.tolist()]))

    manifests = []
    for name, precision, content, baseline in variants:
        ins, outs, real = run(content, x_test, "xnnpack")
        accuracy = float(np.mean(real.argmax(1) == y_test))
        limit, mean_limit, agreement = tolerance(precision, content)
        spread, mean, agree = 0.0, 0.0, np.ones(len(y_test), bool)
        for other in ("builtin", "referencia"):
            alt = run(content, x_test, other)[2]
            spread, mean = max(spread, float(np.abs(alt - real).max())), max(mean, float(np.abs(alt - real).mean()))
            agree &= alt.argmax(1) == real.argmax(1)
        print(f"{name:16} {len(content):7} B  acerto {accuracy:.4f}  entre núcleos oficiais: máx {spread:.2e} média {mean:.2e} concordância {agree.mean():.4f}  limite {limit}")
        if spread > limit or mean > mean_limit:
            raise SystemExit(f"{name}: núcleos oficiais divergem mais do que a tolerância declarada")
        # Onde os próprios núcleos oficiais escolhem classes diferentes (empate) não existe resposta única a exigir.
        chosen = [c for c in candidates if agree[c]][:CASES]
        ref = reference_file([ins[c] for c in chosen], [outs[c] for c in chosen])
        (out / f"{name}.tflite").write_bytes(content)
        (out / f"{name}.ref").write_bytes(ref)
        manifests.append({
            "id": name, "version": VERSION, "task": "digit-classification", "precision": precision, "format": "tflite",
            "file": f"{name}.tflite", "sizeBytes": len(content), "sha256": hashlib.sha256(content).hexdigest(),
            "references": f"{name}.ref", "referencesSha256": hashlib.sha256(ref).hexdigest(),
            "license": "CC-BY-4.0", "source": source, **({"baseline": baseline} if baseline else {}),
            "memoryMb": math.ceil((len(content) + activation_bytes(content)) / 2**20),
            "tolerance": {"maxAbsoluteError": limit, "maxMeanError": mean_limit, "minAgreement": agreement},
            "quality": {"metric": "accuracy", "value": round(accuracy, 6), "samples": len(y_test), "dataset": DATASET},
        })
    catalog = {"schemaVersion": 1, "version": VERSION, "models": manifests}
    (out / "catalog.json").write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
