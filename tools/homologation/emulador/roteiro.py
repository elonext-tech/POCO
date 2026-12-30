#!/usr/bin/env python3
"""Prova o ELONEXT TESTE num Android emulado, pelo ADB, e guarda a evidência.

  roteiro.py --serial emulator-5554 --novo app-debug.apk --testes app-debug-androidTest.apk --modelos PASTA --saida PASTA [--antigo anterior.apk] [--so prova1,prova2] [--folga 1]

Cada prova termina em passou, falhou, medido ou não testado. "Não testado" não é aprovado. Emulador não é celular: tempo, memória e quadros daqui
servem para comparar uma versão com a outra. Sai com 1 se alguma prova falhou.
"""
import argparse, json, os, re, subprocess, sys, time, traceback

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import leituras as L
from aparelho import CODIGO, PACOTE, VIZINHO, Aparelho, Falha, SemProva

META_COMANDO_MS, META_INSTALADO_MB = 1000, 150
PROVAS = []


def prova(titulo):
    def guarda(f): PROVAS.append((f.__name__, titulo, f)); return f
    return guarda


def exigir(certo, senao):
    if not certo: raise Falha(senao)


# -------------------------------------------------------------------- preparo

def permitir(a):
    """O que a pessoa liberaria na Central de Permissões."""
    for p in ["RECORD_AUDIO", "READ_CALENDAR"] + (["POST_NOTIFICATIONS"] if a.api >= 33 else []): a.sh("pm", "grant", PACOTE, "android.permission." + p)
    a.sh("appops", "set", PACOTE, "SYSTEM_ALERT_WINDOW", "allow")


def por_modelos(a, pasta):
    """Os arquivos de voz pequenos na pasta do aplicativo: ele confere o SHA-256 e os adota ao abrir (ModelInstaller.recover)."""
    casa = "/data/data/" + PACOTE
    a.sh("am", "force-stop", PACOTE)
    dono = a.sh("stat", "-c", "%u", casa).strip()
    a.sh("mkdir", "-p", casa + "/files/models")
    a.adb("push", pasta + "/.", casa + "/files/models/", prazo=600)
    a.sh("chown", "-R", dono + ":" + dono, casa + "/files"); a.sh("restorecon", "-R", casa + "/files", prazo=120)


def pronto(a):
    """Configurado, com voz e com os acessos: o ponto de partida das provas de voz."""
    a.acordar()
    permitir(a)
    e = a.estado()
    if not e["configurado"]:
        a.abrir()
        a.tocar("Pular tudo", segundos=40)
        exigir(a.esperar(lambda: a.estado()["configurado"], 15), "a configuração não terminou")
    # "ouve" também vale pelo reconhecedor do próprio Android, que algumas imagens trazem: as provas precisam do detector e da voz de teste.
    tem = lambda: (lambda x: x["ouve_o_nome"] and x["voz_propria"])(a.estado())
    if not tem():
        por_modelos(a, a.modelos)
        a.abrir()
        if not a.esperar(tem, 180, 3): raise SemProva("o reconhecedor de teste não foi aceito pelo aplicativo")


def escutar(a):
    pronto(a)
    e = a.estado()
    if e["continua"] and a.microfone() == "aberto": return
    a.entrada("--es", "escuta", "continua")
    exigir(a.esperar(lambda: (lambda x: x["continua"] and x["microfone"])(a.estado()), 60), "a escuta contínua não ligou: " + json.dumps(a.estado(), ensure_ascii=False))


def desligar(a):
    a.sh("am", "startservice", "-n", PACOTE + "/" + CODIGO + ".VoiceService", "-a", "tech.elonext.ai.action.STOP_VOICE")
    a.esperar(lambda: a.estado()["estado"] == "STOPPED", 20)


def assistente(a, sim):
    if a.api < 29: raise SemProva("o papel de assistente começa no Android 10")
    a.sh("cmd", "role", "add-role-holder" if sim else "remove-role-holder", "--user", "0", "android.app.role.ASSISTANT", PACOTE)
    if sim: exigir(a.esperar(lambda: a.estado()["assistente"], 40), "o Android não conectou o assistente")


# -------------------------------------------------------------------- instalação

@prova("Atualiza por cima da versão anterior sem perder dados")
def atualizacao(a):
    if not a.antigo: raise SemProva("sem o APK da versão anterior")
    a.sh("pm", "uninstall", PACOTE)
    r = a.adb("install", a.antigo, prazo=300)
    exigir("Success" in r, "a versão anterior não instalou: " + r[-200:])
    a.abrir()
    a.tocar("Continuar", segundos=60)
    campo = a.achar("Como devo te chamar? (opcional)")
    exigir(campo, "a configuração da versão anterior não abriu no passo do nome")
    a.sh("input", "tap", campo["x"], campo["y"]); a.sh("input", "text", "Pessoa"); a.sh("input", "keyevent", "4"); time.sleep(1)
    a.tocar("Continuar"); a.tocar("Pular tudo")
    for pedido in ("lembra que minha cor favorita é verde", "me lembra de regar as plantas amanhã às 9 horas"):
        a.entrada("--es", "pedido", pedido); time.sleep(8 * a.folga)
    a.foto("antes")
    antes = re.search(r"versionCode=(\d+)", a.sh("dumpsys", "package", PACOTE))[1]
    r = a.adb("install", "-r", a.novo, prazo=300)
    exigir("Success" in r, "a versão nova não entrou por cima: " + r[-200:])
    a.abrir(); time.sleep(5)
    e = a.estado(); a.foto("depois")
    exigir(int(antes) < e["versao"], "a versão não subiu: %s para %s" % (antes, e["versao"]))
    exigir(e["configurado"], "pediu a configuração de novo")
    exigir(e["nome"] == "Pessoa", "perdeu o nome da pessoa: " + repr(e["nome"]))
    exigir(e["lembretes"] == 1, "lembretes: %d no lugar de 1" % e["lembretes"])
    exigir(e["memorias"] >= 1, "perdeu a memória guardada")
    return "de %s para %s: nome, configuração, 1 lembrete e %d memória(s) preservados" % (antes, e["versao"], e["memorias"])


@prova("Instala do zero e abre")
def instalacao(a):
    a.sh("pm", "uninstall", PACOTE)
    r = a.adb("install", a.novo, prazo=300)
    exigir("Success" in r, "não instalou: " + r[-200:])
    a.abrir()
    exigir(a.achar("Continuar", segundos=60), "a primeira tela não apareceu")
    a.foto("primeira-tela")
    pasta = os.path.dirname(re.search(r"package:(\S+)", a.sh("pm", "path", PACOTE))[1])
    return "aberto; ocupa %s MB com as bibliotecas dos dois processadores, só nesta edição de emulador" % (int(a.sh("du", "-sk", pasta).split()[0]) // 1024)


@prova("Primeira configuração até o fim")
def configuracao(a):
    a.sh("pm", "clear", PACOTE); a.abrir()
    a.tocar("Liberar o microfone", segundos=60, rolar=True)
    a.tocar(*a.PERMITIR, segundos=20, rolar=False)
    for passo in range(1, 7):
        exigir(a.achar("Passo %d de 6" % passo, segundos=30), "parou antes do passo %d" % passo)
        a.foto("passo-%d" % passo)
        a.tocar("Concluir" if passo == 6 else "Continuar")
    exigir(a.esperar(lambda: a.estado()["configurado"], 15), "chegou ao fim e não guardou")
    a.foto("fim")
    exigir("granted=true" in "".join(l for l in a.sh("dumpsys", "package", PACOTE).splitlines() if "RECORD_AUDIO: granted" in l), "o microfone não ficou permitido")
    return "6 passos, microfone permitido na pergunta do Android"


# -------------------------------------------------------------------- escuta

@prova("Escuta com outro aplicativo na frente")
def outro_aplicativo(a):
    escutar(a); a.vizinho()
    fim, vistas = time.monotonic() + 30 * a.folga, 0
    while time.monotonic() < fim:
        exigir(a.servico(), "o serviço saiu do primeiro plano"); m = a.microfone()
        exigir(m == "aberto", "microfone " + m + " com outro aplicativo na frente")
        vistas += 1; time.sleep(5)
    exigir(a.frente()[0] == VIZINHO, "o outro aplicativo perdeu a frente"); a.foto("outro-aplicativo"); a.anotar("audio.txt", a.sh("dumpsys", "audio")); a.anotar("servicos.txt", a.sh("dumpsys", "activity", "services", PACOTE))
    return "%d conferências em 30 s: serviço em primeiro plano e microfone aberto" % vistas


@prova("Escuta com a tela apagada")
def tela_apagada(a):
    escutar(a); a.vizinho(); antes = a.pid()
    a.sh("input", "keyevent", "223"); time.sleep(3)
    try:
        exigir(re.search(r"mWakefulness=(Asleep|Dozing)", a.sh("dumpsys", "power")), "a tela não apagou")
        fim, vistas = time.monotonic() + 60 * a.folga, 0
        while time.monotonic() < fim:
            exigir(a.servico() and a.microfone() == "aberto", "parou de ouvir com a tela apagada"); vistas += 1; time.sleep(10)
        r = a.falar("que horas são")
        exigir(r["som"], "respondeu sem som com a tela apagada")
        exigir(a.pid() == antes, "o processo foi trocado")
    finally: a.acordar()
    return "%d conferências em 60 s; pedido respondido em %d ms, com som" % (vistas, r["ms"])


def afirma(a):
    """O que a pessoa lê sobre o microfone, na barra de avisos."""
    t = a.avisos()
    if any(x in t for x in ("Pronto para ouvir", "Ouvindo você")) or any("Ouvindo" in x for x in t): return "ouvindo"
    return "mudo" if "Não estou ouvindo" in t else "calado"


@prova("Só diz que ouve com o microfone aberto")
def verdade(a):
    achados = []
    def conferir(momento):
        for _ in range(8):   # o aviso e o microfone mudam em instantes diferentes: vale o que fica
            diz, real, e = afirma(a), a.microfone(), a.estado()
            certo = (diz == "ouvindo") == (real == "aberto") and (e["microfone"] and not e["mudo"]) == (real == "aberto") and not (diz == "mudo" and real == "aberto")
            if certo: break
            time.sleep(1)
        achados.append("%s: diz %s, microfone %s" % (momento, diz, real)); a.anotar("momentos.txt", "\n".join(achados))
        if not certo and diz == "mudo" and not a.sala(): raise SemProva(achados[-1] + "; medido por outro aplicativo, o microfone desta máquina parou de entregar som")
        exigir(certo, achados[-1])
    pronto(a); sala = a.sala(); achados.append("som da sala: %d" % sala)
    if not sala: raise SemProva("o microfone desta máquina entrega só zeros: dizer que ouve seria mentira")
    desligar(a); conferir("desligado")
    escutar(a); a.vizinho(); conferir("à espera do nome")
    a.sh("am", "startservice", "-n", PACOTE + "/" + CODIGO + ".VoiceService", "-a", "tech.elonext.ai.action.PAUSE_VOICE"); time.sleep(2); conferir("em pausa")
    a.entrada("--es", "escuta", "continua"); time.sleep(3); conferir("retomado")
    a.sh("am", "startservice", "-n", PACOTE + "/" + CODIGO + ".VoiceService", "-a", "tech.elonext.ai.action.VOICE_SESSION"); time.sleep(3); conferir("conversa aberta"); a.foto("conversa")
    desligar(a); conferir("desligado de novo")
    return "; ".join(achados)


# -------------------------------------------------------------------- pedidos

@prova("Pedidos por voz com outro aplicativo na frente")
def pedidos(a):
    escutar(a); falhas, linhas, sem = [], [], []
    a.sh("cmd", "media_session", "volume", "--stream", "3", "--set", "8")
    # pedido, o que tem de acontecer (pacotes aceitos na frente, ou None para só responder)
    lista = [("abre as configurações", ("com.android.settings",)), ("abre o Vizinho", (VIZINHO,)), ("o que eu tenho na agenda hoje", None),
             ("me lembra de beber água em 1 minuto", None), ("pesquisa receita de bolo no google", "tela"), ("toca Legião Urbana", "tela"), ("quanto é doze mais oito", None)]
    filme = a.filmar(120)
    try:
        lembretes = a.estado()["lembretes"]
        for texto, quer in lista:
            if quer != (VIZINHO,): a.vizinho()
            r = a.falar(texto); time.sleep(1.5); na_frente = a.frente()[0]
            problema = []
            if not r["capsula"]: problema.append("sem cápsula")
            if not r["som"]: problema.append("sem som")
            if r["via"] in ("ERROR", "REFUSE"): problema.append("recusou")
            if isinstance(quer, tuple) and na_frente not in quer: problema.append("na frente ficou " + na_frente)
            if quer == "tela" and not r["telas"]:
                sem.append(texto + ": nenhum aplicativo desta imagem atende (" + r["resposta"][:80] + ")"); problema = []
            if texto.startswith("quanto") and "20" not in r["resposta"] and "vinte" not in r["resposta"]: problema.append("conta errada: " + r["resposta"][:60])
            linhas.append("%s: %d ms%s" % (texto, r["ms"], "" if not problema else ", " + ", ".join(problema)))
            falhas += [texto + ": " + p for p in problema]; a.foto("pedido-%d" % len(linhas)); a.calar()
        exigir(a.estado()["lembretes"] >= lembretes, "o lembrete não foi guardado")
    finally: a.guardar_filme(filme, "pedidos")
    # Alarme sem hora exata: o Android pode atrasar alguns minutos.
    if not a.esperar(lambda: "Lembrete" in a.avisos(), 420, 5): falhas.append("o lembrete de 1 minuto não avisou em 7 minutos")
    a.foto("lembrete"); a.anotar("resultado.txt", "\n".join(linhas + sem))
    exigir(not falhas, "; ".join(falhas))
    return "; ".join(linhas) + ("" if not sem else ". Não testado: " + "; ".join(sem))


@prova("Ligação e mensagem pedem confirmação")
def confirmacao(a):
    escutar(a); vistos = []
    for texto in ("liga para o João", "manda uma mensagem para a Maria dizendo já vou"):
        a.vizinho(); r = a.falar(texto); a.foto("pergunta-%d" % (len(vistos) + 1))
        exigir(r["via"] == "CLARIFY", texto + ": não perguntou antes (" + r["via"] + ": " + r["resposta"][:80] + ")")
        exigir(not r["telas"], texto + ": abriu uma tela antes do sim: " + str(r["telas"]))
        a.calar(); n = a.falar("cancela"); a.calar(); depois = a.falar("confirmo")
        exigir(not n["telas"] and not depois["telas"], texto + ": o sim depois do cancelar abriu uma tela")
        a.calar(); vistos.append(texto + ": perguntou, e cancelado não fez nada")
    r = a.falar("liga para o João"); a.calar(); sim = a.falar("confirmo"); time.sleep(2); a.foto("confirmado")
    tudo = " ".join(sim["telas"])
    exigir("ACTION_CALL" not in tudo and "android.intent.action.CALL " not in tudo + " ", "ligou sozinho")
    exigir("ContactPick" in tudo or "DIAL" in tudo or "PICK" in tudo, "depois do sim não abriu os contatos nem o discador: " + sim["resposta"][:100])
    a.sh("input", "keyevent", "4"); a.inicio()
    return "; ".join(vistos) + "; com o sim, abriu a escolha do contato e não ligou"


@prova("“Para” cala a resposta")
def parar(a):
    escutar(a); a.vizinho(); a.calar()
    r = a.falar("o que você sabe fazer")
    if not r["som"]: raise SemProva("a resposta longa não chegou a tocar aqui")
    meu = a.uid()
    exigir(a.estado()["falando"], "a resposta acabou antes de poder ser interrompida")
    a.falar("para", 15)
    exigir(a.esperar(lambda: not a.estado()["falando"], 6, 0.3), "continuou falando 6 s depois do “para”")
    tocando = [t for t in L.tocando(a.sh("dumpsys", "audio")) or [] if t["uid"] == meu and t["conteudo"] == "CONTENT_TYPE_SPEECH"]
    exigir(not tocando, "o Android ainda mostra a voz tocando")
    return "a voz parou"


# -------------------------------------------------------------------- recuperação

@prova("Pouca memória e encerramento pelo Android")
def recuperacao(a):
    try: assistente(a, False)
    except SemProva: pass
    escutar(a); a.vizinho(); antes = a.pid()
    a.sh("am", "send-trim-memory", PACOTE, "RUNNING_CRITICAL"); time.sleep(3)
    exigir(a.pid() == antes and a.microfone() == "aberto", "a falta de memória derrubou a escuta")
    a.sh("am", "kill", PACOTE); time.sleep(3)
    exigir(a.pid() == antes, "“am kill” encerrou um aplicativo com serviço em primeiro plano")
    a.sh("kill", "-9", antes); time.sleep(3)
    def voltou():
        t = a.avisos()
        return "A escuta foi interrompida" in t and "avisou" or (a.servico() and a.microfone() == "aberto" and "voltou")
    r = a.esperar(voltou, 90, 3); a.foto("depois")
    exigir(r, "encerrado à força, não voltou nem avisou em 90 s; avisos: " + str(a.avisos()))
    exigir(not (r == "avisou" and a.microfone() != "fechado"), "avisou que parou com o microfone aberto")
    a.abrir()
    exigir(a.esperar(lambda: a.estado()["microfone"], 40), "ao abrir o aplicativo, a escuta que estava ligada não voltou")
    return "aguentou a falta de memória; encerrado à força, " + ("avisou para tocar e " if r == "avisou" else "voltou sozinho e ") + "voltou a ouvir ao abrir"


@prova("Como assistente do celular, volta sozinho")
def assistente_volta(a):
    pronto(a); assistente(a, True)
    try:
        escutar(a); a.vizinho(); antes = a.pid(); a.sh("kill", "-9", antes)
        exigir(a.esperar(lambda: a.pid() not in ("", antes) and a.microfone() == "aberto", 90, 3), "sendo o assistente, não voltou a ouvir em 90 s; avisos: " + str(a.avisos()))
    finally: a.foto("depois")
    return "encerrado à força, voltou a ouvir sem toque"


@prova("Reinício do aparelho")
def reinicio(a):
    escutar(a); lembretes = a.estado()["lembretes"]; papel = a.api >= 29
    if papel: assistente(a, True)
    a.adb("reboot"); time.sleep(15); a.iniciar(600)
    volta = a.esperar(lambda: a.microfone() == "aberto" or "A escuta foi interrompida" in a.avisos(), 240, 5)
    a.foto("depois"); e = a.estado(); real = a.microfone(); avisos = a.avisos()
    exigir(volta, "nem voltou a ouvir nem avisou em 4 minutos; avisos: " + str(avisos))
    exigir(e["configurado"] and e["lembretes"] == lembretes, "perdeu dados no reinício")
    if papel: exigir(real == "aberto", "sendo o assistente, só avisou em vez de voltar a ouvir")
    return ("voltou a ouvir sozinho" if real == "aberto" else "avisou para tocar") + "; dados preservados"


# -------------------------------------------------------------------- tela

@prova("Rotação da tela")
def rotacao(a):
    pronto(a); a.entrada("--es", "tela", "Conversa"); antes = a.pid(); tamanhos = []
    a.sh("settings", "put", "system", "accelerometer_rotation", "0")
    try:
        for r in (0, 1, 3, 0):
            a.sh("settings", "put", "system", "user_rotation", r); time.sleep(3); a.foto("rotacao-%d" % r)
            exigir(a.frente()[0] == PACOTE, "saiu da frente ao girar"); tamanhos.append(re.search(r"cur=(\d+)x(\d+)", a.sh("dumpsys", "window", "displays")).groups())
    finally: a.sh("settings", "put", "system", "user_rotation", "0")
    if tamanhos[0] == tamanhos[1]: raise SemProva("a tela não girou nesta imagem")
    exigir(a.pid() == antes and a.achar("Início"), "a tela não se refez depois de girar")
    return "girou para os dois lados e voltou"


@prova("Microfone negado")
def negado(a):
    pronto(a); desligar(a)
    a.sh("pm", "revoke", PACOTE, "android.permission.RECORD_AUDIO"); a.sh("pm", "clear-permission-flags", PACOTE, "android.permission.RECORD_AUDIO", "user-set", "user-fixed"); time.sleep(2)
    try:
        a.entrada("--es", "escuta", "continua"); a.tocar(*a.NEGAR, segundos=20, rolar=False); time.sleep(3); a.foto("negado")
        e = a.estado()
        exigir(a.microfone() == "fechado" and not e["microfone"] and afirma(a) != "ouvindo", "negado, e mesmo assim diz que ouve: " + str(a.avisos()))
        a.entrada("--es", "pedido", "que horas são"); time.sleep(4); a.foto("por-escrito")
        exigir(a.frente()[0] == PACOTE, "não continuou por escrito")
    finally: permitir(a)
    return "não abriu o microfone, não disse que ouvia e atendeu por escrito"


@prova("Sem internet")
def sem_rede(a):
    escutar(a); a.vizinho()
    a.sh("svc", "wifi", "disable"); a.sh("svc", "data", "disable"); time.sleep(5)
    try:
        exigir("100% packet loss" in a.sh("ping", "-c", "1", "-W", "3", "8.8.8.8") or "unreachable" in a.sh("ping", "-c", "1", "-W", "3", "8.8.8.8"), "a rede não desligou")
        hora = a.falar("que horas são"); a.calar(); conta = a.falar("quanto é doze mais oito"); a.calar(); fato = a.falar("quem ganhou o jogo de ontem", 60); a.foto("sem-rede")   # nada no celular sabe quem ganhou
    except Falha as e:
        if "a rede não desligou" in str(e): raise SemProva(str(e))
        raise
    finally: a.sh("svc", "wifi", "enable"); a.sh("svc", "data", "enable")
    exigir(re.search(r"\d", hora["resposta"]) and hora["som"], "não disse as horas: " + hora["resposta"])
    exigir("20" in conta["resposta"] or "vinte" in conta["resposta"], "não fez a conta: " + conta["resposta"])
    exigir("NEXUS" in fato["resposta"], "não explicou a falta da central: " + fato["resposta"][:120])
    return "horas e conta sem rede, com som; no que depende da central, disse: " + fato["resposta"][:90]


@prova("Cápsula, recorte da câmera e tela cheia")
def capsula(a):
    nomes = [m for m in re.findall(r"com\.android\.internal\.display\.cutout\.emulation\.\w+", a.sh("cmd", "overlay", "list"))]
    if not nomes: raise SemProva("esta imagem não simula o recorte da câmera")
    escolhido = next((n for f in ("hole", "tall", "double", "corner") for n in nomes if n.endswith(f)), nomes[0])
    escutar(a); a.vizinho(); a.sh("cmd", "overlay", "enable", escolhido); time.sleep(5); vistos = []
    try:
        recortes = L.recortes(a.sh("dumpsys", "window", "displays")); a.anotar("telas.txt", a.sh("dumpsys", "window", "displays"))
        if not recortes: raise SemProva("o recorte foi ligado e o Android não o informou")
        for nome, extras in (("normal", ()), ("tela cheia", ("--ez", "cheia", "true"))):
            a.vizinho(*extras); a.calar(); time.sleep(3)
            # O resultado fica alguns segundos à vista; em repouso, na tela cheia, ela tem de sair.
            saiu = nome == "normal" or a.esperar(lambda: not (a.capsula() or {"visivel": False})["visivel"], 15)
            r = a.falar("que horas são"); a.foto("falando-" + nome.replace(" ", "-"))
            exigir(r["capsula"], nome + ": a cápsula não apareceu")
            bate = [x for x in recortes if L.cruza(r["moldura"], x)]
            exigir(not bate, "%s: a cápsula %s cobre o recorte %s" % (nome, r["moldura"], bate))
            exigir(saiu, "em repouso, a cápsula ficou sobre a tela cheia por mais de 15 s")
            vistos.append("%s em %s" % (nome, r["moldura"]))
    finally: a.sh("cmd", "overlay", "disable", escolhido); time.sleep(3)
    return "recorte %s em %s; cápsula %s" % (escolhido.rsplit(".", 1)[1], recortes, ", ".join(vistos))


def instrumentados(a, classe):
    r = a.sh("am", "instrument", "-w", "-r", "-e", "class", CODIGO + "." + classe, VIZINHO + "/androidx.test.runner.AndroidJUnitRunner", prazo=900)
    a.anotar(classe.split("#")[-1] + ".txt", r + "\n" + a.registro("-s", "ELX-TELAS:I", "ELX-VOZ:I"))
    certos = re.search(r"^OK \((\d+) tests?\)", r, re.M)
    if not certos or not int(certos[1]):
        motivo = re.findall(r"INSTRUMENTATION_STATUS: stack=(.*(?:\n(?!INSTRUMENTATION).*){0,3})", r)
        raise Falha((" | ".join(motivo) or r[-400:])[:1500])
    return int(certos[1])


@prova("Todas as telas com nome para o TalkBack")
def acessibilidade(a):
    pronto(a); desligar(a)
    return "%d teste, todas as telas; a lista de controles pequenos está na evidência" % instrumentados(a, "ScreensOnPhoneTest#everyControlHasSomethingToSay")


@prova("Letra em 200%")
def letra(a):
    pronto(a); desligar(a); a.sh("settings", "put", "system", "font_scale", "2.0"); time.sleep(4)
    try:
        a.abrir(); time.sleep(3); a.foto("inicio"); a.entrada("--es", "tela", "Ajustes"); time.sleep(2); a.foto("ajustes")
        return "%d teste, todas as telas sem texto cortado" % instrumentados(a, "ScreensOnPhoneTest#theWordsFitAtThisFontSize")
    finally: a.sh("settings", "put", "system", "font_scale", "1.0"); time.sleep(3)


@prova("A resposta sai pelo volume de mídia")
def volume(a):
    pronto(a); desligar(a)
    return "%d testes" % sum(instrumentados(a, "AnswerIsHeardTest#" + t) for t in ("theAnswerFollowsTheVolumeKeys", "anAnswerIsPlayedAndNotMuted"))


# -------------------------------------------------------------------- medidas

@prova("Abertura a frio, mediana de 10")
def abertura(a):
    pronto(a); desligar(a); tempos = []
    for _ in range(10):
        a.sh("am", "force-stop", PACOTE); a.inicio(); time.sleep(1); antes = a.pid()
        bruto = a.abrir(); ms = L.abertura_ms(bruto)
        if ms: tempos.append(ms)
        time.sleep(2)
    if len(tempos) < 10: raise SemProva("só %d de 10 aberturas foram a frio; já ligado antes de abrir: %s; quem ligou: %s; a última: %s" % (
        len(tempos), antes or "não", " | ".join(re.findall(r"Start proc \d+:" + re.escape(PACOTE) + r"/\S+ for (.{0,110})", a.registro("-b", "system,main"))[-3:]), " ".join(bruto.split())[-120:]))
    a.medidas["abertura_fria_ms"] = {"mediana": L.percentil(tempos, 50), "p95": L.percentil(tempos, 95), "todas": tempos}
    return "mediana %d ms, a mais lenta %d ms" % (L.percentil(tempos, 50), max(tempos)), "medido"


@prova("Quadros perdidos")
def fluidez(a):
    pronto(a); desligar(a); a.abrir(); time.sleep(4); a.sh("dumpsys", "gfxinfo", PACOTE, "reset")
    largura, altura = (int(x) for x in re.findall(r"(\d+)x(\d+)", a.sh("wm", "size"))[-1]); x = largura // 2
    for tela in ("Capacidades", "Ajustes", "Conversa", "Início"):
        a.tocar(tela, rolar=False)
        for de, para in ((7, 3), (7, 3), (3, 7), (3, 7)): a.sh("input", "swipe", x, altura * de // 10, x, altura * para // 10, 250); time.sleep(0.6)
    bruto = a.sh("dumpsys", "gfxinfo", PACOTE); a.anotar("gfxinfo.txt", bruto); q = L.quadros(bruto)
    if not q: raise SemProva("o Android não contou quadros")
    a.medidas["quadros"] = q
    return "%(perdidos)d de %(quadros)d (%(perdidos_pct)s%%); metade em até %(p50_ms)s ms, 95%% em até %(p95_ms)s ms, sem placa de vídeo" % q, "medido"


@prova("Memória em repouso")
def memoria(a):
    pronto(a); desligar(a); a.sh("am", "force-stop", PACOTE); a.abrir(); time.sleep(5); a.inicio(); time.sleep(60 * a.folga); m = {}
    bruto = a.sh("dumpsys", "meminfo", PACOTE); a.anotar("sem-escuta.txt", bruto); m["sem_escuta_mb"] = L.pss_mb(bruto)
    escutar(a); a.vizinho(); time.sleep(60 * a.folga)
    bruto = a.sh("dumpsys", "meminfo", PACOTE); a.anotar("com-escuta.txt", bruto); m["com_escuta_mb"] = L.pss_mb(bruto)
    if None in m.values(): raise SemProva("o Android não informou a memória")
    a.medidas["pss_repouso"] = m
    return "%s MB parado e %s MB ouvindo, com o reconhecedor pequeno de teste" % (m["sem_escuta_mb"], m["com_escuta_mb"]), "medido"


@prova("Tempo do comando local, p50 e p95")
def tempo_comando(a):
    escutar(a); respostas, telas = [], []
    for n in range(20):
        a.vizinho(); a.calar()
        abre = n % 2 == 0
        desde = float(a.sh("date", "+%s").strip())
        r = a.falar("abre as configurações" if abre else ("que horas são", "quanto é doze mais oito", "que dia é hoje")[n % 3])
        respostas.append(r["ms"])
        if not abre: continue
        # Da entrega do texto até o Android receber o pedido de abrir a tela, pelos relógios do próprio registro.
        t0 = [float(x[1]) for x in (re.match(r"\s*(\d+\.\d+).*\"id\":\"%s\".*\"evento\":\"pedido\"" % a.pedidos, l) for l in a.registro("-s", "ELX-PROVA:I").splitlines()) if x]
        pedido = [x["hora"] for x in L.aberturas(a.registro("-s", "ActivityTaskManager:I", "ActivityManager:I")) if x["hora"] >= desde and "settings" in x["intent"].lower()]
        if t0 and pedido: telas.append(round((pedido[-1] - t0[0]) * 1000))
    m = {"resposta_p50": L.percentil(respostas, 50), "resposta_p95": L.percentil(respostas, 95), "acao_p50": L.percentil(telas, 50), "acao_p95": L.percentil(telas, 95), "respostas": respostas, "acoes": telas}
    a.medidas["comando_local_ms"] = m
    if len(telas) < 8: raise SemProva("só %d de 10 aberturas de tela tiveram o tempo registrado" % len(telas))
    texto = "até a ação: p50 %(acao_p50)d ms, p95 %(acao_p95)d ms; até a resposta: p50 %(resposta_p50)d ms, p95 %(resposta_p95)d ms" % m
    exigir(m["acao_p95"] <= META_COMANDO_MS and m["resposta_p95"] <= META_COMANDO_MS, texto + "; a meta é %d ms" % META_COMANDO_MS)
    return texto


# -------------------------------------------------------------------- execução

def resumo(dados):
    l = ["# ELONEXT no Android emulado, API %s" % dados["api"], "", "Emulador não é celular. “Não testado” não é aprovado.", "", "| Prova | Resultado | O que se viu |", "|---|---|---|"]
    l += ["| %s | %s | %s |" % (p["titulo"], p["resultado"], p["detalhe"].replace("|", "/").replace("\n", " ")[:400]) for p in dados["provas"]]
    return "\n".join(l) + "\n"


def executar(a, escolhidas):
    dados = {"api": getattr(a, "api", None), "provas": [], "medidas": a.medidas}
    for n, (nome, titulo, f) in enumerate(PROVAS, 1):
        if escolhidas and nome not in escolhidas: continue
        a.atual = os.path.join(a.pasta, "%02d-%s" % (n, nome)); os.makedirs(a.atual, exist_ok=True)
        inicio = time.monotonic()
        try:
            a.adb("logcat", "-b", "all", "-c"); r = f(a); detalhe, resultado = r if isinstance(r, tuple) else (r, "passou")
        except SemProva as e: detalhe, resultado = str(e), "não testado"
        except Falha as e: detalhe, resultado = str(e), "falhou"
        except (subprocess.TimeoutExpired, OSError) as e: detalhe, resultado = "o emulador não respondeu: " + str(e)[:200], "falhou"
        except Exception as e: detalhe, resultado = "erro no roteiro: %s: %s" % (type(e).__name__, e), "falhou"; a.anotar("erro.txt", traceback.format_exc())
        try:
            quedas = a.quedas()
            if quedas: a.anotar("quedas.txt", "\n\n".join(quedas)); detalhe, resultado = "o aplicativo fechou ou travou: " + quedas[0][:200] + ". " + detalhe, "falhou"
            if resultado != "passou": a.foto("no-fim")
            if resultado in ("falhou", "não testado"):
                try: print("   fatos:", a.fatos(), flush=True)
                except Exception as e: print("   fatos: não deu para ler:", str(e)[:200], flush=True)
            a.anotar("logcat.txt", a.adb("logcat", "-d", "-v", "threadtime")[-1_500_000:])
        except (subprocess.TimeoutExpired, OSError): pass
        dados["provas"].append({"nome": nome, "titulo": titulo, "resultado": resultado, "detalhe": detalhe, "segundos": round(time.monotonic() - inicio)})
        print("%-12s %s: %s" % (resultado.upper(), titulo, detalhe), flush=True)
        with open(os.path.join(a.pasta, "resultado.json"), "w", encoding="utf-8") as s: json.dump(dados, s, ensure_ascii=False, indent=1)
        with open(os.path.join(a.pasta, "resumo.md"), "w", encoding="utf-8") as s: s.write(resumo(dados))
    return dados


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    for n, o in (("serial", True), ("novo", True), ("testes", True), ("modelos", True), ("saida", True), ("antigo", False), ("so", False)): p.add_argument("--" + n, required=o)
    p.add_argument("--folga", type=float, default=1.0, help="multiplica as esperas; use 8 ou mais sem aceleração")
    o = p.parse_args()
    if not o.serial.startswith("emulator-"): raise SystemExit("só para emulador: este roteiro usa root e apaga os dados do ELONEXT TESTE")
    escolhidas = set(o.so.split(",")) if o.so else set()
    estranhas = escolhidas - {n for n, _, _ in PROVAS}
    if estranhas: raise SystemExit("prova desconhecida: %s. Existem: %s" % (", ".join(estranhas), ", ".join(n for n, _, _ in PROVAS)))
    os.makedirs(o.saida, exist_ok=True)
    a = Aparelho(o.serial, os.path.abspath(o.saida), o.folga)
    a.novo, a.antigo, a.modelos, a.medidas = o.novo, o.antigo, os.path.abspath(o.modelos), {}
    a.iniciar()
    r = a.adb("install", "-r", "-t", o.testes, prazo=300)
    if "Success" not in r: raise SystemExit("o aplicativo vizinho não instalou: " + r)
    if escolhidas and "Success" not in a.adb("install", "-r", o.novo, prazo=300): raise SystemExit("não instalou")
    dados = executar(a, escolhidas)
    conta = {}
    for x in dados["provas"]: conta[x["resultado"]] = conta.get(x["resultado"], 0) + 1
    print("API %s: %s" % (a.api, ", ".join("%d %s" % (n, r) for r, n in conta.items())))
    sys.exit(1 if conta.get("falhou") or not dados["provas"] else 0)


if __name__ == "__main__": main()
