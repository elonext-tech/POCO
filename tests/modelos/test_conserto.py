"""O conserto devolve o arquivo certo byte a byte e recusa o que não alcança."""
import os, sys, unittest
import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../tools/release/modelos"))
import conserto


class Conserto(unittest.TestCase):
    def setUp(self): self.r = np.random.default_rng(7); self.certo = self.r.integers(0, 256, 3_000_000, dtype=np.uint8); self.somas = conserto.somas(self.certo)

    def troca(self, n):
        b = self.certo.copy(); p = self.r.choice(len(b), n, replace=False); b[p] = (b[p].astype(int) + self.r.integers(1, 256, n)) % 256; return b

    def test_igual_nao_muda(self): b = self.certo.copy(); self.assertEqual(0, conserto.aplica(b, self.somas))

    def test_milhares_de_bytes_voltam_ao_certo(self):
        for n in (1, 5_000, 60_000):
            b = self.troca(n); conserto.aplica(b, self.somas); self.assertTrue(np.array_equal(b, self.certo), n)

    def test_arquivo_de_outro_modelo_e_recusado(self):
        with self.assertRaises(ValueError): conserto.aplica(self.troca(1_000_000), self.somas)


if __name__ == "__main__": unittest.main()
