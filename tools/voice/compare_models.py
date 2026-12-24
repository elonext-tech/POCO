"""Mede um modelo de reconhecimento por processo, para a memória de pico ser só dele.

Uso: compare_models.py <modelo> <pasta dos modelos> <corpus> <lista.json> <saída.json> [n] [--supressor gtcrn.onnx]
Nunca aceita lista do conjunto final: ela só é medida com o motor do produto.
"""
import argparse
import hashlib
import json
import os
import pathlib
import platform
import resource
import sys
import time

import numpy as np
import soundfile as sf

import metrics

SHERPA = ("kroko-pt", "parakeet-v3", "parakeet-ptbr", "whisper-small", "whisper-base", "omni300")
WHISPER_CPP = {"whispercpp-small-q5_1": "ggml-small-q5_1.bin", "whispercpp-base": "ggml-base.bin"}
THREADS = 2
TAIL = 32000  # 2 s de silêncio no fim: com 0,5 s o kroko-pt perde a última palavra (ver cauda.json)


def peak_mb():
    return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss // 1024


def load(name, root):
    """Devolve (transcrever, arquivos)."""
    if name in WHISPER_CPP:
        from pywhispercpp.model import Model
        path = root / "whispercpp" / WHISPER_CPP[name]
        model = Model(str(path), n_threads=THREADS, language="pt", print_progress=False, print_realtime=False, redirect_whispercpp_logs_to=None)
        return (lambda audio: " ".join(s.text.strip() for s in model.transcribe(audio))), [path]
    import sherpa_onnx as so
    d = root / name
    if name == "kroko-pt":
        files = {k: d / f"{k}.onnx" for k in ("encoder", "decoder", "joiner")}
        engine = so.OnlineRecognizer.from_transducer(**{k: str(v) for k, v in files.items()}, tokens=str(d / "tokens.txt"), num_threads=THREADS)

        def stream(audio):
            s = engine.create_stream()
            s.accept_waveform(16000, np.concatenate([audio, np.zeros(TAIL, np.float32)]))
            s.input_finished()
            while engine.is_ready(s):
                engine.decode_stream(s)
            return engine.get_result(s)
        return stream, list(files.values())
    if name.startswith("parakeet"):
        files = {k: d / f"{k}.int8.onnx" for k in ("encoder", "decoder", "joiner")}
        engine = so.OfflineRecognizer.from_transducer(**{k: str(v) for k, v in files.items()}, tokens=str(d / "tokens.txt"), num_threads=THREADS, model_type="nemo_transducer")
        paths = list(files.values())
    elif name == "omni300":
        paths = [d / "model.int8.onnx"]
        engine = so.OfflineRecognizer.from_omnilingual_asr_ctc(model=str(paths[0]), tokens=str(d / "tokens.txt"), num_threads=THREADS)
    else:
        size = name.split("-")[1]
        paths = [d / f"{size}-encoder.int8.onnx", d / f"{size}-decoder.int8.onnx"]
        engine = so.OfflineRecognizer.from_whisper(encoder=str(paths[0]), decoder=str(paths[1]), tokens=str(d / f"{size}-tokens.txt"), language="pt", num_threads=THREADS)

    def offline(audio):
        s = engine.create_stream()
        if name.startswith("whisper"):
            # O padrão do sherpa-onnx (6 fichas por segundo) corta frases em português no meio.
            s.set_option("max_tokens_per_second", "50")
        s.accept_waveform(16000, audio)
        engine.decode_stream(s)
        return s.result.text
    return offline, paths


def suppressor(path):
    import sherpa_onnx as so
    config = so.OfflineSpeechDenoiserConfig(model=so.OfflineSpeechDenoiserModelConfig(gtcrn=so.OfflineSpeechDenoiserGtcrnModelConfig(str(path)), num_threads=THREADS))
    engine = so.OfflineSpeechDenoiser(config)

    def clean(audio):
        out = engine.run(audio, 16000)
        if out.sample_rate != 16000:
            raise ValueError("supressor mudou a taxa de amostragem")
        return np.asarray(out.samples, dtype=np.float32)
    return clean


def cpu_name():
    for line in pathlib.Path("/proc/cpuinfo").read_text().splitlines():
        if line.startswith("model name"):
            return line.split(":")[1].strip()
    return platform.processor()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("model", choices=[*SHERPA, *WHISPER_CPP])
    parser.add_argument("models", type=pathlib.Path)
    parser.add_argument("corpus", type=pathlib.Path)
    parser.add_argument("listing", type=pathlib.Path)
    parser.add_argument("output", type=pathlib.Path)
    parser.add_argument("--limit", type=int)
    parser.add_argument("--max-seconds", type=float, default=30)
    parser.add_argument("--only-commands", action="store_true")
    parser.add_argument("--supressor", type=pathlib.Path)
    args = parser.parse_args()
    clips = json.loads(args.listing.read_text(encoding="utf-8"))
    if "final" in args.listing.name or any(c.get("set") == "final" for c in clips):
        sys.exit("o conjunto final não pode ser usado para comparar nem ajustar")
    clips = [c for c in clips if c.get("segundos", 0) <= args.max_seconds and (not args.only_commands or c["expect"]["kind"] == "command")]
    clips = sorted(clips, key=lambda c: hashlib.sha256(("comparacao:" + c["id"]).encode()).hexdigest())[: args.limit]
    before, started = peak_mb(), time.perf_counter()
    transcribe, paths = load(args.model, args.models)
    load_ms = (time.perf_counter() - started) * 1000
    clean = suppressor(args.supressor) if args.supressor else None
    transcribe(np.zeros(16000, np.float32))  # aquecimento fora da conta
    rows, busy, total, cpu = [], 0.0, 0.0, 0.0
    for clip in clips:
        audio, _ = sf.read(args.corpus / clip["file"], dtype="float32")
        started, cpu_started = time.perf_counter(), time.process_time()
        text = transcribe(clean(audio) if clean else audio)
        spent = time.perf_counter() - started
        cpu += time.process_time() - cpu_started
        busy, total = busy + spent, total + len(audio) / 16000
        rows.append({"id": clip["id"], "text": clip["text"], "hyp": text.strip(), "ms": round(spent * 1000), "condicao": clip.get("condicao"), "sexo": clip["sexo"], "sotaque": clip["sotaque"]})
    result = {
        "modelo": args.model, "supressor": args.supressor.name if args.supressor else None, "lista": args.listing.name,
        **metrics.error_rates([(r["text"], r["hyp"]) for r in rows]), "rtf": round(busy / total, 3), "cpuPorSegundoDeAudio": round(cpu / total, 3), "cargaDaMaquina": round(os.getloadavg()[0], 1), "audioSegundos": round(total, 1),
        "msPorFrase": metrics.latency([r["ms"] for r in rows]), "cargaMs": round(load_ms), "memoriaPicoMb": peak_mb(), "memoriaAntesMb": before,
        "arquivos": {p.name: {"bytes": p.stat().st_size, "sha256": hashlib.sha256(p.read_bytes()).hexdigest()} for p in paths},
        "ambiente": {"tipo": "computador, não é POCO", "cpu": cpu_name(), "nucleos": len(os.sched_getaffinity(0)), "threads": THREADS, "sistema": platform.platform()},
        "frasesMedidas": rows,
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print({k: result[k] for k in ("modelo", "supressor", "lista", "frases", "wer", "cer", "frasesExatas", "rtf", "cpuPorSegundoDeAudio", "cargaDaMaquina", "msPorFrase", "cargaMs", "memoriaPicoMb")}, flush=True)


if __name__ == "__main__":
    main()
