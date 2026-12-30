"""Leva um arquivo quase igual ao do catálogo a ficar idêntico a ele, byte a byte.

A compactação usa ponto flutuante, e processadores diferentes arredondam diferente: alguns milhares de valores, em centenas de milhões,
saem um nível para o lado. O conserto é um resumo do arquivo certo: somas de bytes por grupo, em três divisões. O grupo com um só byte
trocado diz qual é o byte e quanto falta; corrigido, ele libera outros. Não serve para arquivo de outro modelo, e quem decide é o SHA-256.

Uso: conserto.py fazer ARQUIVO_CERTO CONSERTO | conserto.py aplicar ARQUIVO CONSERTO
"""
import sys, numpy as np

BITS, VEZES = 16, (0x9E3779B97F4A7C15, 0xC2B2AE3D27D4EB4F, 0x165667B19E3779F9); PEDACO = 1 << 24


def grupo(pos, j): return ((pos.astype(np.uint64) * np.uint64(VEZES[j])) >> np.uint64(64 - BITS)).astype(np.int64)


def somas(b):
    """Por grupo: soma dos bytes e soma de byte × posição. As parcelas cabem com folga nos 53 bits exatos do float64."""
    s = np.zeros((2, 3, 1 << BITS), np.int64)
    for i in range(0, len(b), PEDACO):
        v = b[i:i + PEDACO].astype(np.float64); pos = np.arange(i, i + len(v))
        for j in range(3):
            g = grupo(pos, j); s[0, j] += np.bincount(g, v, 1 << BITS).astype(np.int64); s[1, j] += np.bincount(g, v * pos, 1 << BITS).astype(np.int64)
    return s


def aplica(b, certo):
    """Conserta b no lugar e devolve quantos bytes mudou. Levanta ValueError se a diferença for maior do que o resumo alcança."""
    d = certo - somas(b); n = 0
    while d.any():
        achou = {}
        for j in range(3):
            c = np.flatnonzero(d[0, j]); d0, d1 = d[0, j, c], d[1, j, c]; p = d1 // d0
            ok = (d1 % d0 == 0) & (p >= 0) & (p < len(b)) & (np.abs(d0) < 256); c, p, d0 = c[ok], p[ok], d0[ok]; ok = grupo(p, j) == c
            achou.update(zip(p[ok].tolist(), d0[ok].tolist()))
        achou = {p: x for p, x in achou.items() if 0 <= int(b[p]) + x < 256}
        if not achou or n > 3 << BITS: raise ValueError(f"diferença grande demais: {n} bytes consertados e ainda sobram grupos")
        p, x = np.array(list(achou)), np.array(list(achou.values())); b[p] = (b[p].astype(np.int64) + x).astype(np.uint8); n += len(p)
        for j in range(3): np.subtract.at(d[0, j], grupo(p, j), x); np.subtract.at(d[1, j], grupo(p, j), x * p)
    return n


def main():
    acao, arquivo, conserto = sys.argv[1:]
    if acao == "fazer": b = np.memmap(arquivo, np.uint8, "r"); np.savez_compressed(conserto, tamanho=len(b), somas=somas(b)); return
    c = np.load(conserto, allow_pickle=False); b = np.memmap(arquivo, np.uint8, "r+")
    if len(b) != int(c["tamanho"]): sys.exit("o tamanho não é o do arquivo certo")
    try: print("bytes consertados:", aplica(b, c["somas"]))
    except ValueError as e: sys.exit(str(e))
    b.flush()


if __name__ == "__main__": main()
