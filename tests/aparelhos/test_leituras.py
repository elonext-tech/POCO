"""As leituras do roteiro de emulador, com trechos no formato que cada versão do Android escreve (código do AOSP 9 e atual)."""
import json, os, subprocess, sys, tempfile, unittest

AQUI = os.path.dirname(os.path.abspath(__file__))
CASA = os.path.normpath(os.path.join(AQUI, "..", "..", "tools", "homologation", "emulador"))
sys.path.insert(0, CASA)
import aparelho, leituras as L, preparar, roteiro

P = aparelho.PACOTE


class Audio(unittest.TestCase):
    def test_gravacao_no_android_9(self):
        t = "\nRecordActivityMonitor dump time: 10:00:00\n  session:73 -- source:VOICE_RECOGNITION -- uid:10090 -- patch:21 -- pack:%s -- format client=x, dev=y\n\n\nlog\n session:9 -- source:MIC -- uid:1 -- patch:2 -- pack:antigo -- format\n" % P
        self.assertEqual([{"uid": 10090, "pacote": P, "mudo": False}], L.gravacoes(t))

    def test_gravacao_atual_separa_ativa_parada_e_muda(self):
        linha = "  session:%d -- source client=VOICE_RECOGNITION, dev=a -- uid:%d -- patch:21 -- pack:%s -- format client=x, dev=y -- silenced:%s -- effects client='Noise Suppression' , dev="
        t = "\nRecordActivityMonitor dump time: 1\nriid 5; active? true\n" + linha % (1, 10190, P, "true") + "\nriid 6; active? false\n" + linha % (2, 10191, "outro", "false") + "\nriid 7; active? true\n  no config\n\n\n"
        self.assertEqual([{"uid": 10190, "pacote": P, "mudo": True}], L.gravacoes(t))

    def test_sem_a_parte_nao_vira_microfone_fechado(self):
        self.assertIsNone(L.gravacoes("")); self.assertIsNone(L.tocando("nada"))
        self.assertEqual([], L.gravacoes("RecordActivityMonitor dump time: 1\n\n\n"))

    def test_sons(self):
        t = """PlaybackActivityMonitor dump time: 1
  players:
  ID:7 -- type:android.media.AudioTrack -- u/pid:10090/4 -- state:started -- attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_SPEECH flags=0x0
  AudioPlaybackConfiguration piid:15 deviceIds:[2] type:android.media.AudioTrack u/pid:10190/4321 state:started attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_SPEECH flags=0x800 tags= bundle=null sessionId:9 mutedState:streamVolume  format:x
  AudioPlaybackConfiguration piid:16 deviceIds:[2] type:android.media.AudioTrack u/pid:10191/1 state:paused attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MUSIC flags=0x800

  ducked players piids:
"""
        self.assertEqual([(10090, False), (10190, True)], [(x["uid"], x["mudo"]) for x in L.tocando(t)])


class Tela(unittest.TestCase):
    ANTIGA = """WINDOW MANAGER WINDOWS
  Window #4 Window{1a2b u0 GHOST ONE}:
    mViewVisibility=0x0 mHaveFrame=true
    mFrame=[260,48][460,148] last=[260,48][460,148]
    isOnScreen=true
  Window #3 Window{3c u0 com.outro/com.outro.Tela}:
    mFrame=[0,0][720,1280] last=[0,0][720,1280]
"""
    NOVA = ANTIGA.replace("    mFrame=[260", "    Frames: parent=[0,0][1080,2400] display=[0,0][1080,2400] frame=[260").replace("0x0", "0x8")

    def test_capsula(self):
        self.assertEqual({"moldura": (260, 48, 460, 148), "visivel": True}, L.janela(self.ANTIGA, "GHOST ONE"))
        self.assertEqual({"moldura": (260, 48, 460, 148), "visivel": False}, L.janela(self.NOVA, "GHOST ONE"))
        self.assertIsNone(L.janela(self.ANTIGA, "GHOST"))

    def test_recorte(self):
        novo = "mDisplayCutout=DisplayCutout{insets=Rect(0, 136 - 0, 0) waterfall=Insets{left=0} boundingRect={Bounds=[Rect(0, 0 - 0, 0), Rect(461, 0 - 619, 136), Rect(0, 0 - 0, 0), Rect(0, 0 - 0, 0)]} cutoutPathParserInfo={x}}"
        self.assertEqual([(461, 0, 619, 136)], L.recortes(novo + "\n" + novo))
        self.assertEqual([(360, 0, 720, 112)], L.recortes("DisplayCutout{insets=Rect(0, 112 - 0, 0) boundingRect=Rect(360, 0 - 720, 112)}"))
        self.assertEqual([], L.recortes("DisplayCutout{insets=Rect(0, 0 - 0, 0) boundingRect=Rect(0, 0 - 0, 0)}"))

    def test_encostar_nao_e_cobrir(self):
        self.assertFalse(L.cruza((0, 136, 10, 200), (0, 0, 10, 136))); self.assertTrue(L.cruza((0, 135, 10, 200), (0, 0, 10, 136)))

    def test_frente(self):
        for nome in ("mResumedActivity: ", "topResumedActivity=", "    ResumedActivity: "):
            self.assertEqual(("com.a.b", "com.a.b.Tela"), L.frente(nome + "ActivityRecord{5f u0 com.a.b/.Tela t12}"))
        self.assertIsNone(L.frente("mResumedActivity: null"))

    def test_controles(self):
        x = 'texto antes <?xml version="1.0"?><hierarchy><node text="Continuar" content-desc="" resource-id="" package="p" clickable="true" checked="false" bounds="[10,20][110,60]"/><node text="fora" bounds="[0,0][0,0]"/></hierarchy>\nfim'
        self.assertEqual([("Continuar", 60, 40)], [(n["texto"], n["x"], n["y"]) for n in L.nos(x)])
        self.assertEqual([], L.nos("ERROR: could not get idle state."))


class Sistema(unittest.TestCase):
    def test_servico(self):
        t = "  * ServiceRecord{1 u0 p/tech.Outro}\n    isForeground=true\n  * ServiceRecord{2 u0 p/tech.VoiceService}\n    isForeground=%s foregroundId=7\n"
        self.assertTrue(L.primeiro_plano(t % "true", "VoiceService")); self.assertFalse(L.primeiro_plano(t % "false", "VoiceService")); self.assertFalse(L.primeiro_plano("", "VoiceService"))

    def test_avisos_so_do_pacote(self):
        t = "  Notification List:\n    NotificationRecord(0x1: pkg=%s user=UserHandle{0} id=7\n      android.title=String (Pronto para ouvir)\n    NotificationRecord(0x2: pkg=%s.test user=UserHandle{0}\n      android.title=String (Outro)\n  \n" % (P, P)
        self.assertEqual(["Pronto para ouvir"], L.avisos(t, P))

    def test_medidas(self):
        self.assertEqual({"quadros": 200, "perdidos": 30, "perdidos_pct": 15.0, "p50_ms": 9, "p95_ms": 40}, L.quadros("Total frames rendered: 200\nJanky frames: 30 (15.00%)\n50th percentile: 9ms\n90th percentile: 20ms\n95th percentile: 40ms"))
        self.assertIsNone(L.quadros("Total frames rendered: 0\nJanky frames: 0 (0%)"))
        self.assertEqual(200.0, L.pss_mb("       TOTAL PSS:   204800   TOTAL RSS: 1")); self.assertEqual(100.0, L.pss_mb("        TOTAL   102400    90000"))
        self.assertEqual(812, L.abertura_ms("Status: ok\nLaunchState: COLD\nTotalTime: 812")); self.assertIsNone(L.abertura_ms("LaunchState: WARM\nTotalTime: 90")); self.assertEqual(900, L.abertura_ms("TotalTime: 900"))

    def test_percentil(self):
        v = list(range(1, 21))
        self.assertEqual((10, 19, 20, 7), (L.percentil(v, 50), L.percentil(v, 95), L.percentil(v, 100), L.percentil([7], 95))); self.assertIsNone(L.percentil([], 50))

    def test_uid(self):
        t = "package:%s.test uid:10191\npackage:%s uid:10190\n" % (P, P)
        self.assertEqual(10190, L.uid(t, P)); self.assertIsNone(L.uid("package:%s.test uid:10191" % P, P))

    def test_aberturas(self):
        self.assertEqual([{"hora": 1767045600.5, "intent": "act=android.settings.SETTINGS cmp=com.android.settings/.Settings"}],
                         L.aberturas("     1767045600.500  540  600 I ActivityTaskManager: START u0 {act=android.settings.SETTINGS cmp=com.android.settings/.Settings} from uid 10190\n"))


class Roteiro(unittest.TestCase):
    class Falso:
        def __init__(self, pasta, quedas=()): self.pasta = self.atual = pasta; self.api, self.medidas, self._q = 35, {}, list(quedas)
        def adb(self, *a, **k): return ""
        def quedas(self): return self._q
        def foto(self, n): pass
        def anotar(self, n, t, modo="w"): pass

    def rodar(self, f, quedas=()):
        antes = roteiro.PROVAS[:]
        roteiro.PROVAS[:] = [("x", "X", f)]
        try:
            with tempfile.TemporaryDirectory() as p:
                r = roteiro.executar(self.Falso(p, quedas), set())["provas"][0]
                with open(os.path.join(p, "resultado.json"), encoding="utf-8") as a: self.assertEqual(r, json.load(a)["provas"][0])
                return r["resultado"]
        finally: roteiro.PROVAS[:] = antes

    def test_nada_vira_aprovado_por_engano(self):
        def sem(a): raise aparelho.SemProva("s")
        def falha(a): raise aparelho.Falha("f")
        def erro(a): raise KeyError("k")
        self.assertEqual("passou", self.rodar(lambda a: "ok")); self.assertEqual("medido", self.rodar(lambda a: ("ok", "medido")))
        self.assertEqual("não testado", self.rodar(sem)); self.assertEqual("falhou", self.rodar(falha)); self.assertEqual("falhou", self.rodar(erro))
        self.assertEqual("falhou", self.rodar(lambda a: "ok", ["FATAL EXCEPTION"]), "fechar sozinho derruba uma prova aprovada")

    def test_so_aceita_emulador(self):
        r = subprocess.run([sys.executable, os.path.join(CASA, "roteiro.py"), "--serial", "ABC123", "--novo", "n", "--testes", "t", "--modelos", "m", "--saida", "s"], capture_output=True, text=True)
        self.assertNotEqual(0, r.returncode); self.assertIn("só para emulador", r.stderr)


class Preparo(unittest.TestCase):
    def test_arquivo_trocado_e_recusado(self):
        with tempfile.TemporaryDirectory() as p:
            origem, destino = os.path.join(p, "a"), os.path.join(p, "b", "c")
            with open(origem, "wb") as f: f.write(b"certo")
            certo = preparar.sha256(origem)
            preparar.baixar("file://" + origem, destino, certo); self.assertEqual(certo, preparar.sha256(destino))
            os.remove(destino)
            with self.assertRaises(SystemExit): preparar.baixar("file://" + origem, destino, "0" * 64)
            self.assertFalse(os.path.exists(destino) or os.path.exists(destino + ".parte"))

    def test_modelos_existem_no_catalogo(self):
        with open(os.path.join(preparar.RAIZ, "app/src/main/assets/models.json"), encoding="utf-8") as f: c = json.load(f)
        ids = {m["id"] for m in (c if isinstance(c, list) else c["models"])}
        self.assertEqual(set(), set(preparar.MODELOS) - ids)


if __name__ == "__main__": unittest.main()
