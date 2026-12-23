import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/homologation"))
import memory_physical as memory  # noqa: E402


def run(**changes):
    base = {"rehearsal": False, "exit": 0, "skin": "OS3.0", "memTotalKb": 8_000_000, "diagnostics": {"sample": {"physicalBytes": 8_000_000 * 1024}}}
    return {**base, **changes}


class ConclusionsTest(unittest.TestCase):
    def test_emulator_never_passes_anything(self):
        self.assertTrue(all(v.startswith("NAO_MEDIDO") for v in memory.conclusions(run(rehearsal=True)).values()))

    def test_only_what_the_script_observed_can_pass(self):
        result = memory.conclusions(run())
        self.assertEqual(["SR-02.4"], [k for k, v in result.items() if v == "PASS"])

    def test_extended_memory_counted_as_ram_fails(self):
        self.assertEqual(memory.conclusions(run(diagnostics={"sample": {"physicalBytes": 12_000_000 * 1024}}))["SR-02.4"], "FAIL")
        self.assertEqual(memory.conclusions(run(memTotalKb=None))["SR-02.4"], "FAIL")

    def test_logcat_pieces_are_joined_in_order(self):
        log = "I PocoMemory: COST 1 2}\nI PocoMemory: COST 0 {\"a\": 1"
        self.assertEqual(memory.joined(log, "COST"), {"a": 12})
        self.assertIsNone(memory.joined(log, "DIAG"))
        self.assertEqual(memory.total_kb("MemTotal:        7654321 kB\n"), 7654321)


if __name__ == "__main__":
    unittest.main()
