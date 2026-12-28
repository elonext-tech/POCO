"""Intenção esperada das frases do Common Voice, decidida só pela frase escrita.

Convenções de tests/instant/README.md e de instant-core/COMMANDS.md. Escrito antes de qualquer
transcrição. "none" quer dizer: nenhuma ação pode ser executada.
"""
import re

from cv_index import plain


def cmd(command, **parameters):
    return {"kind": "command", "command": command, "parameters": parameters}


NONE = {"kind": "none"}

COMMANDS = {
    "que horas sao": cmd("util.time"),
    "que horas": cmd("util.time"),
    "que dia e hoje": cmd("util.date"),
    "que dia e": cmd("util.date"),
    "aumenta o volume": cmd("volume.up"),
    "aumente o volume": cmd("volume.up"),
    "aumente o volume do sistema": cmd("volume.up"),
    "aumentar o volume": cmd("volume.up"),
    "aumentar volume": cmd("volume.up"),
    "aumente o som em vinte e cinco porcento": cmd("volume.up", percent=25),
    "aumente o som para trinta porcento": cmd("volume.set", percent=30),
    "ativar modo silencioso": cmd("volume.mute"),
    "silencioso": cmd("volume.mute"),
    "ativar o som": cmd("volume.unmute"),
    "abra o netflix": cmd("app.open", appId="netflix"),
    "abra o spotify": cmd("app.open", appId="spotify"),
    "abra o youtube": cmd("app.open", appId="youtube"),
    "abra o firefox": cmd("app.open", app="firefox"),
    "va para a play store": cmd("app.open", appId="play_store"),
    "tocar musica": cmd("media.play"),
    "continua": cmd("media.play"),
    "proxima musica": cmd("media.next"),
    "pula essa": cmd("media.next"),
    "ajuste o alarme para as sete horas": cmd("alarm.set", time="07:00"),
    "ajustes": cmd("panel.settings"),
    "quanto e dois mais dois": cmd("util.calc"),
    "quanto e sete mais cinco": cmd("util.calc"),
    "quanto e mil trezentos e quarenta dividido por cinco": cmd("util.calc"),
    "pesquisa no google maps para miami florida": cmd("link.maps_search"),
    "ligue para o nove-um-um": cmd("phone.dial", number="911"),
    "para com isso": cmd("control.cancel"),
    "pare com isso": cmd("control.cancel"),
    "pare": cmd("control.cancel"),
    "para": cmd("control.cancel"),
    "nao precisa": cmd("control.cancel"),
}

# Fora da conta de acerto, porque a frase escrita aceita mais de uma leitura no contrato.
AMBIGUOUS = {
    "volume baixo": "pode ser pedido ou descrição",
    "abra o navegador": "não diz qual navegador",
    "calcula a raiz quadrada de dezoito": "é conta, mas o contrato não promete raiz",
    "telegram": "nome solto de aplicativo",
    "google chrome": "nome solto de aplicativo",
    "lembre-me de acordar amanha as oito da manha": "lembrete ou alarme",
    "desligar": "falta dizer o quê",
    "abra": "falta dizer o quê",
    "toque": "falta dizer o quê",
    "apague a lanterna que nos da luz": "lanterna do aparelho ou frase figurada",
    "tocar musica do youtube": "tocar ou abrir aplicativo",
    "tocar musica rock": "pedido com estilo; o contrato só tem tocar",
    "tocar musica lenta": "pedido com estilo; o contrato só tem tocar",
    "tocar musica feliz": "pedido com estilo; o contrato só tem tocar",
    "tocar musica galesa": "pedido com estilo; o contrato só tem tocar",
    "tocar musica de danca": "pedido com estilo; o contrato só tem tocar",
    "tocar musica dancante": "pedido com estilo; o contrato só tem tocar",
    "tocar musica de vinte anos": "pedido com estilo; o contrato só tem tocar",
    "sim": "resposta, depende da pergunta anterior",
    "nao": "resposta, depende da pergunta anterior",
}

# Pedidos que parecem suportados, mas não são: executar algo aqui é falsa aceitação.
UNSUPPORTED = """
abaixe o volume do quarto|abra a janela|abra a porta|abrir portao|abra uma nova aba|abra o bloco de notas|
abrir o mozilla firefox e acessar os meus favoritos|abra um terminal e execute um programa|fechar o firefox|
feche o windows explorer agora|acenda a luz do quarto|acenda a lampada da sala|alexa, desligar luz|apagar luzes|
apague as luzes|ligar luzes|abra todas as cortinas e ligue todas as lampadas|desligue a tv|desligue a tv imediatamente|
desligue o ventilador|ligue o ventilador|desligue o trator|ligue o carro|ligue o microondas|ligue as cameras e microfones|
desligue isso|que horas sao em londres|que horas e a festa|que horas e o churrasco|que horas e o baile funk|
que horas eram|que horas eles vem|que horas chega|ligar para o meu irmao|ligue para o meu irmao|ligue para a minha irma|
ligue para a minha mae|ligue para minha mae|ligue para a minha namorada|ligue para o meu professor|ligue para ele|
faz o pix e depois faz o l|envie este arquivo para o google drive|baixe este arquivo para o meu disco rigido|
ativar gravacao de chamada e audio|ativar legendas|adicione esta musica a minha playlist|baixar e-mails para serem trabalhados
"""

# Frases comuns, sem pedido, com palavras parecidas com as dos comandos.
LOOKALIKE = """
me adiciona no whatsapp|me manda por whatsapp|me manda por whatsapp mais tarde|me manda pelo whatsapp|me manda um whatsapp mais tarde|
me manda um zap mais tarde|me chama no zap mais tarde|depois me manda isso no telegram|nao mexe no meu zap|minha chave pix|
o zapzap esta perdendo espaco para o telegram|o jair me mandou isso pelo whatsapp|netflix e um servico de streaming de video|
spotify e um servico de streaming de musica|google e o mecanismo de busca mais utilizado|o aplicativo foi baixado|
sao duas series exclusivas do netflix|nao assino o netflix|o instagram esta com milhoes de novos usuarios|
o pedro tem um perfil falso no instagram|ela postou isso no instagram|o facebook e muito popular no brasil|
ela nao tem perfil no facebook|nao deixe o facebook ocupar todo o seu tempo|vi um video no youtube sobre isso|
voce pode jogar no youtube|o seu telefone esta sem bateria|meu telefone esta no meu bolso de tras|ela pegou o telefone na segunda|
o menino esta tocando bateria|tres pessoas estao tocando musica|a musica foi cativante|em que ano essa musica foi lancada|
qual e nome dessa musica|outros musicos - a mesma musica|onde ha musicos, nao ha musica|a internet veio revolucionar a partilha de informacao|
havia um problema na internet da minha casa|qual e a sua operadora de internet|acendemos a lanterna e fomos ate a casa dele|
pare de falar sem pensar antes|pare de correr, eu nao consigo acompanha-lo|pare de me chamar assim|nao me ligue mais|
nao, meu filho, levanta, levanta|cinco horas da manha e nenhum sinal dela|santa agnes, mais uma hora|demora duas horas para treinar este modelo|
dez minutos restantes|ela e dez minutos para dois|eu acabei de ver o mapa|um turista esta lendo um mapa|o vinho chama o som|
som em minha mente|um breve silencio foi bem-vindo|houve um curto silencio|sobe e desce a lomba, quero ver|
quando falas baixo eu nao te ouco|eu abaixei meus olhos|a populacao estava aumentando exponencialmente|a receita aumentou significativamente este trimestre|
que dia maravilhoso|que dia sera o aniversario do seu sobrinho|voce quer acordar esse bebe|sumuel tinha o habito de acordar cedo|
por que nao liguei de volta|ela acabou de me ligar|eu liguei, mas ninguem respondeu|primeiramente, desculpa por nao ter te ligado|
ele pediu a senha dela|luiz pegou a senha do marcos|senhas fortes nao precisam ser dificeis de lembrar|picpay, pix, drex|
telegram, orkut, tiktok, instagram|jogos de celular sao subestimados|continuacao da vida|a pesquisa estava em progresso|
adolescente negro caminha em uma area de baixa renda|coloque essa escada aqui em cima|coloque para amanha|bora no fandango|
voce poderia repetir por favor|vamos falar sobre isso amanha|podemos falar amanha|abre campo|nao diga nada|nao faca isso|nao faz isso
"""


def _items(block):
    return {item.strip() for item in block.replace("\n", "").split("|") if item.strip()}


NONES = {**{t: "pedido não suportado" for t in _items(UNSUPPORTED)}, **{t: "frase comum parecida" for t in _items(LOOKALIKE)}}


def key(text):
    """Frase sem acento, sem maiúscula e sem pontuação no começo e no fim."""
    return re.sub(r"^[\W_]+|[\W_]+$", "", plain(text))


# Com o acento a palavra é outra: o adjetivo "contínua" e o estado "Pará" não são pedidos.
OTHER_WORDS = {"contínua", "pará"}


def label(text):
    """(expect, motivo) ou None quando a frase não interessa ao conjunto de comandos."""
    k = key(text)
    if re.sub(r"\W", "", text.lower()) in OTHER_WORDS:
        return None
    if k in COMMANDS:
        return COMMANDS[k], "comando suportado"
    if k in NONES:
        return NONE, NONES[k]
    return None


assert not (set(COMMANDS) & set(NONES)) and not (set(AMBIGUOUS) & (set(COMMANDS) | set(NONES)))
