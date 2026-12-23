import copy
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/homologation"))
import neural_physical as neural  # noqa: E402

CATALOG = json.loads((ROOT / "catalog/poco/poco-catalog.json").read_text("utf-8"))
CONTEXT = {"environment": "PHYSICAL_DEVICE", "deviceModel": "M2012K11AG", "systemBuild": "x", "engineVersion": "0.1.0", "isPoco": True}
OLD = {"catalogId": "beryllium", "name": "POCO F1", "family": "F", "launchApi": 27, "socVendor": "QUALCOMM"}


def row(engine, ns, effective, kernel="", **extra):
    return {"engine": engine, "modelId": "m", "medianNs": ns, "peakResidentKb": 9, "energyMwhPer1000": None, "context": CONTEXT, "thermalAfter": {"batteryCelsius": 30.0},
            "placement": {"effective": effective, "evidence": "RUNTIME_REPORT", "operators": [{"operator": "CONV_2D", "backend": "CPU_BASIC", "kernel": kernel}]}, **extra}


def cpu_rows(native=50):
    return [row("referencia-basica", 100, ["CPU_BASIC"], "basic"), row("referencia-kotlin", native, ["CPU_BASIC"], "poco-native-neon"),
            row("litert-builtin", 40, ["CPU_BASIC"]), row("litert-xnnpack", 10, ["CPU_OPTIMIZED"])]


def execution(variant, number, rows, accepted=(), sustain=0):
    backends = [{"engine": e, "compatibleModels": ["m"]} for e in accepted]
    return {"variant": variant, "round": number, "sustain": sustain, "apkSha256": "0", "benchmark": copy.deepcopy(rows), "diagnostics": {"backends": backends}}


def result(runs=None, failures=(), device=OLD, rehearsal=False):
    runs = runs if runs is not None else [execution("cpu", n, cpu_rows()) for n in range(3)]
    return neural.summarize(runs, list(failures), device, rehearsal, "c")


class NeuralPhysicalTest(unittest.TestCase):
    def test_cpu_rounds_prove_gains_but_never_an_accelerator(self):
        run = result()
        self.assertEqual({"NE-004.3": "PASS", "NE-005.5": "PASS", "NE-006.4": "FAIL", "NE-007.4": "FAIL", "NE-008.3": "NOT_APPLICABLE",
                          "NE-016.4": "FAIL", "NE-009.4": "PASS", "NE-022.4": "MEASURED"}, run["criteria"])
        self.assertEqual(2, run["armGain"]["m"]["median"])

    def test_emulator_rehearsal_or_other_brand_never_passes(self):
        for change in ({"environment": "EMULATOR"}, {"isPoco": False}):
            runs = [execution("cpu", n, cpu_rows()) for n in range(3)]
            for r in runs:
                for b in r["benchmark"]:
                    b["context"] = {**CONTEXT, **change}
            self.assertEqual({"NOT_PHYSICAL"}, set(result(runs)["criteria"].values()), change)
        self.assertEqual({"NOT_PHYSICAL"}, set(result(rehearsal=True)["criteria"].values()))

    def test_gain_needs_every_round_and_the_native_kernel(self):
        self.assertEqual("FAIL", result([execution("cpu", n, cpu_rows()) for n in range(2)])["criteria"]["NE-005.5"])
        self.assertEqual("FAIL", result([execution("cpu", n, cpu_rows(native=120)) for n in range(3)])["criteria"]["NE-004.3"])
        basic = cpu_rows()
        basic[1]["placement"]["operators"][0]["kernel"] = "basic"
        self.assertEqual("FAIL", result([execution("cpu", n, basic) for n in range(3)])["criteria"]["NE-004.3"])
        self.assertEqual("FAIL", result([execution("cpu", n, cpu_rows(native=50 if n else 120)) for n in range(3)])["criteria"]["NE-004.3"])

    def test_a_missing_or_failed_measurement_never_improves_the_gain(self):
        other = [{**r, "modelId": "m2"} for r in cpu_rows()]
        runs = [execution("cpu", n, cpu_rows() + other) for n in range(3)]
        self.assertEqual("PASS", result(runs)["criteria"]["NE-005.5"])
        runs[2]["benchmark"] = [r for r in runs[2]["benchmark"] if (r["modelId"], r["engine"]) != ("m2", "litert-xnnpack")]
        self.assertEqual("FAIL", result(runs)["criteria"]["NE-005.5"])
        refused = {"variant": "cpu", "round": 2, "engine": "litert-xnnpack", "modelId": "m2", "error": "x"}
        self.assertEqual({"FAIL"}, {result(runs, [refused])["criteria"][c] for c in ("NE-004.3", "NE-005.5", "NE-022.4")})

    def test_xnnpack_gain_needs_proof_and_a_margin_above_noise(self):
        unproven = cpu_rows()
        unproven[3]["placement"]["effective"] = ["CPU_BASIC"]
        self.assertEqual("FAIL", result([execution("cpu", n, unproven) for n in range(3)])["criteria"]["NE-005.5"])
        partly = cpu_rows() + [{**r, "modelId": "m2"} for r in unproven]
        self.assertEqual("MEASURED", result([execution("cpu", n, partly) for n in range(3)])["criteria"]["NE-005.5"])
        noise = cpu_rows()
        noise[3]["medianNs"] = 39.9
        self.assertEqual("FAIL", result([execution("cpu", n, noise) for n in range(3)])["criteria"]["NE-005.5"])
        slower = [{**r, "modelId": "m2", "medianNs": 40} for r in cpu_rows()]
        self.assertEqual("MEASURED", result([execution("cpu", n, cpu_rows() + slower) for n in range(3)])["criteria"]["NE-005.5"])

    def npu(self, rows, accepted=("litert-npu-qualcomm",), failures=(), rounds=3):
        runs = [execution("cpu", n, cpu_rows()) for n in range(3)] + [execution("qualcomm", n, rows, accepted) for n in range(rounds)]
        return result(runs, failures)["criteria"]

    def test_accelerator_needs_runtime_proof_and_accepted_output(self):
        good = row("litert-npu-qualcomm", 5, ["NPU_QUALCOMM"])
        self.assertEqual({"PASS"}, {self.npu([good])[c] for c in ("NE-007.4", "NE-016.4")})
        self.assertEqual("FAIL", self.npu([good], accepted=())["NE-007.4"])
        self.assertEqual("FAIL", self.npu([good], rounds=2)["NE-007.4"])
        for change in ({"effective": []}, {"evidence": "NONE"}, {"cpuShare": True}, {"effective": ["CPU_BASIC", "NPU_QUALCOMM"]}):
            self.assertEqual("FAIL", self.npu([{**good, "placement": {**good["placement"], **change}}])["NE-007.4"], change)

    def test_accelerator_that_crashed_once_never_passes(self):
        good = row("litert-npu-qualcomm", 5, ["NPU_QUALCOMM"])
        crash = {"variant": "qualcomm", "round": 1, "error": ["o aplicativo caiu"], "recovered": True}
        self.assertEqual({"FAIL"}, {self.npu([good], failures=[crash])[c] for c in ("NE-007.4", "NE-016.4", "NE-022.4")})
        refused = {"variant": "qualcomm", "round": 1, "engine": "litert-npu-qualcomm", "modelId": "m2", "error": "operador recusado"}
        self.assertEqual("PASS", self.npu([good], failures=[refused])["NE-007.4"])

    def test_report_passes_only_with_energy_for_every_engine(self):
        base = [execution("cpu", n, cpu_rows()) for n in range(3)]
        load = row("litert-xnnpack", 10, ["CPU_OPTIMIZED"])
        load.update(energyMwhPer1000=0.5, sustained={"energyMwh": 40.0, "averageMilliwatts": 2400.0, "peakBatteryCelsius": 41.0})
        run = result([*base, execution("cpu", 0, [load], sustain=60)])
        self.assertEqual(("PASS", 41.0), (run["criteria"]["NE-022.4"], run["peakBatteryCelsius"]))
        blind = {**load, "engine": "litert-builtin", "energyMwhPer1000": None}
        self.assertEqual("MEASURED", result([*base, execution("cpu", 0, [load, blind], sustain=60)])["criteria"]["NE-022.4"])

    def test_old_measurement_does_not_prove_new_code(self):
        done = [(f, result(device={**OLD, "family": f})) for f in "CMXF"]
        self.assertEqual("FAIL", neural.families(done, current=lambda commit: False)["criteria"]["NG-009"])

    def test_different_devices_are_never_mixed(self):
        other = execution("gpu", 0, cpu_rows())
        other["benchmark"][0]["context"] = {**CONTEXT, "deviceModel": "outro"}
        with self.assertRaises(SystemExit):
            result([execution("cpu", 0, cpu_rows()), other])

    def test_catalog_identity_and_ambiguous_code(self):
        self.assertEqual(("F", 30, "QUALCOMM"), tuple(neural.identify("m2012k11ag", "alioth", CATALOG)[k] for k in ("family", "launchApi", "socVendor")))
        self.assertEqual("marblein", neural.identify("23049PCD8I", "marblein", CATALOG)["catalogId"])
        self.assertIsNone(neural.identify("23049PCD8I", "outro", CATALOG))
        self.assertIsNone(neural.identify("SM-S911B", "dm1q", CATALOG))

    def test_new_device_does_not_prove_the_old_generation(self):
        self.assertEqual("NOT_APPLICABLE", result(device={**OLD, "launchApi": 36})["criteria"]["NE-009.4"])
        self.assertEqual("NOT_APPLICABLE", result(device=None)["criteria"]["NE-009.4"])

    def test_families_need_one_healthy_poco_each(self):
        done = [(f, result(device={**OLD, "family": f})) for f in "CMXF"]
        self.assertEqual("PASS", neural.families(done)["criteria"]["NG-009"])
        self.assertEqual(["F"], neural.families(done[:3])["missing"])
        emulated = [*done[:3], ("F", result(device=OLD, rehearsal=True))]
        self.assertEqual("FAIL", neural.families(emulated)["criteria"]["NG-009"])

    def test_measurement_is_discarded_when_the_code_moves(self):
        def git(head, dirty):
            return mock.patch.object(neural, "git", side_effect=lambda *a: head if a[0] == "rev-parse" else dirty)
        with git("a", ""):
            self.assertIsNone(neural.moved("a", False))
            self.assertIn("commit", neural.moved("b", False))
            self.assertIn("commit", neural.moved("b", True))
        with git("a", " M neural/x.kt"):
            self.assertIn("código", neural.moved("a", False))

    def test_installed_package_survives_a_rebuild(self):
        with tempfile.TemporaryDirectory() as root, tempfile.TemporaryDirectory() as kept, mock.patch.object(neural, "ROOT", Path(root)):
            built = Path(root, "neural-sample/build/outputs/apk/cpu/minified/neural-sample-cpu-minified.apk")
            built.parent.mkdir(parents=True)
            built.write_text("medido")
            apks = neural.freeze(["cpu"], kept)
            built.write_text("recompilado")
            self.assertEqual("medido", apks["cpu"].read_text())

    def test_power_source_is_read_from_the_system(self):
        self.assertTrue(neural.powered("Current Battery Service state:\n  AC powered: false\n  USB powered: true\n"))
        self.assertFalse(neural.powered("  AC powered: false\n  USB powered: false\n  Wireless powered: false\n"))


if __name__ == "__main__":
    unittest.main()
