"""Regras do projeto que nenhum teste de Kotlin enxerga: manifestos, base de vulnerabilidades e versões fixadas."""
import importlib.util
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
ANDROID = "{http://schemas.android.com/apk/res/android}"


def manifest(module):
    return ET.parse(ROOT / module / "src/main/AndroidManifest.xml").getroot()


class ManifestTest(unittest.TestCase):
    def test_library_declares_one_normal_permission_and_no_component(self):
        root = manifest("engine")
        self.assertEqual(["android.permission.ACCESS_NETWORK_STATE"], [p.get(ANDROID + "name") for p in root.iter("uses-permission")])
        for tag in ("activity", "activity-alias", "service", "receiver", "provider"):
            self.assertEqual([], list(root.iter(tag)), tag)

    def test_full_diagnosis_shortcut_is_only_for_the_shell(self):
        root = manifest("sample")
        exported = {n.get(ANDROID + "name"): n.get(ANDROID + "permission") for t in ("activity", "activity-alias", "service", "receiver", "provider")
                    for n in root.iter(t) if n.get(ANDROID + "exported") == "true"}
        self.assertEqual({".DiagnosticActivity": None, ".Homologation": "android.permission.DUMP"}, exported)
        self.assertEqual([], list(root.iter("uses-permission")))


class SupplyChainTest(unittest.TestCase):
    def test_advisories_are_downloaded_on_every_run(self):
        spec = importlib.util.spec_from_file_location("supply_chain", ROOT / "tools/security/supply_chain.py")
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        with mock.patch.object(module, "fetch", side_effect=InterruptedError) as fetch, self.assertRaises(InterruptedError):
            module.vulnerabilities({})
        fetch.assert_called_once_with(module.OSV, cached=False)

    def test_versions_are_pinned(self):
        text = (ROOT / "gradle/libs.versions.toml").read_text(encoding="utf-8")
        versions = re.findall(r'^[\w-]+ = "([^"]+)"$', text, re.M)
        self.assertGreater(len(versions), 5)
        self.assertEqual([], [v for v in versions if not re.fullmatch(r"\d+(\.\d+)*(-[\w.]+)?", v) or "SNAPSHOT" in v])
        self.assertRegex((ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text(encoding="utf-8"), r"distributionSha256Sum=[0-9a-f]{64}")


if __name__ == "__main__":
    unittest.main()
