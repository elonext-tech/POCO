"""Variantes difíceis da voz humana: ruído real a 20, 10, 5 e 0 dB e fala 20 e 30 dB mais baixa.

Uso: build_noisy.py <corpus> <relatórios>. O conjunto final usa gravações de ruído que o de ajuste não usa.
"""
import hashlib
import json
import pathlib
import sys

import soundfile as sf

from build_corpus import order
from mix import add_noise, quieter, read_noise

SNRS, DROPS = (20, 10, 5, 0), (20, 30)
NOISES = {"ajuste": "ab", "final": "cd"}


def main():
    corpus, reports = map(pathlib.Path, sys.argv[1:3])
    lock_path = reports / "trava-variantes.json"
    if lock_path.exists():
        sys.exit("variantes já travadas")
    lock = {}
    noises = {letter: read_noise(corpus / "noise" / f"ruido-{letter}.wav") for letter in "abcd"}
    for name, count in (("ajuste", 40), ("final", 60), ("comandos-ajuste", None), ("comandos-final", None)):
        clips = json.loads((reports / f"{name}.json").read_text(encoding="utf-8"))
        side = name.split("-")[-1]
        if count:
            pool = [c for c in clips if c["origem"] == "common-voice-22-pt"]
            by_sex = {s: sorted((c for c in pool if c["sexo"] == s), key=lambda c: order("ruido:" + c["id"])) for s in ("F", "M")}
            chosen = by_sex["F"][: count // 2] + by_sex["M"][: count // 2]
        else:
            chosen = [c for c in clips if c["expect"]["kind"] == "command"]
        list_name = f"variantes-{name}"
        (corpus / list_name).mkdir(exist_ok=True)
        rows = []
        for i, clip in enumerate(chosen):
            audio, _ = sf.read(corpus / clip["file"], dtype="float32")
            versions = [({"snr": None, "reducaoDb": 0}, audio)]
            letter = NOISES[side][i % 2]
            versions += [({"snr": s, "reducaoDb": 0, "ruido": f"ruido-{letter}"}, add_noise(audio, noises[letter], s, clip["id"])) for s in SNRS]
            versions += [({"snr": None, "reducaoDb": d}, quieter(audio, d)) for d in DROPS]
            for extra, data in versions:
                tag = f"snr{extra['snr']}" if extra["snr"] is not None else f"menos{extra['reducaoDb']}" if extra["reducaoDb"] else "limpo"
                target = corpus / list_name / f"{clip['id']}-{tag}.wav"
                sf.write(target, data, 16000, subtype="PCM_16")
                keep = {k: clip[k] for k in ("text", "expect", "sexo", "sotaque", "set", "speaker", "origem", "licenca") if k in clip}
                rows.append({"id": target.stem, "clipe": clip["id"], "file": f"{list_name}/{target.name}", **keep, "condicao": tag, **extra,
                             "wavSha256": hashlib.sha256(target.read_bytes()).hexdigest()})
        text = json.dumps(rows, ensure_ascii=False, indent=1) + "\n"
        for folder in (corpus, reports):
            (folder / f"{list_name}.json").write_text(text, encoding="utf-8")
        lock[f"{list_name}.json"] = {"sha256": hashlib.sha256(text.encode()).hexdigest(), "clipes": len(rows)}
        print(list_name, len(rows))
    sources = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted((corpus / "noise").glob("*.wav"))}
    lock_path.write_text(json.dumps({"schemaVersion": 1, "ruido": "DEMAND, CC-BY-4.0, voice-biomarkers/DEMAND-acoustic-noise", "fontes": sources, "listas": lock},
                                    ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
