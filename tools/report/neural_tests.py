"""Gera docs/neural/TESTS.md a partir das execuções registradas. Só entram resultados do registro."""
import json, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ENV = {"host": "computador", "qemu": "ARM emulado (QEMU)", "emulator": "emulador Android", "physical": "aparelho físico"}


def main() -> int:
    suites = {k: v for k, v in json.loads((ROOT / "registry/state.json").read_text())["suites"].items() if k.startswith("neural-")}
    lines = ["# Relatório de testes do Neural Engine", "",
             "Gerado por `tools/report/neural_tests.py` a partir do registro. " + ("" if any(r["environment"] == "physical" for r in suites.values()) else "**Nenhuma suíte rodou em aparelho POCO físico.** ") + "Teste pulado não conta como aprovado.", "",
             "| Suíte | Ambiente | Aprovados | Falhas | Pulados | Commit | Evidência |", "|---|---|---|---|---|---|---|"]
    for name, r in sorted(suites.items()):
        lines.append(f"| {name} | {ENV[r['environment']]} | {r['passed']} | {r['failed']} | {r['skipped']} | `{(r['commit'] or '')[:7]}` | {'`' + r['evidence'] + '`' if r['evidence'] else 'junit importado'} |")
    lines += ["", "`neural-native-arm` conta só as 19 verificações em ARM; o arquivo traz mais 4, feitas no próprio computador (x86_64)."]
    lines += ["", "## Por classe", ""]
    for name, r in sorted(suites.items()):
        if r["cases"]:
            lines += [f"### {name}", "", "| Classe | Aprovados | Falhas | Pulados |", "|---|---|---|---|"]
            lines += [f"| {k.rsplit('.', 1)[-1]} | {v['passed']} | {v['failed']} | {v['skipped']} |" for k, v in sorted(r["cases"].items())] + [""]
    lines += ["## Como repetir", "", "```bash", "./gradlew :neural-core:test :neural:testDebugUnitTest :neural:lintRelease",
              "./gradlew :neural-sample:assembleCpuMinified -Ppoco.emulator=true   # pacote minificado para o emulador", "```", "",
              "Os testes `Audit*` foram escritos pela auditoria independente. Os achados e a situação de cada um estão em `reports/neural/audit/auditoria.md`.", ""]
    text = "\n".join(lines)
    target = ROOT / "docs/neural/TESTS.md"
    if "--check" in sys.argv:
        return 0 if target.is_file() and target.read_text() == text else 1
    target.write_text(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
