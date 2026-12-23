import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/homologation"))
import instant_physical as instant  # noqa: E402

OWN = instant.PACKAGE


def row(text, state="DISPATCHED", top=OWN, error=None, installed=True, command=None):
    expected, target = next((e, t) for n, e, t in instant.COMMANDS if n == text)
    r = {"text": text, "expected": expected, "target": target, "installed": installed, "top": top, "state": state, "error": error, "command": command or expected}
    return {**r, "failure": instant.judge(r)}


class JudgeTest(unittest.TestCase):
    def test_opening_counts_only_when_the_system_shows_the_app(self):
        self.assertIsNone(row("Abre o Zap", top="com.whatsapp")["failure"])
        self.assertIn("a tela é", row("Abre o Zap", "DONE")["failure"])
        self.assertIn("a tela é", row("Abre a câmera", "DONE")["failure"])

    def test_missing_app_is_right_only_when_it_is_really_missing(self):
        self.assertIsNone(row("Abre FF", "UNAVAILABLE", error="APP_NOT_INSTALLED", installed=False)["failure"])
        self.assertIsNotNone(row("Abre FF", "UNAVAILABLE", error="APP_NOT_INSTALLED", installed=True)["failure"])

    def test_refusals_must_be_refused(self):
        self.assertIsNone(row("Não abre o WhatsApp", "IGNORED")["failure"])
        self.assertIsNotNone(row("Não abre o WhatsApp", "DISPATCHED", top="com.whatsapp")["failure"])
        self.assertIsNotNone(row("Qual é a minha senha", "DONE")["failure"])

    def test_top_package_is_read_from_each_android_layout(self):
        self.assertEqual("com.whatsapp", instant.top_package("  mResumedActivity: ActivityRecord{1a2b u0 com.whatsapp/.Main t12}"))
        self.assertEqual("com.android.settings", instant.top_package("topResumedActivity=ActivityRecord{1a2b u0 com.android.settings/.S t12}"))
        self.assertIsNone(instant.top_package("nada"))


class ConclusionTest(unittest.TestCase):
    BENCH = {"peakResidentKb": 90_000, "failures": 0, "stages": {"RECOGNITION": {"p95Us": 900.0}, "DISPATCH": {"p95Us": 9_000.0}}}

    def rows(self):
        opens = [row("Abre o Zap", top="com.whatsapp"), row("Abre FF", top="com.dts.freefireth"), row("Abre a câmera", top="com.android.camera")]
        return opens + [row(t, "DONE") for t in ("Liga a lanterna", "Desliga a lanterna", "Pausa a música")] + [row(t) for t in ("Coloca um temporizador de cinco minutos", "Me acorda às sete")]

    def test_everything_measured_passes_and_a_rehearsal_never_does(self):
        self.assertEqual({"PASS"}, set(instant.conclusions(self.rows(), self.BENCH, 0.4, False).values()))
        self.assertEqual({"NOT_PHYSICAL"}, set(instant.conclusions(self.rows(), self.BENCH, 0.4, True).values()))

    def test_what_was_not_measured_is_not_approved(self):
        result = instant.conclusions(self.rows()[:1], None, None, False)
        self.assertEqual({"IR-008.4": "NOT_MEASURED", "IR-009.4": "FAIL", "IR-011.3": "NOT_MEASURED", "IR-024.4": "NOT_MEASURED", "IR-025.4": "NOT_MEASURED"}, result)

    def test_slow_dispatch_fails(self):
        slow = {**self.BENCH, "stages": {**self.BENCH["stages"], "DISPATCH": {"p95Us": 300_001.0}}}
        self.assertEqual("FAIL", instant.conclusions(self.rows(), slow, None, False)["IR-024.4"])


if __name__ == "__main__":
    unittest.main()
