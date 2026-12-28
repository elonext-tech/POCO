package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.knowledge.KnowledgeBase.Evidence;
import tech.elonext.ai.knowledge.packs.*;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** The knowledge that ships inside the app: coverage of the domains, and which question finds which topic. */
class EssentialKnowledgeTest {
    @TempDir File dir;

    private KnowledgePacks packs() throws IOException {
        KnowledgePacks p = new KnowledgePacks();
        JdbcDb db = JdbcDb.memory();
        EssentialPack.build(db, dir);
        p.add(db);
        return p;
    }

    @Test void everyDomainOfTheMandateHasTopics() throws Exception {
        Map<String, String> d = packs().list().get(0).domains();
        for (String id : ("matematica fisica quimica biologia medicina anatomia fisiologia farmacologia psicologia neurociencia astronomia geologia geografia historia filosofia sociologia "
                + "antropologia literatura gramatica idiomas economia administracao contabilidade financas direito legislacao-brasileira ciencias-politicas relacoes-internacionais imigracao "
                + "servicos-publicos agricultura meio-ambiente engenharia-civil engenharia-eletrica engenharia-mecanica eletronica robotica telecomunicacoes informatica programacao "
                + "inteligencia-artificial banco-de-dados redes seguranca-digital desenvolvimento-android desenvolvimento-web design arte musica educacao culinaria esportes jogos "
                + "organizacao-pessoal comunicacao empreendedorismo conhecimentos-profissionais manuais-tecnicos problemas-cotidianos").split(" "))
            assertTrue(d.containsKey(id), id);
    }

    /** Questions the file lists as outside the collection, or in a wider topic, that got a topic of their own on 2026-12-22 (the fixture is not edited). */
    private static final Map<String, String> NOW = new HashMap<>();
    static {
        for (String[] n : new String[][] {{"quando foi a guerra do Paraguai?", "Guerra do Paraguai"}, {"quem inventou o telefone?", "Invenção do telefone"}, {"quem inventou a lâmpada?", "Invenção da lâmpada"},
            {"quando nasceu Santos Dumont?", "Santos Dumont"}, {"qual o maior animal do mundo?", "Maior animal do mundo"}, {"qual o maior planeta do sistema solar?", "Júpiter, o maior planeta"}}) NOW.put(n[0], n[1]);
    }

    @Test void questionsFindTheirTopic() throws Exception {
        KnowledgePacks p = packs();
        for (String split : new String[] {"dev", "val"}) {
            int n = 0, ok = 0, neg = 0, clean = 0;
            List<String> wrong = new ArrayList<>();
            for (String l : Files.readAllLines(Bench.fixtures().resolve("essencial-perguntas.tsv"), StandardCharsets.UTF_8)) {
                if (l.startsWith("#") || l.trim().isEmpty()) continue;
                String[] c = l.split("\t");
                if (!c[2].equals(split)) continue;
                c[1] = NOW.getOrDefault(c[0], c[1]);
                List<Evidence> e = p.topics(new tech.elonext.ai.language.Normalizer().normalize(c[0]), 3);
                boolean direct = !e.isEmpty() && e.get(0).direct;
                if (c[1].equals("-")) { neg++; if (!direct) clean++; else wrong.add(c[0] + " → " + e.get(0).title); }
                else { n++; if (direct && e.get(0).title.equals(c[1])) ok++; else wrong.add(c[0] + " → " + (e.isEmpty() ? "nada" : e.get(0).title + (direct ? "" : " (só relacionado)"))); }
            }
            System.out.println("essencial " + split + ": " + ok + "/" + n + " no tema, " + clean + "/" + neg + " fora do acervo sem resposta indevida " + wrong);
            assertTrue(ok >= n * 0.85, split + " " + wrong);
            assertTrue(clean >= neg - 1, split + " " + wrong);
        }
    }

    @Test void installBuildsOnceAndReplacesAnOlderText() throws Exception {
        File old = new File(dir, "essencial-antigo.db");
        Files.write(old.toPath(), new byte[] {1});
        KnowledgePacks p = new KnowledgePacks();
        EssentialPack.install(dir, f -> new JdbcDb("jdbc:sqlite:" + f.getPath()), p);
        assertEquals(1, p.list().size());
        assertFalse(old.exists());
        long built = p.list().get(0).articles;
        assertTrue(built >= 200, "" + built);
        EssentialPack.install(dir, f -> new JdbcDb("jdbc:sqlite:" + f.getPath()), p);
        assertEquals(1, p.list().size());
        assertEquals(built, p.list().get(0).articles);
    }

    @Test void ownTextPackAddsANewDomainWithoutCodeChanges() throws Exception {
        File f = new File(dir, "apicultura.txt");
        Files.write(f.toPath(), ("@titulo: Apicultura\n# apicultura | Apicultura\n## Colheita do mel\n? quando colher mel; hora de tirar o mel\n"
            + "O mel deve ser colhido quando a maior parte dos alvéolos está fechada com cera, sinal de que a umidade já está baixa.\n").getBytes(StandardCharsets.UTF_8));
        JdbcDb db = JdbcDb.memory();
        Map<String, String> meta = new HashMap<>();
        meta.put("id", "apicultura"); meta.put("title", "Apicultura"); meta.put("source", "teste"); meta.put("license", "CC0"); meta.put("snapshot", "2026-12-22"); meta.put("language", "pt");
        assertTrue(PackBuilder.build(db, Collections.singletonList(f), meta, null, () -> false));
        KnowledgePacks p = packs();
        p.add(db);
        Evidence e = p.topics("quando devo colher o mel?", 1).get(0);
        assertEquals("Colheita do mel", e.title);
        assertEquals("apicultura", e.domain);
        assertTrue(PackBuilder.repairIndex(db, null, () -> false));
        assertEquals("Colheita do mel", p.topics("hora de tirar o mel", 1).get(0).title, "o reparo mantém as outras perguntas no índice");
    }

    @Test void brokenTextPackSaysWhere() {
        IOException x = assertThrows(IOException.class, () -> TextPack.parse("# a | A\n## Tema\ncurto\n"));
        assertTrue(x.getMessage().contains("linha"), x.getMessage());
        assertThrows(IOException.class, () -> TextPack.parse("só texto"));
    }
}
