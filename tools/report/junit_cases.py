#!/usr/bin/env python3
"""Lista rastreável de casos a partir do XML do JUnit, que fica em build/ e não vai para o Git.

Uso: python3 tools/report/junit_cases.py <pasta dos XML> <saida.txt> [pastas do código testado]
"""
import datetime as dt
import glob
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def main(source, target, *code):
    code = code or ("core", "engine", "catalog")
    rows, times = [], []
    for name in sorted(glob.glob(f"{source}/*.xml")):
        root = ET.parse(name).getroot()
        times.append(root.get("timestamp", ""))
        for case in root.iter("testcase"):
            kinds = {child.tag for child in case}
            state = "FAIL" if kinds & {"failure", "error"} else "SKIP" if "skipped" in kinds else "PASS"
            rows.append(f"{state} {case.get('classname').rsplit('.', 1)[-1]} :: {case.get('name')}")
    if not rows:
        raise SystemExit(f"Nenhum caso em {source}")

    def git(*args):
        return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True)
    dirty = "-dirty" if git("diff", "--quiet", "HEAD", "--", *code).returncode else ""
    committed = dt.datetime.fromtimestamp(int(git("log", "-1", "--format=%ct", "--", *code).stdout), dt.timezone.utc)
    oldest = dt.datetime.fromisoformat(min(times).replace("Z", "+00:00"))
    if oldest.replace(tzinfo=oldest.tzinfo or dt.timezone.utc) < committed:
        raise SystemExit("Os XML são anteriores ao último commit do código: rode os testes de novo")
    count = {s: sum(r.startswith(s) for r in rows) for s in ("PASS", "FAIL", "SKIP")}
    head = f"commit {git('log', '-1', '--format=%h', '--', *code).stdout.strip()}{dirty} aprovados {count['PASS']} falhas {count['FAIL']} pulados {count['SKIP']} executado {min(times)}"
    Path(target).parent.mkdir(parents=True, exist_ok=True)
    Path(target).write_text("\n".join([head, *sorted(rows)]) + "\n", "utf-8")
    print(target, head)
    return 1 if count["FAIL"] else 0


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:]))
