package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.memory.Backup;
import tech.elonext.ai.security.SealedBox;
import tech.elonext.ai.util.Json;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Everything the owner taught must survive a new phone through one encrypted file. Fictitious data, JVM, not the device. */
class BackupTest {
    private static final long DAY = 86_400_000L;
    private long now = 1_700_000_000_000L;
    private Intelligence open(JdbcDb db) { return new Intelligence(db, () -> now, () -> ZoneId.of("America/Sao_Paulo")); }
    private static String ask(Intelligence ai, String q) { return ai.handle(Request.text(q), null).text; }

    private Intelligence taught() {
        Intelligence ai = open(JdbcDb.memory());
        ask(ai, "Lembre que meu time favorito é o Bahia.");
        ask(ai, "aprenda que bnhj significa banheiro");
        ask(ai, "me lembra de regar a planta amanhã às 15h");
        ai.db.insert("INSERT INTO acquired_knowledge(concept, terms, summary, source, source_kind, source_date, acquired, checked, confidence) VALUES (?,?,?,?,?,?,?,?,?)",
            "Zorblax", "zorblax planeta", "Zorblax é um planeta fictício.", "Wikipédia › Zorblax", "pack", "2026-05", now, now, 0.9);
        long eu = ai.graph.resolve("pessoa", "usuário"), ana = ai.graph.resolve("pessoa", "Ana Fictícia");
        ai.graph.relate(eu, "irmã", ana, false, "usuário:app", 0.9);
        return ai;
    }

    @Test void everythingTaughtSurvivesANewPhoneThroughAnEncryptedFile() throws Exception {
        Intelligence a = taught();
        byte[] file = SealedBox.seal(new Backup(a).exportJson().getBytes(StandardCharsets.UTF_8), "senha-ficticia".toCharArray());
        String raw = new String(file, StandardCharsets.ISO_8859_1);
        for (String secret : new String[] {"Bahia", "banheiro", "planta", "Zorblax"}) assertFalse(raw.contains(secret), secret);

        long taughtAt = now;
        now += DAY / 4;
        JdbcDb other = JdbcDb.memory();
        Intelligence b = open(other);
        Backup.Result r = new Backup(b).restore(new String(SealedBox.open(file, "senha-ficticia".toCharArray()), StandardCharsets.UTF_8));
        assertEquals(0, r.kept);
        for (Intelligence x : new Intelligence[] {b, open(other)}) {   // right away, and after closing and opening
            assertTrue(ask(x, "Qual é meu time favorito?").contains("Bahia"));
            assertTrue(ask(x, "o que significa bnhj?").contains("banheiro"));
            assertTrue(ask(x, "quais são meus lembretes?").contains("planta"));
            assertNotNull(x.acquired.lookup("o que é zorblax"));
            assertEquals(1, x.graph.allCurrent(10).size());
        }
        assertEquals(taughtAt, b.memory.list(null, 10).get(0).created, "the date of the fact is kept");
    }

    @Test void restoringTwiceAddsNothing() {
        Intelligence a = taught();
        String json = new Backup(a).exportJson();
        Intelligence b = open(JdbcDb.memory());
        assertTrue(new Backup(b).restore(json).added > 0);
        String once = new Backup(b).exportJson();
        assertEquals(0, new Backup(b).restore(json).added);
        assertEquals(once, new Backup(b).exportJson());
    }

    @Test void whatThePhoneKnowsNowIsNeverReplacedByAnOldCopy() {
        Intelligence a = taught();
        String old = new Backup(a).exportJson();
        now += DAY;
        ask(a, "Lembre que meu time favorito é o Vitória.");
        Backup.Result r = new Backup(a).restore(old);
        assertEquals(1, r.kept);
        assertTrue(ask(a, "Qual é meu time favorito?").contains("Vitória"));
    }

    @Test void copiesOfOlderVersionsStillOpen() {
        Intelligence a = taught(), b = open(JdbcDb.memory());
        assertEquals(1, new Backup(b).restore(a.memory.exportJson()).added);
        assertTrue(ask(b, "Qual é meu time favorito?").contains("Bahia"));
    }

    @Test void aCopyCarriesNoAccessAndCannotGrantAny() {
        Intelligence a = taught();
        a.db.insert("INSERT INTO client_registry(package, cert_sha256, capabilities, state, created) VALUES (?,?,?,?,?)", "app.ficticio", "ab", "{}", "APPROVED", now);
        String json = new Backup(a).exportJson();
        assertFalse(json.contains("app.ficticio"));
        Map<String, Object> root = new LinkedHashMap<>(Json.object(json));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("package", "app.ficticio"); row.put("cert_sha256", "ab"); row.put("capabilities", "{}"); row.put("state", "APPROVED"); row.put("created", 1);
        root.put("client_registry", Collections.singletonList(row));
        Map<String, Object> skill = new LinkedHashMap<>();
        skill.put("kind", "vocabulary"); skill.put("key", "o que"); skill.put("payload", "verdade"); skill.put("status", "active"); skill.put("source", "x"); skill.put("created", 1); skill.put("confidence", 1.0);
        root.put("learned_skills", Arrays.asList(skill, "lixo", Collections.singletonMap("kind", "permissao")));
        Intelligence b = open(JdbcDb.memory());
        new Backup(b).restore(Json.write(root));
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM client_registry"));
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM learned_skills"));
        assertThrows(IllegalArgumentException.class, () -> new Backup(b).restore("{\"format\":\"x\"}"));
    }

    @Test void anOldCopyDoesNotRingRemindersWhoseTimePassed() {
        String json = new Backup(taught()).exportJson();
        now += 90 * DAY;
        Intelligence b = open(JdbcDb.memory());
        new Backup(b).restore(json);
        assertTrue(b.reminders.pending().isEmpty());
    }

    @Test void erasingEverythingLeavesNoPersonalTableAndNoTaughtWordInUse() {
        Intelligence a = taught();
        a.eraseAllPersonalData("dono");
        List<String> stay = Arrays.asList("model_registry", "plugin_registry", "client_registry", "audit_events", "settings", "android_metadata");
        for (tech.elonext.ai.storage.Db.Row t : a.db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '%\\_fts\\_%' ESCAPE '\\' AND name NOT LIKE 'sqlite%'"))
            if (!stay.contains(t.str("name"))) assertEquals(0, a.db.count("SELECT COUNT(*) FROM " + t.str("name")), t.str("name"));
        assertFalse(ask(a, "o que significa bnhj?").contains("banheiro"));
        assertFalse(ask(a, "Qual é meu time favorito?").contains("Bahia"));
    }
}
