import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/homologation"))
import thermal_physical as thermal  # noqa: E402


def run(**changes):
    base = {
        "rehearsal": False, "exit": 0, "plugged": False, "skin": "OS3.0",
        "benchmark": {"recoveryMs": 90_000, "sustained": {"headroomPeak": 0.97, "batteryCelsiusAfter": 38.0, "energyMwh": 900.0, "durationMs": 900_000}},
        "diagnostics": {"capabilities": {"status": "SUPPORTED"}, "history": [{"to": "ELEVATED"}, {"to": "MODERATE"}]},
        "system": [{"status": 0, "batteryCelsius": 31.0}, {"status": 3, "batteryCelsius": 38.2}],
    }
    return {**base, **changes}


class ConclusionsTest(unittest.TestCase):
    def test_emulator_never_passes_anything(self):
        self.assertTrue(all(v.startswith("NAO_MEDIDO") for v in thermal.conclusions(run(rehearsal=True)).values()))

    def test_a_device_that_never_got_hot_proves_neither_forecast_nor_recovery(self):
        result = thermal.conclusions(run(system=[{"status": 0, "batteryCelsius": 31.0}]))
        self.assertTrue(result["TC-04.4"].startswith("NAO_MEDIDO"))
        self.assertTrue(result["TC-20.4"].startswith("NAO_MEDIDO"))

    def test_energy_needs_the_battery_and_ten_minutes(self):
        self.assertEqual(thermal.conclusions(run())["TC-24.4"], "PASS")
        short = run()
        short["benchmark"]["sustained"]["durationMs"] = 60_000
        self.assertTrue(thermal.conclusions(short)["TC-24.4"].startswith("NAO_MEDIDO"))

    def test_repeated_throttling_fails_recovery(self):
        again = run()
        again["diagnostics"]["history"] += [{"to": "ELEVATED"}]
        self.assertEqual(thermal.conclusions(again)["TC-20.4"], "FAIL")

    def test_logcat_pieces_are_joined_in_order(self):
        log = "I PocoThermal: BENCH 1 2}\nI PocoThermal: BENCH 0 {\"a\": 1"
        self.assertEqual(thermal.joined(log, "BENCH"), {"a": 12})
        self.assertIsNone(thermal.joined(log, "DIAG"))


if __name__ == "__main__":
    unittest.main()
