"""Integridade dos conjuntos de avaliação independentes do Instant Response. Não mede o interpretador."""

import hashlib
import json
import re
import unicodedata
import unittest
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
DATASET = HERE / "evaluation.json"
SECOND = HERE / "evaluation-2.json"
THIRD = HERE / "evaluation-3.json"
FOURTH = HERE / "evaluation-4.json"
FIFTH = HERE / "evaluation-5.json"
SIXTH = HERE / "evaluation-6.json"
SEVENTH = HERE / "evaluation-7.json"
CONTRACT = HERE.parents[1] / "instant-core" / "COMMANDS.md"
# Congelado: só muda com justificativa registrada no README.
SHA256 = "1978fcf724c34d24274a45f649a1127f61696b2ddb3375d4bd66301d5d95d134"
SECOND_SHA256 = "8b7aff3ad81a5a1ed05bda9ce4625ab5b0f0631e7dc90196a4147e46adcfea2e"
THIRD_SHA256 = "b507d747a56cdea9fe9e5794e280a21f1191ace9d23f207c039c86cf92f3c576"
FOURTH_SHA256 = "dc7dad6bd1d63d18eac4e844604b65ec03c9065d147fb4348c399568ad873fdb"
FIFTH_SHA256 = "2f89a7630f11abe0e9b8b044f1948709b4390517e90a908fe3ffd3e8dccd45d2"
SIXTH_SHA256 = "d7d1eaefaf718d1638b441ee9dc01fdd865c7efb6aaad0b96c986cdcf5376849"

MINIMUMS = {"obrigatorio": 23, "variacao": 230, "transcricao": 60, "negativo": 60, "sensivel": 45, "ambiguo": 20}
SECOND_MINIMUMS = {"variacao": 200, "transcricao": 60, "negativo": 60, "sensivel": 50, "ambiguo": 25}
THIRD_MINIMUMS = {"variacao": 220, "transcricao": 70, "negativo": 70, "sensivel": 50, "ambiguo": 25}
FOURTH_MINIMUMS = {"variacao": 200, "transcricao": 60, "negativo": 60, "sensivel": 45, "ambiguo": 25}
FOURTH_COUNTS = {"variacao": 232, "transcricao": 68, "negativo": 67, "sensivel": 52, "ambiguo": 30}
SEVENTH_SHA256 = "03df96a3f158c61a4c089cb433831e65056c50c8b6998b516d59240200895980"
SEVENTH_COUNTS = {"variacao": 231, "transcricao": 77, "negativo": 69, "sensivel": 58, "ambiguo": 26}
SIXTH_COUNTS = {"variacao": 296, "transcricao": 80, "negativo": 73, "sensivel": 59, "ambiguo": 31}
FIFTH_COUNTS = {"variacao": 250, "transcricao": 63, "negativo": 61, "sensivel": 48, "ambiguo": 28}
KINDS = {"command", "negated", "incomplete", "ambiguous", "complex", "unknown"}
APP_IDS = {
    "whatsapp", "whatsapp_business", "free_fire", "free_fire_max", "instagram", "youtube", "facebook", "telegram",
    "tiktok", "spotify", "netflix", "chrome", "gmail", "maps", "waze", "uber",
}
STREAMS = {"MEDIA", "CALL", "NOTIFICATION", "ALARM"}
NUMERIC = {"percent": (0, 100), "levels": (1, 15), "duration": (1, 86400), "value": (0, float("inf"))}
MANDATORY = [
    "Abre o Zap", "Abre WhatsApp", "Abre FF", "Abre Free Fire", "Abre Instagram", "Abre YouTube", "Abre a câmera",
    "Abre configurações", "Liga a lanterna", "Desliga a lanterna", "Aumenta o volume", "Baixa o volume",
    "Coloca o volume em 30%", "Pausa a música", "Próxima música", "Que horas são?", "Qual é a data de hoje?",
    "Calcula 25 vezes 12", "Quanto é 15% de 200?", "Coloca um temporizador de cinco minutos",
    "Abre um aplicativo inexistente", "Cancela o comando anterior", "Não abre o WhatsApp",
]


def plain(text):
    decomposed = unicodedata.normalize("NFD", text.lower())
    return "".join(c for c in decomposed if not unicodedata.combining(c))


def key(text):
    return " ".join(re.sub(r"[^\w%+]", " ", plain(text)).split())


def contract():
    """Id -> nomes de parâmetros, lidos da tabela de COMMANDS.md."""
    commands = {}
    for line in CONTRACT.read_text(encoding="utf-8").splitlines():
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if line.startswith("|") and re.match(r"[a-z]+\.[a-z_]+", cells[0]):
            names = set(re.findall(r"(\w+):[A-Z]+", cells[1]))
            for command in cells[0].split(","):
                commands[command.strip()] = names
    return commands


class DatasetChecks:
    """Verificações comuns aos cinco conjuntos."""

    @classmethod
    def setUpClass(cls):
        cls.data = json.loads(cls.path.read_text(encoding="utf-8"))
        cls.cases = cls.data["cases"]
        cls.commands = contract()

    def test_frozen(self):
        self.assertEqual(self.sha256, hashlib.sha256(self.path.read_bytes()).hexdigest())

    def test_schema(self):
        self.assertEqual({"version", "cases"}, set(self.data))
        self.assertEqual(1, self.data["version"])
        for case in self.cases:
            with self.subTest(case=case):
                self.assertLessEqual({"text", "kind", "parameters", "category"}, set(case))
                self.assertLessEqual(set(case), {"text", "kind", "command", "parameters", "category"})
                self.assertTrue(case["text"].strip())
                self.assertIn(case["kind"], KINDS)
                self.assertIn(case["category"], self.minimums)
                self.assertIsInstance(case["parameters"], dict)

    def test_commands_exist_in_contract(self):
        self.assertGreater(len(self.commands), 40)
        for case in self.cases:
            with self.subTest(text=case["text"]):
                kind, command = case["kind"], case.get("command")
                if kind == "complex":
                    self.assertIn(command, {"KNOWLEDGE", "INFERENCE"})
                elif kind in {"ambiguous", "unknown"}:
                    self.assertIsNone(command)
                elif kind == "command" or command is not None:
                    self.assertIn(command, self.commands)

    def test_every_command_is_covered(self):
        used = {c.get("command") for c in self.cases if c["kind"] == "command"}
        self.assertEqual(set(), set(self.commands) - used)

    def test_parameters(self):
        for case in self.cases:
            with self.subTest(text=case["text"]):
                if case["kind"] != "command":
                    self.assertEqual({}, case["parameters"])
                    continue
                for name, value in case["parameters"].items():
                    if name == "appId":
                        self.assertEqual("app.open", case["command"])
                        self.assertIn(value, APP_IDS)
                        continue
                    self.assertIn(name, self.commands[case["command"]])
                    if name in NUMERIC:
                        low, high = NUMERIC[name]
                        self.assertNotIsInstance(value, (bool, str))
                        self.assertTrue(low <= value <= high)
                    elif name == "time":
                        self.assertRegex(value, r"^([01]\d|2[0-3]):[0-5]\d$")
                    elif name == "stream":
                        self.assertIn(value, STREAMS)
                    else:
                        self.assertEqual(plain(value).strip(), value)
                        self.assertTrue(value)

    def test_minimums(self):
        counts = Counter(c["category"] for c in self.cases)
        self.assertGreaterEqual(len(self.cases), self.total)
        for category, minimum in self.minimums.items():
            with self.subTest(category=category):
                self.assertGreaterEqual(counts[category], minimum)

    def test_no_duplicates(self):
        counts = Counter(key(c["text"]) for c in self.cases)
        self.assertEqual([], [text for text, total in counts.items() if total > 1])


class DatasetTest(DatasetChecks, unittest.TestCase):
    path, sha256, minimums, total = DATASET, SHA256, MINIMUMS, 420

    def test_mandatory_phrases(self):
        self.assertEqual(sorted(MANDATORY), sorted(c["text"] for c in self.cases if c["category"] == "obrigatorio"))


class SecondDatasetTest(DatasetChecks, unittest.TestCase):
    path, sha256, minimums, total = SECOND, SECOND_SHA256, SECOND_MINIMUMS, 395

    def test_no_phrase_repeats_the_first_set(self):
        first = {key(c["text"]) for c in json.loads(DATASET.read_text(encoding="utf-8"))["cases"]}
        self.assertEqual([], [c["text"] for c in self.cases if key(c["text"]) in first])


class ThirdDatasetTest(DatasetChecks, unittest.TestCase):
    path, sha256, minimums, total = THIRD, THIRD_SHA256, THIRD_MINIMUMS, 435

    def test_no_phrase_repeats_the_other_sets(self):
        others = {key(c["text"]) for p in (DATASET, SECOND) for c in json.loads(p.read_text(encoding="utf-8"))["cases"]}
        self.assertEqual([], [c["text"] for c in self.cases if key(c["text"]) in others])


class FourthDatasetTest(DatasetChecks, unittest.TestCase):
    path, sha256, minimums, total = FOURTH, FOURTH_SHA256, FOURTH_MINIMUMS, 390

    def test_exact_counts(self):
        self.assertEqual(FOURTH_COUNTS, dict(Counter(c["category"] for c in self.cases)))

    def test_no_phrase_repeats_the_other_sets(self):
        others = {
            key(c["text"])
            for p in (DATASET, SECOND, THIRD)
            for c in json.loads(p.read_text(encoding="utf-8"))["cases"]
        }
        self.assertEqual(0, sum(key(c["text"]) in others for c in self.cases))


class FifthDatasetTest(DatasetChecks, unittest.TestCase):
    path, sha256, minimums, total = FIFTH, FIFTH_SHA256, FOURTH_MINIMUMS, 390

    def test_exact_counts(self):
        self.assertEqual(FIFTH_COUNTS, dict(Counter(c["category"] for c in self.cases)))

    def test_no_phrase_repeats_the_other_sets(self):
        others = {
            key(c["text"])
            for p in (DATASET, SECOND, THIRD, FOURTH)
            for c in json.loads(p.read_text(encoding="utf-8"))["cases"]
        }
        self.assertEqual(0, sum(key(c["text"]) in others for c in self.cases))


class SixthDatasetTest(DatasetChecks, unittest.TestCase):
    path, sha256, minimums, total = SIXTH, SIXTH_SHA256, FOURTH_MINIMUMS, 390

    def test_exact_counts(self):
        self.assertEqual(SIXTH_COUNTS, dict(Counter(c["category"] for c in self.cases)))

    def test_no_phrase_repeats_the_other_sets(self):
        others = {
            key(c["text"])
            for p in (DATASET, SECOND, THIRD, FOURTH, FIFTH)
            for c in json.loads(p.read_text(encoding="utf-8"))["cases"]
        }
        self.assertEqual(0, sum(key(c["text"]) in others for c in self.cases))


class SeventhDatasetTest(DatasetChecks, unittest.TestCase):
    path, sha256, minimums, total = SEVENTH, SEVENTH_SHA256, FOURTH_MINIMUMS, 390

    def test_exact_counts(self):
        self.assertEqual(SEVENTH_COUNTS, dict(Counter(c["category"] for c in self.cases)))

    def test_no_phrase_repeats_the_other_sets(self):
        others = {
            key(c["text"])
            for p in (DATASET, SECOND, THIRD, FOURTH, FIFTH, SIXTH)
            for c in json.loads(p.read_text(encoding="utf-8"))["cases"]
        }
        self.assertEqual(0, sum(key(c["text"]) in others for c in self.cases))


if __name__ == "__main__":
    unittest.main()
