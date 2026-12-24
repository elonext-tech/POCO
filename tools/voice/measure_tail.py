"""Quanto silêncio o kroko-pt precisa receber no fim para não perder a última palavra.

Uso: measure_tail.py <pasta dos modelos> <corpus> <ajuste.json> <saída.json>. Só o conjunto de ajuste.
"""
import json
import pathlib
import sys

import numpy as np
import sherpa_onnx
import soundfile as sf

import metrics

TAILS = (0.5, 1.0, 2.0, 3.0)


def main():
    models, corpus, listing, output = map(pathlib.Path, sys.argv[1:5])
    clips = [c for c in json.loads(listing.read_text(encoding="utf-8")) if c["segundos"] <= 7]
    if any(c["set"] != "ajuste" for c in clips):
        sys.exit("só o conjunto de ajuste")
    d = models / "kroko-pt"
    engine = sherpa_onnx.OnlineRecognizer.from_transducer(encoder=str(d / "encoder.onnx"), decoder=str(d / "decoder.onnx"), joiner=str(d / "joiner.onnx"),
                                                          tokens=str(d / "tokens.txt"), num_threads=2)
    results = []
    for seconds in TAILS:
        pairs = []
        for clip in clips:
            audio, _ = sf.read(corpus / clip["file"], dtype="float32")
            s = engine.create_stream()
            s.accept_waveform(16000, np.concatenate([audio, np.zeros(int(16000 * seconds), np.float32)]))
            s.input_finished()
            while engine.is_ready(s):
                engine.decode_stream(s)
            pairs.append((clip["text"], engine.get_result(s)))
        wrong = sum(metrics.normalize(a)[-1:] != metrics.normalize(b)[-1:] for a, b in pairs)
        results.append({"silencioFinalSegundos": seconds, **metrics.error_rates(pairs), "ultimaPalavraErrada": wrong})
        print(results[-1], flush=True)
    output.write_text(json.dumps({"schemaVersion": 1, "modelo": "kroko-pt", "conjunto": "ajuste, voz humana", "medicoes": results}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
