"""Regras do aplicativo ELONEXT (app/ e assistant/): permissões, identidade, segredos e rede."""
import pathlib
import re
import subprocess
import unittest
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[2]
ANDROID = "{http://schemas.android.com/apk/res/android}"
ALLOWED = {
    "INTERNET", "ACCESS_NETWORK_STATE", "RECORD_AUDIO", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_MICROPHONE",
    "FOREGROUND_SERVICE_MEDIA_PROJECTION", "POST_NOTIFICATIONS", "RECEIVE_BOOT_COMPLETED", "PACKAGE_USAGE_STATS",
    "SET_ALARM", "CAMERA", "READ_CALENDAR", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "USE_BIOMETRIC",
    # Pedidos do proprietário em 29/12/2026: ilha GHOST ONE (0.18.1 e 0.18.2) e atualização pelo próprio aplicativo (0.18.2).
    # Sobrepor e instalar só valem depois que o dono liga cada um na tela do Android.
    "POST_PROMOTED_NOTIFICATIONS", "SYSTEM_ALERT_WINDOW", "REQUEST_INSTALL_PACKAGES", "UPDATE_PACKAGES_WITHOUT_USER_ACTION",
    # Pedido do proprietário (protocolo de ações nativas): brilho e Não perturbe, "quando autorizado" na tela do Android.
    "WRITE_SETTINGS", "ACCESS_NOTIFICATION_POLICY",
}


class AppPolicy(unittest.TestCase):
    def setUp(self):
        self.manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
        self.build = (ROOT / "app/build.gradle").read_text(encoding="utf-8")

    def test_only_known_permissions(self):
        names = {p.get(ANDROID + "name").rsplit(".", 1)[1] for p in self.manifest.iter("uses-permission")
                 if p.get("{http://schemas.android.com/tools}node") != "remove"}   # tirar uma de biblioteca não é pedir
        self.assertEqual(names, ALLOWED)

    def test_no_battery_bypass_no_shared_backup(self):
        text = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        for word in ("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "QUERY_ALL_PACKAGES", "usesCleartextTraffic=\"true\"", "sharedUserId"):
            self.assertNotIn(word, text)

    def test_file_installed_app_declares_nothing_play_protect_blocks(self):
        """O manifesto normal não declara notificações, acessibilidade nem SMS, e a variante com eles é desligada de início."""
        text = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        for word in ("BIND_ACCESSIBILITY_SERVICE", "BIND_NOTIFICATION_LISTENER_SERVICE", "READ_SMS", "RECEIVE_SMS", "SEND_SMS"):
            self.assertNotIn(word, text)
        self.assertIn("gradleProperty('elonextRestrito').orNull == 'true'", self.build)
        self.assertNotIn("elonextRestrito", (ROOT / "gradle.properties").read_text(encoding="utf-8"))

    def test_special_access_services_are_closed_and_minimal(self):
        """Na variante restrita: só o Android se conecta, sem gestos, sem captura e sem se dizer ferramenta de acessibilidade."""
        services = {s.get(ANDROID + "name").rsplit(".", 1)[1]: s for s in ET.parse(ROOT / "app/src/restrito/AndroidManifest.xml").getroot().iter("service")}
        self.assertEqual(services["NoticeReader"].get(ANDROID + "permission"), "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE")
        self.assertEqual(services["ScreenTouch"].get(ANDROID + "permission"), "android.permission.BIND_ACCESSIBILITY_SERVICE")
        for name in ("NoticeReader", "ScreenTouch"):
            self.assertEqual(services[name].get(ANDROID + "exported"), "false")
        config = ET.parse(ROOT / "app/src/restrito/res/xml/screen_touch.xml").getroot()
        self.assertEqual(config.get(ANDROID + "isAccessibilityTool"), "false")
        for power in ("canPerformGestures", "canTakeScreenshot", "canRequestFilterKeyEvents", "canRequestTouchExplorationMode"):
            self.assertIsNone(config.get(ANDROID + power), power)

    def test_exported_components_are_the_expected_ones(self):
        app = self.manifest.find("application")
        exported = {c.get(ANDROID + "name") for c in app if c.get(ANDROID + "exported") == "true"}
        self.assertEqual(exported, EXPORTED)

    def test_no_other_app_can_place_itself_in_our_task(self):
        main = next(a for a in self.manifest.iter("activity") if a.get(ANDROID + "name") == ".MainActivity")
        self.assertEqual(main.get(ANDROID + "taskAffinity"), "", "singleTask com a afinidade padrão permite sequestro de tarefa")

    def test_identity_and_signing_strategy_are_kept(self):
        self.assertIn("applicationId = 'tech.elonext.ai'", self.build)
        self.assertIn("keystore.properties", self.build)
        self.assertNotRegex(self.build, r"storePassword\s+['\"]")
        major, minor, patch = map(int, (ROOT / "app/VERSION").read_text().strip().split("."))
        self.assertGreater(major * 10000 + minor * 100 + patch, 1100, "precisa atualizar a 0.11.0 já instalada")

    def test_no_key_or_credential_in_git(self):
        files = subprocess.run(["git", "ls-files", "app", "assistant"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.splitlines()
        self.assertFalse([f for f in files if re.search(r"\.(jks|keystore|p12|pfx|key)$|keystore\.properties$|google-services\.json$", f)])
        secret = re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY|AIza[0-9A-Za-z_-]{35}|gh[pousr]_[0-9A-Za-z]{36}|AKIA[0-9A-Z]{16}|gsk_[0-9A-Za-z]{40}|sk-or-v1-[0-9a-f]{40}|sb_secret_[0-9A-Za-z_-]{20}")
        for f in files:
            if f.endswith((".java", ".kt", ".gradle", ".json", ".xml", ".md", ".properties", ".pem", ".tsv")):
                self.assertIsNone(secret.search((ROOT / f).read_text(encoding="utf-8", errors="replace")), f)

    def test_no_telemetry_or_ads_library(self):
        lock = (ROOT / "app/gradle.lockfile").read_text()
        runtime = "\n".join(l for l in lock.splitlines() if "releaseRuntimeClasspath" in l)
        self.assertIn("kotlin-stdlib", runtime, "sem a trava de release não há o que conferir")
        for word in ("firebase", "crashlytics", "analytics", "measurement", "play-services-ads", "admob", "sentry", "onnxruntime-android"):
            self.assertNotIn(word, runtime)
        # Login com Google pedido pelo proprietário (issue 5, P1): só o que o Credential Manager traz.
        google = {l.split(":")[1] for l in runtime.splitlines() if l.startswith("com.google.android.gms:")}
        self.assertEqual(google, {"play-services-auth", "play-services-auth-api-phone", "play-services-auth-base", "play-services-auth-blockstore", "play-services-base",
                                  "play-services-basement", "play-services-fido", "play-services-identity-credentials", "play-services-tasks"})

    def test_google_login_opens_no_door(self):
        text = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        for name in ("androidx.profileinstaller.ProfileInstallReceiver", "androidx.startup.InitializationProvider",
                     "com.google.android.gms.auth.api.signin.RevocationBoundService", "android.permission.USE_FINGERPRINT"):
            self.assertRegex(text, re.escape(name) + r'"[^>]*tools:node="remove"')

    def test_phone_test_script_is_silent_and_harmless(self):
        text = (ROOT / "tools/homologation/automatico/auto.ps1").read_text(encoding="ascii")
        self.assertNotRegex(text, r"Set-Volume [1-9]|volume_up|keyevent (?:24|26|5|126|85)\b|--adj raise")
        self.assertNotRegex(text, r"android\.intent\.action\.(?:CALL|SENDTO|SET_ALARM)|pm (?:clear|uninstall)|uninstall|\breboot\b|svc wifi|settings put|vibrat|factory")
        self.assertNotRegex(text, r"input swipe \$\(\$a", "toque longo faz o celular vibrar")
        self.assertEqual(re.findall(r'Ask "(confirmo)"', text), ["confirmo"], "só confirma apagar a memória que o próprio teste criou")

    def test_adb_entry_exists_only_in_the_test_build_and_only_for_adb(self):
        self.assertNotIn("TestEntry", (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8"))
        extra = (ROOT / "app/src/debug/AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertNotIn("TestProbe", (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8"))
        entries = {c.get(ANDROID + "name"): c.get(ANDROID + "permission") for c in ET.fromstring(extra).find("application")}
        self.assertEqual(entries, {".TestEntry": "android.permission.DUMP", ".TestProbe": "android.permission.DUMP"})
        self.assertNotIn("uses-permission", extra)


EXPORTED = {
    ".MainActivity", ".BridgeService", ".AssistantService", ".AssistantSessionService", ".Dictate", ".AssistEntry", ".ListenTile", ".ShareEntry",
    ".OtherEdition",   # o ELONEXT e o ELONEXT TESTE no mesmo celular: confere quem mandou e só pausa a escuta (OtherEditionTest)
}

if __name__ == "__main__":
    unittest.main()
