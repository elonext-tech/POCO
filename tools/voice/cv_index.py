"""Leitura do Common Voice pt: só locutores brasileiros, com sexo e grupo de sotaque.

Não tenta identificar ninguém. O client_id vira um hash curto novo e não sai deste processo.
"""
import csv
import hashlib
import pathlib
import re
import tarfile
import unicodedata

SPLITS = ("test", "dev", "train", "other")
SALT = "elonext-ve25-2026-12:"

FOREIGN = re.compile(
    r"portugal|lisbo|porto\b(?! alegre)|portuense|minhoto|madeirense|duriense|galego|galiza|alentejo|"
    r"franc|french|estrangeiro|nao materna|nativo de ingles|english speaker|portunol|sul-africano"
)
# A primeira regra que casa vence. Sotaque de duas regiões vai para "misto".
GROUPS = (
    ("Sul", r"sulista|\bsul\b(?! de minas)|catarin|gauch|parana|curitib|rio grande do sul|southern brazil|south|florianop"),
    ("SP", r"paulist|sao paulo|santista|ribeirao preto"),
    ("RJ", r"carioca|rio de janeiro|petropolis"),
    ("MG", r"mineir|minas"),
    ("Nordeste", r"nordest|baian|bahian|cearen|ceara|fortaleza|pernamb|recif|paraib|alagoan|potiguar|sergip|maranh|salvador|seridoense"),
    ("Norte/Centro-Oeste", r"nortista|\bnorte\b(?! \()|northern brazil|\bpara\b|paraense|manauara|brasiliense|distrito federal|mato ?gross|centro.?oeste|sulmatogross|rondon"),
)


def plain(text):
    """Minúsculas, sem acento."""
    return "".join(c for c in unicodedata.normalize("NFD", text.lower()) if not unicodedata.combining(c))


def accent_group(accents):
    """Grupo de sotaque a partir do texto livre que a pessoa declarou."""
    value = plain(accents)
    if not value.strip():
        return "não declarado"
    value = value.replace("rio grande do norte", "nordestino")
    hits = [name for name, rule in GROUPS if re.search(rule, value)]
    if len(hits) == 1:
        return hits[0]
    return "misto" if hits else "outro declarado"


def is_brazilian(variants, accents):
    """Brasileiro só com variante ou sotaque declarado; Portugal, Galiza e não nativo ficam fora."""
    joined = plain(" / ".join(accents))
    if any("Portugal" in v for v in variants) or FOREIGN.search(joined):
        return False
    if any("Brasil" in v for v in variants):
        return True
    return bool(re.search(r"brasil|brazil", joined)) or any(re.search(rule, joined) for _, rule in GROUPS)


def speaker_hash(client_id):
    """Hash curto e novo do locutor."""
    return hashlib.sha256((SALT + client_id).encode()).hexdigest()[:12]


def tar_index(audio_dir):
    """Nome do mp3 para (tar, membro)."""
    index = {}
    for split in SPLITS:
        path = pathlib.Path(audio_dir) / f"{split}.tar"
        with tarfile.open(path) as tar:
            for member in tar:
                if member.name.endswith(".mp3"):
                    index[member.name.rsplit("/", 1)[-1]] = (split, member.name)
    return index


def load(tsv_dir, index):
    """Clipes com áudio, de locutores brasileiros, com votos positivos maiores que os negativos."""
    rows = []
    for name in ("validated", "other"):
        with open(pathlib.Path(tsv_dir) / f"{name}.tsv", encoding="utf-8", newline="") as stream:
            for row in csv.DictReader(stream, delimiter="\t", quoting=csv.QUOTE_NONE):
                if row["path"] in index:
                    rows.append({**row, "source": name})
    people = {}
    for row in rows:
        person = people.setdefault(row["client_id"], {"variants": set(), "accents": set(), "genders": set()})
        for key, column in (("variants", "variant"), ("accents", "accents"), ("genders", "gender")):
            if row[column].strip():
                person[key].add(row[column].strip())
    clips = []
    for row in rows:
        person = people[row["client_id"]]
        if not is_brazilian(person["variants"], sorted(person["accents"])):
            continue
        genders = person["genders"] & {"male_masculine", "female_feminine"}
        clips.append({
            "id": row["path"][:-4],
            "speaker": speaker_hash(row["client_id"]),
            "text": row["sentence"].strip(),
            "sexo": {"male_masculine": "M", "female_feminine": "F"}[next(iter(genders))] if len(genders) == 1 else "não declarado",
            "sotaque": accent_group(" / ".join(sorted(person["accents"]))),
            "source": row["source"],
            "validated": row["source"] == "validated",
        })
    return clips
