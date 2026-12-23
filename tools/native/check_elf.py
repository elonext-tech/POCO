#!/usr/bin/env python3
"""Verifica os .so de um AAR, APK ou diretório (só stdlib). Saída != 0 se algo falhar."""
import argparse
import json
import re
import struct
import sys
import zipfile
from pathlib import Path

MACHINES = {"arm64-v8a": (183, 64), "armeabi-v7a": (40, 32), "x86_64": (62, 64), "x86": (3, 32)}
# Bibliotecas públicas do NDK até à API 27.
PUBLIC_LIBS = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libz.so",
               "libEGL.so", "libGLESv2.so", "libjnigraphics.so"}
LINKER_SYMBOLS = {"_edata", "_end", "__bss_start", "__bss_start__", "__bss_end__", "__end__",
                  "_bss_end__", "_init", "_fini"}
PT_LOAD, PT_DYNAMIC, PT_GNU_STACK, PT_GNU_RELRO = 1, 2, 0x6474E551, 0x6474E552
DT_NEEDED, DT_STRTAB, DT_STRSZ, DT_TEXTREL, DT_FLAGS, DT_FLAGS_1 = 1, 5, 10, 22, 30, 0x6FFFFFFB
DT_BIND_NOW, DF_TEXTREL, DF_BIND_NOW, SHT_DYNSYM = 24, 4, 8, 11


class ElfError(ValueError):
    pass


class Elf:
    def __init__(self, data):
        if len(data) < 52 or data[:4] != b"\x7fELF":
            raise ElfError("não é ELF")
        if data[4] not in (1, 2) or data[5] != 1:
            raise ElfError("classe/endianness inválida")
        self.data, self.bits = data, 64 if data[4] == 2 else 32
        wide = self.bits == 64
        self.type, self.machine = self.unpack("HH", 16)
        (self.phoff, self.shoff) = self.unpack("QQ" if wide else "II", 32 if wide else 28)
        (phsize, phnum, shsize, shnum) = self.unpack("HHHH", 54 if wide else 42)
        self.segments = []
        for i in range(phnum):
            at = self.phoff + i * phsize
            if wide:
                t, flags, off, va, _, fsz, msz, align = self.unpack("IIQQQQQQ", at)
            else:
                t, off, va, _, fsz, msz, flags, align = self.unpack("IIIIIIII", at)
            self.segments.append(dict(type=t, flags=flags, off=off, va=va, fsz=fsz, msz=msz, align=align))
        self.sections = []
        for i in range(shnum):
            v = self.unpack("IIQQQQIIQQ" if wide else "IIIIIIIIII", self.shoff + i * shsize)
            self.sections.append(dict(type=v[1], off=v[4], size=v[5], link=v[6], ent=v[9]))
        self.dynamic = []
        for s in self.of(PT_DYNAMIC):
            step = 16 if wide else 8
            for at in range(s["off"], s["off"] + s["fsz"], step):
                tag, val = self.unpack("QQ" if wide else "II", at)
                if tag == 0:
                    break
                self.dynamic.append((tag, val))

    def unpack(self, fmt, at):
        try:
            return struct.unpack_from("<" + fmt, self.data, at)
        except struct.error as e:
            raise ElfError(f"ELF truncado em {at:#x}") from e

    def of(self, kind):
        return [s for s in self.segments if s["type"] == kind]

    def tag(self, tag, default=None):
        return next((v for t, v in self.dynamic if t == tag), default)

    def offset(self, va):
        for s in self.of(PT_LOAD):
            if s["va"] <= va < s["va"] + s["fsz"]:
                return va - s["va"] + s["off"]
        raise ElfError(f"endereço {va:#x} fora dos segmentos")

    def text(self, base, index):
        start = base + index
        end = self.data.find(b"\0", start)
        if start >= len(self.data) or end < 0:
            raise ElfError("string fora do ficheiro")
        return self.data[start:end].decode("utf-8", "replace")

    def needed(self):
        names = [v for t, v in self.dynamic if t == DT_NEEDED]
        base = self.offset(self.tag(DT_STRTAB)) if names else 0
        return [self.text(base, v) for v in names]

    def exports(self):
        tables = [s for s in self.sections if s["type"] == SHT_DYNSYM]
        if not tables:
            raise ElfError("sem .dynsym")
        out = []
        for sec in tables:
            if sec["link"] >= len(self.sections) or not sec["ent"]:
                raise ElfError(".dynsym inválida")
            strings = self.sections[sec["link"]]["off"]
            for at in range(sec["off"] + sec["ent"], sec["off"] + sec["size"], sec["ent"]):
                if self.bits == 64:
                    name, info, _, shndx = self.unpack("IBBH", at)
                else:
                    name, _, _, info, _, shndx = self.unpack("IIIBBH", at)
                if shndx and info >> 4 in (1, 2):
                    out.append(self.text(strings, name))
        return sorted(out)


def check(data, abi):
    errors, info = [], {"size": len(data)}
    try:
        elf = Elf(data)
        if abi not in MACHINES:
            errors.append(f"ABI desconhecida: {abi}")
        elif (elf.machine, elf.bits) != MACHINES[abi]:
            errors.append(f"máquina {elf.machine}/{elf.bits} bits não corresponde a {abi}")
        if elf.type != 3:
            errors.append("não é ET_DYN")
        loads = elf.of(PT_LOAD)
        minimum = 16384 if elf.bits == 64 else 4096
        if not loads:
            errors.append("sem PT_LOAD")
        for s in loads:
            if s["align"] < minimum:
                errors.append(f"PT_LOAD p_align {s['align']} < {minimum}")
            if s["align"] and (s["off"] - s["va"]) % s["align"]:
                errors.append(f"PT_LOAD desalinhado em {s['off']:#x}")
            if s["off"] + s["fsz"] > len(data):
                errors.append("PT_LOAD além do fim do ficheiro")
            if s["flags"] & 3 == 3:
                errors.append("segmento W+X")
        info["load_align"] = min((s["align"] for s in loads), default=0)
        info["needed"] = elf.needed()
        errors += [f"NEEDED não público: {n}" for n in info["needed"] if n not in PUBLIC_LIBS]
        info["exports"] = elf.exports()
        extra = [x for x in info["exports"] if x != "JNI_OnLoad" and x not in LINKER_SYMBOLS]
        if extra:
            errors.append(f"símbolos exportados a mais: {', '.join(extra[:8])}")
        if "JNI_OnLoad" not in info["exports"]:
            errors.append("JNI_OnLoad não exportado")
        flags = elf.tag(DT_FLAGS, 0)
        if elf.tag(DT_TEXTREL) is not None or flags & DF_TEXTREL:
            errors.append("TEXTREL")
        stack = elf.of(PT_GNU_STACK)
        if not stack or any(s["flags"] & 1 for s in stack):
            errors.append("pilha executável ou sem PT_GNU_STACK")
        if not elf.of(PT_GNU_RELRO):
            errors.append("sem RELRO")
        if not (flags & DF_BIND_NOW or elf.tag(DT_FLAGS_1, 0) & 1 or elf.tag(DT_BIND_NOW) is not None):
            errors.append("sem BIND_NOW")
    except ElfError as e:
        errors.append(str(e))
    info["errors"] = errors
    return info


def libraries(target):
    """Produz (caminho, abi, bytes, erros do contentor)."""
    if target.is_dir():
        for p in sorted(target.rglob("*.so")):
            yield str(p.relative_to(target)), p.parent.name, p.read_bytes(), []
        return
    is_apk = target.suffix.lower() == ".apk"
    with zipfile.ZipFile(target) as z, target.open("rb") as raw:
        for e in z.infolist():
            m = re.fullmatch(r"(?:jni|lib)/([^/]+)/[^/]+\.so", e.filename)
            if not m:
                if e.filename.endswith(".so"):
                    yield e.filename, "?", z.read(e), ["localização inesperada no arquivo"]
                continue
            errors = []
            if is_apk:
                if e.compress_type != zipfile.ZIP_STORED:
                    errors.append("comprimido no APK")
                else:
                    raw.seek(e.header_offset)
                    name_len, extra_len = struct.unpack_from("<HH", raw.read(30), 26)
                    offset = e.header_offset + 30 + name_len + extra_len
                    if offset % 16384:
                        errors.append(f"offset {offset} não alinhado a 16384 no APK")
            yield e.filename, m.group(1), z.read(e), errors


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("target", type=Path)
    ap.add_argument("--json", type=Path, help="grava o resultado em JSON")
    ap.add_argument("--only", help="regex: só bibliotecas cujo caminho corresponda")
    args = ap.parse_args()
    results = []
    try:
        for path, abi, data, container in libraries(args.target):
            if args.only and not re.search(args.only, path):
                continue
            r = check(data, abi)
            r["errors"] = container + r["errors"]
            results.append({"path": path, "abi": abi, **r})
    except (OSError, zipfile.BadZipFile) as e:
        print(f"ERRO {args.target}: {e}", file=sys.stderr)
        return 2
    sizes = {}
    for r in results:
        sizes[r["abi"]] = sizes.get(r["abi"], 0) + r["size"]
        print(f"{'FAIL' if r['errors'] else 'OK  '} {r['path']} {r['size']} B "
              f"align={r.get('load_align')} needed={r.get('needed')}")
        for e in r["errors"]:
            print(f"     - {e}")
    for abi, size in sorted(sizes.items()):
        print(f"{abi}: {size} B ({size / 1024:.1f} KiB)")
    ok = bool(results) and not any(r["errors"] for r in results)
    if not results:
        print("nenhum .so encontrado", file=sys.stderr)
    if args.json:
        args.json.write_text(json.dumps({"ok": ok, "sizes": sizes, "libraries": results}, indent=2,
                                        ensure_ascii=False), encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
