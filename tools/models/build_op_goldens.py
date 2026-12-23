#!/usr/bin/env python3
"""Gera modelos de um só operador e as saídas do interpretador oficial para os testes do motor de referência.

Uso: python tools/models/build_op_goldens.py [--out neural-core/src/test/resources/ops]
Os pesos são aleatórios com semente fixa. As saídas vêm dos núcleos de referência oficiais (BUILTIN_REF), nunca de cálculo manual.
Nos modelos híbridos vêm do XNNPACK, o padrão do runtime, que quantiza a entrada de outra forma (ver HybridLinear).
"""
import argparse
from pathlib import Path

import flatbuffers
from ai_edge_litert import schema_py_generated as schema

from build_models import RESOLVERS, SEED, litert, np, quantizer, recipe, reference_file, tf

rng = np.random.default_rng(SEED)


def const(*shape, scale=0.5):
    return tf.constant(rng.normal(0, scale, shape).astype(np.float32))


def ops():
    img, big = [2, 9, 7, 4], [1, 11, 8, 3]
    n = tf.nn
    f = {}
    k, b = const(3, 3, 4, 6), const(6)
    f["conv_same_stride2"] = (img, lambda x: n.relu6(n.bias_add(n.conv2d(x, k, 2, "SAME"), b)))
    k2 = const(3, 2, 3, 5)
    f["conv_valid_dilated"] = (big, lambda x: n.conv2d(x, k2, 1, "VALID", dilations=[2, 2]))
    k3 = const(1, 1, 4, 8)
    f["conv_1x1_stride2"] = (img, lambda x: n.relu(n.conv2d(x, k3, 2, "VALID")))
    d1, b1 = const(3, 3, 4, 1), const(4)
    f["depthwise_same_stride2"] = (img, lambda x: n.relu6(n.bias_add(n.depthwise_conv2d(x, d1, [1, 2, 2, 1], "SAME"), b1)))
    d2 = const(3, 3, 3, 2)
    f["depthwise_multiplier2"] = (big, lambda x: n.depthwise_conv2d(x, d2, [1, 1, 1, 1], "VALID"))
    w, wb = const(20, 7), const(7)
    f["dense_bias_relu"] = ([3, 20], lambda x: n.relu(tf.matmul(x, w) + wb))
    f["dense_no_bias"] = ([3, 20], lambda x: tf.matmul(x, w))
    f["max_pool_same"] = (img, lambda x: n.max_pool2d(x, 3, 2, "SAME"))
    f["avg_pool_same"] = (img, lambda x: n.avg_pool2d(x, 3, 2, "SAME"))
    f["avg_pool_valid"] = (big, lambda x: n.avg_pool2d(x, [3, 2], [2, 1], "VALID"))
    f["softmax"] = ([4, 11], lambda x: n.softmax(x))
    f["logistic"] = ([4, 11], tf.sigmoid)
    f["mul_relu6"] = ([4, 11], lambda x: n.relu6(x * 4.0))
    f["relu"] = ([4, 11], n.relu)
    f["relu6"] = ([4, 11], lambda x: n.relu6(x))
    c = const(1, 1, 1, 4)
    f["add_broadcast"] = (img, lambda x: n.relu(x + c))
    f["add_same_shape"] = (img, lambda x: x + n.relu(x))
    f["mul_broadcast"] = (img, lambda x: x * c)
    f["mean_spatial"] = (img, lambda x: tf.reduce_mean(x, [1, 2]))
    f["mean_keepdims"] = (img, lambda x: tf.reduce_mean(x, [3], keepdims=True))
    f["pad"] = (img, lambda x: tf.pad(x, [[0, 0], [1, 2], [0, 3], [0, 0]]))
    return f


def appended(content):
    """Move os dados para depois do flatbuffer, como o quantizador faz em modelos maiores."""
    model = schema.ModelT.InitFromPackedBuf(content, 0)
    data = {i: bytes(bytearray(b.data)) for i, b in enumerate(model.buffers) if b.data is not None and len(b.data)}

    def pack(start):
        position = start
        for i, raw in data.items():
            model.buffers[i].data, model.buffers[i].offset, model.buffers[i].size = None, position, len(raw)
            position += -(-len(raw) // 16) * 16
        builder = flatbuffers.Builder(1024)
        builder.Finish(model.Pack(builder), b"TFL3")
        return bytes(builder.Output())

    size = -(-len(pack(1 << 20)) // 16) * 16
    return pack(size).ljust(size, b"\0") + b"".join(raw.ljust(-(-len(raw) // 16) * 16, b"\0") for raw in data.values())


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=Path(__file__).resolve().parents[2] / "neural-core/src/test/resources/ops")
    out = parser.parse_args().out
    out.mkdir(parents=True, exist_ok=True)
    names = []
    for name, (shape, fn) in ops().items():
        samples = [rng.normal(0, 1, shape).astype(np.float32) for _ in range(8)]
        signature = tf.function(fn).get_concrete_function(tf.TensorSpec(shape, tf.float32))
        # hybrid: pesos int8 e ativações float; float_io: cálculo em int8 com QUANTIZE e DEQUANTIZE nas pontas;
        # appended: dados guardados depois do flatbuffer.
        for kind in ("fp32", "int8", "hybrid", "float_io", "appended"):
            weighted = name.startswith(("conv", "dense"))
            if kind == "appended" and name != "dense_bias_relu":
                continue
            if (kind == "hybrid" and not weighted) or (kind == "float_io" and name not in ("softmax", "dense_bias_relu")):
                continue
            c = tf.lite.TFLiteConverter.from_concrete_functions([signature])
            if kind in ("int8", "float_io"):
                c.optimizations = [tf.lite.Optimize.DEFAULT]
                c.representative_dataset = lambda: ([s] for s in samples)
                c.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS_INT8]
            if kind == "int8":
                c.inference_input_type = c.inference_output_type = tf.int8
            content = c.convert()
            if kind == "hybrid":
                content = bytes(quantizer.Quantizer(bytearray(content), recipe.dynamic_wi8_afp32()).quantize().quantized_model)
            if kind == "appended":
                content = appended(content)
            it = litert.Interpreter(model_content=content, experimental_op_resolver_type=RESOLVERS["xnnpack" if kind == "hybrid" else "referencia"], num_threads=1)
            it.allocate_tensors()
            i, o = it.get_input_details()[0], it.get_output_details()[0]
            ins, outs = [], []
            for s in samples[:4]:
                if kind == "int8":
                    s = np.clip(np.round(s / i["quantization"][0]) + i["quantization"][1], -128, 127).astype(np.int8)
                it.set_tensor(i["index"], s)
                it.invoke()
                ins.append(s)
                outs.append(it.get_tensor(o["index"]).copy())
            codes = sorted({d["op_name"] for d in it._get_ops_details()} - {"DELEGATE"})
            types = sorted({t["dtype"].__name__ for t in it.get_tensor_details()})
            (out / f"{name}_{kind}.tflite").write_bytes(content)
            (out / f"{name}_{kind}.ref").write_bytes(reference_file(ins, outs))
            names.append(f"{name}_{kind}")
            print("OP", names[-1], len(content), codes, types)
    (out / "index.txt").write_text("\n".join(names) + "\n")


if __name__ == "__main__":
    main()
