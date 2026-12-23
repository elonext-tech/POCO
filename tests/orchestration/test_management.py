import json
import re
import subprocess
import unittest

from helper import REPO, RegistryCase
from orchestration import dashboard, resources
from orchestration.integrity import validate_all
from orchestration.paths import SLUGS, Paths


class Gate(RegistryCase):
    def test_blocked_from_the_start_with_the_exact_list(self):
        text = self.refused("gate")
        for part in ("[requisito] PE-001.1 NOT_STARTED", "[requisito] PG-009", "[auditoria]", "[documentação]", "[proprietário]"):
            self.assertIn(part, text)
        self.refused("gate", "--unlock-next")
        self.refused("owner-approve", "--quote", "aprovo", "--source", "teste", says="Aprovação recusada")
        self.assertEqual(self.state["pillars"]["02"]["status"], "LOCKED")

    def test_unlocks_only_when_every_condition_holds(self):
        self.verify_all()
        docs = [f"docs/{n}.md" for n in range(15)]
        for d in docs:
            (self.root / d).parent.mkdir(exist_ok=True)
            (self.root / d).write_text("texto", "utf-8")
        self.ok("docs-set", *docs)
        approve = ("owner-approve", "--quote", "aprovo o pilar 01", "--source", "teste automatizado")
        self.refused(*approve, says="[auditoria]")
        self.assertEqual(self.audit()[0], 0)
        self.assertEqual(self.refused("gate").strip().splitlines()[1:], ["[proprietário] aprovação do proprietário não registrada"])

        self.ok("block", "--title", "impede")
        self.refused(*approve, says="[bloqueio] B-0001")
        self.ok("block", "--resolve", "B-0001", "--note", "resolvido")
        (self.root / docs[0]).unlink()
        self.refused("gate", says="documento ausente")
        (self.root / docs[0]).write_text("texto", "utf-8")
        self.suite(skipped=1)
        self.refused("gate", says="pulado")
        self.suite()

        self.ok(*approve)
        self.assertEqual(self.state["pillars"]["02"]["status"], "LOCKED")
        self.ok("gate", "--unlock-next")
        self.assertEqual([self.state["pillars"][n]["status"] for n in ("01", "02", "03")], ["APPROVED", "IN_PROGRESS", "LOCKED"])
        self.ok("validate")

    def test_anticipated_pillar_accepts_work_but_never_passes_the_gate(self):
        words = ("--quote", "autorizo antecipar", "--source", "teste automatizado")
        self.refused("anticipate", "--pillar", "03", *words, says="seguinte")
        self.refused("task-start", "--pillar", "02", "--title", "cedo", "--agent", "mobile-engineer", says="LOCKED")
        self.ok("anticipate", "--pillar", "02", *words)
        self.refused("anticipate", "--pillar", "02", *words, says="ANTICIPATED")
        self.assertEqual([self.state["pillars"][n]["status"] for n in ("01", "02", "03")], ["IN_PROGRESS", "ANTICIPATED", "LOCKED"])
        self.assertEqual(self.state["currentPillar"], "01")
        self.assertIsNone(self.state["pillars"]["01"]["approval"])
        self.ok("criteria-lock", "--pillar", "02")
        self.ok("task-start", "--pillar", "02", "--title", "contratos", "--agent", "mobile-engineer")
        self.ok("req-set", "NE-001.1", "--agent", "mobile-engineer", "--state", "IMPLEMENTED", "--impl", "src/A.kt")
        self.assertEqual(self.state["requirements"]["NE-001.1"]["pillar"], "02")
        self.assertIn("foi só antecipado", self.refused("gate", "--pillar", "02"))
        self.refused("owner-approve", "--pillar", "02", *words, says="foi só antecipado")
        self.refused("anticipate", "--pillar", "04", *words, says="seguinte")
        self.ok("anticipate", "--pillar", "03", *words)
        self.refused("anticipate", "--pillar", "03", *words, says="ANTICIPATED")
        self.refused("task-start", "--pillar", "04", "--title", "cedo", "--agent", "mobile-engineer", says="LOCKED")
        self.refused("owner-approve", "--pillar", "03", *words, says="foi só antecipado")
        self.assertEqual(self.state["currentPillar"], "01")
        self.ok("validate")

    def test_audit_expires_when_a_requirement_changes(self):
        self.suite()
        self.implement("PE-001.1")
        self.assertEqual(self.audit()[0], 0)
        self.assertNotIn("[auditoria]", self.refused("gate"))
        self.implement("PE-001.2")
        self.refused("gate", says="mudaram depois da auditoria")

    def test_audit_expires_when_the_source_changes(self):
        self.suite()
        self.implement("PE-001.1")
        self.assertEqual(self.audit()[0], 0)
        self.assertNotIn("[auditoria]", self.refused("gate"))
        source = self.root / "core/src/main/kotlin/Novo.kt"
        source.parent.mkdir(parents=True)
        source.write_text("class Novo", "utf-8")
        self.refused("gate", says="o código mudou depois da auditoria")
        source.unlink()
        self.assertNotIn("[auditoria]", self.refused("gate"))


class Audit(RegistryCase):
    def test_executor_is_never_the_auditor(self):
        self.suite()
        self.implement("PE-001.1")
        self.ok("task-start", "--agent", "software-engineer", "--title", "outra parte", "--component", "PE-014")
        for scope, auditor in (("pillar", "mobile_engineer"), ("pillar", "software-engineer"), ("PE-001", "mobile-engineer")):
            code, text = self.audit("--scope", scope, auditor=auditor)
            self.assertEqual(code, 1)
            self.assertIn("não audita o próprio trabalho", text)
        self.assertEqual(self.audit("--scope", "PE-001")[0], 0)

    def test_task_approval_comes_only_from_another_agent(self):
        self.ok("task-start", "--agent", "mobile-engineer", "--title", "tarefa")
        self.assertIn("só tarefa concluída", self.audit("--scope", "T-0001")[1])
        self.ok("task-finish", "T-0001")
        self.assertEqual(self.audit("--scope", "T-0001", auditor="mobile-engineer")[0], 1)
        self.assertEqual(self.state["tasks"]["T-0001"]["approval"], "PENDING")
        self.assertEqual(self.audit("--scope", "T-0001")[0], 0)
        self.assertEqual(self.state["tasks"]["T-0001"]["approval"], "APPROVED")


class Resources(RegistryCase):
    def start(self, title, *extra):
        return self.run_cli("task-start", "--agent", "mobile-engineer", "--title", title, *extra)

    def test_four_agents_at_most(self):
        for title in ("um", "dois", "três", "quatro"):
            self.assertEqual(self.start(title)[0], 0)
        self.assertIn("limite de 4", self.start("cinco")[1])
        self.assertIn("WAITING", self.start("cinco", "--queue")[1])
        self.refused("task-update", "T-0005", "--start", says="Limite de 4")
        self.ok("task-finish", "T-0001")
        self.ok("task-update", "T-0005", "--start")
        self.assertEqual(self.state["tasks"]["T-0005"]["state"], "IN_PROGRESS")

    def test_duplicates_locked_pillars_and_dependencies(self):
        self.assertEqual(self.start("Detector de aparelho", "--requirement", "PE-001.1")[0], 0)
        self.assertIn("duplicada de T-0001", self.start("  detector DE Aparelho ")[1])
        self.assertIn("duplicada de T-0001", self.start("outro nome", "--requirement", "PE-001.1")[1])
        self.assertIn("LOCKED", self.start("adiantar", "--pillar", "02")[1])
        self.assertIn("depende de T-0001", self.start("depois", "--depends", "T-0001")[1])

    def test_metrics_exist_only_when_supplied(self):
        self.start("tarefa")
        self.assertEqual([resources.metrics(self.state)[k] for k in resources.METRICS], [None, None, None])
        self.assertIn("tokensIn indisponível", self.ok("progress"))
        self.ok("task-finish", "T-0001", "--tokens-in", 10)
        self.assertEqual([resources.metrics(self.state)[k] for k in resources.METRICS], [10, None, None])

    def test_cache_follows_file_content(self):
        self.refused("cache", "check", "--key", "k", "src")
        self.ok("cache", "mark", "--key", "k", "src")
        self.ok("cache", "check", "--key", "k", "src")
        (self.root / "src" / "A.kt").write_text("class B", "utf-8")
        self.refused("cache", "check", "--key", "k", "src")


class Outputs(RegistryCase):
    def test_dashboard_matches_registry_and_escapes_text(self):
        self.suite()
        self.implement("PE-001.*")
        self.ok("req-set", "PE-001.1", "--agent", "quality-auditor", "--state", "VERIFIED", "--evidence", "unit:reports/unit.txt")
        title = "</script><img src=x onerror=alert(1)>\u2028"
        self.ok("block", "--title", title)
        raw = (self.root / "dashboard" / "data.js").read_text("utf-8")
        self.assertNotIn("<", raw)
        self.assertNotIn("\u2028", raw)
        data, state = dashboard.read_built(self.paths), self.state
        progress = json.loads(self.ok("progress", "--json"))
        self.assertEqual(data["seq"], state["seq"])
        self.assertEqual(data["issues"], list(state["issues"].values()))
        self.assertEqual(data["issues"][0]["title"], title)
        self.assertEqual([p["id"] for p in data["pillars"]], list(SLUGS))
        self.assertEqual([p["status"] for p in data["pillars"]], [state["pillars"][n]["status"] for n in SLUGS])
        for key in ("implementationPercent", "homologationPercent", "verified", "mandatory"):
            self.assertEqual(data["pillars"][0]["summary"][key], progress[key])
        self.assertEqual(data["overall"]["implementationPercent"], round(progress["implementationPercent"] / 20, 1))
        shown = {c["id"]: c["state"] for comp in data["pillars"][0]["components"] for c in comp["criteria"]}
        self.assertEqual({k: shown[k] for k in state["requirements"]}, {k: v["state"] for k, v in state["requirements"].items()})
        self.assertIsNone(data["resources"]["tokensIn"])

    def test_dashboard_never_uses_html_from_data(self):
        code = (REPO / "dashboard" / "app.js").read_text("utf-8")
        self.assertIsNone(re.search(r"innerHTML|outerHTML|insertAdjacentHTML|document\.write|\beval\(", code))
        page = (REPO / "dashboard" / "index.html").read_text("utf-8")
        self.assertNotIn("http://", page)
        self.assertNotIn("https://", page)

    def test_handoff_has_what_the_next_session_needs(self):
        self.ok("task-start", "--agent", "mobile-engineer", "--title", "Detector de aparelho")
        self.ok("block", "--title", "sem aparelho físico")
        text = (self.root / "HANDOFF.md").read_text("utf-8")
        for part in ("01 POCO Engine", "Branch", "Commit", "Última atividade", "Continuar T-0001", "sem aparelho físico",
                     "PE-025: NOT_STARTED", "./gradlew :core:test :engine:testDebugUnitTest :engine:assembleRelease",
                     "python3 -m unittest discover -s tests/orchestration", "bash scripts/verify.sh"):
            self.assertIn(part, text)
        self.ok("handoff", "--next", "Revisar o catálogo")
        self.assertIn("Próxima ação: Revisar o catálogo", self.ok("handoff", "--short"))


class Hooks(RegistryCase):
    def hook(self, name, event):
        text = event if isinstance(event, str) else json.dumps(event)
        out = subprocess.run(["python3", str(REPO / ".claude" / "hooks" / "poco_hook.py"), name], input=text, text=True,
                             capture_output=True, timeout=20)
        self.assertEqual(out.returncode, 0, out.stderr)
        return json.loads(out.stdout)["hookSpecificOutput"] if out.stdout else {}

    def decision(self, tool, **data):
        if "file_path" in data:
            data["file_path"] = str(self.root / data["file_path"])
        return self.hook("pre-tool", {"tool_name": tool, "tool_input": data}).get("permissionDecision")

    def test_registry_files_are_protected(self):
        for name in ("registry/criteria.lock.json", "registry/state.json", "registry/events.jsonl",
                     "pillars/01-poco-engine/requirements.json", "registry/../registry/criteria.lock.json"):
            self.assertEqual(self.decision("Write", file_path=name, content="x"), "deny", name)
        self.assertIsNone(self.decision("Write", file_path="core/A.kt", content="x"))

    def test_pillar_approval_fields_are_protected(self):
        name = "pillars/02-neural-engine/pillar.json"
        self.assertEqual(self.decision("Edit", file_path=name, old_string='"LOCKED"', new_string='"APPROVED"'), "deny")
        self.assertEqual(self.decision("Write", file_path=name, content="{}"), "deny")
        self.assertIsNone(self.decision("Edit", file_path=name, old_string='"spec": null', new_string='"spec": "spec.md"'))

    def test_shell_writes_and_owner_approval(self):
        for command in ("echo 1 > registry/criteria.lock.json", "sed -i s/a/b/ registry/criteria.lock.json", "rm registry/events.jsonl",
                        "cp /tmp/x registry/state.json"):
            self.assertEqual(self.decision("Bash", command=command), "deny", command)
        for command in ("cat registry/criteria.lock.json 2>/dev/null", "cp registry/state.json /tmp/copia", "git add registry/events.jsonl"):
            self.assertIsNone(self.decision("Bash", command=command), command)
        self.assertEqual(self.decision("Bash", command="python3 -m orchestration owner-approve --quote a --source b"), "ask")

    def test_session_start_edit_log_and_stop(self):
        self.assertIn("pilar 01", self.hook("session-start", {})["additionalContext"])
        self.ok("task-start", "--agent", "mobile-engineer", "--title", "tarefa")
        self.hook("post-edit", {"tool_name": "Edit", "tool_input": {"file_path": str(self.root / "src/A.kt")}})
        self.hook("post-edit", {"tool_name": "Edit", "tool_input": {"file_path": "/etc/hosts"}})
        self.hook("stop", {})
        listing = lambda: sorted((p, p.stat().st_mtime_ns) for p in self.root.rglob("*") if p.is_file() and p.name != "registry.lock")  # noqa: E731
        self.assertEqual(len(list(self.paths.snapshots.glob("*-auto.json"))), 1)
        before = listing()
        self.hook("stop", {})
        self.assertEqual(listing(), before)
        self.ok("task-finish", "T-0001", "--files-from-hook")
        self.assertEqual(self.state["tasks"]["T-0001"]["files"], ["src/A.kt"])

    def test_internal_errors_never_block(self):
        for name in ("session-start", "post-edit", "pre-tool", "stop", "desconhecido"):
            self.assertEqual(self.hook(name, "isto não é JSON"), {})
        self.paths.events.write_bytes(b"\x00lixo\n")
        self.paths.state.unlink()
        for name in ("session-start", "stop"):
            self.hook(name, {})


class Project(unittest.TestCase):
    """Read-only checks of the real repository."""

    def test_project_registry_is_valid(self):
        self.assertEqual(validate_all(Paths(REPO)), [])

    def test_agents_and_settings(self):
        names = json.loads((REPO / "registry" / "agent-names.json").read_text("utf-8"))
        files = {p.stem: p.read_text("utf-8") for p in (REPO / ".claude" / "agents").glob("*.md")}
        self.assertEqual(set(names.values()), set(files))
        for name, text in files.items():
            head = re.match(r"---\n(.*?)\n---\n", text, re.S).group(1)
            self.assertIn(f"name: {name}\n", head + "\n")
            self.assertRegex(head, r"(?m)^description: \".+\"$")
        settings = json.loads((REPO / ".claude" / "settings.json").read_text("utf-8"))
        self.assertEqual(set(settings["hooks"]), {"SessionStart", "PreToolUse", "PostToolUse", "Stop"})


if __name__ == "__main__":
    unittest.main()
