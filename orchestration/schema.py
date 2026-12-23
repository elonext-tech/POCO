"""Small JSON Schema subset: type, enum, const, pattern, minimum, minItems, minLength,
required, properties, additionalProperties, items and $ref to a sibling file.
An unsupported keyword is an error, so a schema never promises an unchecked rule."""
from __future__ import annotations

import json
import re
from functools import lru_cache
from pathlib import Path

KINDS = {"string": str, "integer": int, "number": (int, float), "array": list, "object": dict,
         "boolean": bool, "null": type(None)}
KNOWN = {"$schema", "$id", "title", "description", "type", "enum", "const", "pattern", "minimum", "minItems",
         "minLength", "required", "properties", "additionalProperties", "items", "$ref"}


@lru_cache(maxsize=64)
def _load(path: str, mtime: int) -> dict:
    return json.loads(Path(path).read_text("utf-8"))


def load(directory: Path, name: str) -> dict:
    path = Path(directory) / f"{name}.schema.json"
    return _load(str(path), path.stat().st_mtime_ns)


def _is(value, kind: str) -> bool:
    if kind in ("integer", "number") and isinstance(value, bool):
        return False
    return isinstance(value, KINDS[kind])


def check(value, schema: dict, directory: Path, where: str = "$") -> list[str]:
    unknown = set(schema) - KNOWN
    if unknown:
        return [f"{where}: palavra-chave de schema não suportada {sorted(unknown)}"]
    if "$ref" in schema:
        return check(value, load(directory, schema["$ref"].removesuffix(".schema.json")), directory, where)
    errors: list[str] = []
    kinds = schema.get("type")
    if kinds is not None:
        kinds = kinds if isinstance(kinds, list) else [kinds]
        if not any(_is(value, k) for k in kinds):
            return [f"{where}: tipo inválido (esperado {'/'.join(kinds)})"]
    if "enum" in schema and value not in schema["enum"]:
        errors.append(f"{where}: valor fora do enum: {value!r}")
    if "const" in schema and value != schema["const"]:
        errors.append(f"{where}: esperado {schema['const']!r}")
    if isinstance(value, str):
        if "pattern" in schema and not re.search(schema["pattern"], value):
            errors.append(f"{where}: formato inválido: {value!r}")
        if len(value) < schema.get("minLength", 0):
            errors.append(f"{where}: texto vazio ou curto")
    if "minimum" in schema and _is(value, "number") and value < schema["minimum"]:
        errors.append(f"{where}: abaixo do mínimo")
    if isinstance(value, list):
        if len(value) < schema.get("minItems", 0):
            errors.append(f"{where}: itens insuficientes")
        if "items" in schema:
            for i, item in enumerate(value):
                errors += check(item, schema["items"], directory, f"{where}[{i}]")
    if isinstance(value, dict):
        errors += [f"{where}: falta {k}" for k in schema.get("required", []) if k not in value]
        props, extra = schema.get("properties", {}), schema.get("additionalProperties", True)
        for key, item in value.items():
            if key in props:
                errors += check(item, props[key], directory, f"{where}.{key}")
            elif extra is False:
                errors.append(f"{where}: campo desconhecido {key}")
            elif isinstance(extra, dict):
                errors += check(item, extra, directory, f"{where}.{key}")
    return errors


def validate(value, name: str, directory: Path) -> list[str]:
    return check(value, load(directory, name), directory)
