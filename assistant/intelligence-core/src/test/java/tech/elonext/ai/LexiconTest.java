package tech.elonext.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.learning.Lexicon;
import tech.elonext.ai.storage.Db;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.7.0, etapa 50: the owner's informal Portuguese. Built-in abbreviations, abbreviations learned from context only
 * after enough evidence, "=" teaching, "*" typo corrections, recurring typos, words with two meanings chosen by context,
 * corrections that stick, restart, the original message kept as written, and other apps that cannot teach.
 */
class LexiconTest {
    AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());
    Db db;
    Intelligence ai;

    @BeforeEach void setUp() {
        db = JdbcDb.memory();
        ai = new Intelligence(db, clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(new FakeLlm());
    }

    Response ask(String text) { clock.addAndGet(1000); return ai.handle(Request.text(text), null); }
    String norm(String s) { return ai.normalizer.normalize(s); }

    @Test void theOwnersListIsUnderstood() {
        String[][] cases = {
            {"vdd", "verdade"}, {"vc", "voce"}, {"vcs", "voces"}, {"oq", "o que"}, {"n", "nao"}, {"s", "sim"}, {"blz", "beleza"},
            {"agr", "agora"}, {"ag", "agora"}, {"tbm", "tambem"}, {"td", "tudo"}, {"qnd", "quando"}, {"msm", "mesmo"}, {"flw", "falou"},
            {"vlw", "valeu"}, {"msg", "mensagem"}, {"q", "que"}, {"qm", "quem"}, {"promt", "prompt"}, {"cmg", "comigo"}, {"dnv", "de novo"},
        };
        for (String[] c : cases) assertEquals(c[1], norm(c[0]), c[0]);
        assertEquals("por que o ceu e azul", norm("Pq o céu é azul?"));
        assertTrue(norm("fui embora pq tava cansado").contains("porque estava cansado"), norm("fui embora pq tava cansado"));
        assertEquals("o que voce sabe sobre mim", norm("oq vc sabe sobre mim"));
    }

    @Test void anUnknownAbbreviationIsLearnedFromContextOnlyWithEnoughEvidence() {
        ask("prc q vai chover hoje");
        assertTrue(ai.lexicon.unknown().stream().anyMatch(e -> e.form.equals("prc")), "visto e ainda sem significado");
        ask("parece que vai chover mesmo");
        ask("prc bom esse filme");
        ask("parece bom esse filme");
        assertEquals("prc", norm("prc"), "duas evidências não bastam");
        ask("parece que o jogo travou");
        assertEquals("parece", norm("prc"), "três evidências consolidam");
        assertTrue(ai.lexicon.active().stream().anyMatch(e -> e.form.equals("prc") && e.source.equals("dono:contexto")));
    }

    @Test void teachingCorrectionAndTypos() {
        Response r = ask("mlk = moleque");
        assertTrue(r.text.contains("Aprendido"), r.text);
        assertEquals("moleque", norm("mlk"));

        ask("vou criar um lenbrete");
        r = ask("*lembrete");
        assertTrue(r.text.contains("lenbrete"), r.text);
        assertEquals("lembrete", norm("lenbrete"));

        r = ask("vdd não é verdade");
        assertTrue(r.text.contains("Não vou mais entender assim"), r.text);
        assertEquals("vdd", norm("vdd"), "a correção desliga até o significado embutido");
        ask("vdd = verdade");
        assertEquals("verdade", norm("vdd"));
    }

    @Test void aRecurringTypoOfAFrequentWordIsLearned() {
        for (int i = 0; i < 5; i++) ask("falei do projeto hoje cedo " + i);
        ask("o projetu ficou bom");
        ask("mostra o projetu");
        assertEquals("projetu", norm("projetu"), "duas vezes ainda não");
        ask("salva o projetu");
        assertEquals("projeto", norm("projetu"));
    }

    @Test void oneWordKeepsTwoMeaningsChosenByContext() {
        ask("som também pode ser volume quando falo de celular");
        ask("som também pode ser musica quando falo de spotify");
        assertTrue(norm("aumenta o som do celular").contains("volume"), norm("aumenta o som do celular"));
        assertTrue(norm("abre um som no spotify").contains("musica"), norm("abre um som no spotify"));
        assertEquals("som", norm("som"), "sem contexto, fica como foi escrito");
        Response r = ask("bacana também pode ser legal");
        assertTrue(r.text.contains("quando vale cada um"), "dois significados exigem o contexto: " + r.text);
    }

    @Test void vocabularySurvivesRestartAndTheOriginalIsKept() {
        ask("mlk = moleque");
        ask("flw mlk");
        Intelligence again = new Intelligence(db, clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        assertEquals("moleque", again.normalizer.normalize("mlk"), "o vocabulário volta do banco");
        assertNotNull(db.first("SELECT id FROM messages WHERE role = 'user' AND text = ?", "flw mlk"), "a mensagem fica como foi escrita");
        String shared = again.lexicon.export();
        assertTrue(shared.contains("\"version\":1") && shared.contains("\"form\":\"mlk\""), shared);
        assertFalse(shared.contains("lexicon_words"), "contagens não saem");
    }

    @Test void otherAppsCannotTeachAndSecretsAreNotObserved() {
        Set<String> grants = new HashSet<>(Arrays.asList(Request.CHAT, Request.LEARNING));
        ai.handle(new Request("x", "mlk = moleque", "com.exemplo.it", "s", true, 64, grants), null);
        assertEquals("mlk", norm("mlk"), "só o dono ensina vocabulário");
        ask("minha senha é zxcv");
        assertNull(db.first("SELECT word FROM lexicon_words WHERE word = 'zxcv'"));
        assertTrue(ai.lexicon.unknown().stream().noneMatch(e -> e.form.equals("zxcv")));
    }

    @Test void doItAgainRepeatsTheLastRequest() {
        Response first = ask("quanto é 12 vezes 12");
        assertTrue(first.text.contains("144"), first.text);
        Response again = ask("faz isso dnv");
        assertTrue(again.text.contains("144"), again.text);
    }

    @Test void abbreviationsLookLikeSlangNotUnits() {
        ask("baixei um pdf de 20 mb e andei 5 km");
        assertTrue(ai.lexicon.unknown().isEmpty(), ai.lexicon.unknown().toString());
        assertEquals(Lexicon.CONSOLIDATE, 3);
    }

    @Test void schemaV8OnlyAddsTablesAndKeepsData() {
        Db old = JdbcDb.memory();
        tech.elonext.ai.storage.Schema.migrate(old);
        assertTrue(tech.elonext.ai.storage.Schema.latest() >= 9, "v9 (T47) acrescentou só task_journal; as seguintes também só acrescentam");
        old.query("SELECT form, meaning, kind, cues, evidence, state, source FROM lexicon LIMIT 1");
        old.query("SELECT word, count, last FROM lexicon_words LIMIT 1");
        old.query("SELECT concept, summary, source, source_date, acquired, evidence, confidence, related FROM acquired_knowledge LIMIT 1");
    }

    @Test void anotherAppSuggestsAndOnlyTheOwnerConfirms() {
        assertEquals("candidate", ai.lexicon.suggest("ff", "free fire", "tech.elonext.chaves"));
        assertEquals("ff", norm("ff"), "sugestão não vale antes do dono confirmar");
        assertEquals("exists", ai.lexicon.suggest("ff", "free fire", "tech.elonext.chaves"));
        assertEquals("refused", ai.lexicon.suggest("senha", "minha senha é 1234", "tech.elonext.chaves"));
        assertEquals(1, ai.lexicon.suggestions().size());
        ai.lexicon.confirm("ff", "free fire", Collections.<String>emptyList(), Lexicon.ABBREVIATION);
        assertEquals("free fire", norm("ff"));
        assertTrue(ai.lexicon.export().contains("free fire"));
    }

    @Test void aCorrectWordTakenForATypoIsUndoneAtStart() {
        db.insert("INSERT INTO lexicon(form, meaning, kind, cues, evidence, state, source, created, updated) VALUES(?,?,?,?,?,?,?,?,?)", "menor", "menos", "erro_de_digitacao", "", 3, "active", "dono:contexto", 1L, 1L);
        db.insert("INSERT INTO lexicon(form, meaning, kind, cues, evidence, state, source, created, updated) VALUES(?,?,?,?,?,?,?,?,?)", "projetu", "projeto", "erro_de_digitacao", "", 3, "active", "dono:contexto", 1L, 1L);
        Intelligence again = new Intelligence(db, clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        assertEquals("menor projeto", again.normalizer.normalize("menor projetu"));
    }
}
