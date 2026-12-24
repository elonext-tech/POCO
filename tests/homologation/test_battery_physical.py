import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/homologation"))
import battery_physical as battery  # noqa: E402

DUMP = "Current Battery Service state:\n  AC powered: false\n  USB powered: true\n  Wireless powered: false\n  status: 2\n  level: 57\n  scale: 100\n"


def run(**changes):
    base = {"rehearsal": False, "exit": 0, "system": {"percent": 57, "plugged": True}, "diagnostics": {"sample": {"percent": 57, "plug": "USB"}}}
    return {**base, **changes}


class ConclusionsTest(unittest.TestCase):
    def test_emulator_never_passes_anything(self):
        self.assertTrue(all(v.startswith("NAO_MEDIDO") for v in battery.conclusions(run(rehearsal=True)).values()))

    def test_only_what_the_script_observed_can_pass(self):
        result = battery.conclusions(run())
        self.assertEqual(["BI-02.4"], [k for k, v in result.items() if v == "PASS"])
        self.assertEqual(8, len(result))

    def test_reading_different_from_the_system_fails(self):
        for bad in ({"percent": 50, "plug": "USB"}, {"percent": 57, "plug": "NONE"}, {"percent": None, "plug": "USB"}, None):
            self.assertEqual(battery.conclusions(run(diagnostics={"sample": bad}))["BI-02.4"], "FAIL")
        self.assertEqual(battery.conclusions(run(system=None))["BI-02.4"], "FAIL")

    def test_system_dump_is_read_without_guessing(self):
        self.assertEqual(battery.system_level(DUMP), {"percent": 57, "plugged": True})
        self.assertIsNone(battery.system_level("level: 57"))


if __name__ == "__main__":
    unittest.main()
