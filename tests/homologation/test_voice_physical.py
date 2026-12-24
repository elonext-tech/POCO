import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/homologation"))
import voice_physical as voice  # noqa: E402

CAPTURE = {"seconds": 60, "frames": 1874, "lostSamples": 0, "silent": False, "cycles": 20, "reopened": 20}


def run(**changes):
    return {**{"rehearsal": False, "exit": 0, "device": {"family": "X"}, "system": ["builtin_mic"], "capabilities": {"inputs": [{"kind": "BUILT_IN"}]}, "capture": CAPTURE}, **changes}


class ConclusionsTest(unittest.TestCase):
    def test_emulator_and_other_brands_never_pass(self):
        for case in (run(rehearsal=True), run(device=None)):
            self.assertTrue(all(v.startswith("NAO_MEDIDO") for v in voice.conclusions(case).values()))

    def test_only_what_the_script_observed_can_pass(self):
        result = voice.conclusions(run())
        self.assertEqual(["VE-02.4", "VE-03.4"], [k for k, v in result.items() if v == "PASS"])
        self.assertEqual(7, len(result))

    def test_short_silent_lossy_or_stuck_capture_fails(self):
        for change in ({"seconds": 5, "frames": 156}, {"frames": 900}, {"lostSamples": 512}, {"silent": True}, {"reopened": 19}, {"cycles": 0, "reopened": 0}):
            self.assertEqual("FAIL", voice.conclusions(run(capture={**CAPTURE, **change}))["VE-03.4"], change)
        self.assertEqual("FAIL", voice.conclusions(run(capture=None))["VE-03.4"])
        self.assertEqual("FAIL", voice.conclusions(run(exit=1))["VE-02.4"])
        self.assertEqual("FAIL", voice.conclusions(run(system=None))["VE-02.4"])

    def test_system_dump_is_read_without_guessing(self):
        self.assertEqual(["builtin_mic"], voice.input_types("  Devices: AUDIO_DEVICE_IN_BUILTIN_MIC (0x80000004)"))
        self.assertIsNone(voice.input_types("nada"))


if __name__ == "__main__":
    unittest.main()
