"""Regras do resumo físico: emulador, aparelho errado ou limite estourado nunca viram PASS."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("physical", ROOT / "tools/homologation/physical.py")
physical = importlib.util.module_from_spec(spec)
spec.loader.exec_module(physical)


POCO_GPU = {"openGlEs": "OPERATION_VERIFIED", "vulkan": "OPERATION_VERIFIED"}
MONITOR = {"valid": True, "seconds": 600, "estimatedMah": 0.4}
DEVICE = {"catalogId": "klee", "match": "EXACT", "romSignals": [], "codename": "klee"}
POCO = {"environment": "PHYSICAL_DEVICE", "isPoco": True}


def run(**changes):
    base = {"rehearsal": False, "context": POCO, "device": DEVICE, "instrumented": True, "diagnosis": True, "validationFailures": 0, "degraded": [],
            "oem": {"kind": "HYPEROS"}, "gpu": {"openGlEs": "OPERATION_VERIFIED", "vulkan": "OPERATION_VERIFIED"},
            "basicMs": {"max": 900}, "cacheMs": {"p95": 40}, "monitor": MONITOR}
    return physical.conclusions({**base, **changes})


class ConclusionsTest(unittest.TestCase):
    def test_healthy_x8_pro_passes_and_overhead_is_left_to_the_verifier(self):
        result = run()
        self.assertEqual("MEASURED", result.pop("PE-020.2"))
        self.assertEqual({"PASS"}, set(result.values()))

    def test_emulator_rehearsal_or_other_brand_never_passes(self):
        cases = [{"context": {**POCO, "environment": "EMULATOR"}}, {"context": {**POCO, "isPoco": False}}, {"context": {"environment": "PHYSICAL_DEVICE"}}, {"rehearsal": True}]
        for change in cases:
            self.assertEqual({"NOT_PHYSICAL"}, set(run(**change).values()), change)

    def test_any_failure_blocks_the_final_homologation(self):
        cases = {"PG-001": {"basicMs": {"max": 1000.1}}, "PG-002": {"cacheMs": {"p95": 50.1}}, "PE-010.1": {"instrumented": False}, "PE-015.2": {"diagnosis": False}}
        for criterion, change in cases.items():
            result = run(**change)
            self.assertEqual(("FAIL", "FAIL"), (result[criterion], result["PG-009"]), change)
        for change in ({"validationFailures": 1}, {"degraded": ["cpu"]}, {"gpu": {"openGlEs": "DRIVER_FAILURE", "vulkan": "UNAVAILABLE"}},
                       {"gpu": {"openGlEs": "OPERATION_VERIFIED", "vulkan": "DRIVER_FAILURE"}}, {"gpu": {"openGlEs": "OPERATION_VERIFIED", "vulkan": "UNAVAILABLE"}}):
            self.assertEqual("FAIL", run(**change)["PG-009"], change)

    def test_invalid_short_or_powerless_monitoring_is_not_a_measurement(self):
        for broken in (None, {**MONITOR, "valid": False}, {**MONITOR, "seconds": 299}, {**MONITOR, "estimatedMah": None}):
            result = run(monitor=broken)
            self.assertEqual(("FAIL", "FAIL"), (result["PE-020.2"], result["PG-009"]), broken)

    def test_uncertain_identity_is_not_homologated(self):
        for change in ({"match": "CODENAME_ONLY"}, {"romSignals": ["TEST_KEYS"]}, {"codename": "dash"}):
            self.assertEqual("FAIL", run(device={**DEVICE, **change})["PG-009"], change)

    def test_modified_rom_does_not_prove_hyperos(self):
        self.assertEqual("FAIL", run(device={**DEVICE, "romSignals": ["TEST_KEYS"]})["PE-010.1"])

    def test_one_failed_diagnosis_among_five_counts(self):
        good = {"PASS": 25, "NOT_EVALUATED": 0, "FAIL": 0}
        series = physical.across({"validation": [{**good, "FAIL": 1}, good, good, good, good], "gpu": POCO_GPU})
        self.assertEqual(1, series["validationFailures"]); self.assertEqual("FAIL", run(**series)["PE-010.1"])
        mixed = physical.across({"validation": [good], "gpu": {**POCO_GPU, "vulkan": "DRIVER_FAILURE / OPERATION_VERIFIED"}})
        self.assertEqual("FAIL", run(**mixed)["PG-009"])

    def test_logs_do_not_keep_the_serial_number(self):
        with tempfile.TemporaryDirectory() as folder:
            log = Path(folder) / "x.log"
            physical.step("eco", ["echo", "device 'ABC123' not found"], log, "ABC123")
            self.assertEqual("device '<aparelho>' not found\n", log.read_text("utf-8"))

    def test_other_poco_or_other_system_does_not_count_for_the_target(self):
        self.assertEqual("NOT_APPLICABLE", run(device={**DEVICE, "catalogId": "dash", "codename": "dash"})["PG-009"])
        self.assertEqual("NOT_APPLICABLE", run(oem={"kind": "MIUI"})["PE-010.1"])

    def test_uid_and_power_are_read_in_old_and_new_formats(self):
        for dump in ("    userId=10130\n", "    appId=10130\n    pkg=Package{1}"):
            self.assertEqual(10130, physical.app_uid(dump))
        self.assertIsNone(physical.app_uid("nada"))
        for line in ("    Uid u0a130: 0.0123 ( cpu=0.01 )", "    UID u0a130: 0.0123 fg: 0.01 bg: 0"):
            self.assertEqual(0.0123, physical.power_mah(f"  Estimated power use (mAh):\n    UID u0a13: 9\n{line}\n", 10130))
        self.assertIsNone(physical.power_mah("", 10130))

    def test_statistics(self):
        self.assertEqual(19, physical.p95(list(range(1, 21))))
        self.assertEqual(3.0, physical.cpu_seconds("12 (a b) c) S 1 1 1 0 -1 0 0 0 0 0 200 100 0 0 20", 100))


if __name__ == "__main__":
    unittest.main()
