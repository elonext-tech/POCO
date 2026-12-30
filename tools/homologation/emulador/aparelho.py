"""O emulador pelo ADB: comandos, esperas e a evidência de cada prova. Só para emulador: usa root, que celular de pessoa não tem."""
import json, os, re, shlex, subprocess, time

import leituras as L

PACOTE = "tech.elonext.ai.homologacao"
VIZINHO = PACOTE + ".test"
CODIGO = "tech.elonext.ai.app"


class Falha(Exception): """O que se provou errado."""
class SemProva(Exception): """O que não deu para provar aqui. Nunca conta como aprovado."""


class Aparelho:
    def __init__(self, serial, pasta, folga=1.0):
        self.serial, self.pasta, self.folga = serial, pasta, folga
        self.adb_bin = os.path.join(os.environ.get("ANDROID_HOME", "/opt/android-sdk"), "platform-tools", "adb")
        self.atual, self.pedidos = pasta, 0

    # ---------------------------------------------------------------- comandos

    def adb(self, *args, prazo=120, bytes_=False):
        r = subprocess.run([self.adb_bin, "-s", self.serial, *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=prazo * self.folga)
        return r.stdout if bytes_ else r.stdout.decode("utf-8", "replace").replace("\r", "")

    def sh(self, *args, prazo=60): return self.adb("shell", " ".join(shlex.quote(str(a)) for a in args), prazo=prazo)

    def esperar(self, condicao, segundos, passo=1.0):
        """O valor verdadeiro que a condição deu, ou None quando o tempo acabou."""
        fim = time.monotonic() + segundos * self.folga
        while True:
            v = condicao()
            if v: return v
            if time.monotonic() > fim: return None
            time.sleep(passo)

    def ligado(self): return self.adb("shell", "getprop sys.boot_completed").strip() == "1"

    def iniciar(self, segundos=420):
        subprocess.run([self.adb_bin, "-s", self.serial, "wait-for-device"], timeout=segundos * self.folga)
        if not self.esperar(self.ligado, segundos, 3): raise Falha("o Android não terminou de iniciar")
        if not self.esperar(lambda: "package:" in self.sh("pm", "path", "android"), 60): raise Falha("o Android iniciou sem responder")
        self.adb("root"); time.sleep(3)
        subprocess.run([self.adb_bin, "-s", self.serial, "wait-for-device"], timeout=60 * self.folga)
        if self.sh("id", "-u").strip() != "0": raise Falha("a imagem não deu root; use google_apis, não google_play")
        self.api = int(self.sh("getprop", "ro.build.version.sdk"))
        for chave in ("window_animation_scale", "transition_animation_scale"): self.sh("settings", "put", "global", chave, "0")
        self.sh("settings", "put", "system", "screen_off_timeout", "1800000")
        self.sh("settings", "put", "global", "stay_on_while_plugged_in", "0")
        self.acordar()

    def acordar(self): self.sh("input", "keyevent", "224"); time.sleep(1); self.sh("wm", "dismiss-keyguard"); time.sleep(1)
    def inicio(self): self.sh("input", "keyevent", "3"); time.sleep(1.5)

    # ---------------------------------------------------------------- aplicativo

    def abrir(self, extras=(), espera=True):
        r = self.sh("am", "start", *(["-W"] if espera else []), "-n", PACOTE + "/" + CODIGO + ".MainActivity", *extras, prazo=120)
        if "Error" in r: raise Falha("não abriu: " + r.strip()[-200:])
        return r

    def entrada(self, *extras):
        """A entrada de teste, com tela: escuta, tela e pedido escrito."""
        r = self.sh("am", "start", "-W", "-n", PACOTE + "/" + CODIGO + ".TestEntry", *extras, prazo=120)
        if "Error" in r: raise Falha("a entrada de teste não abriu: " + r.strip()[-200:])

    def _sonda(self, *extras):
        r = self.sh("am", "broadcast", "--receiver-foreground", "-n", PACOTE + "/" + CODIGO + ".TestProbe", *extras, prazo=90)
        m = re.search(r'data="(\{.*\})"', r, re.S)
        if not m: raise Falha("a sonda não respondeu: " + r.strip()[-300:])
        return json.loads(m[1])

    def estado(self): return self._sonda()

    def pid(self): return self.sh("pidof", PACOTE).strip()

    def registro(self, *args): return self.adb("logcat", "-d", "-v", "epoch", *args)

    def falar(self, texto, segundos=30, durante=None):
        """Entrega o texto como se a transcrição o tivesse escrito. Volta com os tempos, a resposta, as telas pedidas e o que se viu enquanto isso."""
        self.pedidos += 1
        id_ = str(self.pedidos)
        desde = self.sh("date", "+%s").strip()
        self._sonda("--es", "fala", texto, "--es", "id", id_)
        visto = {"capsula": False, "som": []}
        def olhar():
            j = L.janela(self.sh("dumpsys", "window", "windows"), "GHOST ONE")
            if j and j["visivel"]: visto["capsula"] = True; visto["moldura"] = j["moldura"]
            visto["som"] += [t for t in L.tocando(self.sh("dumpsys", "audio")) or [] if t not in visto["som"]]
            if durante: durante()
            return self.eventos(id_).get("resposta")
        if not self.esperar(olhar, segundos, 0.2): raise Falha("sem resposta em %d s para: %s" % (segundos, texto))
        fim = time.monotonic() + 6 * self.folga     # a voz começa junto com a resposta ou pouco depois
        while time.monotonic() < fim and not (visto["som"] and visto["capsula"]): olhar(); time.sleep(0.2)
        ev = self.eventos(id_)
        via, intencao, resposta = ev["resposta"]["texto"].split("|", 2)
        r = {"pedido": texto, "ms": ev["resposta"]["ms"], "som_ms": ev.get("som", {}).get("ms"), "via": via, "intencao": intencao, "resposta": resposta, "erro": ev.get("erro", {}).get("texto"),
             "telas": [a["intent"] for a in L.aberturas(self.registro("-s", "ActivityTaskManager:I", "ActivityManager:I")) if a["hora"] >= int(desde)], **visto}
        self.anotar("pedidos.jsonl", json.dumps(r, ensure_ascii=False) + "\n", "a")
        return r

    def eventos(self, id_):
        ev = {}
        for linha in self.registro("-s", "ELX-PROVA:I").splitlines():
            a = linha.find("{")
            if a < 0: continue
            try: m = json.loads(linha[a:])
            except ValueError: continue
            if m.get("id") == id_: ev.setdefault(m["evento"], m)
        return ev

    def calar(self, segundos=25):
        """Espera a fala acabar para um pedido não se misturar com o outro."""
        self.esperar(lambda: not self.estado()["falando"], segundos, 0.5)

    # ---------------------------------------------------------------- fatos do Android

    def uid(self):
        u = L.uid(self.sh("cmd", "package", "list", "packages", "-U", PACOTE), PACOTE)
        if u is None: raise SemProva("este Android não disse o número do aplicativo")
        return u

    def sala(self):
        """O maior valor que OUTRO aplicativo, na frente, grava em 3 segundos. Zero é microfone mudo da máquina, não do ELONEXT."""
        self.sh("pm", "grant", VIZINHO, "android.permission.RECORD_AUDIO"); self.adb("logcat", "-c", "-b", "main")
        self.vizinho("--ez", "grava", "true")
        def valor():
            m = re.findall(r"pico=(-?\d+)", self.registro("-s", "ELX-SALA:I"))
            return m and m[-1]
        v = self.esperar(valor, 15); self.vizinho()
        if v is None or int(v) < 0: raise SemProva("o outro aplicativo não conseguiu gravar para medir a sala")
        return int(v)

    def fatos(self):
        """Uma linha para o registro da máquina: o que explicaria a falha sem precisar baixar a evidência."""
        e = self.estado()
        return json.dumps({**{k: e.get(k) for k in ("estado", "etapa", "continua", "microfone", "mudo", "falando", "visivel", "sobrepor", "pode_abrir")}, "na_tela": self.textos(), "real": self.microfone(), "capsula": self.capsula(), "frente": self.frente()[0], "avisos": self.avisos()}, ensure_ascii=False)

    def microfone(self):
        """Quem o Android diz que está gravando por este aplicativo: "aberto", "mudo" ou "fechado"."""
        g = L.gravacoes(self.sh("dumpsys", "audio"))
        if g is None: raise SemProva("este Android não mostrou quem usa o microfone")
        meu = [x for x in g if x["pacote"] == PACOTE or x["uid"] == self.uid()]
        return "fechado" if not meu else "mudo" if all(x["mudo"] for x in meu) else "aberto"

    def frente(self): return L.frente(self.sh("dumpsys", "activity", "activities")) or ("", "")
    def avisos(self): return L.avisos(self.sh("dumpsys", "notification", "--noredact"), PACOTE)
    def servico(self): return L.primeiro_plano(self.sh("dumpsys", "activity", "services", PACOTE), "VoiceService")
    def capsula(self): return L.janela(self.sh("dumpsys", "window", "windows"), "GHOST ONE")

    def vizinho(self, *extras):
        self.sh("am", "start", "-W", "-n", VIZINHO + "/" + CODIGO + ".Vizinho", *extras); time.sleep(1)
        if self.frente()[0] != VIZINHO: raise SemProva("o outro aplicativo não ficou na frente: " + str(self.frente()))

    # ---------------------------------------------------------------- toques

    def tela(self):
        self.sh("rm", "-f", "/data/local/tmp/tela.xml"); self.sh("uiautomator", "dump", "/data/local/tmp/tela.xml", prazo=60)
        return L.nos(self.sh("cat", "/data/local/tmp/tela.xml"))

    def textos(self):
        """Os primeiros textos à vista: diz qual janela está por cima quando um controle não é achado."""
        try: return [t[:40] for t in dict.fromkeys(n["texto"] or n["fala"] for n in self.tela()) if t][:8]
        except Falha: return []

    def achar(self, *nomes, segundos=20):
        """O primeiro controle com um destes textos, descrições ou identificações."""
        def agora():
            t = self.tela()
            for nome in nomes:
                for n in t:
                    if nome in (n["texto"], n["fala"]) or n["id"].endswith("/" + nome): return n
        return self.esperar(agora, segundos, 0.7)

    def tocar(self, *nomes, segundos=20, rolar=True):
        n = self.achar(*nomes, segundos=2 if rolar else segundos)
        if not n and rolar:
            largura, altura = (int(x) for x in re.findall(r"(\d+)x(\d+)", self.sh("wm", "size"))[-1])
            for _ in range(5):
                self.sh("input", "swipe", largura // 2, altura * 7 // 10, largura // 2, altura * 3 // 10, 300)
                n = self.achar(*nomes, segundos=2)
                if n: break
        if not n: raise Falha("não achei na tela: " + " ou ".join(nomes))
        self.sh("input", "tap", n["x"], n["y"]); time.sleep(0.8)
        return n

    PERMITIR = ("permission_allow_foreground_only_button", "permission_allow_button", "permission_allow_one_time_button")
    NEGAR = ("permission_deny_button", "permission_deny_and_dont_ask_again_button")

    # ---------------------------------------------------------------- evidência

    def anotar(self, nome, texto, modo="w"):
        with open(os.path.join(self.atual, nome), modo, encoding="utf-8") as f: f.write(texto)

    def foto(self, nome):
        dados = self.adb("exec-out", "screencap", "-p", bytes_=True)
        a = dados.find(b"\x89PNG")
        if a >= 0:
            with open(os.path.join(self.atual, nome + ".png"), "wb") as f: f.write(dados[a:])

    def filmar(self, segundos=30):
        """Um filme curto; quem chama segue trabalhando e depois usa guardar_filme."""
        return subprocess.Popen([self.adb_bin, "-s", self.serial, "shell", "screenrecord --time-limit %d --bit-rate 2000000 /data/local/tmp/filme.mp4" % segundos], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def guardar_filme(self, processo, nome):
        self.sh("pkill", "-INT", "screenrecord")
        try: processo.wait(20)
        except subprocess.TimeoutExpired: processo.kill()
        time.sleep(1); self.adb("pull", "/data/local/tmp/filme.mp4", os.path.join(self.atual, nome + ".mp4")); self.sh("rm", "-f", "/data/local/tmp/filme.mp4")

    def quedas(self):
        """Erros e travamentos do aplicativo que o Android registrou desde a última limpeza do registro."""
        t = self.adb("logcat", "-d", "-b", "crash,main,system", "-v", "brief")
        achados = re.findall(r"(?:FATAL EXCEPTION.*\n(?:.*\n){0,3}?.*Process: " + re.escape(PACOTE) + r"(?!\.).*(?:\n.*){0,6}|ANR in " + re.escape(PACOTE) + r"(?!\.).*|Fatal signal .*" + re.escape(PACOTE[-15:]) + ".*)", t)
        return [a.strip()[:900] for a in achados]
