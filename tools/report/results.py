#!/usr/bin/env python3
"""Gera TEST_REPORT.md e PERFORMANCE_REPORT.md a partir do registro e das evidências. Nenhum número é escrito à mão."""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from orchestration.paths import Paths  # noqa: E402
from orchestration.store import Store  # noqa: E402

NOTE = "> Gerado por `tools/report/results.py`. Não edite à mão."
PLACE = {"host": "computador", "qemu": "ARM emulado (QEMU)", "emulator": "emulador Android x86_64", "physical": "aparelho físico"}


def tests() -> str:
    suites = Store(Paths()).load()["suites"]
    rows = [f"| {n} | {PLACE[r['environment']]} | {r['passed']} | {r['failed']} | {r['skipped']} | `{r['command']}` |" for n, r in sorted(suites.items())]
    total = {k: sum(r[k] for r in suites.values()) for k in ("passed", "failed", "skipped")}
    physical = sum(r["environment"] == "physical" for r in suites.values())
    runs = [f.read_text("utf-8").splitlines() for f in sorted((ROOT / "reports/emulator").glob("instrumented-api*.txt"))]
    # Só conta execução completa e sem falha; os ensaios `-lento` ficam como registro.
    headers = [r[0] for r in runs if any(line.startswith("OK (") for line in r) and not any(line.startswith(("FAIL", "SKIP")) for line in r)]
    large = sorted({h.split()[1] for h in headers if " pagina 16384 " in h})
    api37 = any(h.startswith("api 37 ") for h in headers)
    return "\n".join([
        "# Relatório de testes", "", NOTE, "",
        f"Última execução de cada conjunto: {total['passed']} aprovados, {total['failed']} falhas, {total['skipped']} pulados. "
        + (f"Conjuntos em aparelho físico: {physical}." if physical else "**Nenhum teste foi executado em aparelho físico.**"), "",
        "| Conjunto | Ambiente | Aprovados | Falhas | Pulados | Comando |", "|---|---|---|---|---|---|", *rows, "",
        "## O que cada camada cobre", "",
        "- **core-unit**: detecção, catálogo, política, fallback, diagnóstico e validação, com perfis simulados.",
        "- **android-unit**: camada Android real sobre Robolectric nas APIs 27 a 36, sem biblioteca nativa.",
        "- **homologation**: regras do procedimento físico; emulador, outro aparelho ou limite estourado nunca viram aprovação.",
        "- **native-arm**: rotinas nativas em 8 modelos de CPU arm64 e 3 arm32, com controle negativo que precisa falhar por SIGILL; ASan e UBSan; Vulkan e NNAPI simulados com falha em cada etapa e contagem de objetos vivos.",
        "- **instrumented-api\\***: biblioteca nativa, OpenGL ES, Vulkan, cache, concorrência e monitor dentro do Android.",
        "- **sample-api\\***: aplicativo de diagnóstico minificado (R8), três processos novos por versão.", "",
        "## O que não foi testado", "",
        "- Nenhum POCO físico: GPU Adreno ou Mali, NPU, temperatura, HyperOS e MIUI reais.",
        "- Biblioteca nativa dentro do Android em ARM: os emuladores desta máquina são x86_64.",
        "- Páginas de 16 KB em ARM real: " + (f"a biblioteca x86_64 carregou e passou em emulador de 16 KB (API {', '.join(large)}); da arm64 só o alinhamento foi conferido." if large
                                             else "só o alinhamento do arquivo foi conferido."),
        "- Android 17 (API 37) em aparelho: " + ("executado apenas em emulador x86_64." if api37 else "compilado contra ele, não executado."),
        "- O driver do emulador da API 36 perde um canal por ciclo EGL, mesmo em uma sequência mínima com encerramento completo. O teste compara com esse controle; nas APIs 27 e 30 o controle é zero.",
    ]) + "\n"


def ms(value: float) -> str:
    return f"{value:,.0f}".replace(",", ".")


def performance() -> str:
    out = [
        "# Relatório de desempenho", "", NOTE, "",
        "**Não há medição em POCO físico.** Os tempos abaixo vêm de emulador x86_64 sem aceleração de hardware e servem apenas para mostrar que o método funciona e varia pouco ou muito. Não representam nenhum aparelho.", "",
        "## Tamanho", "",
    ]
    aar = ROOT / "engine/build/outputs/aar/engine-release.aar"
    apk = ROOT / "sample/build/outputs/apk/minified/sample-minified.apk"
    size = json.loads((ROOT / "reports/size.json").read_text("utf-8")) if not aar.exists() else {"aar": aar.stat().st_size, "apkMinified": apk.stat().st_size}
    (ROOT / "reports/size.json").write_text(json.dumps(size, indent=1) + "\n", "utf-8")
    out += [f"- AAR: {ms(size['aar'])} B.", f"- Aplicativo de diagnóstico minificado, com x86_64 para emulador: {ms(size['apkMinified'])} B."]
    out += [f"- {line}" for line in (ROOT / "reports/elf.txt").read_text("utf-8").splitlines() if ":" in line and not line.startswith("OK")]
    out += ["", "## Emulador: três processos novos por versão", "", "Variação = (máximo - mínimo) / mediana entre as três execuções.", ""]
    for file in sorted((ROOT / "reports/emulator").glob("sample-api*.json")):
        if "descartada" in file.name:
            continue  # guardada só como histórico; o motivo está em reports/audit/revisao-2.md
        d = json.loads(file.read_text("utf-8"))
        t = d["diagnosisMs"]
        out += [f"### API {d['apiLevel']} ({d['environment']}, `{file.relative_to(ROOT)}`)", "",
                f"Diagnóstico completo: {', '.join(ms(x) for x in t['runs'])} ms, variação {t['spreadPercent']}%. OpenGL ES {d['gpu']['openGlEs']}, Vulkan {d['gpu']['vulkan']}.", "",
                "| Operação | Medianas (ns) | Variação | P95 (ns) | Variação |", "|---|---|---|---|---|"]
        for name, m in d["measurements"].items():
            out.append(f"| {name} | {', '.join(ms(x) for x in m['medianNs']['runs'])} | {m['medianNs']['spreadPercent']}% | {', '.join(ms(x) for x in m['p95Ns']['runs'])} | {m['p95Ns']['spreadPercent']}% |")
        r = d.get("repeatability")
        out += ["", "Medida antes da compilação prévia: a mesma função saiu ora interpretada, ora compilada. Não vale como prova de repetição." if not r
                else f"Reproduzível: {'sim' if r['ok'] else 'não (' + ', '.join(r['unstable']) + ')'}. Limite de {r['limitPercent']}% na mediana das operações a partir de {r['floorNs'] // 1000} µs, com o aplicativo compilado antes.", ""]
    out += ["O P95 varia mais que a mediana: o emulador divide 4 núcleos com o restante da máquina.", "",
            "## Limites conferidos por teste", "",
            "- `initialize` não aciona drivers e lê cada fonte uma única vez.", "- Estado do sistema por eventos, sem consulta periódica.",
            "- Medição limitada em repetições e tempo; resultado de emulador nunca é marcado como POCO.", "",
            "## Para medir no POCO X8 Pro", "", "```bash", "python3 tools/homologation/physical.py", "```", "", "Procedimento em `docs/PHYSICAL_HOMOLOGATION.md`.", ""]
    return "\n".join(out)


if __name__ == "__main__":
    (ROOT / "TEST_REPORT.md").write_text(tests(), "utf-8")
    (ROOT / "PERFORMANCE_REPORT.md").write_text(performance(), "utf-8")
    print("TEST_REPORT.md e PERFORMANCE_REPORT.md gerados")
