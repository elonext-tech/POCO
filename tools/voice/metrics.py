"""WER, CER, acerto de comandos e percentis. Sem dependência externa.

Regra de comparação de texto: minúsculas, sem pontuação, hífen vira espaço, número em algarismo vira
número falado, "%" e "porcento" viram "por cento". Acento conta como erro. Nada além disso é igualado.
"""
import math
import re
import unicodedata

UNITS = ("zero um dois três quatro cinco seis sete oito nove dez onze doze treze quatorze quinze dezesseis dezessete dezoito dezenove").split()
TENS = "vinte trinta quarenta cinquenta sessenta setenta oitenta noventa".split()
HUNDREDS = "cento duzentos trezentos quatrocentos quinhentos seiscentos setecentos oitocentos novecentos".split()


def spoken(n):
    """Inteiro de 0 a 999.999.999 por extenso, no masculino."""
    if n < 20:
        return UNITS[n]
    if n < 100:
        ten, unit = divmod(n, 10)
        return TENS[ten - 2] + (f" e {UNITS[unit]}" if unit else "")
    if n == 100:
        return "cem"
    if n < 1000:
        hundred, rest = divmod(n, 100)
        return HUNDREDS[hundred - 1] + (f" e {spoken(rest)}" if rest else "")
    size, one, many = (1_000_000, "um milhão", "milhões") if n >= 1_000_000 else (1000, "mil", "mil")
    head, rest = divmod(n, size)
    text = one if head == 1 else f"{spoken(head)} {many}"
    if not rest:
        return text
    return text + (" e " if rest < 100 or (rest < 1000 and rest % 100 == 0) else " ") + spoken(rest)


def _number(match):
    whole, decimal = match.group(1).replace(".", ""), match.group(2)
    if len(whole) > 9 or (len(whole) > 1 and whole.startswith("0")):
        text = " ".join(UNITS[int(d)] for d in whole)
    else:
        text = spoken(int(whole))
    if decimal:
        text += " vírgula " + (" ".join(UNITS[int(d)] for d in decimal) if decimal.startswith("0") else spoken(int(decimal)))
    return f" {text} "


def normalize(text):
    """Lista de palavras já na regra de comparação."""
    text = unicodedata.normalize("NFC", text).lower()
    text = re.sub(r"(\d{1,2}):(\d{2})\b", lambda m: m[1] + ("" if m[2] == "00" else f" e {m[2]}"), text)
    text = re.sub(r"(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d+))?", _number, text)
    text = re.sub(r"\bporcento\b|%", " por cento ", text)
    text = text.replace("catorze", "quatorze")
    return re.sub(r"[^\w\s]|_", " ", text).split()


def distance(a, b):
    """Distância de edição: troca, falta e sobra valem 1."""
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        previous, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            previous, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, previous + (x != y))
    return row[-1]


def error_rates(pairs):
    """WER e CER do conjunto inteiro, em %, a partir de (referência, hipótese). Soma erros antes de dividir."""
    words = word_errors = chars = char_errors = exact = 0
    for reference, hypothesis in pairs:
        a, b = normalize(reference), normalize(hypothesis)
        if not a:
            raise ValueError("referência vazia não pode ser medida")
        word_errors += distance(a, b)
        words += len(a)
        char_errors += distance(" ".join(a), " ".join(b))
        chars += len(" ".join(a))
        exact += a == b
    if not words:
        raise ValueError("conjunto vazio não tem resultado")
    return {"frases": len(pairs), "palavras": words, "wer": round(100 * word_errors / words, 2),
            "cer": round(100 * char_errors / chars, 2), "frasesExatas": round(100 * exact / len(pairs), 2)}


def percentile(values, q):
    """Percentil pelo posto mais próximo: sempre um valor que foi medido."""
    if not values or not 0 < q <= 100:
        raise ValueError("percentil precisa de valores e de q entre 0 e 100")
    ordered = sorted(values)
    return ordered[max(0, math.ceil(q / 100 * len(ordered)) - 1)]


def latency(values):
    return {"n": len(values), "p50": percentile(values, 50), "p95": percentile(values, 95), "p99": percentile(values, 99)}


def wilson(hits, total):
    """Faixa de 95% de confiança de uma proporção, em %."""
    if not total:
        raise ValueError("sem casos não há proporção")
    z, p = 1.96, hits / total
    center, spread = p + z * z / (2 * total), z * math.sqrt(p * (1 - p) / total + z * z / (4 * total * total))
    scale = 1 + z * z / total
    return round(100 * max(0.0, (center - spread) / scale), 1), round(100 * min(1.0, (center + spread) / scale), 1)


def _matches(expect, got):
    wanted = expect.get("parameters") or {}
    given = got.get("parameters") or {}
    return expect["command"] == got.get("command") and all(str(given.get(k)) == str(v) for k, v in wanted.items())


def command_scores(cases):
    """cases: lista de (expect, got). expect como nas listas do corpus; got = {"command": id ou None, "parameters": {}},
    onde command só vem preenchido quando a ação seria de fato executada.

    Pedido válido: certo, trocado (executou outra coisa) ou falsa rejeição (não executou nada).
    Frase sem pedido, negada ou não suportada: qualquer execução é falsa aceitação.
    """
    out = {"pedidos": 0, "certos": 0, "trocados": 0, "falsasRejeicoes": 0, "semPedido": 0, "falsasAceitacoes": 0}
    for expect, got in cases:
        if expect["kind"] == "command":
            out["pedidos"] += 1
            key = "falsasRejeicoes" if not got.get("command") else "certos" if _matches(expect, got) else "trocados"
            out[key] += 1
        elif expect["kind"] in ("none", "negated"):
            out["semPedido"] += 1
            out["falsasAceitacoes"] += bool(got.get("command"))
        else:
            raise ValueError(f"tipo desconhecido: {expect['kind']}")
    if out["pedidos"]:
        out["acerto"] = round(100 * out["certos"] / out["pedidos"], 2)
        out["acertoFaixa95"] = wilson(out["certos"], out["pedidos"])
    if out["semPedido"]:
        out["taxaFalsaAceitacao"] = round(100 * out["falsasAceitacoes"] / out["semPedido"], 2)
        out["falsaAceitacaoFaixa95"] = wilson(out["falsasAceitacoes"], out["semPedido"])
    return out
