"""O corpus está travado, sem locutor nos dois lados, sem áudio e sem identificador completo (VE-25.2)."""
import hashlib
import json
import pathlib
import re
import subprocess
import sys
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
REPORTS = ROOT / "reports" / "voice" / "corpus"
sys.path.insert(0, str(ROOT / "tools" / "voice"))
import cv_index  # noqa: E402
import labels  # noqa: E402

LISTS = ("ajuste", "final", "comandos-ajuste", "comandos-final")


def read(name):
    return json.loads((REPORTS / f"{name}.json").read_text(encoding="utf-8"))


class CorpusTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.lists = {name: read(name) for name in LISTS}
        cls.humans = [clip for clips in cls.lists.values() for clip in clips]

    def test_every_locked_list_keeps_its_hash(self):
        for lock in REPORTS.glob("trava*.json"):
            for name, entry in json.loads(lock.read_text(encoding="utf-8"))["listas"].items():
                data = (REPORTS / name).read_bytes()
                self.assertEqual(hashlib.sha256(data).hexdigest(), entry["sha256"], name)
                self.assertEqual(len(json.loads(data)), entry["clipes"], name)

    def test_no_speaker_on_both_sides(self):
        tuning = {c["speaker"] for n in ("ajuste", "comandos-ajuste") for c in self.lists[n]}
        final = {c["speaker"] for n in ("final", "comandos-final") for c in self.lists[n]} - {None}
        self.assertNotIn(None, tuning)
        self.assertEqual(tuning & final, set())

    def test_no_audio_is_repeated(self):
        for key in ("id", "wavSha256", "sourceSha256"):
            self.assertEqual(len({c[key] for c in self.humans}), len(self.humans), key)

    def test_only_free_licenses(self):
        self.assertEqual({(c["origem"], c["licenca"]) for c in self.humans}, {("common-voice-22-pt", "CC0-1.0"), ("fleurs-pt_br", "CC-BY-4.0")})

    def test_unknown_speaker_and_sex_are_declared(self):
        for clip in self.humans:
            self.assertIn(clip["sexo"], ("M", "F", "não declarado"))
            if clip["speaker"] is None:
                self.assertEqual((clip["origem"], clip["sexo"]), ("fleurs-pt_br", "não declarado"))
            else:
                self.assertRegex(clip["speaker"], r"^[0-9a-f]{12}$")

    def test_full_speaker_id_is_never_published(self):
        for path in REPORTS.glob("*.json"):
            self.assertIsNone(re.search(r"[0-9a-f]{65,}|client_id", path.read_text(encoding="utf-8")), path.name)

    def test_general_sets_have_only_declared_brazilians(self):
        for name in ("ajuste", "final"):
            self.assertNotIn("origem não declarada", {c["sotaque"] for c in self.lists[name]})

    def test_command_labels_come_from_the_written_sentence(self):
        for name in ("comandos-ajuste", "comandos-final"):
            for clip in self.lists[name]:
                self.assertEqual((clip["expect"], clip["motivo"]), labels.label(clip["text"]), clip["text"])

    def test_variants_keep_the_side_and_the_noise_apart(self):
        used = {}
        for side in ("ajuste", "final"):
            for prefix in ("", "comandos-"):
                source = {c["id"]: c for c in self.lists[prefix + side]}
                for clip in read(f"variantes-{prefix}{side}"):
                    self.assertEqual((clip["set"], clip["text"]), (side, source[clip["clipe"]]["text"]))
                    used.setdefault(side, set()).add(clip.get("ruido"))
        self.assertEqual(used["ajuste"] & used["final"], {None})

    def test_synthetic_voice_never_mixes_with_human_voice(self):
        clips = read("comandos-sinteticos")
        self.assertTrue(all(c["sintetico"] is True and c["set"] == "sintetico" and c["sexo"] == "sintética" for c in clips))
        self.assertFalse(any(c.get("sintetico") for c in self.humans))
        self.assertEqual({c["voz"] for c in clips if c["parte"] == "ajuste"} & {c["voz"] for c in clips if c["parte"] == "final"}, set())
        mandatory = {c["text"] for c in clips if c["categoria"] == "obrigatorio"}
        self.assertEqual(mandatory, {"Abre o Zap.", "Abre o FF.", "Abre o WhatsApp.", "Abre o Free Fire.", "Abaixa o volume.", "Aumenta o volume.",
                                     "Que horas são?", "Liga a lanterna.", "Desliga a lanterna."})

    def test_no_audio_in_git(self):
        files = subprocess.run(["git", "ls-files", "tools/voice", "tests/voice", "reports/voice"], cwd=ROOT, capture_output=True, text=True, check=True)
        self.assertEqual([f for f in files.stdout.split() if re.search(r"\.(wav|mp3|ogg|flac|onnx|bin|parquet)$", f)], [])


class IndexTest(unittest.TestCase):
    def test_accent_groups(self):
        for text, group in {
            "": "não declarado", "Paulistano.": "SP", "Sulista,catarinense,tubaronense": "Sul", "Carioca": "RJ", "Mineiro,Sul de Minas": "MG",
            "Sotaque Potiguar, da capital do Rio Grande do Norte (Natal)": "Nordeste", "Região Norte - Pará": "Norte/Centro-Oeste",
            "Mineiro,Carioca": "misto", "neutro": "outro declarado", "Gaucho,Rio Grande do Sul, Porto Alegre": "Sul",
        }.items():
            with self.subTest(text):
                self.assertEqual(cv_index.accent_group(text), group)

    def test_only_brazilians_enter(self):
        self.assertTrue(cv_index.is_brazilian({"Portuguese (Brasil)"}, []))
        self.assertTrue(cv_index.is_brazilian(set(), ["Mineiro"]))
        for variants, accents in ((set(), []), ({"Portuguese (Portugal)"}, []), (set(), ["Lisboeta"]), (set(), ["galego"]),
                                  ({"Portuguese (Brasil)"}, ["não local,estrangeiro"])):
            self.assertFalse(cv_index.is_brazilian(variants, accents), (variants, accents))

    def test_words_that_only_look_like_commands(self):
        self.assertIsNone(labels.label("contínua"))
        self.assertEqual(labels.label("Continua")[0]["command"], "media.play")
        self.assertEqual(labels.label("Me adiciona no WhatsApp")[0], {"kind": "none"})


if __name__ == "__main__":
    unittest.main()
