#!/usr/bin/env python3
"""Builds the POCO device catalog from versioned sources: import, normalise, dedupe, validate, emit.

  build_catalog.py            regenerate every output
  build_catalog.py --check    fail if any output differs from what the sources produce
  build_catalog.py --fetch    download the current Google Play CSV and print the differences; never writes
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import re
import sys
import unicodedata
import urllib.error
import urllib.request
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / "catalog" / "poco"
PLAY_URL = "https://storage.googleapis.com/play_public/supported_devices.csv"
PLAY_HEADER = ["Retail Branding", "Marketing Name", "Device", "Model"]
GROUP_BRANDS = ("POCO", "Redmi", "Xiaomi")

SCHEMA_VERSION = 1
MAX_BYTES = 1_000_000
TARGET_BYTES = 80_000
MAX_FETCH_BYTES = 32_000_000
MAX_TEXT = 200
MAX_URL = 400
KINDS = {"GOOGLE_PLAY", "MANUFACTURER", "OFFICIAL_DOC", "COMMUNITY"}
OFFICIAL = KINDS - {"COMMUNITY"}
VENDORS = {"QUALCOMM", "MEDIATEK", "OTHER"}
FAMILIES = {"C", "M", "X", "F", "PAD"}
REGIONS = {"GLOBAL", "INDIA", "CHINA", "EUROPE", "LATAM", "UNKNOWN"}
CONFIDENCES = {"HIGH", "MEDIUM"}
LAUNCH_OS = {"MIUI", "HYPEROS", "ANDROID_GO"}
ISAS = {"armv8-a", "armv8.2-a", "armv9-a", "armv9.2-a"}
ABIS = {"arm64-v8a", "armeabi-v7a", "armeabi"}
DEVICE_FACTS = {"soc", "ramGb", "abis", "launchApi", "launchOs"}
SOC_FACTS = {"codes", "cores", "gpu", "npu", "isa", "generation"}
# Facts of the exact chip. NPU and ISA come from the base chip and are described as such in the docs.
SOC_CONFIDENCE_FACTS = ("codes", "cores", "gpu")

REGION_SUFFIX = {"G": "GLOBAL", "I": "INDIA", "C": "CHINA", "E": "EUROPE", "L": "LATAM"}
MODEL_CODE = re.compile(r"(?=(?:.*\d){4})[0-9A-Z]{8,13}")


class CatalogError(ValueError):
    """Input or output that must not be published."""


# --- validation ---------------------------------------------------------------------------------


def _keys(obj, required, where):
    if not isinstance(obj, dict):
        raise CatalogError(f"{where}: expected object")
    unknown, missing = set(obj) - set(required), set(required) - set(obj)
    if unknown or missing:
        raise CatalogError(f"{where}: unknown keys {sorted(unknown)}, missing keys {sorted(missing)}")


def _text(value, where, limit=MAX_TEXT):
    if not isinstance(value, str) or not value.strip() or len(value) > limit:
        raise CatalogError(f"{where}: invalid text")
    if any(unicodedata.category(c) in ("Cc", "Cf", "Zl", "Zp", "Cs") for c in value):
        raise CatalogError(f"{where}: control character")


def _enum(value, allowed, where, nullable=False):
    if value is None and nullable:
        return
    if not isinstance(value, str) or value not in allowed:
        raise CatalogError(f"{where}: invalid value {value!r}")


def _int(value, low, high, where, nullable=False):
    if value is None and nullable:
        return
    if type(value) is not int or not low <= value <= high:
        raise CatalogError(f"{where}: invalid integer {value!r}")


def _list(value, where, empty=False):
    if not isinstance(value, list) or not (value or empty):
        raise CatalogError(f"{where}: expected {'a' if empty else 'a non-empty'} list")
    return value


def _unique(values, where):
    repeated = [v for v, n in Counter(values).items() if n > 1]
    if repeated:
        raise CatalogError(f"{where}: duplicate {repeated[:3]}")


def _no_duplicate_keys(pairs):
    keys = [k for k, _ in pairs]
    _unique(keys, "JSON object")
    return dict(pairs)


def parse_json(data: bytes, limit: int = MAX_BYTES):
    if len(data) > limit:
        raise CatalogError(f"input of {len(data)} bytes is above the limit of {limit}")
    try:
        return json.loads(data.decode("utf-8"), object_pairs_hook=_no_duplicate_keys)
    except (UnicodeDecodeError, json.JSONDecodeError, RecursionError) as error:
        raise CatalogError(f"malformed JSON: {type(error).__name__}") from error


def validate_catalog(data):
    """Raises CatalogError unless `data` (bytes or parsed document) honours the published contract."""
    doc = parse_json(data) if isinstance(data, (bytes, bytearray)) else data
    _keys(doc, ("schemaVersion", "catalogVersion", "generatedAt", "sources", "socs", "devices"), "catalog")
    if type(doc["schemaVersion"]) is not int or doc["schemaVersion"] != SCHEMA_VERSION:
        raise CatalogError("unsupported schemaVersion")
    for key, pattern in (("catalogVersion", r"\d{4}\.\d{2}\.\d{2}\.\d+"), ("generatedAt", r"\d{4}-\d{2}-\d{2}")):
        _text(doc[key], key)
        if not re.fullmatch(pattern, doc[key]):
            raise CatalogError(f"{key}: invalid format")

    for i, s in enumerate(_list(doc["sources"], "sources")):
        where = f"sources[{i}]"
        _keys(s, ("id", "kind", "url", "retrievedAt", "sha256"), where)
        _text(s["id"], where + ".id")
        _enum(s["kind"], KINDS, where + ".kind")
        _text(s["url"], where + ".url", MAX_URL)
        if not s["url"].startswith("https://"):
            raise CatalogError(f"{where}.url: https required")
        if not isinstance(s["retrievedAt"], str) or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", s["retrievedAt"]):
            raise CatalogError(f"{where}.retrievedAt: invalid date")
        if s["sha256"] is not None and not re.fullmatch(r"[0-9a-f]{64}", str(s["sha256"])):
            raise CatalogError(f"{where}.sha256: invalid digest")
    _unique([s["id"] for s in doc["sources"]], "source id")
    source_ids = {s["id"] for s in doc["sources"]}

    def check_sources(obj, where):
        for ref in _list(obj["sources"], where + ".sources"):
            if not isinstance(ref, str) or ref not in source_ids:
                raise CatalogError(f"{where}: dangling source {ref!r}")
        _unique(obj["sources"], where + ".sources")

    for i, s in enumerate(_list(doc["socs"], "socs")):
        where = f"socs[{i}]"
        _keys(s, ("id", "vendor", "family", "name", "codes", "generation", "isa", "cores", "gpu", "npu",
                  "confidence", "sources"), where)
        for key in ("id", "family", "name"):
            _text(s[key], f"{where}.{key}")
        for code in _list(s["codes"], where + ".codes"):
            _text(code, where + ".codes")
        _unique([c.lower() for c in s["codes"]], where + ".codes")
        _enum(s["vendor"], VENDORS, where + ".vendor")
        _enum(s["isa"], ISAS, where + ".isa", nullable=True)
        _enum(s["confidence"], CONFIDENCES, where + ".confidence")
        _int(s["cores"], 1, 64, where + ".cores", nullable=True)
        for key in ("generation", "gpu", "npu"):
            if s[key] is not None:
                _text(s[key], f"{where}.{key}")
        check_sources(s, where)
    _unique([s["id"] for s in doc["socs"]], "soc id")
    soc_ids = {s["id"] for s in doc["socs"]}

    for i, d in enumerate(_list(doc["devices"], "devices")):
        where = f"devices[{i}]"
        _keys(d, ("id", "name", "family", "codename", "models", "soc", "socConfidence", "ramGb", "abis", "launchApi",
                  "launchOs", "siblings", "sources", "homologation"), where)
        for key in ("id", "name", "codename"):
            _text(d[key], f"{where}.{key}")
        _enum(d["family"], FAMILIES, where + ".family")
        for m in _list(d["models"], where + ".models"):
            _keys(m, ("code", "region", "brand"), where + ".models")
            _text(m["code"], where + ".models.code")
            _enum(m["region"], REGIONS, where + ".models.region")
            _enum(m["brand"], set(GROUP_BRANDS), where + ".models.brand")
        _unique([m["code"] for m in d["models"]], where + ".models")
        if d["soc"] is not None and (not isinstance(d["soc"], str) or d["soc"] not in soc_ids):
            raise CatalogError(f"{where}: dangling soc {d['soc']!r}")
        _enum(d["socConfidence"], CONFIDENCES, where + ".socConfidence", nullable=True)
        if (d["soc"] is None) != (d["socConfidence"] is None):
            raise CatalogError(f"{where}: soc and socConfidence must come together")
        if d["ramGb"] is not None:
            for ram in _list(d["ramGb"], where + ".ramGb"):
                _int(ram, 1, 64, where + ".ramGb")
            if d["ramGb"] != sorted(set(d["ramGb"])):
                raise CatalogError(f"{where}.ramGb: must be sorted and unique")
        if d["abis"] is not None:
            for abi in _list(d["abis"], where + ".abis"):
                _enum(abi, ABIS, where + ".abis")
            _unique(d["abis"], where + ".abis")
        _int(d["launchApi"], 26, 60, where + ".launchApi", nullable=True)
        _enum(d["launchOs"], LAUNCH_OS, where + ".launchOs", nullable=True)
        for s in _list(d["siblings"], where + ".siblings", empty=True):
            _keys(s, ("brand", "name", "codename", "model"), where + ".siblings")
            for key in ("name", "codename", "model"):
                _text(s[key], f"{where}.siblings.{key}")
            _enum(s["brand"], {"Redmi", "Xiaomi"}, where + ".siblings.brand")
        check_sources(d, where)
        if d["homologation"] != "PLANNED":
            raise CatalogError(f"{where}: no device was physically tested, homologation must be PLANNED")
    _unique([d["id"] for d in doc["devices"]], "device id")
    return doc


# --- import and normalisation ---------------------------------------------------------------------


def read_play_csv(data: bytes) -> list[tuple[str, str, str, str]]:
    """Accepts the original UTF-16 file and the UTF-8 subset kept in the repository."""
    try:
        text = data.decode("utf-16" if data[:2] in (b"\xff\xfe", b"\xfe\xff") else "utf-8-sig")
    except UnicodeDecodeError as error:
        raise CatalogError("Google Play CSV with invalid encoding") from error
    try:
        rows = list(csv.reader(io.StringIO(text, newline=""), strict=True))
    except csv.Error as error:
        raise CatalogError(f"malformed Google Play CSV: {error}") from error
    if not rows or [h.strip() for h in rows[0]] != PLAY_HEADER:
        raise CatalogError("unexpected Google Play CSV header")
    out = []
    for number, row in enumerate(rows[1:], 2):
        if len(row) != 4:
            raise CatalogError(f"Google Play CSV line {number}: {len(row)} columns")
        out.append(tuple(c.strip() for c in row))
    return out


def is_poco(row) -> bool:
    brand, name, _, _ = row
    return brand in GROUP_BRANDS and (brand == "POCO" or re.match(r"poco\b", name, re.I) is not None)


def relevant_rows(rows, extra_codenames=()):
    """POCO rows plus Xiaomi and Redmi rows sharing a codename. Never another manufacturer."""
    codenames = {r[2] for r in rows if is_poco(r)} | set(extra_codenames)
    return sorted({r for r in rows if is_poco(r) or (r[0] in GROUP_BRANDS and r[2] in codenames)})


def normalize_name(name: str) -> str:
    return re.sub(r"^poco\b", "POCO", " ".join(name.split()), flags=re.I)


def family_of(name: str) -> str:
    match = re.fullmatch(r"POCO (?:(Pad)\b.*|([CMXF])\d.*)", name)
    if not match:
        raise CatalogError(f"no POCO family for {name!r}")
    return "PAD" if match[1] else match[2]


def region_of(model: str) -> str:
    return REGION_SUFFIX.get(model[-1], "UNKNOWN") if MODEL_CODE.fullmatch(model) else "UNKNOWN"


def slug(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-")


def _fact(facts, key, sources, where):
    fact = facts.get(key)
    if fact is None:
        return None
    _keys(fact, ("value", "confidence", "sources", "evidence"), f"{where}.{key}")
    _enum(fact["confidence"], CONFIDENCES, f"{where}.{key}.confidence")
    _text(fact["evidence"], f"{where}.{key}.evidence", 400)
    for ref in _list(fact["sources"], f"{where}.{key}.sources"):
        if ref not in sources:
            raise CatalogError(f"{where}.{key}: dangling source {ref!r}")
    if fact["confidence"] == "HIGH" and any(sources[r]["kind"] not in OFFICIAL for r in fact["sources"]):
        raise CatalogError(f"{where}.{key}: HIGH confidence requires official sources")
    return fact


def _refs(facts, first=()):
    return list(first) + sorted({r for f in facts if f for r in f["sources"]} - set(first))


# --- build ----------------------------------------------------------------------------------------


def build(play: bytes, enrichment: bytes) -> dict:
    """Pure function: sources in, every output document out."""
    data = parse_json(enrichment, 4 * MAX_BYTES)
    _keys(data, ("schemaVersion", "catalogVersion", "generatedAt", "note", "sources", "socs", "devices",
                 "supplementary", "discrepancies", "gaps"), "enrichment")
    sources, facts_by_key = data["sources"], data["devices"]
    rows = read_play_csv(play)
    supplementary = {f"{s['codename']}|{s['name']}": s for s in data["supplementary"]}
    kept = relevant_rows(rows, [s["codename"] for s in supplementary.values()])
    if sorted(set(rows)) != kept or len(rows) != len(kept):
        raise CatalogError("Google Play subset has rows that are neither POCO nor siblings, or repeated rows")

    discrepancies = []
    groups, siblings = defaultdict(list), defaultdict(list)
    for row in kept:
        if is_poco(row):
            groups[f"{row[2]}|{normalize_name(row[1])}"].append(row)
        else:
            siblings[row[2]].append({"brand": row[0], "name": row[1], "codename": row[2], "model": row[3]})
    overlap = set(groups) & set(supplementary)
    if overlap:
        raise CatalogError(f"supplementary devices already in Google Play: {sorted(overlap)}")
    unknown = set(facts_by_key) - set(groups) - set(supplementary)
    if unknown:
        raise CatalogError(f"facts for unknown devices: {sorted(unknown)}")

    socs = []
    for raw in data["socs"]:
        where = f"soc {raw.get('id')}"
        _keys(raw, ("id", "vendor", "family", "name", "platform", "facts"), where)
        if set(raw["facts"]) - SOC_FACTS:
            raise CatalogError(f"{where}: unknown facts")
        facts = {k: _fact(raw["facts"], k, sources, where) for k in SOC_FACTS}
        if facts["codes"] is None:
            raise CatalogError(f"{where}: no codes")
        used = [facts[k]["confidence"] for k in SOC_CONFIDENCE_FACTS if facts[k]]
        socs.append({
            "id": raw["id"], "vendor": raw["vendor"], "family": raw["family"], "name": raw["name"],
            "codes": list(facts["codes"]["value"]),
            **{k: facts[k]["value"] if facts[k] else None for k in ("generation", "isa", "cores", "gpu", "npu")},
            "confidence": "HIGH" if set(used) == {"HIGH"} else "MEDIUM",
            "sources": _refs(facts.values()), "_platform": raw["platform"],
        })
    socs.sort(key=lambda s: s["id"])
    # A board platform name is only a code when it points to a single chip of the catalog.
    platforms = defaultdict(list)
    for s in socs:
        if s["_platform"]:
            platforms[s["_platform"]].append(s)
    for platform, users in sorted(platforms.items()):
        if len(users) == 1:
            if platform.lower() not in {c.lower() for c in users[0]["codes"]}:
                users[0]["codes"].append(platform)
        else:
            discrepancies.append({"kind": "AMBIGUOUS_PLATFORM", "subject": platform,
                                  "detail": "Plataforma usada por " + ", ".join(s["name"] for s in users) + ".",
                                  "decision": "Não identifica o chip sozinha; decide o SoC da ficha do aparelho."})
    codes = defaultdict(list)
    for s in socs:
        del s["_platform"]
        for code in s["codes"]:
            codes[code.upper()].append(s)
    for code, users in sorted(codes.items()):
        if len(users) > 1:
            discrepancies.append({"kind": "AMBIGUOUS_SOC_CODE", "subject": code,
                                  "detail": "Código usado por " + ", ".join(s["name"] for s in users) + ".",
                                  "decision": "Não identifica o chip sozinho; decide o SoC da ficha do aparelho."})

    per_codename = Counter(key.split("|")[0] for key in set(groups) | set(supplementary))
    devices, details = [], []
    for key in sorted(set(groups) | set(supplementary)):
        codename, name = key.split("|", 1)
        models, refs = {}, []
        for brand, _, _, code in groups.get(key, ()):
            previous = models.get(code)
            if previous:
                brands = sorted({brand, previous["brand"]})
                discrepancies.append({"kind": "DUPLICATE_MODEL_BRAND", "subject": code,
                                      "detail": f"{name} ({codename}) aparece no Google Play com as marcas {' e '.join(brands)}.",
                                      "decision": "Um único registro, com a marca POCO."})
                brand = "POCO" if "POCO" in brands else brands[0]
            models[code] = {"code": code, "region": region_of(code), "brand": brand}
        if groups.get(key):
            refs.append("gplay")
        extra = supplementary.get(key)
        identity = None
        if extra:
            _keys(extra, ("codename", "name", "identity", "models"), key)
            identity = _fact(extra, "identity", sources, key)
            for m in extra["models"]:
                if m["source"] not in sources:
                    raise CatalogError(f"{key}: dangling source {m['source']!r}")
                refs.append(m["source"])
                models[m["code"]] = {"code": m["code"], "region": region_of(m["code"]), "brand": "POCO"}
        raw = facts_by_key.get(key, {})
        if set(raw) - DEVICE_FACTS:
            raise CatalogError(f"{key}: unknown facts {sorted(set(raw) - DEVICE_FACTS)}")
        facts = {k: _fact(raw, k, sources, key) for k in DEVICE_FACTS}
        value = {k: f["value"] if f else None for k, f in facts.items()}
        devices.append({
            "id": codename if per_codename[codename] == 1 else f"{codename}-{slug(name.removeprefix('POCO '))}",
            "name": name, "family": family_of(name), "codename": codename,
            "models": [models[c] for c in sorted(models)],
            "soc": value["soc"], "socConfidence": facts["soc"]["confidence"] if facts["soc"] else None,
            "ramGb": value["ramGb"], "abis": value["abis"],
            "launchApi": value["launchApi"], "launchOs": value["launchOs"],
            "siblings": sorted(siblings.get(codename, []), key=lambda s: (s["brand"], s["name"], s["model"])),
            "sources": _refs([*facts.values(), identity], tuple(dict.fromkeys(refs))),
            "homologation": "PLANNED",
        })
        details.append((devices[-1], facts, extra is not None))
    devices_by_id = sorted(devices, key=lambda d: d["id"])

    owners = defaultdict(list)
    for d in devices_by_id:
        for m in d["models"]:
            owners[m["code"]].append(f"{d['name']} ({d['codename']}, marca {m['brand']})")
        for s in d["siblings"]:
            label = f"{s['name']} ({s['codename']}, marca {s['brand']})"
            if label not in owners[s["model"]]:
                owners[s["model"]].append(label)
    for code, names in sorted(owners.items()):
        if len(names) > 1 and any("POCO" in n for n in names):
            discrepancies.append({"kind": "SHARED_MODEL_CODE", "subject": code,
                                  "detail": "O mesmo código aparece como " + "; ".join(names) + ".",
                                  "decision": "Todos os registros são mantidos; marca e codename desempatam."})
    for item in data["discrepancies"]:
        _keys(item, ("kind", "subject", "detail", "decision"), "discrepancy")
        discrepancies.append(item)
    discrepancies.sort(key=lambda d: (d["kind"], d["subject"], d["detail"]))

    used = {r for x in [*socs, *devices] for r in x["sources"]}
    catalog = {
        "schemaVersion": SCHEMA_VERSION, "catalogVersion": data["catalogVersion"], "generatedAt": data["generatedAt"],
        "sources": [{"id": i, "kind": s["kind"], "url": s["url"], "retrievedAt": s["retrievedAt"], "sha256": s["sha256"]}
                    for i, s in sorted(sources.items()) if i in used],
        "socs": socs, "devices": devices_by_id,
    }
    validate_catalog(catalog)

    poco_rows = [r for r in kept if is_poco(r)]
    in_catalog = {(d["codename"], d["name"], m["code"]) for d in devices for m in d["models"]}
    missing = [list(r) for r in poco_rows if (r[2], normalize_name(r[1]), r[3]) not in in_catalog]

    def coverage(field):
        found = [f[field] for _, f, _ in details if f[field]]
        return {"filled": len(found), "null": len(details) - len(found),
                "official": sum(f["confidence"] == "HIGH" for f in found),
                "community": sum(f["confidence"] == "MEDIUM" for f in found),
                "missing": sorted(d["id"] for d, f, _ in details if not f[field])}

    document = {
        "catalogVersion": data["catalogVersion"],
        "googlePlay": {"pocoRows": len(poco_rows), "pocoRowsCovered": len(poco_rows) - len(missing),
                       "pocoRowsMissing": missing, "siblingRows": len(kept) - len(poco_rows),
                       "pocoCodenames": len({r[2] for r in poco_rows})},
        "devices": {"total": len(devices), "fromGooglePlay": sum(not s for *_, s in details),
                    "supplementary": sorted(d["id"] for d, _, s in details if s),
                    "byFamily": dict(sorted(Counter(d["family"] for d in devices).items())),
                    "physicallyHomologated": 0},
        "models": {"total": sum(len(d["models"]) for d in devices),
                   "byRegion": dict(sorted(Counter(m["region"] for d in devices for m in d["models"]).items()))},
        "fields": {k: coverage(k) for k in sorted(DEVICE_FACTS)},
        "socs": {"total": len(socs), "byConfidence": dict(sorted(Counter(s["confidence"] for s in socs).items())),
                 "withoutGpu": [s["id"] for s in socs if not s["gpu"]], "withoutIsa": [s["id"] for s in socs if not s["isa"]]},
        "sources": dict(sorted(Counter(s["kind"] for s in catalog["sources"]).items())),
        "gaps": data["gaps"],
    }
    return {"catalog": catalog, "coverage": document, "discrepancies": discrepancies, "details": details}


# --- emit -----------------------------------------------------------------------------------------


def schema() -> dict:
    text = {"type": "string", "minLength": 1, "maxLength": MAX_TEXT, "pattern": "^[^\\u0000-\\u001f\\u007f-\\u009f]*$"}

    def nullable(s):
        return {"anyOf": [s, {"type": "null"}]}

    def obj(props):
        return {"type": "object", "additionalProperties": False, "required": list(props), "properties": props}

    def arr(items, minimum=1):
        return {"type": "array", "minItems": minimum, "items": items}

    def enum(values):
        return {"enum": sorted(values)}

    date = {"type": "string", "pattern": r"^\d{4}-\d{2}-\d{2}$"}
    source = obj({"id": text, "kind": enum(KINDS), "url": {"type": "string", "pattern": "^https://", "maxLength": MAX_URL},
                  "retrievedAt": date, "sha256": nullable({"type": "string", "pattern": "^[0-9a-f]{64}$"})})
    soc = obj({"id": text, "vendor": enum(VENDORS), "family": text, "name": text, "codes": arr(text),
               "generation": nullable(text), "isa": nullable(enum(ISAS)),
               "cores": nullable({"type": "integer", "minimum": 1, "maximum": 64}), "gpu": nullable(text),
               "npu": nullable(text), "confidence": enum(CONFIDENCES), "sources": arr(text)})
    device = obj({"id": text, "name": text, "family": enum(FAMILIES), "codename": text,
                  "models": arr(obj({"code": text, "region": enum(REGIONS), "brand": enum(GROUP_BRANDS)})),
                  "soc": nullable(text), "socConfidence": nullable(enum(CONFIDENCES)),
                  "ramGb": nullable(arr({"type": "integer", "minimum": 1, "maximum": 64})),
                  "abis": nullable(arr(enum(ABIS))),
                  "launchApi": nullable({"type": "integer", "minimum": 26, "maximum": 60}),
                  "launchOs": nullable(enum(LAUNCH_OS)),
                  "siblings": arr(obj({"brand": enum({"Redmi", "Xiaomi"}), "name": text, "codename": text, "model": text}), 0),
                  "sources": arr(text), "homologation": {"const": "PLANNED"}})
    return {"$schema": "https://json-schema.org/draft/2020-12/schema", "title": "POCO device catalog",
            **obj({"schemaVersion": {"const": SCHEMA_VERSION},
                   "catalogVersion": {"type": "string", "pattern": r"^\d{4}\.\d{2}\.\d{2}\.\d+$"}, "generatedAt": date,
                   "sources": arr(source), "socs": arr(soc), "devices": arr(device)})}


def render_docs(built) -> str:
    catalog, cov, details = built["catalog"], built["coverage"], built["details"]
    soc_names = {s["id"]: s["name"] for s in catalog["socs"]}
    mark = {"HIGH": "", "MEDIUM": "*"}
    apis = Counter(d["launchApi"] for d in catalog["devices"] if d["launchApi"])
    lowest = min(apis)
    oldest = [(d, f["launchApi"]) for d, f, _ in details if d["launchApi"] == lowest]
    abi32 = [d for d in catalog["devices"] if d["abis"] and "arm64-v8a" not in d["abis"]]
    no_abi = [d for d in catalog["devices"] if not d["abis"]]
    ids = {s["id"]: s for s in catalog["sources"]}

    def cell(facts, key, show):
        return show(facts[key]["value"]) + mark[facts[key]["confidence"]] if facts[key] else "sem fonte"

    out = ["# Compatibilidade de aparelhos POCO", "",
           "> Gerado por `tools/catalog/build_catalog.py`. Não edite à mão.", "",
           f"Catálogo {catalog['catalogVersion']}: {cov['devices']['total']} aparelhos, {cov['models']['total']} códigos de modelo "
           f"e {cov['socs']['total']} SoCs. **Nenhum aparelho foi testado fisicamente.** O POCO X8 Pro será o primeiro.", "",
           "## Como ler", "",
           "- Sem marca: fonte oficial (fabricante, Google Play ou kernel oficial). `*`: fonte comunitária. `sem fonte`: valor nulo no catálogo.",
           "- **Suporte previsto** é expectativa pela ficha: `sim` exige API de lançamento ≥ 27 e ABI conhecida; `a confirmar` indica que falta um dos dois.",
           "- **Validação automática** cobre só o registro no catálogo (esquema, fontes e identificação), não o aparelho.",
           "- A maior parte dos fatos oficiais foi lida em resumos de busca que apontam para a página do fabricante, sem abrir a página. "
           "Cada fonte em `enrichment.json` informa isso em `accessedVia`.",
           "- RAM lista só variantes físicas, nunca a expansão virtual.",
           "- ABI é a principal confirmada. A ausência de `armeabi-v7a` não afirma que o aparelho recuse apps de 32 bits.", "",
           "## Matriz", "",
           "| Aparelho | Codename | SoC | RAM (GB) | API inicial | ABI | Suporte previsto | Validação automática | Homologação física |",
           "|---|---|---|---|---|---|---|---|---|"]
    order = {f: i for i, f in enumerate(("F", "X", "M", "C", "PAD"))}

    def natural(d):
        return order[d["family"]], [int(p) if p.isdigit() else 0 for p in re.findall(r"\d+", d["name"])][:1], d["name"], d["codename"]

    for d, f, extra in sorted(details, key=lambda x: natural(x[0])):
        ready = d["launchApi"] is not None and d["launchApi"] >= 27 and d["abis"]
        out.append("| " + " | ".join([
            d["name"] + (" †" if extra else ""), f"`{d['codename']}`", cell(f, "soc", soc_names.get),
            cell(f, "ramGb", lambda v: "/".join(map(str, v))), cell(f, "launchApi", str), cell(f, "abis", lambda v: v[0]),
            "sim" if ready else "a confirmar", "registro validado", "não realizada"]) + " |")
    out += ["", "† Fora da lista do Google Play consultada; identidade confirmada pelo kernel oficial (MiCode) ou pela wiki do LineageOS.", "",
            "## API mínima", "",
            f"A menor API de lançamento conhecida é **{lowest}**: "
            + "; ".join(f"{d['name']} ({fact['evidence']}, fonte [{ids[fact['sources'][0]]['id']}]({ids[fact['sources'][0]]['url']}))" for d, fact in oldest)
            + f". Isso sustenta `minSdk = {lowest}`. Nenhum outro valor conhecido no catálogo é menor.", "",
            "| API inicial | Aparelhos |", "|---|---|", *[f"| {a} | {n} |" for a, n in sorted(apis.items())],
            f"| sem fonte | {cov['fields']['launchApi']['null']} |", "",
            "## ABI", "",
            f"- `arm64-v8a`: {sum(1 for d in catalog['devices'] if d['abis'] and 'arm64-v8a' in d['abis'])} aparelhos, por árvores comunitárias fixadas por commit.",
            "- Só 32 bits: " + (", ".join(f"{d['name']} (`{d['codename']}`)" for d in abi32) or "nenhum")
            + ". Um APK apenas com `arm64-v8a` não instala neles.",
            f"- Sem evidência suficiente ({len(no_abi)}): " + ", ".join(f"{d['name']} (`{d['codename']}`)" for d in no_abi) + ".", "",
            "## Região dos códigos de modelo", "",
            "A última letra do código define a região: G global, I Índia, C China, E Europa, L América Latina. A regra só vale para códigos "
            "de 8 a 13 letras e números com ao menos quatro algarismos. Ela foi conferida com rótulos da wiki do LineageOS e do MobileModels. "
            "H, X, Y e modelos que repetem o nome comercial ficam como `UNKNOWN`.", "",
            "## Códigos de SoC", "",
            "O mesmo código pode servir a chips comerciais diferentes (`AMBIGUOUS_SOC_CODE`). Nesses casos o código lido no aparelho "
            "não basta: vale o SoC da ficha quando o código lido consta da lista dele. Nome de plataforma só entra em `codes` quando "
            "aponta para um único chip do catálogo. NPU e ISA descrevem o chip base, também nas variantes Ultra.", "",
            "## Divergências", "", "| Tipo | Item | Detalhe | Decisão |", "|---|---|---|---|",
            *[f"| {x['kind']} | {x['subject']} | {x['detail']} | {x['decision']} |" for x in built["discrepancies"]], "",
            "## Lacunas", "",
            *[f"- **{field}** sem fonte ({c['null']}): {', '.join(c['missing'])}." for field, c in cov["fields"].items() if c["null"]],
            f"- SoCs sem GPU confirmada: {', '.join(cov['socs']['withoutGpu'])}.",
            f"- SoCs sem ISA confirmada: {len(cov['socs']['withoutIsa'])} de {cov['socs']['total']}.",
            *[f"- {g['subject']}: {g['detail']}" for g in cov["gaps"]], "",
            "## Atualizar", "", "```bash",
            "python3 tools/catalog/build_catalog.py --fetch   # compara com a lista atual do Google Play, sem gravar",
            "python3 tools/catalog/build_catalog.py           # regenera tudo a partir de catalog/poco/sources",
            "python3 tools/catalog/build_catalog.py --check   # falha se algo não for reproduzível",
            "```", ""]
    return "\n".join(out)


def outputs(root: Path = ROOT) -> dict[Path, bytes]:
    catalog_dir = root / "catalog" / "poco"
    built = build((catalog_dir / "sources" / "google-play-poco.csv").read_bytes(),
                  (catalog_dir / "sources" / "enrichment.json").read_bytes())

    def pretty(x):
        return (json.dumps(x, ensure_ascii=False, indent=2) + "\n").encode()

    catalog = json.dumps(built["catalog"], ensure_ascii=False, separators=(",", ":")).encode()
    if len(catalog) > MAX_BYTES:
        raise CatalogError("catalog above the size limit")
    built["coverage"]["catalogBytes"] = len(catalog)
    return {
        catalog_dir / "poco-catalog.json": catalog,
        catalog_dir / "poco-catalog.sha256": hashlib.sha256(catalog).hexdigest().encode() + b"\n",
        catalog_dir / "poco-catalog.schema.json": pretty(schema()),
        catalog_dir / "discrepancies.json": pretty(built["discrepancies"]),
        catalog_dir / "coverage.json": pretty(built["coverage"]),
        root / "docs" / "DEVICE_COMPATIBILITY.md": render_docs(built).encode(),
    }


def check(root: Path = ROOT) -> list[str]:
    return [str(p.relative_to(root)) for p, data in outputs(root).items() if not p.is_file() or p.read_bytes() != data]


def compare(current, local) -> tuple[list, list]:
    """New and removed relevant rows between a full Google Play list and the versioned subset."""
    extra = {r[2] for r in local}
    now, before = set(relevant_rows(current, extra)), set(local)
    return sorted(now - before), sorted(before - now)


def fetch() -> int:
    try:
        with urllib.request.urlopen(PLAY_URL, timeout=60) as response:
            data = response.read(MAX_FETCH_BYTES + 1)
    except (urllib.error.URLError, OSError) as error:
        print(f"download failed: {error}", file=sys.stderr)
        return 2
    if len(data) > MAX_FETCH_BYTES:
        raise CatalogError("Google Play CSV above the size limit")
    new, removed = compare(read_play_csv(data), read_play_csv((CATALOG / "sources" / "google-play-poco.csv").read_bytes()))
    print(f"sha256 {hashlib.sha256(data).hexdigest()}")
    for label, rows in (("new", new), ("removed", removed)):
        print(f"{label}: {len(rows)}")
        for row in rows:
            print("  " + " | ".join(row))
    print("nothing was written")
    return 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check", action="store_true")
    mode.add_argument("--fetch", action="store_true")
    args = parser.parse_args(argv)
    try:
        if args.fetch:
            return fetch()
        if args.check:
            stale = check()
            print("stale: " + ", ".join(stale) if stale else "catalog is reproducible")
            return 1 if stale else 0
        for path, data in outputs().items():
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
            print(f"{path.relative_to(ROOT)}: {len(data)} bytes")
        return 0
    except (CatalogError, OSError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
