package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.memory.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** Temporal recall, value history, episodes, consolidation and confirmed bulk forgetting (§07). */
class TemporalMemoryTest {
    static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    static final ZonedDateTime NOW = ZonedDateTime.of(2026, 12, 20, 14, 0, 0, 0, SP);   // Sunday
    AtomicLong clock = new AtomicLong(NOW.toInstant().toEpochMilli());

    static long at(int month, int day, int hour) { return ZonedDateTime.of(2026, month, day, hour, 0, 0, 0, SP).toInstant().toEpochMilli(); }

    static String range(String text) {
        TimeWindow w = TimeWindow.parse(text, NOW);
        if (w == null) return null;
        return Instant.ofEpochMilli(w.from).atZone(SP).toLocalDateTime() + " → " + Instant.ofEpochMilli(w.to).atZone(SP).toLocalDateTime() + " (" + w.label + ")";
    }

    @Test void pastPeriodsInPortuguese() {
        assertEquals("2026-12-19T00:00 → 2026-12-20T00:00 (ontem)", range("o que eu disse ontem?"));
        assertEquals("2026-12-18T00:00 → 2026-12-19T00:00 (anteontem)", range("e anteontem"));
        assertEquals("2026-12-07T00:00 → 2026-12-14T00:00 (na semana passada)", range("o que conversamos na semana passada"));
        assertEquals("2026-11-01T00:00 → 2026-12-01T00:00 (no mês passado)", range("no mês passado"));
        assertEquals("2026-03-01T00:00 → 2026-04-01T00:00 (em março)", range("qual era meu endereço em março"));
        assertEquals("2026-17-01".length() > 0 ? "2025-12-01T00:00 → 2026-01-01T00:00 (em dezembro de 2025)" : "", range("em dezembro de 2025"));
        assertEquals("2026-12-17T00:00 → 2026-12-18T00:00 (há 3 dias)", range("há três dias"));
        assertEquals("2026-12-18T00:00 → 2026-12-19T00:00 (na sexta)", range("o que eu falei na sexta-feira?"));
        assertEquals("2026-12-19T06:00 → 2026-12-19T12:00 (ontem de manhã)", range("ontem de manhã"));
        assertTrue(range("nos últimos 2 dias").startsWith("2026-12-19T00:00 → 2026-12-20T14:00"));
        assertNull(range("qual é a capital da França?"));
    }

    @Test void valueAtFollowsTheVersionHistory() {
        JdbcDb db = JdbcDb.memory();
        tech.elonext.ai.storage.Schema.migrate(db);
        MemoryStore m = new MemoryStore(db, clock::get);
        clock.set(at(2, 1, 10));
        m.remember(new Fact(Layer.SEMANTIC, "usuário", "endereço", "Rua A, 10", "Meu endereço é Rua A, 10", 0, 0.9), "teste");
        clock.set(at(6, 1, 10));
        m.remember(new Fact(Layer.SEMANTIC, "usuário", "endereço", "Rua B, 20", "Meu endereço é Rua B, 20", 0, 0.9), "teste");
        assertEquals("Rua A, 10", m.valueAt("usuário", "endereço", at(3, 15, 0)));
        assertEquals("Rua B, 20", m.valueAt("usuário", "endereço", at(7, 1, 0)));
        assertNull(m.valueAt("usuário", "endereço", at(1, 1, 0)), "antes de existir");
        assertEquals(1, m.during(at(6, 1, 0), at(6, 2, 0), 10).size(), "a mudança de junho aparece em junho");
        assertEquals(1, m.during(at(2, 1, 0), at(2, 2, 0), 10).size(), "e a criação em fevereiro");
        assertEquals(0, m.during(at(4, 1, 0), at(5, 1, 0), 10).size());
    }

    @Test void consolidationMergesRepeatedNotesAndKeepsTheOther() {
        JdbcDb db = JdbcDb.memory();
        tech.elonext.ai.storage.Schema.migrate(db);
        MemoryStore m = new MemoryStore(db, clock::get);
        m.remember(new Fact(Layer.SEMANTIC, null, null, "gosto de café sem açúcar pela manhã", "gosto de café sem açúcar pela manhã", 0, 0.7), "t");
        m.remember(new Fact(Layer.SEMANTIC, null, null, "pela manhã gosto de café sem açúcar", "pela manhã gosto de café sem açúcar", 0, 0.7), "t");
        m.remember(new Fact(Layer.SEMANTIC, null, null, "tenho reunião toda segunda às 9h", "tenho reunião toda segunda às 9h", 0, 0.7), "t");
        assertEquals(3, m.size());
        assertEquals(1, m.consolidate());
        assertEquals(2, m.size());
        Memory kept = m.list(null, 10).stream().filter(x -> x.text.contains("café")).findFirst().get();
        assertTrue(kept.confidence > 0.7 && kept.confirmed);
        assertFalse(m.history(kept.id).isEmpty(), "a outra redação fica no histórico");
    }

    Intelligence ai;
    Response ask(String text) { clock.addAndGet(4000); return ai.handle(Request.text(text), null); }

    @Test void temporalRecallAndEpisodesThroughTheOrchestrator() {
        ai = new Intelligence(JdbcDb.memory(), clock::get, () -> SP);
        clock.set(at(12, 19, 9));
        ask("Lembre que meu dentista se chama Carlos");
        ask("Quanto é 12 vezes 7?");
        ask("Preciso comprar ração para o cachorro amanhã cedo.");
        clock.set(at(12, 20, 14));
        Response r = ask("O que eu te disse ontem?");
        assertEquals(Response.Route.MEMORY, r.route, r.text);
        assertTrue(r.text.startsWith("Ontem:"), r.text);
        assertTrue(r.text.contains("dentista") && r.text.contains("Carlos"), r.text);
        assertTrue(r.text.contains("Em 19/12/2026, você falou sobre:"), "episódio do dia: " + r.text);
        Response none = ask("O que conversamos na semana passada?");
        assertTrue(none.text.startsWith("Não tenho nada registrado na semana passada"), none.text);
    }

    @Test void oldValuesAndConfirmedBulkForgetting() {
        ai = new Intelligence(JdbcDb.memory(), clock::get, () -> SP);
        clock.set(at(3, 10, 10));
        ask("Lembre que meu endereço é Rua das Flores, 100");
        clock.set(at(8, 10, 10));
        ask("Lembre que meu endereço é Avenida Brasil, 2000");
        clock.set(at(12, 20, 14));
        Response was = ask("Qual era o meu endereço em abril?");
        assertTrue(was.text.contains("Rua das Flores, 100") && was.text.contains("Avenida Brasil, 2000"), was.text);
        ask("Lembre que a Ana gosta de chocolate");
        ask("Lembre que o aniversário da Ana é 3 de maio");
        Response preview = ask("Esqueça tudo sobre Ana");
        assertEquals(Response.Route.CLARIFY, preview.route);
        assertTrue(preview.text.startsWith("Encontrei 2 memórias sobre \"ana\""), preview.text);
        Response cancelled = ask("não, deixa");
        assertNotEquals("Pronto, esqueci 2 memórias.", cancelled.text);
        assertEquals(2, ai.memory.about("Ana").size(), "sem confirmação nada é apagado");
        ask("Esqueça tudo sobre Ana");
        Response done = ask("confirmo");
        assertEquals("Pronto, esqueci 2 memórias.", done.text);
        assertTrue(ai.memory.about("Ana").isEmpty());
        assertNotNull(ai.memory.lookup("usuário", "endereço"), "o resto fica");
    }

    @Test void historyIsOnlyTheOwnersAndIsErasedWithTheConversation() {
        JdbcDb db = JdbcDb.memory();
        ai = new Intelligence(db, clock::get, () -> SP);
        ask("Quanto é 2 mais 2?");
        ai.handle(new Request("x", "Quanto é 3 mais 3?", "com.exemplo.app", "s1", true, 64), null);
        assertEquals(2, db.count("SELECT COUNT(*) FROM messages"), "só a pergunta e a resposta do dono");
        ai.clearConversation();
        assertEquals(0, db.count("SELECT COUNT(*) FROM messages"));
        assertEquals(0, db.count("SELECT COUNT(*) FROM conversations WHERE client = 'app'"));
    }
}
