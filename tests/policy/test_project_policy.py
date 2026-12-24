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


class ThermalManifestTest(unittest.TestCase):
    def test_module_declares_no_permission_and_no_component(self):
        manifest = ROOT / "thermal/src/main/AndroidManifest.xml"
        if manifest.exists():
            root = ET.parse(manifest).getroot()
            self.assertEqual([], [e.tag for e in root.iter() if e.tag.startswith("uses-") or e.tag in ("activity", "activity-alias", "service", "receiver", "provider")])


class MemoryPolicyTest(unittest.TestCase):
    """O pilar 05 administra só a memória do próprio processo."""

    def test_module_declares_no_permission_and_no_component(self):
        file = ROOT / "memory/src/main/AndroidManifest.xml"
        if file.exists():
            self.assertEqual([], [e.tag for e in ET.parse(file).getroot().iter() if e.tag.startswith("uses-") or e.tag in ("activity", "activity-alias", "service", "receiver", "provider")])

    def test_code_never_kills_apps_forces_collection_or_reaches_future_pillars(self):
        forbidden = {
            "encerrar aplicativo": r"killBackgroundProcesses|forceStopPackage|Process\.killProcess|clearApplicationUserData|exitProcess",
            "coleta forçada": r"System\.gc\(|Runtime\.getRuntime\(\)\.gc|runFinalization|trimMemory\(",
            "root ou shell": r"ProcessBuilder|\.exec\(|\bsu\b\s|drop_caches|oom_score_adj|setprop",
            "outros aplicativos": r"getRunningAppProcesses|getInstalledPackages|UsageStats|AccessibilityService|QUERY_ALL_PACKAGES|/proc/\d",
            "voz ou câmera": r"android\.hardware|android\.media|AudioRecord|SpeechRecognizer|RECORD_AUDIO|CameraManager|androidx\.camera",
            "conversão de modelo": r"TFLiteConverter|convertModel|quantizeModel",
            "rede ou reflexão": r"java\.net\.|Class\.forName|DexClassLoader|setAccessible",
        }
        files = [f for m in ("memory-core", "memory") for f in (ROOT / m / "src/main").rglob("*.kt")]
        self.assertGreater(len(files), 10)
        found = [f"{f.name}: {why}" for f in files for code in [re.sub(r"//.*|/\*.*?\*/", "", f.read_text("utf-8"))]
                 for why, pattern in forbidden.items() if re.search(pattern, code)]
        self.assertEqual([], found)


class BatteryPolicyTest(unittest.TestCase):
    """O pilar 06 lê a bateria e limita a própria IA; não muda o aparelho."""

    def test_module_declares_no_permission_and_no_component(self):
        file = ROOT / "battery/src/main/AndroidManifest.xml"
        if file.exists():
            self.assertEqual([], [e.tag for e in ET.parse(file).getroot().iter() if e.tag.startswith("uses-") or e.tag in ("activity", "activity-alias", "service", "receiver", "provider")])

    def test_code_never_changes_power_settings_holds_wakelocks_or_reaches_other_apps(self):
        forbidden = {
            "bloqueio de sono": r"newWakeLock|WakeLock\b|WAKE_LOCK|FLAG_KEEP_SCREEN_ON|setKeepScreenOn",
            "mudar economia ou otimização": r"setPowerSave|ACTION_REQUEST_IGNORE|REQUEST_IGNORE_BATTERY|ACTION_IGNORE_BATTERY|Settings\.(Global|System|Secure)\.put|WRITE_S",
            "agendar sozinho": r"\.schedule\(|AlarmManager|setExact|JobScheduler|WorkManager|startService|startForeground",
            "root ou shell": r"ProcessBuilder|\.exec\(|\bsu\b\s|setprop|/sys/class/power_supply",
            "outros aplicativos": r"queryUsageStats|queryEvents|queryAndAggregate|getRunningAppProcesses|getInstalledPackages|killBackgroundProcesses|QUERY_ALL_PACKAGES|PACKAGE_USAGE_STATS",
            "voz ou câmera": r"android\.hardware|android\.media|AudioRecord|SpeechRecognizer|RECORD_AUDIO|CameraManager|MediaProjection",
            "rede, disco ou reflexão": r"java\.net\.|java\.io\.File|openFileOutput|SharedPreferences|Class\.forName|DexClassLoader|setAccessible",
            "identificador do aparelho": r"Build\.SERIAL|getSerial|ANDROID_ID|getImei|EXTRA_TECHNOLOGY|SERIAL_NUMBER",
        }
        files = [f for m in ("battery-core", "battery") for f in (ROOT / m / "src/main").rglob("*.kt")]
        self.assertGreater(len(files), 15)
        found = [f"{f.name}: {why}" for f in files for code in [re.sub(r"//.*|/\*.*?\*/", "", f.read_text("utf-8"))]
                 for why, pattern in forbidden.items() if re.search(pattern, code)]
        self.assertEqual([], found)

    def test_core_has_no_android(self):
        for f in (ROOT / "battery-core/src/main").rglob("*.kt"):
            self.assertNotRegex(f.read_text("utf-8"), r"import android[x.]", f.name)


class VoicePolicyTest(unittest.TestCase):
    """O pilar 07 ouve só quando pedem, sem rede, e nada do que ouve sai do aparelho."""

    MODULES = ("voice-core", "voice-onnx", "voice")

    def sources(self, modules=MODULES):
        return [f for m in modules for f in (ROOT / m / "src/main").rglob("*.kt")]

    def test_only_microphone_permission_and_no_component(self):
        root = manifest("voice")
        self.assertEqual(["android.permission.RECORD_AUDIO"], [p.get(ANDROID + "name") for p in root.iter("uses-permission")])
        self.assertEqual({"android.hardware.microphone": "false"}, {f.get(ANDROID + "name"): f.get(ANDROID + "required") for f in root.iter("uses-feature")})
        for tag in ("activity", "activity-alias", "service", "receiver", "provider"):
            self.assertEqual([], list(root.iter(tag)), tag)

    def test_code_has_no_network_log_shell_contacts_or_permanent_listening(self):
        forbidden = {
            "rede": r"java\.net\.|HttpURLConnection|okhttp|android\.net\.|DownloadManager",
            "log": r"android\.util\.Log|println\(|printStackTrace|java\.util\.logging",
            "reconhecimento na nuvem": r"android\.speech\.(SpeechRecognizer|RecognizerIntent)",
            "escuta permanente": r"startForeground|AlwaysOnHotword|SoundTrigger|newWakeLock|JobScheduler|WorkManager",
            "outros áudios": r"MediaProjection|AudioPlaybackCapture|VOICE_CALL|VOICE_DOWNLINK|VOICE_UPLINK|REMOTE_SUBMIX",
            "contatos": r"ContactsContract|READ_CONTACTS",
            "shell ou reflexão": r"ProcessBuilder|\.exec\(|Class\.forName|DexClassLoader|setAccessible",
            "identificador do aparelho": r"Build\.SERIAL|getSerial|ANDROID_ID|getImei",
        }
        files = self.sources()
        self.assertGreater(len(files), 25)
        found = []
        for f in files:
            code = re.sub(r"//.*|/\*.*?\*/", "", f.read_text("utf-8"))
            if f.name == "AudioDevices.kt":
                # Apenas a recusa explícita da entrada virtual. Qualquer outro uso continua proibido.
                denial = r"(?m)^[ \t]*AudioDeviceInfo\.TYPE_REMOTE_SUBMIX -> null[ \t]*$"
                code, count = re.subn(denial, "", code)
                self.assertEqual(1, count)
            found.extend(f"{f.name}: {why}" for why, pattern in forbidden.items() if re.search(pattern, code))
        self.assertEqual([], found)

    def test_core_has_no_android_and_no_model_in_the_repository(self):
        for f in self.sources(("voice-core", "voice-onnx")):
            self.assertNotRegex(f.read_text("utf-8"), r"import android[x.]", f.name)
        big = [p.name for m in self.MODULES for p in (ROOT / m).rglob("*") if p.suffix in (".onnx", ".wav", ".flac", ".ogg", ".tar") and "build" not in p.parts]
        self.assertEqual([], big)


class InstantManifestTest(unittest.TestCase):
    """O pilar 03 não ganha permissão, componente nem visibilidade além do que a documentação declara."""

    def test_library_has_one_normal_permission_and_no_component(self):
        root = manifest("instant")
        self.assertEqual(["com.android.alarm.permission.SET_ALARM"], [p.get(ANDROID + "name") for p in root.iter("uses-permission")])
        for tag in ("activity", "activity-alias", "service", "receiver", "provider"):
            self.assertEqual([], list(root.iter(tag)), tag)

    def test_sample_receives_commands_only_from_the_shell(self):
        root = ET.parse(ROOT / "instant-sample/src/with/AndroidManifest.xml").getroot()
        exported = {n.get(ANDROID + "name"): n.get(ANDROID + "permission") for t in ("activity", "activity-alias", "service", "receiver", "provider")
                    for n in root.iter(t) if n.get(ANDROID + "exported") == "true"}
        self.assertEqual("android.permission.DUMP", exported.pop(".Homologation"))
        self.assertEqual({}, exported)
        self.assertEqual([], list(root.iter("uses-permission")))

    def test_code_never_reaches_shell_reflection_or_network(self):
        forbidden = re.compile(r"Runtime\.getRuntime\(\)\.exec|ProcessBuilder|Class\.forName|ScriptEngine|DexClassLoader|HttpURLConnection|java\.net\.(Socket|URL)\b|QUERY_ALL_PACKAGES")
        found = [str(f.relative_to(ROOT)) for m in ("instant-core", "instant") for f in (ROOT / m / "src/main").rglob("*") if f.is_file() and forbidden.search(re.sub(r"//.*|/\*.*?\*/", "", f.read_text("utf-8"), flags=re.S if f.suffix == ".xml" else 0))]
        self.assertEqual([], found)

    def test_patterns_compile_on_android(self):
        """O Android recusa a chave de fechamento sem escape que o Java aceita: derrubaria o aplicativo só no aparelho."""
        bad = []
        for file in (f for m in ("instant-core", "instant") for f in (ROOT / m / "src/main").rglob("*.kt")):
            for raw, plain in re.findall(r'Regex\((?:"""(.*?)"""|"((?:\\.|[^"\\])*)")', file.read_text("utf-8")):
                pattern = raw or plain.replace("\\\\", "\\")
                if self.loose_brace(pattern):
                    bad.append(f"{file.name}: {pattern}")
        self.assertEqual([], bad)

    @staticmethod
    def loose_brace(pattern):
        # Interpolação do Kotlin não faz parte do padrão; com aspas dentro, a leitura a corta no meio.
        rest = re.sub(r"\$\{[^{}]*(\}|$)|\\[pP]\{\w+\}|\\.|\{\d+(,\d*)?\}|\$\w+", "", pattern)
        return "{" in rest or "}" in rest

    def test_the_brace_check_still_finds_the_real_defect(self):
        for broken in (r"\{x}", "a}", "{a", "${x}b}"):
            self.assertTrue(self.loose_brace(broken), broken)
        for fine in (r"\{x\}", r"\p{L}{2,3}", "(${stems.joinToString(", "${a}b$c"):
            self.assertFalse(self.loose_brace(fine), fine)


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
