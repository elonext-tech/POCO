import json
import subprocess
import sys
import unittest

from helper import REPO, RegistryCase, rules
from orchestration.paths import Paths
from orchestration.store import Store, replay

# Third anchor of the owner's criteria, besides criteria.lock.json and the event log.
CRITERIA = "a8c5477677e8e9c50a6ca567210cbe5c5f919467b32f457d4ff8217e695bdc97"


class Criteria(RegistryCase):
    def test_project_criteria_are_the_approved_ones(self):
        document = rules.load_requirements(Paths(REPO), "01")
        self.assertEqual(rules.criteria_hash(document), CRITERIA)
        self.assertEqual([c["id"] for c in document["components"]], [f"PE-{n:03d}" for n in range(1, 26)])
        self.assertTrue(all(3 <= len(c["criteria"]) <= 6 for c in document["components"]))

    def test_changed_criterion_is_detected_and_blocks_updates(self):
        path = self.paths.requirements("01")
        original = path.read_text("utf-8")
        for key, value in (("title", "mais fácil"), ("mandatory", False), ("needsPhysicalDevice", False)):
            document = json.loads(original)
            document["components"][9]["criteria"][0][key] = value  # PE-010.1 needs a physical device
            path.write_text(json.dumps(document), "utf-8")
            with self.subTest(key):
                self.refused("validate", says="critérios alterados")
                self.refused("gate", says="critérios alterados")
                self.refused("req-set", "PE-001.1", "--agent", "mobile-engineer", "--state", "IN_PROGRESS", says="critérios alterados")

    def test_lock_changed_together_with_criteria_is_detected(self):
        path = self.paths.requirements("01")
        document = json.loads(path.read_text("utf-8"))
        document["components"][0]["criteria"].pop()
        path.write_text(json.dumps(document), "utf-8")
        lock = json.loads(self.paths.criteria_lock.read_text("utf-8"))
        lock["pillars"]["01"]["sha256"] = rules.criteria_hash(document)
        self.paths.criteria_lock.write_text(json.dumps(lock), "utf-8")
        self.refused("validate", says="difere do registro de eventos")

    def test_criteria_cannot_be_locked_again(self):
        self.refused("criteria-lock", "--pillar", "01", says="já travados")
        self.refused("criteria-lock", "--pillar", "02", says="LOCKED")


class Requirements(RegistryCase):
    def test_verified_needs_every_proof(self):
        verify = ("req-set", "PE-001.1", "--agent", "quality-auditor", "--state", "VERIFIED")
        self.refused(*verify, says="sem executor")
        self.implement("PE-001.1")
        text = self.refused(*verify, says="nenhuma evidência")
        self.assertIn("teste sem execução registrada", text)
        self.suite()
        self.refused(*verify, "--evidence", "unit:reports/nao-existe.txt", says="Evidência inexistente")
        self.ok(*verify, "--evidence", "unit:reports/unit.txt")
        self.assertEqual(self.record("PE-001.1")["state"], "VERIFIED")

    def test_failed_or_skipped_tests_never_verify(self):
        self.implement("PE-001.1")
        for counts, words in (({"failed": 1}, "falhando"), ({"skipped": 1}, "pulado")):
            self.suite(**counts)
            self.refused("req-set", "PE-001.1", "--agent", "quality-auditor", "--state", "VERIFIED",
                         "--evidence", "unit:reports/unit.txt", says=words)
            self.refused("req-set", "PE-001.1", "--agent", "mobile-engineer", "--state", "TESTED", says=words)

    def test_missing_implementation_file_is_refused(self):
        self.refused("req-set", "PE-001.1", "--agent", "mobile-engineer", "--state", "IMPLEMENTED", says="nenhum arquivo")
        self.refused("req-set", "PE-001.1", "--agent", "mobile-engineer", "--state", "IMPLEMENTED", "--impl", "src/B.kt",
                     says="implementação inexistente")
        self.refused("req-set", "PE-001.1", "--agent", "mobile-engineer", "--state", "IMPLEMENTED", "--impl", "../fora.kt",
                     says="fora do repositório")

    def test_executor_cannot_verify_own_work(self):
        self.suite()
        self.implement("PE-001.1")
        self.refused("req-set", "PE-001.1", "--agent", "mobile_engineer", "--state", "VERIFIED",
                     "--evidence", "unit:reports/unit.txt", says="não verifica o próprio trabalho")

    def test_physical_requirement_needs_physical_evidence(self):
        self.suite()
        self.implement("PE-010.1")
        verify = ("req-set", "PE-010.1", "--agent", "quality-auditor", "--state", "VERIFIED", "--evidence")
        self.refused(*verify, "emulator:reports/unit.txt", says="aparelho físico")
        self.refused(*verify, "physical:reports/device.json", says="exige o aparelho")
        self.refused(*verify, "physical:reports/emulator.json", "--device", "x", says="emulador")
        self.refused(*verify, "physical:reports/unit.txt", "--device", "x", says="JSON gerado")
        declared = {
            "não é um POCO": {"context": {"environment": "PHYSICAL_DEVICE", "isPoco": False}},
            "não declara isPoco": {"context": {"environment": "PHYSICAL_DEVICE"}},
            "PE-010.1 como FAIL": {"context": {"environment": "PHYSICAL_DEVICE", "isPoco": True}, "criteria": {"PE-010.1": "FAIL", "PG-001": "PASS"}},
            "PE-010.1 como ausente": {"context": {"environment": "PHYSICAL_DEVICE", "isPoco": True}, "criteria": {"PG-001": "PASS"}},
        }
        for says, data in declared.items():
            (self.root / "reports/bad.json").write_text(json.dumps(data), "utf-8")
            self.refused(*verify, "physical:reports/bad.json", "--device", "x", says=says)
        self.ok(*verify, "physical:reports/device.json", "--device", "aparelho de teste")

    def test_altered_evidence_stops_counting(self):
        self.suite()
        self.implement("PE-001.1")
        self.ok("req-set", "PE-001.1", "--agent", "quality-auditor", "--state", "VERIFIED", "--evidence", "unit:reports/unit.txt")
        self.assertNotIn("evidência alterada", self.refused("gate"))
        (self.root / "reports/unit.txt").write_text("outro resultado", "utf-8")
        self.refused("gate", says="evidência alterada depois do registro")

    def test_blocked_needs_a_reason_and_derived_gates_are_not_writable(self):
        self.refused("req-set", "PE-010.1", "--agent", "mobile-engineer", "--state", "BLOCKED", says="motivo")
        self.refused("req-set", "PG-007", "--agent", "mobile-engineer", "--state", "IN_PROGRESS", says="automaticamente")

    def test_batch_is_all_or_nothing(self):
        self.suite()
        lot = self.root / "lote.json"
        lot.write_text(json.dumps([{"id": "PE-001.1", "state": "IN_PROGRESS"}, {"id": "PE-001.2", "state": "VERIFIED"}]), "utf-8")
        self.refused("req-apply", lot, "--agent", "mobile-engineer")
        self.assertEqual(self.state["requirements"], {})

    def test_percentages_are_separate_and_drop_when_proof_is_lost(self):
        self.suite()
        self.implement("PE-001.*")
        self.ok("req-set", "PE-001.1", "PE-001.2", "--agent", "quality-auditor", "--state", "VERIFIED", "--evidence", "unit:reports/unit.txt")
        progress = lambda: json.loads(self.ok("progress", "--json"))  # noqa: E731
        before = progress()
        self.assertEqual((before["implemented"], before["verified"]), (6, 2))
        self.suite(failed=1)
        after = progress()
        self.assertEqual((after["implemented"], after["verified"]), (6, 0))
        self.assertEqual(after["invalidated"], ["PE-001.1", "PE-001.2"])
        self.suite()
        (self.root / "reports" / "unit.txt").unlink()
        self.assertEqual(progress()["verified"], 0)

    def test_junit_counts_come_from_the_file(self):
        xml = self.root / "TEST-a.xml"
        xml.write_text('<testsuite><testcase classname="p.ATest" name="a"/><testcase classname="p.BTest" name="b"><skipped/></testcase>'
                       '<testcase classname="p.CTest" name="c"><failure/></testcase></testsuite>', "utf-8")
        self.ok("test-result", "--agent", "udp-testing", "--suite", "core-unit", "--command", "gradle", "--environment", "host",
                "--junit", self.root / "TEST-*.xml")
        run = self.state["suites"]["core-unit"]
        self.assertEqual((run["passed"], run["failed"], run["skipped"]), (1, 1, 1))
        base = ("--agent", "mobile-engineer", "--state", "TESTED", "--impl", "src/A.kt", "--test")
        self.ok("req-set", "PE-001.1", *base, "core-unit::ATest")
        self.refused("req-set", "PE-001.2", *base, "core-unit::BTest", says="pulado")
        self.refused("req-set", "PE-001.2", *base, "core-unit::NaoExisteTest", says="sem execução")

    def test_hand_edited_state_is_reported(self):
        path = self.paths.requirements("01")
        document = json.loads(path.read_text("utf-8"))
        document["components"][0]["criteria"][0]["state"] = "VERIFIED"
        path.write_text(json.dumps(document), "utf-8")
        self.refused("validate", says="PE-001.1: requirements.json difere do registro")


class Storage(RegistryCase):
    def test_concurrent_processes_lose_nothing(self):
        code = ("import sys; sys.path.insert(0, sys.argv[1]); from orchestration.__main__ import main\n"
                "for i in range(4): assert main(['block','--title',f'{sys.argv[2]}-{i}','--optional']) == 0")
        running = [subprocess.Popen([sys.executable, "-c", code, str(REPO), str(n)], stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
                   for n in range(8)]
        for process in running:
            _, err = process.communicate(timeout=50)
            self.assertEqual(process.returncode, 0, err.decode())
        self.assertEqual({i["title"] for i in self.state["issues"].values()}, {f"{n}-{i}" for n in range(8) for i in range(4)})
        self.assertEqual(self.state["seq"], 2 + 32)
        self.ok("validate")
        self.assertEqual(list(self.root.rglob("*.tmp")), [])

    def test_corrupted_state_is_rebuilt_from_snapshot_and_events(self):
        self.ok("checkpoint", "--label", "antes")
        self.ok("block", "--title", "depois do checkpoint")
        good = self.state
        for text in ("{quebrado", "", json.dumps(dict(good, seq=1, checksum="0"))):
            self.paths.state.write_text(text, "utf-8")
            with self.subTest(text[:9]):
                self.assertEqual(self.state, good)
        for snapshot in self.paths.snapshots.glob("*.json"):
            snapshot.write_text("lixo", "utf-8")
        self.assertEqual(self.state, good)
        self.ok("block", "--title", "gravação depois da recuperação")
        self.ok("validate")

    def test_interrupted_append_is_dropped_and_kept_aside(self):
        with open(self.paths.events, "ab") as f:
            f.write(b'{"seq": 3, "at"')
        self.assertEqual(self.state["seq"], 2)
        self.ok("block", "--title", "depois da queda")
        self.assertEqual(self.state["seq"], 3)
        self.assertEqual(len(list(self.paths.local.glob("torn-*.txt"))), 1)
        self.ok("validate")

    def test_event_written_before_a_crash_is_applied(self):
        old = self.paths.state.read_bytes()
        self.ok("block", "--title", "gravado só no log")
        self.paths.state.write_bytes(old)
        self.assertEqual([i["title"] for i in self.state["issues"].values()], ["gravado só no log"])

    def test_tampered_event_blocks_writes(self):
        self.ok("block", "--title", "original")
        raw = self.paths.events.read_text("utf-8").replace("original", "trocado")
        self.paths.events.write_text(raw, "utf-8")
        self.refused("validate", says="adulterado")
        self.refused("block", "--title", "outro", says="corrompido")

    def test_checkpoint_restore_keeps_history(self):
        self.suite()
        self.implement("PE-001.1")
        name = self.ok("checkpoint", "--label", "marco").strip().rsplit("/", 1)[-1]
        self.implement("PE-002.1")
        self.ok("restore", name)
        self.assertEqual(set(self.state["requirements"]), {"PE-001.1"})
        events, problem, _ = Store(self.paths).read_events()
        self.assertIsNone(problem)
        self.assertEqual(events[-1]["type"], "state.restored")
        self.assertIn("PE-002.1", json.dumps(events))
        self.assertEqual(self.state, replay(events))
        self.ok("validate")

    def test_snapshot_count_is_capped(self):
        for n in range(13):
            self.ok("block", "--title", f"n{n}")
            self.ok("checkpoint", "--label", f"m{n}")
            Store(self.paths).checkpoint()
        names = [p.name for p in self.paths.snapshots.glob("*.json")]
        self.assertEqual(sum(n.endswith("-auto.json") for n in names), 5)
        self.assertEqual(len(names), 15)


if __name__ == "__main__":
    unittest.main()
