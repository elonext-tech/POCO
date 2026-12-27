package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.memory.*;
import tech.elonext.ai.storage.Schema;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class MemoryTest {
    JdbcDb db;
    AtomicLong clock = new AtomicLong(1_700_000_000_000L);
    MemoryStore store;
    FactExtractor fx = new FactExtractor();

    @BeforeEach void setUp() {
        db = JdbcDb.memory();
        assertEquals(Schema.latest(), Schema.migrate(db));
        assertEquals(0, Schema.migrate(db));    // idempotent
        store = new MemoryStore(db, clock::get);
    }

    Fact fact(String sentence) {
        FactExtractor.Extraction x = fx.extract(FactExtractor.commandContent(sentence) == null ? sentence : FactExtractor.commandContent(sentence));
        assertNotNull(x.fact, x.refusal);
        return x.fact;
    }

    @Test void extractsStructuredFactsKeepingAccents() {
        Fact f = fact("Lembre que minha cor favorita é azul-céu");
        assertEquals("usuário", f.entity); assertEquals("cor favorita", f.attribute); assertEquals("azul-céu", f.value);
        assertEquals(Layer.PREFERENCE, f.layer);
        Fact g = fact("guarde que o aniversário da Ana é 3 de maio");
        assertEquals("Ana", g.entity); assertEquals("aniversário", g.attribute); assertEquals("3 de maio", g.value);
        Fact h = fact("anota que eu não gosto de cebola");
        assertEquals("gosto: cebola", h.attribute); assertEquals("não gosta", h.value);
        assertEquals("Eu não gosto de cebola.", h.text, "as palavras do dono ficam como ele disse");
        Fact i = fact("lembre que Ana é minha mãe");
        assertEquals("mãe", i.attribute); assertEquals("Ana", i.value);
        assertEquals(1, fact("lembre que eu sou alérgico a camarão").sensitivity);
        assertNull(fx.extract("minha senha do banco é 1234").fact);
        assertNull(FactExtractor.commandContent("qual é minha cor favorita"));
    }

    @Test void versionsInsteadOfDuplicating() {
        MemoryStore.Stored a = store.remember(fact("lembre que minha cor favorita é azul"), "usuário");
        clock.addAndGet(1000);
        MemoryStore.Stored same = store.remember(fact("lembre que minha cor favorita é azul"), "usuário");
        assertFalse(same.changed);
        assertTrue(same.memory.confirmed);
        assertTrue(same.memory.confidence > a.memory.confidence);
        MemoryStore.Stored b = store.remember(fact("lembre que minha cor favorita é verde"), "usuário");
        assertEquals(a.memory.id, b.memory.id);
        assertEquals(2, b.memory.version);
        assertEquals("azul", b.previous);
        assertEquals(1, store.size());
        assertEquals("verde", store.lookup("usuário", "cores favoritas").value);   // plural-insensitive key
        assertEquals(1, store.history(a.memory.id).size());
    }

    @Test void forgottenMemoriesCannotBeRecovered() {
        long id = store.remember(fact("lembre que o código do portão é azul marinho"), "usuário").memory.id;
        store.remember(fact("lembre que o código do portão é verde limão"), "usuário");
        assertFalse(store.search("código do portão", 5).isEmpty());
        assertTrue(store.forget(id));
        assertTrue(store.search("código do portão", 5).isEmpty());
        assertTrue(store.search("azul marinho", 5).isEmpty());
        assertTrue(store.search("verde limão", 5).isEmpty());
        assertNull(store.get(id));
        assertTrue(store.history(id).isEmpty());
        assertEquals(0, db.count("SELECT COUNT(*) FROM memories WHERE value LIKE '%verde%' OR value LIKE '%azul%'"));
    }

    @Test void lexicalSearchAbstainsOnUnrelatedQueries() {
        store.remember(fact("lembre que minha cor favorita é azul"), "usuário");
        store.remember(fact("lembre que eu trabalho na Elonext"), "usuário");
        store.remember(fact("lembre que o carro está na garagem do prédio"), "usuário");
        List<MemoryStore.Hit> hits = store.search("onde está o carro?", 3);
        assertFalse(hits.isEmpty());
        assertTrue(hits.get(0).memory.text.contains("carro"));
        assertTrue(store.search("receita de bolo de chocolate", 3).isEmpty());
    }

    @Test void exportImportRoundTrip() {
        store.remember(fact("lembre que minha cor favorita é azul"), "usuário");
        store.remember(fact("lembre que eu gosto de pizza"), "usuário");
        String json = store.exportJson();
        JdbcDb other = JdbcDb.memory();
        Schema.migrate(other);
        MemoryStore copy = new MemoryStore(other, clock::get);
        assertEquals(2, copy.importJson(json));
        assertEquals("azul", copy.lookup("usuário", "cor favorita").value);
        assertThrows(IllegalArgumentException.class, () -> copy.importJson("{\"format\":\"x\"}"));
    }

    @Test void consolidationExpiresInvalidMemories() {
        long id = store.remember(fact("lembre que a reunião é na sala 3"), "usuário").memory.id;
        db.update("UPDATE memories SET valid_until = ? WHERE id = ?", clock.get() - 1, id);
        assertEquals(1, store.consolidate());
        assertNull(store.get(id));
    }

    @Test void knowledgeGraphResolvesAndKeepsHistory() {
        KnowledgeGraph g = new KnowledgeGraph(db, clock::get);
        long me = g.resolve("person", "Junho");
        long ana = g.resolve("person", "Ana Paula");
        g.alias(ana, "Aninha");
        assertEquals(ana, g.resolve("person", "aninha"));
        assertEquals(ana, g.resolve("person", "Ana Paola"));   // one edit away
        long a = g.resolve("place", "São Paulo"), b = g.resolve("place", "Curitiba");
        g.relate(me, "mora_em", a, true, "usuário", 0.9);
        clock.addAndGet(1000);
        g.relate(me, "mora_em", b, true, "usuário", 0.9);
        assertEquals(1, g.current(me).size());
        assertEquals("Curitiba", g.current(me).get(0).object);
        assertEquals(2, g.history(me).size());
        assertNotNull(g.history(me).get(0).until);
    }
}
