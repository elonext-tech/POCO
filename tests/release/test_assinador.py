"""O assinador contra uma central e um GitHub de mentira, com uma chave descartável criada aqui: nunca usa a chave oficial.

Precisa do APK leve já compilado (ELX_APK), do apksigner.jar (ELX_APKSIGNER) e do JDK. Sem eles, os testes são pulados, e pulado não é aprovado.
"""
import base64, hashlib, io, json, os, shutil, subprocess, tempfile, threading, time, unittest, zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

RAIZ = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
APK = os.environ.get("ELX_APK", os.path.join(RAIZ, "app/build/outputs/apk/release/app-release-unsigned.apk"))
JAR = os.environ.get("ELX_APKSIGNER", os.path.join(os.environ.get("ANDROID_HOME", "/opt/android-sdk"), "build-tools/37.0.0/lib/apksigner.jar"))
PWSH = os.environ.get("ELX_PWSH") or shutil.which("powershell" if os.name == "nt" else "pwsh")
PARTE, SENHA, TOKEN = 2 << 20, "descartavel", "nxp_" + "t" * 43
sha = lambda b: hashlib.sha256(b).hexdigest()
b64 = lambda b: base64.urlsafe_b64encode(b).rstrip(b"=").decode()
pedacos = lambda b: [b[i:i + PARTE] for i in range(0, len(b), PARTE)]


def versao():
    with open(os.path.join(RAIZ, "app/VERSION")) as f: a, b, c = f.read().strip().split(".")
    return f"{a}.{b}.{c}", int(a) * 10000 + int(b) * 100 + int(c)


@unittest.skipUnless(os.path.exists(APK) and os.path.exists(JAR), "falta o APK compilado ou o apksigner.jar")
class Assinador(unittest.TestCase):
    @classmethod
    def setUpClass(c):
        c.d = tempfile.TemporaryDirectory(); d = c.d.name
        subprocess.run(["javac", "--release", "11", "-cp", JAR, "-encoding", "utf8", "-d", d + "/c", RAIZ + "/tools/release/assinador/Assinador.java"], check=True, capture_output=True)
        subprocess.run(["keytool", "-genkeypair", "-keystore", d + "/k.jks", "-storepass", SENHA, "-alias", "teste", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=teste", "-validity", "2"], check=True, capture_output=True)
        c.cert = sha(subprocess.run(["keytool", "-exportcert", "-keystore", d + "/k.jks", "-storepass", SENHA, "-alias", "teste"], check=True, capture_output=True).stdout)
        subprocess.run(["keytool", "-genkeypair", "-keystore", d + "/teste.keystore", "-storepass", "android", "-alias", "androiddebugkey", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=teste", "-validity", "2"], check=True, capture_output=True)
        c.cert_teste = sha(subprocess.run(["keytool", "-exportcert", "-keystore", d + "/teste.keystore", "-storepass", "android", "-alias", "androiddebugkey"], check=True, capture_output=True).stdout)
        # O mesmo teste serve às duas compilações: o canal vem do pacote de dentro do APK.
        with zipfile.ZipFile(APK) as z: c.canal = "beta" if "tech.elonext.ai.homologacao".encode("utf-16-le") in z.read("AndroidManifest.xml") else "stable"
        c.ramo = "refs/heads/" + ("main" if c.canal == "stable" else "homologacao"); c.esperado = c.cert if c.canal == "stable" else c.cert_teste
        subprocess.run(["openssl", "genrsa", "-out", d + "/gh.pem", "2048"], check=True, capture_output=True)
        n = subprocess.run(["openssl", "rsa", "-in", d + "/gh.pem", "-noout", "-modulus"], check=True, capture_output=True, text=True).stdout.strip().split("=")[1]
        c.jwks = {"keys": [{"kid": "g1", "kty": "RSA", "n": b64(bytes.fromhex(n)), "e": "AQAB"}]}
        # Os modelos de verdade não existem aqui: o catálogo e o modelo são de teste.
        c.modelo, c.pasta = b"modelo de teste" * 1000, d + "/pasta"

    @classmethod
    def tearDownClass(c): c.d.cleanup()

    def setUp(s):
        s.envios, s.publicadas, s.tem, s.fila, s.unica, s.perde = {}, [], set(), [], False, False
        teste = s
        class H(BaseHTTPRequestHandler):
            def log_message(self, *a): pass
            def responde(self, o, code=200):
                b = o if isinstance(o, bytes) else json.dumps(o).encode(); self.send_response(code); self.send_header("content-length", str(len(b))); self.end_headers(); self.wfile.write(b)
            def corpo(self): return self.rfile.read(int(self.headers.get("content-length") or 0))
            def do_GET(self):
                if self.path == "/jwks": return self.responde(teste.jwks)
                if self.path == "/v1/downloads": return self.responde({"items": teste.publicadas})
                if self.headers.get("authorization") != "Bearer " + TOKEN: return self.responde({"detail": "não"}, 401)
                if self.path.startswith("/v1/publisher?"): return self.responde({"state": "on", "builds": teste.fila if "android" in self.path else []})
                if self.path == "/v1/publisher": return self.responde({"state": "on"})
                return self.responde(teste.partes[self.path.rsplit("/", 1)[1]])
            def do_PUT(self):
                b = self.corpo(); assert sha(b) == self.headers["x-sha256"]; teste.envios[int(self.path.split("=")[1])] = b; self.responde({"ok": True})
            def do_POST(self):
                b = json.loads(self.corpo())
                if self.path == "/v1/publisher/pair": return self.responde({"token": TOKEN, "code": "ABCD-2345"})
                if self.path.endswith("/releases"): teste.pedido = b; return self.responde({"id": "rl_1", "part_size": PARTE, "have": [i for i, h in enumerate(b["hashes"]) if h in teste.tem]})
                if teste.pedido in teste.publicadas and teste.unica: return self.responde({"detail": "O envio ainda não terminou."}, 409)
                teste.publicadas.append(teste.pedido)
                if teste.perde: teste.perde = False; return self.responde({}, 502)
                self.responde({"ok": True})
        s.http = ThreadingHTTPServer(("127.0.0.1", 0), H); threading.Thread(target=s.http.serve_forever, daemon=True).start(); s.url = f"http://127.0.0.1:{s.http.server_port}"

    def tearDown(s): s.http.shutdown(); s.http.server_close()

    def java(s, *a, entrada="", cert=None):
        env = {k: v for k, v in os.environ.items() if k not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}
        return subprocess.run(["java", "-Delx.cert=" + (cert or s.cert), "-Delx.cert.teste=" + s.cert_teste, f"-Delx.jwks={s.url}/jwks", "-cp", JAR + os.pathsep + s.d.name + "/c", "Assinador", *a], input=entrada, capture_output=True, text=True, env=env)

    def prova(s, dado, **o):
        t = int(time.time()); ramo = s.ramo
        c = {"iss": "https://token.actions.githubusercontent.com", "aud": "elonext-build:" + sha(dado), "iat": t, "repository_id": "1507911531", "ref": ramo, "event_name": "push", "runner_environment": "github-hosted", "job_workflow_ref": "elonext-tech/POCO/.github/workflows/versao.yml@" + ramo, **o}
        m = b64(json.dumps({"alg": "RS256", "kid": "g1"}).encode()) + "." + b64(json.dumps(c).encode())
        return m + "." + b64(subprocess.run(["openssl", "dgst", "-sha256", "-sign", s.d.name + "/gh.pem"], input=m.encode(), check=True, capture_output=True).stdout)

    def leve_de_teste(s, extra=b""):
        """O APK de verdade com um catálogo de teste no lugar do dele, e a base completa que combina com ele."""
        d = s.d.name; cat = json.dumps({"models": [{"id": "m1", "files": [{"path": "a.onnx", "sha256": sha(s.modelo), "sizeBytes": len(s.modelo)}]}, {"id": "p1", "pack": {"name": "p1"}, "files": [{"path": "a.onnx", "sha256": sha(s.modelo), "sizeBytes": len(s.modelo)}]}]}).encode()
        for nome, modelos in (("leve.apk", False), ("base.apk", True)):
            with zipfile.ZipFile(APK) as a, zipfile.ZipFile(f"{d}/{nome}", "w", zipfile.ZIP_DEFLATED) as z:
                for i in a.infolist():
                    if i.filename.startswith(("assets/elonext", "assets/modelos/")) or i.filename.startswith("lib/") and "libelx" not in i.filename: continue
                    z.writestr(i, cat if i.filename == "assets/models.json" else a.read(i))
                z.writestr("assets/extra.bin", extra)
                if modelos: z.writestr("assets/modelos/m1.d/a.onnx", s.modelo)
        with open(d + "/leve.apk", "rb") as f: return f.read()

    def poe(s, dado, prova=None, **o):
        nome, codigo = versao(); s.partes = {sha(p): p for p in pedacos(dado)}
        s.fila = [{"platform": "android", "channel": s.canal, "version_code": codigo, "version_name": nome, "size": len(dado), "sha256": sha(dado), "hashes": [sha(p) for p in pedacos(dado)], "notes": "Novidade com \"aspas\" e ção.", "proof": prova or s.prova(dado), **o}]

    def roda(s, senha=SENHA, **o): return s.java("rodar", s.url, s.pasta, entrada=f"{TOKEN}\n{s.d.name}/k.jks\nteste\n{senha}\n", **o)

    def test_assina_publica_e_so_envia_o_que_mudou(s):
        dado = s.leve_de_teste(); r = s.java("preparar", s.d.name + "/base.apk", s.pasta); s.assertEqual(r.returncode, 0, r.stderr); s.poe(dado)
        r = s.roda(); s.assertEqual(r.returncode, 0, r.stderr); s.assertEqual(len(s.publicadas), 1); p = s.publicadas[0]; pronto = b"".join(s.envios[i] for i in sorted(s.envios)); s.assertEqual(sha(pronto), p["sha256"]); s.assertEqual(p["notes"], s.fila[0]["notes"])
        f = s.d.name + "/pronto.apk"
        with open(f, "wb") as w: w.write(pronto)
        v = subprocess.run(["java", "-jar", JAR, "verify", "--print-certs", f], capture_output=True, text=True); s.assertIn(s.esperado, v.stdout); s.assertIn("ELONEXT.apk" if s.canal == "stable" else "ELONEXT-TESTE.apk", os.listdir(s.pasta))
        with zipfile.ZipFile(f) as lido: s.assertEqual(lido.read("assets/modelos/m1.d/a.onnx"), s.modelo)
        z = os.path.join(os.path.dirname(JAR), ".."); s.assertEqual(subprocess.run([shutil.which("zipalign", path=z), "-c", "-P", "16", "4", f], capture_output=True).returncode, 0)
        with open(s.pasta + "/registro.txt", encoding="utf-8") as f: registro = f.read()
        for x in (SENHA, TOKEN): s.assertNotIn(x, r.stderr + r.stdout + registro)
        s.tem, s.envios = set(p["hashes"]), {}; r = s.roda(); s.assertEqual(r.returncode, 0, r.stderr); s.assertEqual(s.envios, {})

    def recusa(s, motivo, **o): r = s.roda(**o); s.assertEqual(r.returncode, 1, r.stderr); s.assertIn(motivo, r.stderr); s.assertEqual((s.publicadas, s.envios), ([], {})); s.assertFalse([f for f in os.listdir(s.pasta) if f.endswith(".tmp")])

    def test_recusa_o_que_nao_veio_do_fluxo_oficial(s):
        dado = s.leve_de_teste(); s.java("preparar", s.d.name + "/base.apk", s.pasta)
        for o in ({"aud": "elonext-build:" + "0" * 64}, {"repository_id": "9"}, {"ref": "refs/heads/outro"}, {"event_name": "pull_request"}, {"runner_environment": "self-hosted"}, {"iat": 1}, {"job_workflow_ref": "outro/POCO/.github/workflows/versao.yml@refs/heads/main"}):
            with s.subTest(o): s.poe(dado, s.prova(dado, **o)); s.recusa("outra origem")
        a, b, c = s.prova(dado).split("."); s.poe(dado, f"{a}.{b}.{'A' * len(c)}"); s.recusa("não confere"); s.poe(dado, "x"); s.recusa("sem a declaração")
        s.poe(dado, version_code=99999); s.recusa("versão de dentro"); s.poe(dado); s.partes = {k: v[:-1] + b"?" for k, v in s.partes.items()}; s.recusa("pedaço chegou diferente")

    def test_um_aplicativo_nunca_sai_no_canal_do_outro(s):
        dado = s.leve_de_teste(); s.java("preparar", s.d.name + "/base.apk", s.pasta); outro, ramo = ("beta", "refs/heads/homologacao") if s.canal == "stable" else ("stable", "refs/heads/main")
        s.poe(dado, channel=outro); s.recusa("outra origem")
        s.poe(dado, s.prova(dado, ref=ramo, job_workflow_ref="elonext-tech/POCO/.github/workflows/versao.yml@" + ramo), channel=outro); s.recusa("não é o deste canal")

    def test_sem_a_chave_de_teste_so_o_beta_para(s):
        if s.canal != "beta": s.skipTest("vale para a compilação de teste")
        s.poe(s.leve_de_teste()); s.java("preparar", s.d.name + "/base.apk", s.pasta); k = s.d.name + "/teste.keystore"; os.rename(k, k + "2")
        try: s.recusa("falta a chave do ELONEXT TESTE")
        finally: os.rename(k + "2", k)

    def test_chave_ou_senha_errada_para_antes_de_baixar(s):
        s.poe(s.leve_de_teste()); os.makedirs(s.pasta, exist_ok=True); r = s.roda(cert="0" * 64); s.assertIn("não é a chave oficial", r.stderr); s.assertEqual(r.returncode, 1); r = s.roda(senha="errada"); s.assertIn("Confira o arquivo e a senha", r.stderr); s.assertEqual(s.publicadas, [])

    def com_modelos(s, dado, extra=None):
        """A compilação como sai desde a 0.22.0: o que é de dentro do aplicativo já veio nela."""
        f = s.d.name + "/com.apk"
        with open(f, "wb") as w: w.write(dado)
        with zipfile.ZipFile(f, "a", zipfile.ZIP_DEFLATED) as z: z.writestr("assets/modelos/m1.d/a.onnx", s.modelo); [z.writestr(k, v) for k, v in (extra or {}).items()]
        with open(f, "rb") as r: return r.read()

    def test_a_compilacao_que_ja_traz_os_modelos_e_conferida_e_assinada_sem_configuracao(s):
        dado = s.com_modelos(s.leve_de_teste()); os.makedirs(s.pasta, exist_ok=True); m = s.pasta + "/modelos.zip"; os.path.exists(m) and os.remove(m); s.poe(dado); r = s.roda(); s.assertEqual(r.returncode, 0, r.stderr); pronto = b"".join(s.envios[i] for i in sorted(s.envios))
        with zipfile.ZipFile(io.BytesIO(pronto)) as z: s.assertEqual(z.read("assets/modelos/m1.d/a.onnx"), s.modelo); s.assertEqual(len(z.namelist()), len(set(z.namelist())))

    def entrega(s, dado, soma=None, **o):
        f = s.d.name + "/kit.apk"; os.makedirs(s.pasta, exist_ok=True)
        with open(f, "wb") as w: w.write(dado)
        return s.java("entregar", s.url, s.pasta, f, soma or sha(dado), "Primeira versão.", entrada=f"{TOKEN}\n{s.d.name}/k.jks\nteste\n{SENHA}\n", **o)

    def test_o_apk_do_kit_sai_com_a_chave_oficial_e_so_com_a_soma_certa(s):
        dado = s.com_modelos(s.leve_de_teste()); r = s.entrega(dado, "0" * 64); s.assertEqual(r.returncode, 1); s.assertIn("não é o que foi conferido", r.stderr); r = s.entrega(dado, cert="0" * 64); s.assertIn("não é a chave oficial", r.stderr); s.assertEqual((s.publicadas, s.envios), ([], {}))
        s.unica = s.perde = True; r = s.entrega(dado)   # a resposta da publicação se perde, e a repetição acha a própria versão no ar
        if s.canal != "stable": s.assertEqual(r.returncode, 1); s.assertIn("não é o deste canal", r.stderr); s.assertEqual(s.envios, {}); return
        s.assertEqual(r.returncode, 0, r.stderr); s.assertIn("já está no ar", r.stderr); r = s.entrega(dado); s.assertEqual(r.returncode, 0, r.stderr); s.assertEqual(len(s.publicadas), 1)   # assinar de novo dá o mesmo arquivo
        p = s.publicadas[0]; s.assertEqual((p["channel"], p["platform"], p["notes"], "version_name" in p), ("stable", "android", "Primeira versão.", False)); f = s.d.name + "/pronto.apk"
        with open(f, "wb") as w: w.write(b"".join(s.envios[i] for i in sorted(s.envios)))
        v = subprocess.run(["java", "-jar", JAR, "verify", "--print-certs", f], capture_output=True, text=True); s.assertIn(s.cert, v.stdout); s.assertFalse([x for x in os.listdir(s.pasta) if x.endswith(".tmp")])

    def test_modelo_trocado_ou_pacote_opcional_dentro_da_compilacao_nao_passa(s):
        dado = s.leve_de_teste(); certo, s.modelo = s.modelo, b"trocado"; s.poe(s.com_modelos(dado)); s.recusa("não é o do catálogo"); s.modelo = certo; s.poe(s.com_modelos(dado, {"assets/modelos/p1.d/a.onnx": certo})); s.recusa("não é o do catálogo")

    def test_modelo_diferente_do_catalogo_nao_entra(s):
        dado = s.leve_de_teste(); outro, s.modelo = s.modelo, b"trocado"; s.leve_de_teste(); r = s.java("preparar", s.d.name + "/base.apk", s.pasta); s.assertEqual(r.returncode, 0, r.stderr); s.modelo = outro; s.poe(dado); s.recusa("não é o do catálogo")


    @unittest.skipUnless(PWSH, "falta o PowerShell")
    def test_configura_uma_vez_e_depois_roda_sozinho(s):
        """No Windows usa a proteção real (DPAPI) e a tarefa agendada real; fora dele, só confere os passos."""
        kit, casa = s.d.name + "/kit", s.d.name + "/instalado"; os.makedirs(kit, exist_ok=True); s.poe(s.leve_de_teste()); origem = RAIZ + "/tools/release/assinador/"
        subprocess.run(["jar", "--create", "--file", kit + "/assinador.jar", "-C", s.d.name + "/c", "."], check=True, capture_output=True)
        for f in (JAR, origem + "configurar.ps1", origem + "rodar.ps1", s.d.name + "/teste.keystore"): shutil.copy(f, kit)
        env = {**os.environ, "JAVA_TOOL_OPTIONS": f"-Delx.cert={s.cert} -Delx.cert.teste={s.cert_teste} -Delx.jwks={s.url}/jwks", "ELX_TESTE_SENHA": SENHA, "DOTNET_SYSTEM_GLOBALIZATION_INVARIANT": "1"}; env.pop("_JAVA_OPTIONS", None)
        ps = [PWSH, "-NoProfile", *(["-ExecutionPolicy", "Bypass"] if os.name == "nt" else []), "-File"]
        r = subprocess.run([*ps, kit + "/configurar.ps1", "-Teste", "-Chave", s.d.name + "/k.jks", "-Alias", "teste", "-Base", s.d.name + "/base.apk", "-Servidor", s.url, "-Pasta", casa], capture_output=True, text=True, env=env, encoding="utf-8", errors="replace")
        try:
            s.assertEqual(r.returncode, 0, r.stdout + r.stderr); s.assertIn("ABCD-2345", r.stderr); s.assertEqual(len(s.publicadas), 1, r.stdout + r.stderr); s.assertNotIn(SENHA, r.stdout + r.stderr); s.assertNotIn(TOKEN, r.stdout + r.stderr)
            if os.name == "nt":
                for f in ("senha.dat", "credencial.dat", "config.json"):
                    with open(f"{casa}/{f}", "rb") as l: b = l.read()
                    for x in (SENHA, TOKEN): s.assertNotIn(x.encode(), b); s.assertNotIn(x.encode("utf-16-le").hex().encode(), b.lower())
                t = subprocess.run([*ps[:-1], "-Command", "$t = Get-ScheduledTask 'ELONEXT assinador (teste)'; \"$($t.Principal.LogonType) $($t.Triggers[0].Repetition.Interval)\""], capture_output=True, text=True); s.assertEqual(t.stdout.strip(), "Interactive PT30M", t.stderr)
            r = subprocess.run([*ps, casa + "/rodar.ps1"], capture_output=True, text=True, env=env, encoding="utf-8", errors="replace"); s.assertEqual(r.returncode, 0, r.stderr); s.assertEqual(len(s.publicadas), 2)
        finally: r = subprocess.run([*ps, kit + "/configurar.ps1", "-Teste", "-Retirar", "-Pasta", casa], capture_output=True, text=True, env=env); s.assertFalse(os.path.exists(casa), r.stderr)


    @unittest.skipIf(os.name == "nt", "é do Termux")
    def test_no_celular_configura_uma_vez_e_depois_roda_sozinho(s):
        kit, casa = s.d.name + "/kit-celular", s.d.name + "/casa"; os.makedirs(kit, exist_ok=True); os.makedirs(casa, exist_ok=True); s.poe(s.com_modelos(s.leve_de_teste())); origem = RAIZ + "/tools/release/assinador/celular/"
        subprocess.run(["jar", "--create", "--file", kit + "/assinador.jar", "-C", s.d.name + "/c", "."], check=True, capture_output=True)
        for f in (JAR, origem + "configurar.sh", origem + "rodar.sh", s.d.name + "/teste.keystore"): shutil.copy(f, kit)
        with open(kit + "/SHA256SUMS", "w") as l: subprocess.run(["sha256sum", "assinador.jar", "apksigner.jar"], cwd=kit, check=True, stdout=l)
        env = {k: v for k, v in os.environ.items() if k not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")} | {"HOME": casa, "ELX_SERVIDOR": s.url, "ELX_ALIAS": "teste", "ELX_OPCOES": f"-Delx.cert={s.cert} -Delx.cert.teste={s.cert_teste} -Delx.jwks={s.url}/jwks"}
        os.makedirs(casa + "/bin", exist_ok=True); agenda = casa + "/bin/termux-job-scheduler"; env["PATH"] = casa + "/bin:" + env["PATH"]
        with open(agenda, "w") as l: l.write('#!' + shutil.which("bash") + '\n[ -x "$4" ] && echo "Scheduling Job $2: $4 - response 1"\n')
        os.chmod(agenda, 0o700)
        def roda(*a, senha=SENHA): return subprocess.run(["bash", *a], input=senha + "\n", capture_output=True, text=True, env=env)
        r = roda(kit + "/configurar.sh", s.d.name + "/k.jks", senha="errada"); s.assertNotEqual(r.returncode, 0); s.assertFalse(os.path.exists(casa + "/.elonext-assinador/senha"))
        r = roda(kit + "/configurar.sh", s.d.name + "/k.jks"); tudo = r.stdout + r.stderr
        s.assertEqual(r.returncode, 0, tudo); s.assertIn("ABCD-2345", tudo); s.assertEqual(len(s.publicadas), 1, tudo); s.assertNotIn(SENHA, tudo); s.assertNotIn(TOKEN, tudo); s.assertIn("Ligada.", tudo)
        for f in ("senha", "credencial", "config"): s.assertEqual(os.stat(f"{casa}/.elonext-assinador/{f}").st_mode & 0o077, 0, f)
        r = roda(casa + "/.elonext-assinador/rodar.sh"); s.assertEqual(r.returncode, 0, r.stderr); s.assertEqual(len(s.publicadas), 2)
        if s.canal == "stable":   # o APK oficial dentro do kit: publicado na mesma rodada, e só com a soma do kit
            with open(kit + "/ELONEXT-sem-assinatura.apk", "wb") as w: w.write(s.com_modelos(s.leve_de_teste(b"kit")))
            r = roda(kit + "/configurar.sh", s.d.name + "/k.jks"); s.assertNotEqual(r.returncode, 0); s.assertIn("sem a soma", r.stderr); s.assertEqual(len(s.publicadas), 2)
            with open(kit + "/SHA256SUMS", "a") as l: subprocess.run(["sha256sum", "ELONEXT-sem-assinatura.apk"], cwd=kit, check=True, stdout=l)
            s.fila = []; r = roda(kit + "/configurar.sh", s.d.name + "/k.jks"); s.assertEqual(r.returncode, 0, r.stderr); s.assertIn("PUBLICADO o ELONEXT oficial", r.stderr); s.assertEqual((len(s.publicadas), s.publicadas[-1]["channel"]), (3, "stable")); s.assertNotIn(SENHA, r.stdout + r.stderr)
            r = roda(kit + "/configurar.sh", s.d.name + "/k.jks"); s.assertEqual(r.returncode, 0, r.stderr); s.assertIn("já foi publicado", r.stdout); s.assertEqual(len(s.publicadas), 3)
        r = roda(kit + "/configurar.sh", "--retirar"); s.assertEqual(r.returncode, 0, r.stderr); s.assertFalse(os.path.exists(casa + "/.elonext-assinador/senha"))


if __name__ == "__main__": unittest.main()
