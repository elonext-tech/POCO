"""Tira quatro gravações de ruído real do DEMAND (CC-BY-4.0): a e b para ajuste, c e d para final.

Uso: extract_noise.py <pasta com os parquet> <saída>. Precisa de pyarrow. Esta cópia do DEMAND não diz o nome do ambiente.
"""
import pathlib
import sys

import pyarrow.parquet as pq

PICK = {"a": ("00000", 0), "b": ("00006", 4), "c": ("00011", 3), "d": ("00017", 4)}

for name, (part, wanted) in PICK.items():
    position = 0
    for batch in pq.ParquetFile(pathlib.Path(sys.argv[1]) / f"{part}.parquet").iter_batches(batch_size=4):
        rows = batch.to_pylist()
        if position <= wanted < position + len(rows):
            pathlib.Path(sys.argv[2], f"ruido-{name}.wav").write_bytes(rows[wanted - position]["audio"]["bytes"])
            break
        position += len(rows)
