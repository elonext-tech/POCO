"""Gera docs/neural/BENCHMARK.md a partir das medições gravadas. Nenhum número é escrito à mão."""
import json, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
REPORTS = ROOT / "reports/neural"
LABEL = {"HOST_JVM": "computador (JVM)", "EMULATOR": "emulador sem aceleração de hardware", "PHYSICAL_DEVICE": "aparelho físico"}


def load(path: Path) -> list[dict]:
    """O Kotlin omite campos com valor padrão; aqui eles voltam explícitos."""
    return [{"peakResidentKb": None, "energyMwhPer1000": None, **r, "context": {"isPoco": False, "conditions": {}, **r["context"]},
             "placement": {"effective": [], **r["placement"]}} for r in json.loads(path.read_text())]


def num(value: float, digits: int = 3) -> str:
    return f"{value:.{digits}f}".replace(".", ",")


def table(rows: list[dict]) -> list[str]:
    out = ["| Modelo | Motor | Hardware efetivo | Carga (ms) | 1ª (ms) | P50 (ms) | P95 (ms) | Inferências/s | Pico de RAM (MB) | P95/P50 | Mesma saída sempre | Liberação (ms) | Consumo |",
           "|---|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for r in sorted(rows, key=lambda r: (r["modelId"], r["engine"])):
        where = ", ".join(r["placement"]["effective"]) or "sem prova"
        ram = "indisponível" if r["peakResidentKb"] is None else num(r["peakResidentKb"] / 1024, 0)
        energy = "indisponível" if r["energyMwhPer1000"] is None else num(r["energyMwhPer1000"]) + " mWh/1000"
        out.append(f"| {r['modelId']} | {r['engine']} | {where} | {num(r['loadNs'] / 1e6)} | {num(r['firstNs'] / 1e6)} | {num(r['medianNs'] / 1e6)} | {num(r['p95Ns'] / 1e6)} "
                   f"| {num(r['inferencesPerSecond'], 0)} | {ram} | {num(r['spread'], 2)} | {'sim' if r['repeatable'] else 'não'} | {num(r['releaseNs'] / 1e6)} | {energy} |")
    return out


def reading(value: dict | None, key: str, digits: int = 1) -> str:
    return "indisponível" if not value or value.get(key) is None else num(value[key], digits)


def sustained(rows: list[dict]) -> list[str]:
    """Carga prolongada: é a única fonte de consumo e de queda de velocidade por calor."""
    rows = [r for r in rows if r.get("sustained")]
    if not rows:
        return []
    out = ["", "Carga prolongada, um modelo por motor. A energia é do aparelho inteiro, tela incluída.", "",
           "| Modelo | Motor | Duração (s) | Inferências | Potência (mW) | mWh por 1000 | Bateria antes (°C) | Maior (°C) | Estado térmico máximo | Último quarto / primeiro | Interrompida por calor |",
           "|---|---|---|---|---|---|---|---|---|---|---|"]
    for r in rows:
        s = r["sustained"]
        energy = "indisponível" if r["energyMwhPer1000"] is None else num(r["energyMwhPer1000"])
        slower = num(s["lastQuarterNs"] / s["firstQuarterNs"], 2) if s["firstQuarterNs"] else "indisponível"
        out.append(f"| {r['modelId']} | {r['engine']} | {num(s['durationMs'] / 1000, 0)} | {s['inferences']} | {reading(s, 'averageMilliwatts', 0)} | {energy} | {reading(s['thermalBefore'], 'batteryCelsius')} "
                   f"| {reading(s, 'peakBatteryCelsius')} | {reading(s, 'peakStatus', 0)} | {slower} | {'sim' if s['stoppedByHeat'] else 'não'} |")
    return out


def title(path: Path) -> str:
    """Aparelho, variante e rodada, no caso físico; a pasta do ambiente, no emulador."""
    parts = path.relative_to(REPORTS).parts[1:-1]
    return " ".join(parts) or path.stem


def xnnpack(rows: list[dict]) -> list[str]:
    by = {(r["modelId"], r["engine"]): r["medianNs"] for r in rows}
    pairs = [(m, by[m, "litert-builtin"], ns) for (m, e), ns in sorted(by.items()) if e == "litert-xnnpack" and (m, "litert-builtin") in by]
    if not pairs:
        return []
    worse = [m for m, a, b in pairs if b > a]
    note = f"Ficou mais lento com XNNPACK em {len(worse)} de {len(pairs)} modelos" + (f": {', '.join(worse)}." if worse else ".")
    out = ["", "Antes e depois do XNNPACK, mesmo aparelho e mesma execução (P50):", "", "| Modelo | Sem XNNPACK (ms) | Com XNNPACK (ms) | Razão |", "|---|---|---|---|"]
    return out + [f"| {m} | {num(a / 1e6)} | {num(b / 1e6)} | {num(a / b, 2)}x |" for m, a, b in pairs] + ["", note + " A carga do `litert-xnnpack` inclui a leitura do log que comprova a delegação e não representa o custo do XNNPACK: no Android 16 emulado, a abertura em si levou de 19 a 44 ms pelas marcas do log. O custo real precisa ser medido em aparelho físico. Cada ambiente tem uma só execução, em ordem fixa, e isso não prova ganho."]


def main() -> int:
    files = [p for p in [REPORTS / "host/benchmark.json", *sorted(REPORTS.glob("instrumented/**/*benchmark*.json")), *(p for p in sorted(REPORTS.glob("physical/**/*benchmark*.json")) if not p.relative_to(REPORTS / "physical").parts[0].startswith("ensaio-"))] if p.is_file()]
    poco = any(r["context"]["isPoco"] for p in files for r in load(p))
    lines = ["# Relatório de benchmark do Neural Engine", "",
             "Gerado por `tools/report/neural_benchmark.py`. " + ("" if poco else "**Nenhum número foi medido em um aparelho POCO.** ") + "Computador e emulador servem para comprovar o funcionamento e comparar motores no mesmo ambiente; não preveem o desempenho em um telefone.", ""]
    for path in files:
        rows = load(path)
        if not rows:
            continue
        c = rows[0]["context"]
        if any(r["context"]["environment"] != c["environment"] for r in rows):
            raise SystemExit(f"{path}: ambientes misturados")
        extra = " ".join(f"{k}={v}" for k, v in c.get("conditions", {}).items())
        lines += [f"## {LABEL.get(c['environment'], c['environment'])}: {title(path)}", "", f"Ambiente `{c['environment']}`, {extra or 'sem condições registradas'}. Fonte: `{path.relative_to(ROOT)}`.", "", *table(rows), *sustained(rows), *xnnpack(rows), ""]
    q = json.loads((REPORTS / "host/quantization.json").read_text())
    p = json.loads((REPORTS / "host/precision.json").read_text())
    lines += ["## Quantização", "", "| Variante | Precisão | Tamanho (bytes) | Origem (bytes) | Redução | Perda de acerto | Base |", "|---|---|---|---|---|---|---|"]
    lines += [f"| {r['id']} | {r['precision']} | {r['sizeBytes']} | {r['baselineSizeBytes']} | {num(100 * (1 - r['sizeBytes'] / r['baselineSizeBytes']), 0)}% | {num(100 * r['qualityDrop'], 2)} ponto(s) | {r['detail']} |" for r in q]
    lines += ["", "Perda negativa significa que a variante acertou mais que a origem.", "", "## Precisão da CPU de referência", "",
              "Comparação com a saída do interpretador oficial, nos casos de referência que acompanham cada modelo.", "",
              "| Modelo | Casos | Erro máximo | Erro médio | Mesma classe | Resultado |", "|---|---|---|---|---|---|"]
    lines += [f"| {k} | {r['cases']} | {r['maxAbsoluteError']:.2g} | {r['meanError']:.2g} | {num(100 * r['agreement'], 0)}% | {'aceito' if r['accepted'] else 'recusado'} |" for k, r in p.items()]
    lines += ["", "## O que falta", "", "P50, P95, memória, temperatura e consumo em POCO físico (NE-022.4), ganho das rotinas ARM (NE-004.3) e do XNNPACK (NE-005.5), e execução em GPU e NPU (NE-006.4, NE-007.4, NE-008.3). As ferramentas estão prontas: `tools/homologation/neural_physical.py` mede tempo, memória, temperatura e consumo na CPU, na GPU e nas NPUs Qualcomm e MediaTek. Falta o aparelho; na NPU Qualcomm, também a decisão do proprietário sobre a licença do runtime QNN.", ""]
    text = "\n".join(lines)
    target = ROOT / "docs/neural/BENCHMARK.md"
    if "--check" in sys.argv:
        return 0 if target.is_file() and target.read_text() == text else 1
    target.write_text(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
