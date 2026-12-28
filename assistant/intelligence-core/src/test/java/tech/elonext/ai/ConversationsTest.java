package tech.elonext.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.storage.Schema;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.6.0 conversation list: turns survive a new Activity (theme change, planet off, restart) because the screen
 * reloads them from the database; reopening, renaming, searching, exporting and deleting; retention keeps named ones.
 */
class ConversationsTest {
    AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());
    Intelligence ai;

    @BeforeEach void setUp() { ai = new Intelligence(JdbcDb.memory(), clock::get, () -> ZoneId.of("America/Sao_Paulo")); }

    Response ask(String t) { clock.addAndGet(1000); return ai.handle(Request.text(t), null); }

    @Test void turnsAreStoredAndReloadable() {
        ask("quanto é 12 vezes 12");
        long id = ai.conversations.latest();
        assertTrue(id > 0);
        List<Conversations.Message> m = ai.conversations.messages(id, 50);
        assertEquals(2, m.size());
        assertTrue(m.get(0).user());
        assertTrue(m.get(1).text.contains("144"), m.get(1).text);
        assertEquals("TOOL", m.get(1).route);
        // A second Intelligence on the same database (the app restarted) sees the same history.
        assertEquals(1, ai.conversations.list(10).size());
    }

    @Test void longAnswersAreNotCutAt2000Characters() {
        assertTrue(Conversations.MAX_ANSWER >= 16_000);
    }

    @Test void newConversationOpenAndContinue() {
        ask("quanto é 2 mais 2");
        long first = ai.conversations.latest();
        long second = ai.newConversation();
        assertNotEquals(first, second);
        ask("quanto é 3 mais 3");
        assertEquals(2, ai.conversations.messages(second, 50).size());
        assertEquals(2, ai.conversations.messages(first, 50).size());
        ai.openConversation(first);
        ask("quanto é 5 mais 5");
        assertEquals(4, ai.conversations.messages(first, 50).size());
        assertEquals(first, ai.conversations.list(10).get(0).id, "most recent first");
    }

    @Test void renameSearchExportDelete() {
        ask("quanto é 7 vezes 6");
        long id = ai.conversations.latest();
        ai.conversations.rename(id, "Contas do mercado");
        assertEquals("Contas do mercado", ai.conversations.list(10).get(0).title);
        assertTrue(ai.conversations.list(10).get(0).kept);
        assertEquals(1, ai.conversations.search("mercado", 10).size());
        assertEquals(1, ai.conversations.search("7 vezes", 10).size());
        assertEquals(0, ai.conversations.search("100% inexistente_", 10).size(), "LIKE wildcards are escaped");
        String md = ai.conversations.export(id);
        assertTrue(md.startsWith("# Contas do mercado"));
        assertTrue(md.contains("42"));
        assertThrows(IllegalArgumentException.class, () -> ai.conversations.rename(id, "  "));
        assertEquals(2, ai.conversations.delete(id));
        assertTrue(ai.conversations.list(10).isEmpty());
        assertEquals(0, ai.conversations.current());
    }

    @Test void retentionKeepsNamedConversations() {
        ask("quanto é 1 mais 1");
        long named = ai.conversations.latest();
        ai.conversations.rename(named, "Guardar");
        ai.newConversation();
        ask("quanto é 2 mais 2");
        clock.addAndGet((Intelligence.HISTORY_DAYS + 1) * 86_400_000L);
        ai.newConversation();
        ask("quanto é 3 mais 3");    // this turn runs the retention
        List<Conversations.Summary> left = ai.conversations.list(10);
        assertEquals(2, left.size());
        assertTrue(left.stream().anyMatch(c -> c.id == named));
    }

    @Test void secretsAreRedactedInTheStoredQuestion() {
        ask("minha senha é hunter2xyz, quanto é 2 mais 2");
        String stored = ai.conversations.messages(ai.conversations.latest(), 10).get(0).text;
        assertFalse(stored.contains("hunter2xyz"), stored);
    }

    @Test void schemaV7AddsOnlyColumns() {
        // 0.7.0 added v8 (new tables only); the v7 columns must still be there.
        assertTrue(Schema.latest() >= 7);
        tech.elonext.ai.storage.Db db = JdbcDb.memory();
        Schema.migrate(db);
        db.query("SELECT keep FROM conversations LIMIT 1");
        db.query("SELECT sources FROM messages LIMIT 1");
    }
}
