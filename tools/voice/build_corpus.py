"""Refaz o corpus de voz humana do Pilar 07 a partir dos arquivos públicos. O áudio nunca entra no Git.

Uso: build_corpus.py <pasta com cv/*.tar> <pasta com *.tsv do CV> <pasta fleurs com test/ e test.tsv> <saída> <relatórios>

Conjuntos "ajuste" e "final" não têm locutor do Common Voice em comum. O FLEURS não informa o locutor,
por isso só aparece no conjunto final.
"""
import csv
import datetime
import hashlib
import json
import pathlib
import subprocess
import sys
import tarfile

import numpy as np
import soundfile as sf

import labels
from cv_index import FOREIGN, SPLITS, load, plain, speaker_hash, tar_index

SEED = "pilar07-corpus-v1"
PER_SPEAKER = {"final": {"F": 8, "M": 3, "não declarado": 2}, "ajuste": {"F": 6, "M": 3, "não declarado": 2}}
QUOTA = {"final": {"F": 100, "M": 100, "não declarado": 50}, "ajuste": {"F": 40, "M": 50, "não declarado": 30}}
FLEURS_CLIPS = 150
CV_LICENSE, FLEURS_LICENSE = "CC0-1.0", "CC-BY-4.0"


def order(value):
    """Ordem pseudoaleatória que não muda entre execuções."""
    return hashlib.sha256(f"{SEED}:{value}".encode()).hexdigest()


def sha(path):
    return hashlib.sha256(pathlib.Path(path).read_bytes()).hexdigest()


def undeclared(tsv_dir, index, known):
    """Clipes de locutor sem país declarado. Só entram nos comandos, marcados e contados à parte."""
    rows = []
    for name in ("validated", "other"):
        with open(pathlib.Path(tsv_dir) / f"{name}.tsv", encoding="utf-8", newline="") as stream:
            rows += [{**r, "source": name} for r in csv.DictReader(stream, delimiter="\t", quoting=csv.QUOTE_NONE) if r["path"] in index]
    foreign = {r["client_id"] for r in rows if "Portugal" in r["variant"] or FOREIGN.search(plain(r["accents"]))}
    genders = {"male_masculine": "M", "female_feminine": "F"}
    return [{
        "id": r["path"][:-4], "speaker": speaker_hash(r["client_id"]), "text": r["sentence"].strip(),
        "sexo": genders.get(r["gender"], "não declarado"), "sotaque": "origem não declarada",
        "source": r["source"], "validated": r["source"] == "validated",
    } for r in rows if r["client_id"] not in foreign and r["path"][:-4] not in known]


def assign_sides(clips, split_of):
    """Cada locutor fica de um lado só. Quem está na parte de teste do CV vai para o final."""
    in_test, sexo = set(), {}
    for clip in clips:
        sexo[clip["speaker"]] = clip["sexo"]
        if split_of[clip["id"] + ".mp3"][0] == "test":
            in_test.add(clip["speaker"])
    side = {}
    for speaker in sexo:
        if speaker in in_test:
            side[speaker] = "final"
        else:
            limit = 0x80 if sexo[speaker] == "F" else 0x55
            side[speaker] = "final" if int(order(speaker)[:2], 16) < limit else "ajuste"
    return side


def general(clips, side, name):
    """Frases de 3 a 14 palavras, sem número em algarismo nem lista de termos, já validadas por ouvintes."""
    pool = [c for c in clips if side[c["speaker"]] == name and c["validated"] and 3 <= len(c["text"].split()) <= 14
            and not any(ch.isdigit() for ch in c["text"]) and c["text"].count(",") < 3 and labels.label(c["text"]) is None
            and labels.key(c["text"]) not in labels.AMBIGUOUS]
    chosen = []
    for sexo, quota in QUOTA[name].items():
        groups = {}
        for clip in sorted((c for c in pool if c["sexo"] == sexo), key=lambda c: order(c["id"])):
            people = groups.setdefault(clip["sotaque"], {}).setdefault(clip["speaker"], [])
            if len(people) < PER_SPEAKER[name][sexo]:
                people.append(clip)
        # Uma rodada por sotaque, uma pessoa de cada vez, até a cota.
        queues = {}
        for accent, people in groups.items():
            ranked = sorted(people, key=order)
            most = max(len(p) for p in people.values())
            queues[accent] = [people[p][i] for i in range(most) for p in ranked if i < len(people[p])]
        picked = []
        while len(picked) < quota and any(queues.values()):
            for accent in sorted(queues):
                if queues[accent] and len(picked) < quota:
                    picked.append(queues[accent].pop(0))
        chosen += picked
    return chosen


def commands(clips, side, name):
    """No máximo 2 clipes por locutor em cada frase parecida e todos os comandos disponíveis."""
    chosen, seen = [], set()
    for clip in sorted(clips, key=lambda c: order(c["id"])):
        found = labels.label(clip["text"])
        if side[clip["speaker"]] != name or found is None:
            continue
        once = (clip["speaker"], labels.key(clip["text"]))
        if once in seen:
            continue
        seen.add(once)
        chosen.append({**clip, "expect": found[0], "motivo": found[1]})
    return chosen


def extract(audio_dir, index, wanted, folder):
    """Tira os mp3 pedidos dos tar."""
    folder.mkdir(parents=True, exist_ok=True)
    by_split = {}
    for clip in wanted:
        split, member = index[clip["id"] + ".mp3"]
        by_split.setdefault(split, {})[member] = clip["id"]
    for split in SPLITS:
        if split not in by_split:
            continue
        with tarfile.open(pathlib.Path(audio_dir) / f"{split}.tar") as tar:
            for member in tar:
                if member.name in by_split[split]:
                    (folder / f"{by_split[split][member.name]}.mp3").write_bytes(tar.extractfile(member).read())


def to_wav(source, target):
    subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-y", "-i", str(source), "-ac", "1", "-ar", "16000",
                    "-c:a", "pcm_s16le", "-map_metadata", "-1", "-fflags", "+bitexact", str(target)], check=True)


def speech_seconds(samples):
    """Duração sem o silêncio das pontas: janelas de 20 ms a menos de 30 dB da mais forte."""
    frames = samples[: len(samples) // 320 * 320].reshape(-1, 320)
    level = 10 * np.log10(np.mean(frames ** 2, axis=1) + 1e-12)
    active = np.nonzero(level > level.max() - 30)[0]
    return (active[-1] - active[0] + 1) * 0.02


def describe(clip, name, wav, source_sha, extra):
    samples, rate = sf.read(wav, dtype="float32")
    assert rate == 16000 and samples.ndim == 1
    seconds = speech_seconds(samples)
    return {
        "id": clip["id"], "file": f"{name}/{wav.name}", "text": clip["text"], "sexo": clip["sexo"], "sotaque": clip["sotaque"],
        "set": name, "speaker": clip["speaker"], "origem": clip["origem"], "licenca": clip["licenca"],
        "sourceSha256": source_sha, "wavSha256": sha(wav), "segundos": round(len(samples) / rate, 2),
        "palavrasPorSegundo": round(len(clip["text"].split()) / seconds, 2), **extra,
    }


def speeds(items):
    """Terços de velocidade dentro do conjunto e da origem. Áudio nunca é esticado."""
    for origin in {i["origem"] for i in items}:
        group = [i for i in items if i["origem"] == origin]
        low, high = np.quantile([i["palavrasPorSegundo"] for i in group], [1 / 3, 2 / 3])
        for item in group:
            value = item["palavrasPorSegundo"]
            item["velocidade"] = "lenta" if value <= low else "rápida" if value > high else "média"


def main():
    audio, tsv, fleurs, out, reports = map(pathlib.Path, sys.argv[1:6])
    lock_path = reports / "trava.json"
    if lock_path.exists():
        sys.exit("corpus já travado; para refazer, use outra pasta de relatórios e compare os hashes")
    index = tar_index(audio)
    brazilian = load(tsv, index)
    unknown = undeclared(tsv, index, {c["id"] for c in brazilian})
    side = assign_sides(brazilian + unknown, index)
    lists = {}
    for name in ("ajuste", "final"):
        lists[name] = general(brazilian, side, name)
        lists[f"comandos-{name}"] = commands(brazilian, side, name) + commands(unknown, side, name)
    mp3 = out / "mp3"
    extract(audio, index, [c for items in lists.values() for c in items], mp3)
    result = {}
    for list_name, items in lists.items():
        name = list_name.split("-")[-1]
        (out / list_name).mkdir(parents=True, exist_ok=True)
        rows = []
        for clip in items:
            source, wav = mp3 / f"{clip['id']}.mp3", out / list_name / f"{clip['id']}.wav"
            to_wav(source, wav)
            clip = {**clip, "origem": "common-voice-22-pt", "licenca": CV_LICENSE}
            extra = {"cvParte": index[clip["id"] + ".mp3"][0], "validado": clip["validated"]}
            if "expect" in clip:
                extra |= {"expect": clip["expect"], "motivo": clip["motivo"], "brasileiroDeclarado": clip["sotaque"] != "origem não declarada"}
            rows.append({**describe(clip, list_name, wav, sha(source), extra), "set": name})
        result[list_name] = rows
    with open(fleurs / ".." / "test.tsv", encoding="utf-8") as stream:
        rows = [line.rstrip("\n").split("\t") for line in stream]
    # Esta cópia do FLEURS marca todos como MALE, mas o tom de voz medido mostra vozes agudas em mais da metade
    # dos clipes sorteados. O rótulo não serve: o sexo fica como não declarado.
    for row in sorted(rows, key=lambda r: order(r[1]))[:FLEURS_CLIPS]:
        source, wav = fleurs / "test" / row[1], out / "final" / f"fleurs-{row[1]}"
        to_wav(source, wav)
        clip = {"id": f"fleurs-{row[1][:-4]}", "text": row[2], "sexo": "não declarado", "sotaque": "não declarado", "speaker": None,
                "origem": "fleurs-pt_br", "licenca": FLEURS_LICENSE}
        result["final"].append(describe(clip, "final", wav, sha(source), {}))
    for name in ("ajuste", "final"):
        speeds(result[name])
    reports.mkdir(parents=True, exist_ok=True)
    lock = {"schemaVersion": 1, "lockedAt": datetime.datetime.now(datetime.UTC).isoformat(timespec="seconds"), "seed": SEED,
            "regra": "Travado antes de qualquer medição. O conjunto final só é medido com o motor Kotlin pronto.",
            "fontes": {f"{s}.tar": sha(audio / f"{s}.tar") for s in SPLITS}, "listas": {}}
    for list_name, items in result.items():
        items.sort(key=lambda i: i["id"])
        text = json.dumps(items, ensure_ascii=False, indent=1) + "\n"
        (reports / f"{list_name}.json").write_text(text, encoding="utf-8")
        (out / f"{list_name}.json").write_text(text, encoding="utf-8")
        lock["listas"][f"{list_name}.json"] = {"sha256": hashlib.sha256(text.encode()).hexdigest(), "clipes": len(items)}
    lock_path.write_text(json.dumps(lock, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
