"""O que o Android responde, transformado em fatos. Só funções sem efeito: tests/aparelhos as confere com saídas do Android 9 ao 16."""
import re
import xml.etree.ElementTree as ET


def percentil(valores, p):
    """O valor que deixa p% das medidas nele ou abaixo (posição mais próxima, sem inventar valor intermediário)."""
    v = sorted(valores)
    return v[max(0, -(-len(v) * p // 100) - 1)] if v else None


def _parte(texto, inicio, fim):
    a = texto.find(inicio)
    if a < 0: return None
    b = texto.find(fim, a + len(inicio))
    return texto[a:b if b >= 0 else len(texto)]


def gravacoes(audio):
    """dumpsys audio: quem está com o microfone agora. None quando o Android não trouxe essa parte."""
    parte = _parte(audio, "RecordActivityMonitor dump time", "\n\n\n")
    if parte is None: return None
    saida, ativa = [], True
    for linha in parte.splitlines():
        m = re.search(r"active\? (true|false)", linha)
        if m: ativa = m[1] == "true"; continue
        m = re.search(r"session:\d+ .*-- uid:(\d+) .*-- pack:(\S*)", linha)
        if m:
            if ativa: saida.append({"uid": int(m[1]), "pacote": m[2], "mudo": "silenced:true" in linha})
            ativa = True
    return saida


def tocando(audio):
    """dumpsys audio: os sons saindo agora, com quem toca. None quando o Android não trouxe essa parte."""
    parte = _parte(audio, "PlaybackActivityMonitor dump time", "ducked players")
    if parte is None: return None
    saida = []
    for linha in parte.splitlines():
        m = re.search(r"u/pid:(\d+)/(\d+).*?state:(\w+).*?usage=(\w+) content=(\w+)", linha)
        if m and m[3] == "started":
            mudo = re.search(r"mutedState:(.*?)(?: \w+:|$)", linha)
            saida.append({"uid": int(m[1]), "uso": m[4], "conteudo": m[5], "mudo": bool(mudo) and mudo[1].strip() not in ("none", "")})
    return saida


def _retangulo(m): return tuple(int(x) for x in m)


def janela(windows, titulo):
    """dumpsys window windows: (esquerda, topo, direita, baixo) e se está à vista. None quando a janela não existe."""
    for bloco in re.split(r"\n(?=  Window #\d+ )", windows):
        if not re.search(r"Window #\d+ Window\{\S+ u\d+ " + re.escape(titulo) + r"\}", bloco): continue
        m = re.search(r"(?:mFrame|\bframe)=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", bloco)
        if not m: return None
        some = re.search(r"mViewVisibility=0x([48])\b", bloco) or "isOnScreen=false" in bloco or "isVisible=false" in bloco
        return {"moldura": _retangulo(m.groups()), "visivel": not some}
    return None


def uid(pacotes, pacote):
    """cmd package list packages -U: o número do aplicativo; o dumpsys muda de nome para ele entre versões."""
    m = re.search(r"^package:" + re.escape(pacote) + r" uid:(\d+)", pacotes, re.M)
    return int(m[1]) if m else None


def recortes(displays):
    """dumpsys window displays: os retângulos do recorte da câmera; vazio quando a tela não tem."""
    achados = []
    for lista in re.findall(r"boundingRect=\{?(?:Bounds=\[)?((?:(?:, )?Rect\(-?\d+, -?\d+ - -?\d+, -?\d+\))+)", displays):
        for r in re.findall(r"Rect\((-?\d+), (-?\d+) - (-?\d+), (-?\d+)\)", lista):
            x = _retangulo(r)
            if x[2] > x[0] and x[3] > x[1] and x not in achados: achados.append(x)
    return achados


def cruza(a, b): return a[0] < b[2] and b[0] < a[2] and a[1] < b[3] and b[1] < a[3]


def frente(activities):
    """dumpsys activity activities: pacote/tela na frente."""
    m = None
    for m in re.finditer(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)[=:]\s*ActivityRecord\{\S+ u\d+ ([\w.]+)/([\w.$]+)", activities): break
    return (m[1], m[2] if not m[2].startswith(".") else m[1] + m[2]) if m else None


def primeiro_plano(services, servico):
    """dumpsys activity services: o serviço existe e está em primeiro plano."""
    for bloco in re.split(r"\n(?=\s*\* ServiceRecord\{)", services):
        if re.search(r"ServiceRecord\{.*" + re.escape(servico), bloco): return "isForeground=true" in bloco
    return False


def avisos(notification, pacote):
    """dumpsys notification --noredact: títulos dos avisos do pacote que estão na barra."""
    achados = []
    lista = _parte(notification, "Notification List:", "\n  \n") or notification
    for bloco in re.split(r"\n(?=\s*NotificationRecord\()", lista):
        if "pkg=" + pacote + " " not in bloco: continue
        m = re.search(r"android\.title=(?:Spannable)?String \((.*?)\)[ \t]*(?:\n|$)", bloco)
        if m and m[1] not in achados: achados.append(m[1])
    return achados


def quadros(gfxinfo):
    n = re.search(r"Total frames rendered: (\d+)", gfxinfo)
    ruins = re.search(r"Janky frames: (\d+)", gfxinfo)
    if not n or not ruins or int(n[1]) == 0: return None
    p = {k: int(v) for k, v in re.findall(r"(\d+)th percentile: (\d+)ms", gfxinfo)}
    return {"quadros": int(n[1]), "perdidos": int(ruins[1]), "perdidos_pct": round(100 * int(ruins[1]) / int(n[1]), 1), "p50_ms": p.get("50"), "p95_ms": p.get("95")}


def pss_mb(meminfo):
    m = re.search(r"TOTAL PSS:\s+(\d+)", meminfo) or re.search(r"^\s*TOTAL\s+(\d+)", meminfo, re.M)
    return round(int(m[1]) / 1024, 1) if m else None


def abertura_ms(am_start):
    """am start -W: só a abertura a frio vale; o Android 9 não diz o tipo."""
    m, tipo = re.search(r"TotalTime: (\d+)", am_start), re.search(r"LaunchState: (\w+)", am_start)
    return int(m[1]) if m and int(m[1]) > 0 and (not tipo or tipo[1] == "COLD") else None


def nos(xml):
    """uiautomator dump: cada controle com texto, descrição, identificação e o centro."""
    saida = []
    a = xml.find("<?xml")
    try: raiz = ET.fromstring(xml[a if a >= 0 else 0:xml.rfind(">") + 1])
    except ET.ParseError: return saida
    for n in raiz.iter("node"):
        m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", n.get("bounds", ""))
        if not m: continue
        e, t, d, b = _retangulo(m.groups())
        if d > e and b > t:
            saida.append({"texto": n.get("text", ""), "fala": n.get("content-desc", ""), "id": n.get("resource-id", ""), "pacote": n.get("package", ""), "classe": n.get("class", ""), "x": (e + d) // 2, "y": (t + b) // 2,
                          "ligado": n.get("checked") == "true", "clica": n.get("clickable") == "true"})
    return saida


def aberturas(logcat):
    """logcat -v epoch: cada tela que alguém pediu para abrir, com a hora em segundos."""
    return [{"hora": float(h), "intent": i} for h, i in re.findall(r"^\s*(\d+\.\d+).*?START u\d+ \{(.*?)\}", logcat, re.M)]
