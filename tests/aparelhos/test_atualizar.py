import os, sqlite3, sys, unittest
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "tools", "homologation", "emulador"))
import atualizar as A


class Atualizar(unittest.TestCase):
    def banco(self):
        b = sqlite3.connect(":memory:"); self.addCleanup(b.close)
        b.executescript("""CREATE TABLE memories(entity, attribute, value, updated); INSERT INTO memories VALUES('usuário','cor favorita','azul',1);
            CREATE TABLE notes(list, text); INSERT INTO notes VALUES('anotações','comprar pao e cafe');
            CREATE TABLE tasks(title, status); INSERT INTO tasks VALUES('revisar o contrato','pending');
            CREATE TABLE messages(id INTEGER PRIMARY KEY, conversation, role, text); INSERT INTO messages VALUES(1,1,'user','oi'),(2,1,'user','oi');
            CREATE TABLE settings(key, value); INSERT INTO settings VALUES('personality','{"ownerTreatment":"Bruno"}');""")
        return b

    def test_igual_ou_com_linha_nova_nao_perde(self):
        b = self.banco(); antes = A.conteudo(b); self.assertEqual([["nome da pessoa", "Bruno"]], antes["ajustes"])
        b.execute("INSERT INTO messages VALUES(3,1,'user','nova')"); b.execute("UPDATE memories SET updated=9")
        self.assertEqual([], A.perdas(antes, A.conteudo(b)))

    def test_cada_perda_aparece(self):
        for sql in ("UPDATE memories SET value='verde'", "DELETE FROM notes", "UPDATE tasks SET status='done'", "DELETE FROM messages WHERE id=2", "DELETE FROM settings"):
            b = self.banco(); antes = A.conteudo(b); b.execute(sql); self.assertEqual(1, len(A.perdas(antes, A.conteudo(b))), sql)

    def test_banco_sem_tabelas_e_vazio(self):
        b = sqlite3.connect(":memory:"); self.addCleanup(b.close); self.assertFalse(any(A.conteudo(b).values()))

    def test_preferencias(self):
        x = "<?xml version='1.0' ?><map><boolean name=\"setup_done\" value=\"true\" /><string name=\"voice_wake\">ELONEXT, trovador</string><int name=\"x\" value=\"1\" /></map>"
        self.assertEqual([["setup_done", "true"], ["voice_wake", "elonext"], ["voice_wake", "trovador"]], A.preferencias(x)); self.assertEqual([], A.preferencias("cat: No such file"))


if __name__ == "__main__": unittest.main()
