"""Temporary registry with the real criteria and schemas; the project registry is never written."""
import contextlib
import io
import json
import os
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO))

from orchestration import rules  # noqa: E402
from orchestration.__main__ import main  # noqa: E402
from orchestration.paths import Paths  # noqa: E402
from orchestration.store import Store, dump  # noqa: E402


def make_root(root: Path) -> None:
    shutil.copytree(REPO / "pillars", root / "pillars")
    shutil.copytree(REPO / "registry" / "schemas", root / "registry" / "schemas")
    # The real files may already hold progress: go back to a blank registry with the same criteria.
    for path in (root / "pillars").glob("*/requirements.json"):
        document = json.loads(path.read_text("utf-8"))
        for item in [c for comp in document["components"] for c in comp["criteria"]] + document["gates"]:
            item.update(state="NOT_STARTED", implementation=[], tests=[], result=None, commit=None, evidence=[], limitations=[])
        path.write_text(dump(document), "utf-8")
    for name, text in {"src/A.kt": "class A", "reports/unit.txt": "ok", "reports/audit.md": "laudo",
                       "reports/device.json": '{"context": {"environment": "PHYSICAL_DEVICE", "isPoco": true}}',
                       "reports/emulator.json": '[{"context": {"environment": "EMULATOR"}}]'}.items():
        (root / name).parent.mkdir(parents=True, exist_ok=True)
        (root / name).write_text(text, "utf-8")


class RegistryCase(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(prefix="poco-orch-")
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name).resolve()
        make_root(self.root)
        patch = mock.patch.dict(os.environ, {"POCO_ORCH_ROOT": str(self.root)})
        patch.start()
        self.addCleanup(patch.stop)
        self.paths = Paths()
        self.ok("init")

    def run_cli(self, *args):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = main([str(a) for a in args])
        return code, out.getvalue() + err.getvalue()

    def ok(self, *args):
        code, text = self.run_cli(*args)
        self.assertEqual(code, 0, text)
        return text

    def refused(self, *args, says=""):
        code, text = self.run_cli(*args)
        self.assertEqual(code, 1, text)
        self.assertIn(says, text)
        return text

    @property
    def state(self):
        return Store(self.paths).load()

    def record(self, rid):
        return self.state["requirements"].get(rid, {"state": "NOT_STARTED"})

    def suite(self, name="core-unit", passed=3, failed=0, skipped=0):
        self.ok("test-result", "--agent", "udp-testing", "--suite", name, "--command", "teste", "--environment", "host",
                "--passed", passed, "--failed", failed, "--skipped", skipped)

    def implement(self, *ids, state="IMPLEMENTED"):
        self.ok("req-set", *ids, "--agent", "mobile-engineer", "--state", state, "--impl", "src/A.kt", "--test", "core-unit")

    def verify_all(self):
        """Every mandatory criterion verified with files, a passing suite and a different agent."""
        self.suite()
        lot = [{"id": c["id"], "state": "IMPLEMENTED", "implementation": ["src/A.kt"], "tests": ["core-unit"]}
               for c in rules.criteria(rules.load_requirements(self.paths, "01")) if not c.get("derivedFrom")]
        self.apply(lot, "mobile-engineer")
        self.apply([{"id": c["id"], "state": "VERIFIED", "evidence": [
            {"kind": "physical", "path": "reports/device.json", "device": "aparelho de teste"}]} for c in lot], "quality-auditor")

    def apply(self, lot, agent):
        path = self.root / "lote.json"
        path.write_text(json.dumps(lot), "utf-8")
        self.ok("req-apply", path, "--agent", agent)

    def audit(self, *extra, auditor="mobile-auditor", verdict="APPROVED"):
        return self.run_cli("audit-record", "--auditor", auditor, "--verdict", verdict, "--findings", "sem achados",
                            "--evidence", "reports/audit.md", *extra)
