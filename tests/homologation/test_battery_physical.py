import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/homologation"))
import battery_physical as battery  # noqa: E402

DUMP = """Current Battery Service state:
  AC powered: false
  USB powered: true
  Wireless powered: false
  Max charging voltage: 5000000
  Charge counter: 2850000
  status: 2
  level: 57
  scale: 100
  voltage: 4012
"""
SYSTEM = {"percent": 57, "plugged": True, "status": "CHARGING", "millivolts": 4012, "chargeUah": 2_850_000}
SAMPLE = {"percent": 57, "plug": "USB", "status": "CHARGING", "millivolts": 4050, "chargeUah": 2_851_000}


def run(**changes):
    return {**{"rehearsal": False, "exit": 0, "device": {"family": "X"}, "system": SYSTEM, "diagnostics": {"sample": SAMPLE}}, **changes}


class ConclusionsTest(unittest.TestCase):
    def test_emulator_never_passes_anything(self):
        self.assertTrue(all(v.startswith("NAO_MEDIDO") for v in battery.conclusions(run(rehearsal=True)).values()))

    def test_only_what_the_script_observed_can_pass(self):
        result = battery.conclusions(run())
        self.assertEqual(["BI-02.4"], [k for k, v in result.items() if v == "PASS"])
        self.assertEqual(8, len(result))

    def test_phone_outside_the_poco_catalog_never_passes(self):
        self.assertTrue(all(v.startswith("NAO_MEDIDO") for v in battery.conclusions(run(device=None)).values()))

    def test_every_field_is_compared_with_the_system(self):
        for field, bad in (("percent", 50), ("percent", None), ("plug", "NONE"), ("plug", None), ("status", "FULL"), ("millivolts", 3500), ("millivolts", None), ("chargeUah", 2_000_000), ("chargeUah", None)):
            self.assertEqual(battery.conclusions(run(diagnostics={"sample": {**SAMPLE, field: bad}}))["BI-02.4"], "FAIL", f"{field}={bad}")
        self.assertEqual(battery.conclusions(run(diagnostics={"sample": None}))["BI-02.4"], "FAIL")
        self.assertEqual(battery.conclusions(run(system=None))["BI-02.4"], "FAIL")
        self.assertEqual(battery.conclusions(run(exit=1))["BI-02.4"], "FAIL")

    def test_counter_the_system_does_not_have_is_not_required(self):
        absent = {**SYSTEM, "chargeUah": None}
        self.assertEqual(battery.conclusions(run(system=absent, diagnostics={"sample": {**SAMPLE, "chargeUah": None}}))["BI-02.4"], "PASS")

    def test_system_dump_is_read_without_guessing(self):
        self.assertEqual(battery.system_level(DUMP), SYSTEM)
        self.assertIsNone(battery.system_level("level: 57"))


if __name__ == "__main__":
    unittest.main()
