import os, sys, unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "tools", "release"))
from versao import codigo, novidades, proxima, usados


class Versao(unittest.TestCase):
    def test_usa_a_escrita_quando_ainda_nao_saiu(s): s.assertEqual(proxima([0, 18, 2], [1801, 1400]), [0, 18, 2]); s.assertEqual(proxima([0, 18, 2], []), [0, 18, 2])
    def test_sobe_sozinha_e_sempre_para_um_numero_maior(s):
        s.assertEqual(proxima([0, 18, 2], [1802]), [0, 18, 3]); s.assertEqual(proxima([0, 18, 2], [1805, 1802]), [0, 18, 6]); s.assertEqual(proxima([0, 18, 99], [1899]), [0, 19, 0]); s.assertEqual(proxima([0, 99, 99], [9999]), [1, 0, 0])
        for v, p in (([0, 18, 2], 1899), ([0, 1, 0], 25301)): s.assertGreater(codigo(proxima(v, [p])), p)
    def test_cada_pacote_tem_a_sua_numeracao(s):
        c = {"items": [{"package": "a", "version_code": 5}, {"package": "b", "version_code": 7}]}
        s.assertEqual(usados(c, "a"), [5]); s.assertEqual(usados(c, "z"), []); c["last_codes"] = {"a": 9}; s.assertEqual(usados(c, "a"), [9]); s.assertEqual(usados(c, "b"), [7])
    def test_novidades_so_da_versao_atual_e_sem_termo_tecnico(s): s.assertEqual(novidades("# H\n\n## Aplicativo X 2\n\n- Um (`a/b.md`).\n- Dois `cmd`.\n- Três.\n\n## Aplicativo X 1\n\n- Velho.\n"), "- Um.\n- Três.")

    def test_novidades_do_teste_nao_saem_no_oficial(s):
        t = "## Aplicativo X 2\n\n- Um.\n- O ELONEXT TESTE precisa ser desinstalado.\n"; s.assertEqual(novidades(t), "- Um."); s.assertIn("TESTE", novidades(t, True))


if __name__ == "__main__": unittest.main()
