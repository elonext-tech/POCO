import copy
import csv
import hashlib
import io
import json
import re
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "catalog"))
import build_catalog as bc  # noqa: E402

SOURCES = ROOT / "catalog" / "poco" / "sources"
PLAY = (SOURCES / "google-play-poco.csv").read_bytes()
ENRICHMENT = (SOURCES / "enrichment.json").read_bytes()
BUILT = bc.build(PLAY, ENRICHMENT)


class PublishedFiles(unittest.TestCase):
    def test_outputs_are_reproducible(self):
        self.assertEqual([], bc.check())
        self.assertEqual(bc.outputs(), bc.outputs())

    def test_check_detects_a_changed_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            target = root / "catalog" / "poco" / "sources"
            target.mkdir(parents=True)
            (target / "google-play-poco.csv").write_bytes(PLAY)
            (target / "enrichment.json").write_bytes(ENRICHMENT)
            self.assertEqual(6, len(bc.check(root)))
            for path, data in bc.outputs(root).items():
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(data)
            self.assertEqual([], bc.check(root))
            catalog = root / "catalog" / "poco" / "poco-catalog.json"
            catalog.write_bytes(catalog.read_bytes() + b" ")
            self.assertEqual(["catalog/poco/poco-catalog.json"], bc.check(root))

    def test_checksum_is_the_hex_of_the_exact_file(self):
        data = (bc.CATALOG / "poco-catalog.json").read_bytes()
        self.assertEqual(hashlib.sha256(data).hexdigest(), (bc.CATALOG / "poco-catalog.sha256").read_text().strip())
        bc.validate_catalog(data)

    def test_docs_never_claim_physical_homologation(self):
        rows = [r for r in bc.render_docs(BUILT).splitlines() if r.endswith("não realizada |")]
        self.assertEqual(len(BUILT["catalog"]["devices"]), len(rows))


class Coverage(unittest.TestCase):
    def setUp(self):
        self.rows = list(csv.reader(io.StringIO(PLAY.decode())))[1:]
        self.devices = BUILT["catalog"]["devices"]

    def test_every_poco_row_is_covered(self):
        # Independent of the tool's own counting.
        poco = [r for r in self.rows if r[0] == "POCO" or r[1].lower().startswith("poco")]
        self.assertEqual(104, len(poco))
        found = {(d["codename"], d["name"].lower(), m["code"]) for d in self.devices for m in d["models"]}
        self.assertEqual([], [r for r in poco if (r[2], r[1].lower(), r[3]) not in found])
        self.assertEqual(104, BUILT["coverage"]["googlePlay"]["pocoRowsCovered"])

    def test_every_sibling_row_is_attached(self):
        found = {(s["brand"], s["name"], s["codename"], s["model"]) for d in self.devices for s in d["siblings"]}
        siblings = {tuple(r) for r in self.rows if r[0] != "POCO" and not r[1].lower().startswith("poco")}
        self.assertEqual(siblings, found)

    def test_only_group_brands_are_kept(self):
        self.assertLessEqual({r[0] for r in self.rows}, {"POCO", "Xiaomi", "Redmi"})

    def test_devices_outside_google_play_are_flagged(self):
        outside = [d["id"] for d in self.devices if "gplay" not in d["sources"]]
        self.assertEqual(sorted(outside), BUILT["coverage"]["devices"]["supplementary"])

    def test_shared_codenames_become_distinct_devices(self):
        names = {d["id"]: d["name"] for d in self.devices}
        self.assertEqual("POCO C3", names["angelicain-c3"])
        self.assertEqual("POCO C31", names["angelicain-c31"])
        self.assertEqual("POCO C81x", names["serenity-c81x"])
        self.assertEqual(names["rock"], names["stone"])

    def test_first_physical_target(self):
        klee = next(d for d in self.devices if d["id"] == "klee")
        self.assertEqual(("POCO X8 Pro", "dimensity-8500-ultra", 36), (klee["name"], klee["soc"], klee["launchApi"]))

    def test_duplicate_model_brand_is_recorded(self):
        m5s = next(d for d in self.devices if d["id"] == "rosemary")
        self.assertEqual([{"code": "2207117BPG", "region": "GLOBAL", "brand": "POCO"}], m5s["models"])
        self.assertIn(("DUPLICATE_MODEL_BRAND", "2207117BPG"), {(x["kind"], x["subject"]) for x in BUILT["discrepancies"]})

    def test_every_shared_soc_code_is_recorded(self):
        owners = {}
        for s in BUILT["catalog"]["socs"]:
            for c in s["codes"]:
                owners.setdefault(c.upper(), set()).add(s["id"])
        recorded = {x["subject"] for x in BUILT["discrepancies"] if x["kind"] == "AMBIGUOUS_SOC_CODE"}
        self.assertEqual({c for c, ids in owners.items() if len(ids) > 1}, recorded)
        self.assertIn("MT6899", recorded)


class Normalisation(unittest.TestCase):
    def test_names(self):
        self.assertEqual("POCO F7 Pro", bc.normalize_name(" Poco  F7 Pro"))
        self.assertEqual(["F", "PAD", "C"], [bc.family_of(n) for n in ("POCO F7", "POCO Pad M1", "POCO C85x 5G")])
        with self.assertRaises(bc.CatalogError):
            bc.family_of("POCO Watch")

    def test_regions(self):
        expected = {"2511FPC34G": "GLOBAL", "2511FPC34I": "INDIA", "25078PC3EE": "EUROPE", "25128PC17L": "LATAM",
                    "211033MI": "INDIA", "25128PC17Y": "UNKNOWN", "2302EPCC4H": "UNKNOWN", "POCO F2 Pro": "UNKNOWN",
                    "POCOPHONE F1": "UNKNOWN", "POCO X2": "UNKNOWN"}
        self.assertEqual(expected, {m: bc.region_of(m) for m in expected})

    def test_other_manufacturers_sharing_a_codename_are_dropped(self):
        rows = [("POCO", "POCO M7 5G", "flame", "24108PCE2I"), ("Google", "Pixel 4", "flame", "Pixel 4"),
                ("Redmi", "Redmi 14C 5G", "flame", "X"), ("Redmi", "Redmi 9", "lancelot", "Y")]
        self.assertEqual({"POCO", "Redmi"}, {r[0] for r in bc.relevant_rows(rows)})
        self.assertEqual(2, len(bc.relevant_rows(rows)))


class CorruptedCatalog(unittest.TestCase):
    def reject(self, change, message):
        doc = copy.deepcopy(BUILT["catalog"])
        change(doc)
        with self.assertRaisesRegex(bc.CatalogError, message):
            bc.validate_catalog(json.dumps(doc).encode())

    def test_valid_document_passes(self):
        bc.validate_catalog(copy.deepcopy(BUILT["catalog"]))

    def test_rejections(self):
        def put(path, value):
            def change(doc):
                target = doc
                for key in path[:-1]:
                    target = target[key]
                target[path[-1]] = value
            return change

        device, soc, source = ("devices", 0), ("socs", 0), ("sources", 0)
        cases = [
            (put(("extra",), 1), "unknown keys"),
            (put((*device, "imei"), "1"), "unknown keys"),
            (lambda d: d["devices"][0].pop("ramGb"), "missing keys"),
            (put(("schemaVersion",), 2), "schemaVersion"),
            (put(("schemaVersion",), True), "schemaVersion"),
            (put(("catalogVersion",), "latest"), "catalogVersion"),
            (put(("generatedAt",), "23/12/2026"), "generatedAt"),
            (put(("devices",), []), "non-empty"),
            (put((*device, "family"), "Z"), "family"),
            (put((*device, "homologation"), "PHYSICAL"), "homologation"),
            (put((*device, "soc"), "exynos"), "dangling soc"),
            (put((*device, "soc"), None), "come together"),
            (put((*device, "ramGb"), [8, 6]), "sorted"),
            (put((*device, "ramGb"), ["8"]), "integer"),
            (put((*device, "abis"), ["x86"]), "abis"),
            (put((*device, "launchApi"), 5), "launchApi"),
            (put((*device, "launchApi"), "27"), "launchApi"),
            (put((*device, "launchOs"), "IOS"), "launchOs"),
            (put((*device, "name"), "POCO\u0000X"), "control character"),
            (put((*device, "name"), "POCO\u202eX"), "control character"),
            (put((*device, "name"), ""), "invalid text"),
            (put((*device, "name"), "P" * 201), "invalid text"),
            (put((*device, "sources"), []), "sources"),
            (put((*device, "sources"), ["memory"]), "dangling source"),
            (put((*device, "models"), []), "models"),
            (put((*device, "models", 0, "region"), "MARS"), "region"),
            (put((*soc, "sources"), []), "sources"),
            (put((*soc, "codes"), []), "codes"),
            (put((*soc, "vendor"), "APPLE"), "vendor"),
            (put((*soc, "confidence"), "LOW"), "confidence"),
            (put((*source, "url"), "http://example.com"), "https"),
            (put((*source, "kind"), "RUMOR"), "kind"),
            (put((*source, "sha256"), "abc"), "digest"),
            (lambda d: d["devices"].append(d["devices"][0]), "duplicate"),
            (lambda d: d["socs"].append(d["socs"][0]), "duplicate"),
            (lambda d: d["sources"].append(d["sources"][0]), "duplicate"),
        ]
        for i, (change, message) in enumerate(cases):
            with self.subTest(case=i, message=message):
                self.reject(change, message)

    def test_hostile_bytes(self):
        good = json.dumps(BUILT["catalog"]).encode()
        for name, data in {"truncated": good[:-10], "empty": b"", "not utf-8": b"\xff\xfe\xfa", "nested": b"[" * 200_000,
                           "oversized": good + b" " * bc.MAX_BYTES, "array": b"[]",
                           "repeated key": b'{"schemaVersion":1,"schemaVersion":1}'}.items():
            with self.subTest(name), self.assertRaises(bc.CatalogError):
                bc.validate_catalog(data)


class CorruptedSources(unittest.TestCase):
    def reject(self, message, play=PLAY, change=None):
        data = json.loads(ENRICHMENT)
        if change:
            change(data)
        with self.assertRaisesRegex(bc.CatalogError, message):
            bc.build(play, json.dumps(data).encode())

    def test_play_csv(self):
        self.reject("header", play=b"a,b,c,d\n")
        self.reject("columns", play=PLAY + b"POCO,POCO X9\n")
        self.reject("neither POCO nor siblings", play=PLAY + b"Google,Pixel 4,flame,Pixel 4\n")
        self.reject("repeated rows", play=PLAY + PLAY.splitlines(keepends=True)[1])
        self.reject("encoding", play=b"\x81\x8d")

    def test_utf16_original_format_is_accepted(self):
        self.assertEqual(bc.read_play_csv(PLAY), bc.read_play_csv(PLAY.decode().encode("utf-16")))

    def test_enrichment(self):
        klee = "klee|POCO X8 Pro"

        def fact(field, key, value):
            return lambda d: d["devices"][klee][field].__setitem__(key, value)

        self.reject("unknown devices", change=lambda d: d["devices"].__setitem__("ghost|POCO X99", {}))
        self.reject("unknown facts", change=lambda d: d["devices"][klee].__setitem__("battery", {}))
        self.reject("dangling source", change=fact("ramGb", "sources", ["memory"]))
        self.reject("non-empty", change=fact("ramGb", "sources", []))
        self.reject("requires official", change=fact("ramGb", "sources", ["tree-klee"]))
        self.reject("evidence", change=fact("ramGb", "evidence", ""))
        self.reject("dangling soc", change=fact("soc", "value", "ghost"))
        self.reject("already in Google Play",
                    change=lambda d: d["supplementary"].append({**d["supplementary"][0], "codename": "klee", "name": "POCO X8 Pro"}))

    def test_a_device_without_facts_gets_nulls(self):
        data = json.loads(ENRICHMENT)
        del data["devices"]["klee|POCO X8 Pro"]
        built = bc.build(PLAY, json.dumps(data).encode())
        klee = next(d for d in built["catalog"]["devices"] if d["id"] == "klee")
        self.assertEqual([None] * 5, [klee[k] for k in ("soc", "socConfidence", "ramGb", "launchApi", "abis")])

    def test_ram_never_exceeds_evidence_text(self):
        for key, facts in json.loads(ENRICHMENT)["devices"].items():
            if "ramGb" in facts:
                self.assertEqual(facts["ramGb"]["value"], [int(n) for n in re.findall(r"\d+", facts["ramGb"]["evidence"])], key)


class Fetch(unittest.TestCase):
    def run_fetch(self, **kwargs):
        before = {p: p.read_bytes() for p in bc.CATALOG.rglob("*") if p.is_file()}
        out = io.StringIO()
        with mock.patch("urllib.request.urlopen", **kwargs), redirect_stdout(out), redirect_stderr(out):
            code = bc.main(["--fetch"])
        self.assertEqual(before, {p: p.read_bytes() for p in bc.CATALOG.rglob("*") if p.is_file()})
        return code, out.getvalue()

    def test_differences_are_printed_and_nothing_is_written(self):
        lines = PLAY.decode().splitlines(keepends=True)
        data = "".join([lines[0], *lines[2:], "POCO,POCO X99,newcode,2799ABC11G\n", "Google,Pixel 4,flame,Pixel 4\n"])
        code, out = self.run_fetch(return_value=io.BytesIO(data.encode("utf-16")))
        self.assertEqual(0, code)
        self.assertIn("new: 1\n  POCO | POCO X99 | newcode | 2799ABC11G", out)
        self.assertIn("removed: 1\n  POCO | POCO C3 | angelicain | M2006C3MI", out)

    def test_network_failure(self):
        code, out = self.run_fetch(side_effect=OSError("offline"))
        self.assertEqual(2, code)
        self.assertIn("download failed", out)


if __name__ == "__main__":
    unittest.main()
