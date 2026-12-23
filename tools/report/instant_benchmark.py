#!/usr/bin/env python3
"""Gera docs/instant/BENCHMARK.md a partir das medições gravadas: python3 tools/report/instant_benchmark.py [--check]

Nenhum número é escrito à mão. Emulador e aparelho físico nunca aparecem na mesma tabela sem identificação.
"""
import json
import sys

from neural_benchmark import LABEL, ROOT, num

STAGES = {"RECOGNITION": "Reconhecimento", "RESOLUTION": "Resolução do aplicativo", "AUTHORIZATION": "Autorização", "DISPATCH": "Despacho, até o Android aceitar", "CONFIRMATION": "Espera pela prova do efeito", "RESPONSE": "Resposta"}
HEAD = ["# Desempenho do Instant Response", "", "Gerado por `python3 tools/report/instant_benchmark.py`. Não edite à mão.", "",
        "**Nada foi medido em aparelho POCO.** Os números vêm do emulador sem aceleração de hardware, muito mais lento que um celular, e só mostram a ordem de grandeza.",
        "", "O tempo do reconhecimento de voz e o do aplicativo aberto ficam fora. O cache é apagado antes de cada pedido, para medir o caminho inteiro.", ""]


def line(name, stage):
    return f"| {name} | {stage['samples']} | " + " | ".join(num(stage[k] / 1000) for k in ("p50Us", "p95Us", "p99Us", "maxUs")) + " |"


def main() -> int:
    lines, sizes = list(HEAD), ROOT / "reports/instant/size.json"
    for path in sorted((ROOT / "reports/instant").glob("*/*/summary.json")):
        run = json.loads(path.read_text("utf-8"))
        b = run["benchmark"]
        if not b:
            continue
        ok = sum(not r["failure"] for r in run["commands"])
        ram = "indisponível" if b["peakResidentKb"] is None else num(b["peakResidentKb"] / 1024, 0) + " MB"
        stages = b["stages"]
        met = stages["RECOGNITION"]["p95Us"] <= 100_000 and stages["DISPATCH"]["p95Us"] <= 300_000
        lines += [f"## Android API {run['sdk']}: {LABEL[b['context']['environment']]}", "",
                  f"Fonte: `{path.relative_to(ROOT)}`. Pacote minificado, SHA-256 `{run['apkSha256'][:16]}`.", "",
                  "| Etapa (ms) | Amostras | P50 | P95 | P99 | Máximo |", "|---|---|---|---|---|---|",
                  line("Normalização", b["normalization"]), *(line(STAGES[k], stages[k]) for k in STAGES if k in stages), line("Total do pedido", b["total"]), "",
                  f"- Primeiro pedido, com leitura do catálogo: {num(b['coldStartUs'] / 1000, 1)} ms. Motor novo com as classes já carregadas: {num(b['warmStartUs'] / 1000, 1)} ms.",
                  f"- Pico de memória do processo de teste inteiro: {ram}.",
                  f"- Metas (reconhecimento P95 até 100 ms, despacho P95 até 300 ms) neste ambiente: {'atendidas' if met else 'não atendidas'}. Medições com falha: {b['failures']}.",
                  f"- Comandos reais conferidos na tela do Android: {ok} de {len(run['commands'])}.", ""]
    screens = [json.loads(p.read_text("utf-8")) for p in sorted((ROOT / "reports/instant").glob("*/*/abertura.json"))]
    if screens:
        lines += ["## Abertura repetida de telas, no emulador", "", "Câmera e configurações, abertas alternadamente com `tools/homologation/instant_open.py`. A tabela acima não inclui a abertura de telas.", "",
                  "| Android | Amostras | Falhas | P50 (ms) | P95 (ms) | Máximo (ms) | Até 300 ms |", "|---|---|---|---|---|---|---|",
                  *(f"| API {s['sdk']} | {s['all']['samples']} | {s['all']['failures']} | " + " | ".join(num(s["all"]["DISPATCH"][k] / 1000, 0) for k in ("p50Us", "p95Us", "maxUs")) + f" | {'sim' if s['met'] else 'não'} |" for s in screens), ""]
    if sizes.exists():
        size = json.loads(sizes.read_text("utf-8"))
        lines += ["## Tamanho", "", f"O mesmo aplicativo de teste, minificado com R8, tem {size['with'] / 1024:.0f} KB com o pilar e {size['without'] / 1024:.0f} KB sem ele.",
                  f"O pilar acrescenta **{(size['with'] - size['without']) / 1024:.0f} KB**, para uma meta de 2.048 KB.", ""]
    lines += ["## O que falta", "", "Tempos, memória e consumo em aparelhos C, M, X e F: `tools/homologation/instant_physical.py`.", ""]
    text, target = "\n".join(lines), ROOT / "docs/instant/BENCHMARK.md"
    if "--check" in sys.argv[1:]:
        return 0 if target.exists() and target.read_text("utf-8") == text else 1
    target.write_text(text, "utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
