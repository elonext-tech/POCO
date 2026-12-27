package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.AcquiredKnowledge;
import tech.elonext.ai.knowledge.OnlineSource;
import tech.elonext.ai.storage.Db;
import java.io.IOException;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.7.0, etapas 52 e 53: a question never taught is answered from the offline encyclopedia without opening the
 * library, the passage (not the model's text) is kept with source and dates, and comes back in airplane mode; the
 * optional online lookup is off by default, owner-only, sends only the question's words and is checked for relevance.
 */
class AutonomousKnowledgeTest {
    AtomicLong clock = new AtomicLong(1_798_000_000_000L);

    Intelligence ai(Db db, boolean withPack) throws Exception {
        Intelligence ai = new Intelligence(db, clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm();
        llm.installed = false;
        ai.setLlmProvider(llm);
        if (withPack) ai.packs.add(WikipediaQueriesTest.pack());
        return ai;
    }

    Response ask(Intelligence ai, String q) { clock.addAndGet(1000); return ai.handle(Request.text(q), null); }

    @Test void anInformalNewQuestionIsLearnedFromTheEncyclopediaAndAnsweredOffline() throws Exception {
        Db db = JdbcDb.memory();
        Intelligence ai = ai(db, true);
        Response r = ask(ai, "Pq o céu é azul?");
        assertEquals(Response.Route.KNOWLEDGE, r.route, r.text);
        assertTrue(r.sources.stream().anyMatch(s -> s.contains("Dispersão de Rayleigh")), r.sources.toString());
        assertEquals(1, ai.acquired.count());
        AcquiredKnowledge.Entry e = ai.acquired.list(5).get(0);
        assertEquals("Dispersão de Rayleigh", e.concept);
        assertEquals("2026-05-01", e.sourceDate);
        assertTrue(e.summary.length() <= AcquiredKnowledge.MAX_SUMMARY && e.evidence.length() <= AcquiredKnowledge.MAX_EVIDENCE, "não guarda o artigo inteiro");
        assertTrue(e.acquired > 0 && e.confidence > 0.5);

        ask(ai, "por que o ceu e azul");
        assertEquals(1, ai.acquired.count(), "sem duplicar");

        Intelligence airplane = ai(db, false);   // pack removed, no network, no model
        Response off = ask(airplane, "Por que o céu é azul?");
        assertEquals(Response.Route.KNOWLEDGE, off.route, off.text);
        assertTrue(off.text.contains("azul") && off.text.contains("2026-05-01"), "fonte e data: " + off.text);
        assertTrue(off.sources.stream().anyMatch(s -> s.contains("Dispersão de Rayleigh")), off.sources.toString());
    }

    @Test void theModelsOwnTextNeverBecomesKnowledge() throws Exception {
        Db db = JdbcDb.memory();
        Intelligence ai = new Intelligence(db, clock::get, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm();
        ai.setLlmProvider(llm);
        ai.packs.add(WikipediaQueriesTest.pack());
        ask(ai, "por que os gatos ronronam?");   // nothing in the pack: the model answers
        assertEquals(0, ai.acquired.count());
    }

    @Test void aNewerVersionOfTheSourceReplacesTheOlderOne() throws Exception {
        Db db = JdbcDb.memory();
        Intelligence ai = ai(db, true);
        ask(ai, "Quem foi Santos Dumont?");
        long first = ai.acquired.list(1).get(0).id;
        db.update("UPDATE acquired_knowledge SET source_date = '2023-11-01' WHERE id = ?", first);   // as if learned from 2023
        ask(ai, "quem foi santos dumont");
        assertEquals(1, ai.acquired.count());
        assertEquals("2026-05-01", ai.acquired.list(1).get(0).sourceDate);
        assertNotNull(db.first("SELECT id FROM acquired_knowledge WHERE id = ? AND state = 'superseded'", first), "a versão antiga fica, marcada");
    }

    static final class FakeWeb implements OnlineSource {
        final List<String> queries = new ArrayList<>();
        boolean down;
        @Override public String name() { return "Wikipédia (online)"; }
        @Override public List<Page> search(String terms, int k) throws IOException {
            queries.add(terms);
            if (down) throw new IOException("sem conexão");
            List<Page> out = new ArrayList<>();
            if (terms.contains("groenlandia")) {
                out.add(new Page("Groenlândia", "A capital da Groenlândia é Nuuk, a maior cidade da ilha.", "https://pt.wikipedia.org/wiki/Groenl%C3%A2ndia", "2026-11-30", "CC BY-SA 4.0"));
                out.add(new Page("Futebol", "O futebol é um esporte.", "https://pt.wikipedia.org/wiki/Futebol", "2026-11-30", "CC BY-SA 4.0"));
            }
            return out;
        }
    }

    @Test void onlineIsOffByDefaultOwnerOnlyCheckedAndKeptForLater() throws Exception {
        Db db = JdbcDb.memory();
        Intelligence ai = ai(db, true);
        FakeWeb web = new FakeWeb();
        ai.setOnlineSource(web);
        ask(ai, "lembre que meu nome é Jinho Dorval");
        ask(ai, "Qual é a capital da Groenlândia?");
        assertTrue(web.queries.isEmpty(), "desligada por padrão");

        ai.setOnlineSearch(true);
        Set<String> grants = new HashSet<>(Arrays.asList(Request.CHAT, Request.KNOWLEDGE_READ));
        ai.handle(new Request("x", "Qual é a capital da Groenlândia?", "com.exemplo.it", "s", true, 64, grants), null);
        assertTrue(web.queries.isEmpty(), "outro app nunca dispara pesquisa online");

        // T29: ligada, ainda pergunta antes de cada pesquisa e mostra as únicas palavras que sairiam do aparelho.
        Response q = ask(ai, "Qual é a capital da Groenlândia?");
        assertEquals(Response.Route.CLARIFY, q.route, q.text);
        assertTrue(q.text.contains("«capital groenlandia»") && q.text.contains("pode pesquisar"), q.text);
        assertTrue(web.queries.isEmpty(), "nada sai antes do sim");
        Response r = ask(ai, "pode pesquisar");
        assertEquals(1, web.queries.size());
        assertFalse(web.queries.get(0).contains("jinho"), "nenhuma memória vai na pesquisa: " + web.queries);
        assertTrue(r.text.contains("Nuuk") && r.text.contains("Wikipédia (online)") && r.text.contains("2026-11-30"), r.text);
        assertTrue(r.sources.stream().noneMatch(s -> s.contains("Futebol")), "página irrelevante descartada: " + r.sources);

        web.down = true;
        ai.setOnlineSearch(false);
        Response later = ask(ai(db, false), "qual a capital da groenlandia?");
        assertTrue(later.text.contains("Nuuk"), "guardado para consultas offline: " + later.text);
        assertFalse(ai(db, false).onlineSearch(), "a escolha do dono fica salva");
    }

    @Test void withoutConnectionNothingIsInvented() throws Exception {
        Intelligence ai = ai(JdbcDb.memory(), true);
        FakeWeb web = new FakeWeb();
        web.down = true;
        ai.setOnlineSource(web);
        ai.setOnlineSearch(true);
        ask(ai, "Qual é a capital da Groenlândia?");
        Response r = ask(ai, "pode pesquisar");
        assertFalse(r.text.contains("Nuuk"));
        assertEquals(0, ai.acquired.count());
    }

    /** T29: "não", outra conversa ou mais de 2 minutos desfazem o pedido; cada pesquisa precisa do próprio sim. */
    @Test void eachLookupNeedsItsOwnYes() throws Exception {
        Intelligence ai = ai(JdbcDb.memory(), true);
        FakeWeb web = new FakeWeb();
        ai.setOnlineSource(web);
        ai.setOnlineSearch(true);
        ask(ai, "Qual é a capital da Groenlândia?");
        assertEquals("Certo, não pesquisei na internet.", ask(ai, "não").text);
        assertEquals(Response.Route.CLARIFY, ask(ai, "Qual é a capital da Groenlândia?").route);
        clock.addAndGet(121_000);
        ask(ai, "pode pesquisar");
        assertTrue(web.queries.isEmpty(), "sim depois de 2 minutos não vale");
        ask(ai, "Qual é a capital da Groenlândia?");
        ask(ai, "pode pesquisar");
        assertEquals(1, web.queries.size());
        ask(ai, "Qual é a capital do Butão?");
        assertEquals(1, web.queries.size(), "a autorização anterior não vale para outra pergunta");
    }
}
