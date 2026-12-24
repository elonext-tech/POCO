"""Junta as medições de compare_models.py em reports/voice/models. Só publica o que foi medido.

Uso: write_reports.py <pasta com os json> <reports/voice/models>
"""
import json
import pathlib
import random
import sys

import metrics

LICENSES = {
    "kroko-pt": "CC-BY-SA (declarada no cartão do modelo comunitário; o arquivo LICENSE publicado está vazio)",
    "parakeet-v3": "CC-BY-4.0", "parakeet-ptbr": "CC-BY-4.0", "whisper-small": "MIT", "whisper-base": "MIT", "omni300": "Apache-2.0",
    "whispercpp-base": "MIT", "whispercpp-small-q5_1": "MIT",
}
ENGINES = {"whispercpp-base": "whisper.cpp (pywhispercpp 1.5.1)", "whispercpp-small-q5_1": "whisper.cpp (pywhispercpp 1.5.1)"}
CONDITIONS = ("limpo", "snr20", "snr10", "snr5", "snr0", "menos20", "menos30")


def read(folder, name):
    path = folder / f"{name}.json"
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else None


def table(header, rows):
    return "\n".join(["| " + " | ".join(header) + " |", "|" + "---|" * len(header), *("| " + " | ".join(str(c) for c in r) + " |" for r in rows)])


def number(value):
    return f"{value:.2f}".replace(".", ",") if isinstance(value, float) else str(value)


def paired(raw, cleaned, rounds=2000):
    """Diferença de WER (com supressor menos sem) e faixa de 95% sorteando as mesmas frases nos dois lados."""
    pairs = []
    other = {r["id"]: r["hyp"] for r in cleaned}
    for r in raw:
        a = metrics.normalize(r["text"])
        pairs.append((len(a), metrics.distance(a, metrics.normalize(r["hyp"])), metrics.distance(a, metrics.normalize(other[r["id"]]))))
    rng, values = random.Random(7), []
    for _ in range(rounds):
        sample = rng.choices(pairs, k=len(pairs))
        values.append(100 * sum(p[2] - p[1] for p in sample) / sum(p[0] for p in sample))
    values.sort()
    total = sum(p[0] for p in pairs)
    return round(100 * sum(p[2] - p[1] for p in pairs) / total, 2), [round(values[int(rounds * 0.025)], 2), round(values[int(rounds * 0.975)], 2)]


def models(folder, out):
    entries = []
    for name, license_name in LICENSES.items():
        general, commands = read(folder, f"{name}-ajuste"), read(folder, f"{name}-comandos")
        if general is None or commands is None:
            print("sem medição:", name)
            continue
        size = sum(f["bytes"] for f in general["arquivos"].values())
        entries.append({
            "modelo": name, "motor": ENGINES.get(name, "sherpa-onnx 2.0.4"), "licenca": license_name, "tamanhoMb": round(size / 1e6),
            **{k: general[k] for k in ("frases", "palavras", "wer", "cer", "frasesExatas", "rtf", "cpuPorSegundoDeAudio", "cargaDaMaquina", "msPorFrase", "cargaMs", "memoriaPicoMb", "memoriaAntesMb", "arquivos")},
            "comandos": {k: commands[k] for k in ("frases", "wer", "cer", "frasesExatas", "msPorFrase")},
            "transcricoes": [{k: r[k] for k in ("id", "hyp", "ms")} for r in general["frasesMedidas"]],
            "transcricoesComandos": [{k: r[k] for k in ("id", "hyp", "ms")} for r in commands["frasesMedidas"]],
        })
    environment = general["ambiente"]
    data = {"schemaVersion": 1, "conjunto": "ajuste (voz humana brasileira, Common Voice 22 pt)", "ambiente": environment, "modelos": entries,
            "foraDaComparacao": [{"modelo": "nvidia/stt_pt_fastconformer_hybrid_large_pc", "motivo": "CC-BY-NC-4.0: não pode ser usado no produto"}]}
    (out / "comparacao.json").write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    rows = [[e["modelo"], number(e["wer"]), number(e["cer"]), number(e["frasesExatas"]), number(e["comandos"]["wer"]), number(e["comandos"]["frasesExatas"]), number(e["rtf"]), number(e["cpuPorSegundoDeAudio"]),
             e["msPorFrase"]["p50"], e["msPorFrase"]["p95"], e["cargaMs"], e["memoriaPicoMb"], e["tamanhoMb"], e["licenca"]] for e in sorted(entries, key=lambda e: e["wer"])]
    (out / "comparacao.md").write_text(f"""# Comparação de modelos de fala (VE-10.1)

{entries[0]['frases']} frases humanas de até 7 s e {entries[0]['comandos']['frases']} comandos humanos do conjunto de ajuste, as mesmas para todos. O conjunto final não foi usado.

{table(["Modelo", "WER %", "CER %", "Frases exatas %", "WER comandos %", "Comandos exatos %", "RTF", "CPU s por s de áudio", "P50 ms", "P95 ms", "Carga ms", "RAM pico MB", "Arquivo MB", "Licença"], rows)}

- **Ambiente:** computador ({environment['cpu']}, {environment['nucleos']} núcleos divididos com outros processos, {environment['threads']} threads). Tempo e memória não são desempenho de POCO e oscilam com a carga da máquina, que era alta e diferente em cada medição (`cargaDaMaquina` no JSON). Para comparar custo entre modelos, use a coluna de CPU.
- **Tempo por frase:** processamento da frase inteira de uma vez. O kroko-pt trabalha enquanto a pessoa fala; os outros só começam no fim.
- **Texto:** minúsculas, sem pontuação, número em algarismo igual ao falado. Acento errado conta como erro.
- **Memória de pico:** do processo Python inteiro, com o modelo carregado.
- **Limite:** o Common Voice é público e pode ter entrado no treino de qualquer um destes modelos. Parte das frases é tradução automática e soa estranha.
- **Whisper no sherpa-onnx:** a primeira medição foi descartada, porque o limite padrão de fichas por segundo cortava as frases. Os números acima são da segunda, com limite maior.
- **Fim da fala:** o kroko-pt recebeu 2 s de silêncio no fim. Com 0,5 s ele errou a última palavra em 25 de 105 frases; com 1 s, em 11; com 2 s ou 3 s, em 9 (`cauda.json`).
- **Fora:** o FastConformer pt da NVIDIA é CC-BY-NC e não pode ir para o produto.
""", encoding="utf-8")


def noise(folder, out):
    data = {"schemaVersion": 1, "ruido": "DEMAND (CC-BY-4.0), gravações a e b", "supressor": "GTCRN (gtcrn_simple.onnx, sherpa-onnx)", "medicoes": []}
    sections = []
    for name in ("kroko-pt", "parakeet-ptbr", "parakeet-v3"):
        for listing, label in (("variantes-ajuste", "frases gerais"), ("variantes-comandos-ajuste", "comandos")):
            raw, cleaned = read(folder, f"{name}-{listing}"), read(folder, f"{name}-{listing}-gtcrn")
            if raw is None or cleaned is None:
                print("sem medição:", name, listing)
                continue
            data["ambiente"] = raw["ambiente"]
            rows = []
            for condition in CONDITIONS:
                a, b = ([r for r in m["frasesMedidas"] if r["condicao"] == condition] for m in (raw, cleaned))
                before, after = (metrics.error_rates([(r["text"], r["hyp"]) for r in side]) for side in (a, b))
                change, interval = paired(a, b)
                data["medicoes"].append({"modelo": name, "lista": listing, "condicao": condition, "sem": before, "com": after, "diferencaWer": change, "faixa95": interval})
                rows.append([condition, before["frases"], number(before["wer"]), number(after["wer"]), number(change), f"{number(interval[0])} a {number(interval[1])}",
                             number(before["frasesExatas"]), number(after["frasesExatas"])])
            sections.append(f"## {name}, {label}\n\n" + table(["Condição", "Frases", "WER sem", "WER com", "Diferença", "Faixa 95%", "Exatas % sem", "Exatas % com"], rows)
                            + f"\n\nRTF {number(raw['rtf'])} sem e {number(cleaned['rtf'])} com supressor.")
    (out / "ruido.json").write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    return sections, data


if __name__ == "__main__":
    source, target = map(pathlib.Path, sys.argv[1:3])
    target.mkdir(parents=True, exist_ok=True)
    models(source, target)
    parts, _ = noise(source, target)
    text = target / "ruido.md"
    decision = (target / "ruido-decisao.txt")
    head = "# Supressão de ruído medida com voz humana (VE-05.2)\n\n"
    text.write_text(head + (decision.read_text(encoding="utf-8") if decision.exists() else "Decisão ainda não escrita.\n") + "\n" + "\n\n".join(parts) + "\n", encoding="utf-8")
