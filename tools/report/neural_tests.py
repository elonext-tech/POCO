"""Gera docs/{neural,instant,thermal,memory,battery,voice}/TESTS.md a partir das execuções registradas. Só entram resultados do registro."""
import json, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ENV = {"host": "computador", "qemu": "ARM emulado (QEMU)", "emulator": "emulador Android", "physical": "aparelho físico"}


NEURAL = ("Neural Engine", "neural-", "docs/neural/TESTS.md", [
    "", "`neural-native-arm` conta só as 19 verificações em ARM; o arquivo traz mais 4, feitas no próprio computador (x86_64)."], [
    "```bash", "./gradlew :neural-core:test :neural:testDebugUnitTest :neural:lintRelease",
    "./gradlew :neural-sample:assembleCpuMinified -Ppoco.emulator=true   # pacote minificado para o emulador", "```", "",
    "Os testes `Audit*` foram escritos pela auditoria independente. Os achados e a situação de cada um estão em `reports/neural/audit/auditoria.md`.", ""])
INSTANT = ("Instant Response", "instant-", "docs/instant/TESTS.md", [], [
    "```bash", "./gradlew :instant-core:test :instant:testDebugUnitTest :instant:lintRelease -Ppoco.instant.report=build/instant",
    "python3 tools/homologation/instant_physical.py --rehearsal   # emulador ligado", "```", "",
    "Os conjuntos de avaliação de linguagem ficam em `tests/instant/` e foram escritos por quem não viu a implementação.", ""])

THERMAL = ("Thermal Control", "thermal-", "docs/thermal/TESTS.md", [], [
    "```bash", "./gradlew :thermal-core:test :thermal:testDebugUnitTest :thermal:lintRelease -Ppoco.thermal.report=build/thermal",
    "./gradlew :thermal:connectedDebugAndroidTest -Ppoco.emulator=true   # emulador ligado",
    "python3 tools/homologation/thermal_physical.py --rehearsal --seconds 30", "```", "",
    "Os vinte cenários obrigatórios ficam em `thermal-core/src/test/.../thermal/scenario/` e foram escritos sem acesso à implementação.", ""])

BATTERY = ("Battery Intelligence", "battery-", "docs/battery/TESTS.md", [
    "", "`battery-policy` e `battery-homologation-script` são as suítes inteiras do projeto; do pilar 06 são 3 testes na primeira e 6 na segunda."], [
    "```bash", "./gradlew :battery-core:test :battery:testDebugUnitTest :battery:lintRelease -Ppoco.battery.report=build/battery",
    "./gradlew :battery:connectedDebugAndroidTest -Ppoco.emulator=true   # emulador ligado",
    "python3 tools/homologation/battery_physical.py --rehearsal", "```", "",
    "Os cenários obrigatórios ficam em `battery-core/src/test/.../battery/scenario/` e foram escritos por quem não implementou.", "",
    "## Homologação física", "",
    "`python3 tools/homologation/battery_physical.py` com o aparelho POCO ligado por ADB, uma vez por família (C, M, X e F). Ele cobre a leitura (BI-02.4) e registra o custo. O resto é manual, por ADB sem fio e fora da tomada, com o resultado salvo em `reports/battery/physical/<aparelho>/`:", "",
    "- BI-06.4: carregador original, porta USB de computador e carregador fraco com carga de IA; conferir a fase em cada um.",
    "- BI-07.4: 30 min fora da tomada com brilho fixo; comparar o consumo com `dumpsys batterystats`.",
    "- BI-08.4: descarga de ao menos 20 pontos; a faixa estimada precisa conter o tempo real.",
    "- BI-09.4 e BI-15.4: três medições de 5 min por modelo e motor, em ordem alternada, com a tela no mesmo brilho.",
    "- BI-13.4: `dumpsys deviceidle force-idle` e aplicativo restrito no HyperOS; o segundo plano precisa esperar e voltar.",
    "- BI-24.4: uma hora em repouso com e sem o pilar ativo, comparando `dumpsys batterystats` do pacote.", ""])
MEMORY = ("Smart RAM", "memory-", "docs/memory/TESTS.md", [], [
    "```bash", "./gradlew :memory-core:test :memory:testDebugUnitTest :memory:lintRelease -Ppoco.memory.report=build/memory",
    "./gradlew :memory:connectedDebugAndroidTest -Ppoco.emulator=true   # emulador ligado",
    "python3 tools/homologation/memory_physical.py --rehearsal --cycles 20", "```", "",
    "Os cenários obrigatórios ficam em `memory-core/src/test/.../memory/scenario/` e foram escritos sem acesso à implementação.", "",
    "## Homologação física", "",
    "`python3 tools/homologation/memory_physical.py --cycles 200` com o aparelho POCO ligado por ADB, uma vez por família (C, M, X e F). Ele cobre a leitura (SR-02.4) e registra custo e ciclos. O resto é manual, com o resultado salvo em `reports/memory/physical/<aparelho>/`:", "",
    "- SR-03.4: custo do monitor pelo Perfetto, 10 min em repouso e 10 min em uso.",
    "- SR-05.4: comparar o perfil escolhido com a memória livre real em cada família.",
    "- SR-07.4: `dumpsys activity exit-info` dos aplicativos abertos antes e depois da carga.",
    "- SR-11.4: `dumpsys meminfo` e page faults de `/proc/<pid>/stat` com o modelo mapeado.",
    "- SR-21.4: `dumpsys gfxinfo` de um jogo com e sem o modo jogo, 10 min cada.",
    "- SR-23.4: abrir aplicativos até o sistema encerrar o processo, reabrir e conferir o motivo e a sugestão.",
    "- SR-24.4: PSS e latência do comando rápido em cem ciclos, com `dumpsys meminfo` como leitura independente.", ""])

VOICE = ("Voice Engine", "voice-", "docs/voice/TESTS.md", [
    "", "`voice-policy` é a suíte inteira de regras do projeto; do pilar 07 são 3 testes. O que foi medido com voz humana e modelo real está em `docs/voice/BENCHMARK.md`."], [
    "```bash", "./gradlew :voice-core:test :voice-onnx:test :voice:testDebugUnitTest :voice:lintRelease",
    "./gradlew :voice-onnx:realModelTest -Ppoco.voice.models=<pasta> -Ppoco.voice.corpus=<pasta>   # modelos e vozes reais, fora do repositório",
    "./gradlew :voice:connectedDebugAndroidTest -Ppoco.emulator=true   # emulador ligado",
    "python3 -m unittest discover -s tests/voice", "```", "",
    "Os 11 erros do antigo JARVIS têm teste próprio em `voice-core/src/test/.../voice/JarvisRegressionTest.kt` e `tests/voice/`.", "",
    "## Homologação física", "",
    "Com um POCO por família (C, M, X e F), salvar o resultado em `reports/voice/physical/<aparelho>/`:", "",
    "`python3 tools/homologation/voice_physical.py` cobre a lista de microfones (VE-02.4) e a captura contínua (VE-03.4). O resto é manual:", "",
    "- VE-02.4 e VE-03.4, complemento: repetir com fone com fio, Bluetooth e USB, e receber uma chamada durante a captura.",
    "- VE-04.4: os nove comandos a 0,3, 1, 2 e 4 m, com sala quieta, TV e ventilador. O alcance publicado é a maior distância com 95% de acerto.",
    "- VE-06.4: resposta em volume médio e alto; medir quanto da resposta volta com e sem o cancelador.",
    "- VE-22.4: interromper 20 respostas falando e deixar 20 correrem até o fim.",
    "- VE-23.4: `dumpsys meminfo` e processamento durante 50 comandos.",
    "- VE-24.4: P50, P95 e P99 de 100 comandos por aparelho.", ""])


def main() -> int:
    return max([write(*pillar) for pillar in (NEURAL, INSTANT, THERMAL, MEMORY, BATTERY, VOICE)])


def write(title, prefix, output, notes, repeat) -> int:
    suites = {k: v for k, v in json.loads((ROOT / "registry/state.json").read_text())["suites"].items() if k.startswith(prefix)}
    lines = [f"# Relatório de testes do {title}", "",
             "Gerado por `tools/report/neural_tests.py` a partir do registro. " + ("" if any(r["environment"] == "physical" for r in suites.values()) else "**Nenhuma suíte rodou em aparelho POCO físico.** ") + "Teste pulado não conta como aprovado.", "",
             "| Suíte | Ambiente | Aprovados | Falhas | Pulados | Commit | Evidência |", "|---|---|---|---|---|---|---|"]
    for name, r in sorted(suites.items()):
        lines.append(f"| {name} | {ENV[r['environment']]} | {r['passed']} | {r['failed']} | {r['skipped']} | `{(r['commit'] or '')[:7]}` | {'`' + r['evidence'] + '`' if r['evidence'] else 'junit importado'} |")
    lines += notes
    lines += ["", "## Por classe", ""]
    for name, r in sorted(suites.items()):
        if r["cases"]:
            lines += [f"### {name}", "", "| Classe | Aprovados | Falhas | Pulados |", "|---|---|---|---|"]
            lines += [f"| {k.rsplit('.', 1)[-1]} | {v['passed']} | {v['failed']} | {v['skipped']} |" for k, v in sorted(r["cases"].items())] + [""]
    lines += ["## Como repetir", "", *repeat]
    text = "\n".join(lines)
    target = ROOT / output
    if "--check" in sys.argv:
        return 0 if target.is_file() and target.read_text() == text else 1
    target.write_text(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
