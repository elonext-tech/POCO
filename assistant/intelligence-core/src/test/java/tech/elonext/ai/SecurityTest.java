package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.security.AuditLog;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** §15: tamper-evident audit trail and authorized erasure of personal data. */
class SecurityTest {
    final AtomicLong clock = new AtomicLong(1_750_000_000_000L);
    final JdbcDb db = JdbcDb.memory();
    final Intelligence ai = new Intelligence(db, clock::get, () -> ZoneId.of("America/Sao_Paulo"));

    String ask(String t) { clock.addAndGet(1000); return ai.handle(Request.text(t), null).text; }

    @Test void auditChainDetectsEditedAndRemovedEvents() {
        for (int i = 0; i < 5; i++) ai.audit.record("tool", "app", "evento " + i);
        AuditLog.Verification ok = ai.audit.verify();
        assertTrue(ok.intact(), ok.toString());
        assertTrue(ok.checked >= 5);
        long mid = db.count("SELECT id FROM audit_events WHERE detail = 'evento 2'");
        db.exec("UPDATE audit_events SET detail = 'nada aconteceu' WHERE id = ?", mid);
        assertEquals(mid, ai.audit.verify().brokenAt, "an edited event breaks its own hash");
        db.exec("UPDATE audit_events SET detail = 'evento 2' WHERE id = ?", mid);
        assertTrue(ai.audit.verify().intact());
        db.exec("DELETE FROM audit_events WHERE id = ?", mid);
        assertEquals(mid + 1, ai.audit.verify().brokenAt, "a removed event breaks the next link");
    }

    @Test void auditPruningKeepsTheChainVerifiable() {
        for (int i = 0; i < 5; i++) ai.audit.record("tool", "app", "evento " + i);
        db.exec("DELETE FROM audit_events WHERE id IN (SELECT id FROM audit_events ORDER BY id LIMIT 2)");
        assertTrue(ai.audit.verify().intact(), "dropping the oldest events is the normal bound, not tampering");
    }

    @Test void eraseRemovesPersonalDataButKeepsTheAuditOfIt() throws Exception {
        ask("lembre que minha cor favorita é azul");
        assertTrue(ask("qual é minha cor favorita?").contains("azul"));
        ai.knowledge.importDocument("nota.txt", "O código do portão é combinado com a vizinha.".getBytes(StandardCharsets.UTF_8), "teste", "casa", "própria");
        assertEquals(1, ai.knowledge.count());
        long before = db.count("SELECT COUNT(*) FROM messages") + ai.memory.size();
        long words = db.count("SELECT COUNT(*) FROM lexicon_words");
        assertTrue(before > 0);

        int rows = ai.eraseAllPersonalData("dono");
        assertTrue(rows > 0);
        assertEquals(0, ai.memory.size());
        assertEquals(0, ai.knowledge.count());
        // T47: o vocabulário do dono (formas e contagem das palavras) e o diário de tarefas também são dados pessoais.
        System.out.println("lexicon_words antes de apagar: " + words);
        for (String t : new String[] {"messages", "memories", "memory_history", "memory_fts", "documents", "document_chunks", "chunk_fts", "embeddings", "lexicon", "lexicon_words", "task_journal"})
            assertEquals(0, db.count("SELECT COUNT(*) FROM " + t), t);
        assertFalse(ask("qual é minha cor favorita?").contains("azul"), "nothing answers from erased data");
        assertTrue(String.join("\n", ai.audit.recent(5)).contains("dados pessoais apagados"));
        assertTrue(ai.audit.verify().intact());
        assertEquals(1, db.count("PRAGMA secure_delete"), "deleted text is overwritten in the file");
    }
}
