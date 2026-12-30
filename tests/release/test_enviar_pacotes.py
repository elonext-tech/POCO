"""Envio dos pacotes de voz: a central de mentira segue as mesmas regras da NEXUS (apps/api/src/packs.ts)."""
import hashlib, http.server, json, os, sys, tempfile, threading, unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../tools/release"))
import enviar_pacotes as e

sha = lambda b: hashlib.sha256(b).hexdigest()


class Falsa(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def diz(self, codigo, corpo, **cab):
        b = json.dumps(corpo).encode(); self.send_response(codigo)
        for k, v in cab.items(): self.send_header(k.replace("_", "-"), v)
        self.send_header("content-length", str(len(b))); self.end_headers(); self.wfile.write(b)

    def tudo(self):
        c = self.server; corpo = self.rfile.read(int(self.headers.get("content-length") or 0)); c.vistos.append((self.command, self.path))
        if self.headers["authorization"] != "Bearer curta": return self.diz(401, {})
        if c.cheia: c.cheia -= 1; return self.diz(429, {}, retry_after="7")
        if self.path == "/v1/publisher/packs":
            c.b = json.loads(corpo)
            if c.lotada: return self.diz(409, {"error": "O que já está guardado ocupa o espaço gratuito."})
            if c.b["version"] <= c.publicada: return self.diz(409, {"error": "Já existe uma versão igual ou mais nova deste pacote."})
            c.partes = {i: None for i in c.tem}; return self.diz(200, {"id": "pk_1", "part_size": e.PARTE, "have": c.tem})
        if self.command == "PUT":
            i = int(self.path.split("part=")[1])
            if sha(corpo) != c.b["hashes"][i] or self.headers["x-sha256"] != sha(corpo): return self.diz(400, {})
            c.partes[i] = corpo; return self.diz(200, {"ok": True})
        acao = json.loads(corpo)["action"]
        if len(c.partes) != len(c.b["hashes"]): return self.diz(409, {"error": "O envio ainda não terminou."})
        if acao == "verify":
            if not c.parada: c.soma = min(c.b["size"], c.soma + e.PARTE)
            return self.diz(200, {"checked": c.soma, "size": c.b["size"], "done": c.soma == c.b["size"]})
        if c.soma != c.b["size"]: return self.diz(409, {"error": "Falta terminar a conferência"})
        c.publicada = c.b["version"]; return self.diz(200, {"ok": True})
    do_POST = do_PUT = tudo


class Envio(unittest.TestCase):
    def setUp(self):
        self.s = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Falsa); s = self.s
        s.vistos, s.cheia, s.publicada, s.tem, s.soma, s.parada, s.lotada = [], 0, 0, [], 0, False, False
        threading.Thread(target=s.serve_forever, daemon=True).start(); self.addCleanup(s.server_close); self.addCleanup(s.shutdown)
        self.dado = os.urandom(e.PARTE * 2 + 5); f = tempfile.NamedTemporaryFile(delete=False); f.write(self.dado); f.close(); self.arquivo = f.name; self.addCleanup(os.unlink, f.name)
        self.pacote = {"name": "voz", "version": 1, "size": len(self.dado), "sha256": sha(self.dado), "license": "MIT"}
        self.esperas = []; self.central = e.Central(f"http://127.0.0.1:{s.server_port}", lambda publico: "curta", self.esperas.append)

    def manda(self): return e.publicar(self.central, self.pacote, self.arquivo, "beta")

    def test_envia_confere_inteiro_e_so_entao_publica(self):
        self.assertTrue(self.manda()); self.assertEqual(self.s.publicada, 1); self.assertEqual(b"".join(self.s.partes[i] for i in range(3)), self.dado)
        self.assertEqual(self.s.b["channel"], "beta")

    def test_nao_reenvia_o_que_a_central_ja_tem(self):
        self.s.tem = [0, 2]; self.assertTrue(self.manda()); self.assertEqual([p for m, p in self.s.vistos if m == "PUT"], ["/v1/publisher/packs/pk_1?part=1"])

    def test_versao_ja_publicada_nao_e_erro_nem_envio(self):
        self.s.publicada = 1; self.assertFalse(self.manda()); self.assertEqual(len(self.s.vistos), 1)

    def test_central_sem_espaco_e_erro_e_nao_ja_publicado(self):
        self.s.lotada = True
        with self.assertRaises(e.Recusa): self.manda()

    def test_limite_de_pedidos_espera_o_que_a_central_pede(self):
        self.s.cheia = 2; self.assertTrue(self.manda()); self.assertEqual(self.esperas.count(7), 2)

    def test_conferencia_parada_nao_publica(self):
        self.s.parada = True
        with self.assertRaises(SystemExit): self.manda()
        self.assertEqual(self.s.publicada, 0)

    def test_arquivo_que_nao_e_o_do_catalogo_nem_sai(self):
        with open(self.arquivo, "ab") as f: f.write(b"x")
        with self.assertRaises(SystemExit): self.manda()
        self.assertEqual(self.s.vistos, [])

    def test_o_catalogo_e_as_versoes_concordam_e_cabem_no_contrato(self):
        c = e.catalogo(); self.assertEqual({p["name"] for p in c}, {"voz-sem-internet", "vozes-titan-nova"})
        for p in c: self.assertLessEqual(p["size"], 250 << 20); self.assertGreaterEqual(p["version"], 1); self.assertTrue(p["license"])


if __name__ == "__main__": unittest.main()
