"""JARVIS: "falhas ocultadas por testes simulados". Um número publicado só vale com modelo real, lista travada e conta refeita linha a linha."""
import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CORPUS = ROOT / "reports/voice/corpus"
RESULTS = ROOT / "reports/voice/benchmark"
CATALOG = ROOT / "voice-core/src/main/kotlin/com/elonext/poco/voice/model/VoiceModelCatalog.kt"


def load(path):
    return json.loads(path.read_text("utf-8"))


class PublishedResultsTest(unittest.TestCase):
    def setUp(self):
        self.results = [load(f) for f in sorted(RESULTS.glob("*.json"))]
        self.results = [r for r in self.results if "rows" in r]
        self.locked = {n.removesuffix(".json"): v["sha256"] for f in CORPUS.glob("trava*.json") for n, v in load(f)["listas"].items()}

    def test_tuning_and_final_lists_were_both_measured(self):
        self.assertLessEqual({"comandos-ajuste", "comandos-final", "final"}, {r["list"] for r in self.results})

    def test_numbers_come_from_the_locked_lists_and_the_real_models(self):
        catalog = set(re.findall(r'"([0-9a-f]{64})"', CATALOG.read_text("utf-8")))
        for r in self.results:
            self.assertEqual(self.locked[r["list"]], r["listSha256"], r["list"])
            self.assertTrue(r["models"], r["list"])
            self.assertLessEqual(set(r["models"].values()), catalog, "modelo fora do catálogo")
            self.assertIn("não é desempenho de POCO", r["measuredOn"])

    def test_every_clip_is_there_and_the_sums_match(self):
        for r in self.results:
            rows, clips = r["rows"], load(CORPUS / f"{r['list']}.json")
            self.assertEqual(sorted(c["id"] for c in clips), sorted(x["id"] for x in rows), f"{r['list']}: clipe ausente ou repetido")
            commands = [x for x in rows if x["expected"]]
            others = [x for x in rows if not x["expected"]]
            self.assertEqual({"expected": len(commands), "right": sum(x["done"] == x["expected"] for x in commands), "nonCommands": len(others),
                              "falseAccepts": sum(bool(x["done"]) for x in others)},
                             {k: r["commands"].get(k, 0) for k in ("expected", "right", "nonCommands", "falseAccepts")}, r["list"])
            self.assertEqual({"errors": sum(x["wordErrors"] for x in rows), "total": sum(x["words"] for x in rows)}, r["wer"], r["list"])

    def test_every_turn_ends_with_a_reason_when_nothing_was_done(self):
        silent = [x["id"] for r in self.results for x in r["rows"] if not x["done"] and not x["reason"]]
        self.assertEqual([], silent)


if __name__ == "__main__":
    unittest.main()
