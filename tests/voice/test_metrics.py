"""Casos com resultado calculado à mão (VE-24.1 e VE-24.2)."""
import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[2] / "tools" / "voice"))
import metrics  # noqa: E402


class TextTest(unittest.TestCase):
    def test_normalize_ignores_case_and_punctuation(self):
        self.assertEqual(metrics.normalize("Abre o Zap, por favor!"), ["abre", "o", "zap", "por", "favor"])
        self.assertEqual(metrics.normalize("guarda-chuva"), ["guarda", "chuva"])

    def test_accent_is_an_error(self):
        self.assertNotEqual(metrics.normalize("está"), metrics.normalize("esta"))

    def test_decomposed_accent_is_the_same_letter(self):
        self.assertEqual(metrics.normalize("ma\u0303e"), ["mãe"])

    def test_written_number_equals_spoken_number(self):
        for written, said in {
            "0": "zero", "14": "quatorze", "21": "vinte e um", "100": "cem", "101": "cento e um", "999": "novecentos e noventa e nove",
            "1000": "mil", "1.340": "mil trezentos e quarenta", "2.100": "dois mil e cem", "2024": "dois mil e vinte e quatro",
            "1.000.000": "um milhão", "30%": "trinta por cento", "30 %": "trinta porcento", "7:30": "sete e trinta", "7:00": "sete",
            "2,5": "dois vírgula cinco", "2,05": "dois vírgula zero cinco", "190.": "cento e noventa", "007": "zero zero sete",
        }.items():
            with self.subTest(written):
                self.assertEqual(metrics.normalize(written), metrics.normalize(said))

    def test_different_numbers_stay_different(self):
        self.assertNotEqual(metrics.normalize("13"), metrics.normalize("30"))

    def test_distance(self):
        self.assertEqual(metrics.distance("casa", "casa"), 0)
        self.assertEqual(metrics.distance("kitten", "sitting"), 3)
        self.assertEqual(metrics.distance([], ["a", "b"]), 2)
        self.assertEqual(metrics.distance(["a", "b"], []), 2)

    def test_wer_and_cer(self):
        r = metrics.error_rates([("abre o zap", "abre o zap"), ("liga a lanterna agora", "liga lanterna agora já")])
        self.assertEqual((r["palavras"], r["wer"], r["frasesExatas"]), (7, 28.57, 50.0))
        self.assertEqual(metrics.error_rates([("casa", "caso")])["cer"], 25.0)

    def test_errors_are_summed_before_dividing(self):
        self.assertEqual(metrics.error_rates([("a", "b"), ("a b c", "a b c")])["wer"], 25.0)

    def test_empty_hypothesis_is_total_error_and_insertions_can_pass_100(self):
        self.assertEqual(metrics.error_rates([("abre o zap", "")])["wer"], 100.0)
        self.assertEqual(metrics.error_rates([("oi", "oi tudo bem com")])["wer"], 300.0)

    def test_nothing_measured_is_not_a_result(self):
        for pairs in ([], [("...", "oi")]):
            with self.assertRaises(ValueError):
                metrics.error_rates(pairs)


class NumbersTest(unittest.TestCase):
    def test_percentile_is_nearest_rank(self):
        values = list(range(100, 0, -1))
        self.assertEqual([metrics.percentile(values, q) for q in (50, 95, 99, 100)], [50, 95, 99, 100])
        self.assertEqual(metrics.percentile([7], 99), 7)
        self.assertEqual(metrics.percentile([1, 2, 3, 4], 50), 2)

    def test_percentile_rejects_empty_and_bad_q(self):
        for values, q in (([], 50), ([1], 0), ([1], 101)):
            with self.assertRaises(ValueError):
                metrics.percentile(values, q)

    def test_latency_summary(self):
        self.assertEqual(metrics.latency([10, 20, 30, 40]), {"n": 4, "p50": 20, "p95": 40, "p99": 40})

    def test_wilson_interval(self):
        self.assertEqual(metrics.wilson(50, 100), (40.4, 59.6))
        self.assertEqual(metrics.wilson(10, 10)[1], 100.0)
        self.assertLess(metrics.wilson(10, 10)[0], 73)


class CommandTest(unittest.TestCase):
    ZAP = {"kind": "command", "command": "app.open", "parameters": {"appId": "whatsapp"}}

    def test_each_outcome_is_counted_once(self):
        r = metrics.command_scores([
            (self.ZAP, {"command": "app.open", "parameters": {"appId": "whatsapp", "extra": 1}}),
            (self.ZAP, {"command": "app.open", "parameters": {"appId": "waze"}}),
            (self.ZAP, {"command": "light.on"}),
            (self.ZAP, {"command": None}),
            ({"kind": "none"}, {"command": None}),
            ({"kind": "none"}, {"command": "volume.up"}),
            ({"kind": "negated", "command": "app.open"}, {"command": "app.open"}),
            ({"kind": "negated", "command": "app.open"}, {}),
        ])
        self.assertEqual((r["pedidos"], r["certos"], r["trocados"], r["falsasRejeicoes"]), (4, 1, 2, 1))
        self.assertEqual((r["semPedido"], r["falsasAceitacoes"]), (4, 2))
        self.assertEqual((r["acerto"], r["taxaFalsaAceitacao"]), (25.0, 50.0))

    def test_numbers_match_as_text(self):
        expect = {"kind": "command", "command": "volume.set", "parameters": {"percent": 30}}
        self.assertEqual(metrics.command_scores([(expect, {"command": "volume.set", "parameters": {"percent": "30"}})])["certos"], 1)

    def test_no_rate_without_cases(self):
        r = metrics.command_scores([({"kind": "none"}, {})])
        self.assertNotIn("acerto", r)

    def test_unknown_kind_fails(self):
        with self.assertRaises(ValueError):
            metrics.command_scores([({"kind": "talvez"}, {})])


if __name__ == "__main__":
    unittest.main()
