package tech.elonext.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.memory.Layer;
import tech.elonext.ai.memory.Memory;
import tech.elonext.ai.memory.MemoryTaxonomy;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Capabilities 38 (metamemory: confidence, source, version, history, sensitivity) and 44 (preference learning: a
 * preference said in conversation is kept as one and used later), through the orchestrator as the owner uses them.
 */
class MetamemoryTest {
    static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    final AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, SP).toInstant().toEpochMilli());
    final FakeLlm llm = new FakeLlm();
    Intelligence ai;

    tech.elonext.ai.storage.Db db;

    @BeforeEach void setUp() {
        db = JdbcDb.memory();
        ai = new Intelligence(db, clock::get, () -> SP);
        ai.setLlmProvider(llm);
    }

    Response ask(String text) { clock.addAndGet(5000); return ai.handle(Request.text(text), null); }

    Memory only(String attributeKey) {
        Memory m = ai.memory.lookup("usuário", attributeKey);
        assertNotNull(m, "memória \"" + attributeKey + "\" não encontrada");
        return m;
    }

    // ---------------------------------------------------------------- 38 metamemory

    @Test void aCorrectionKeepsSourceVersionConfidenceAndHistory() {
        Response first = ask("lembre que minha cidade natal é Recife");
        assertEquals(Response.Route.MEMORY, first.route, first.text);
        Memory v1 = only("cidade natal");
        assertEquals(1, v1.version);
        assertEquals("usuário:app", v1.source, "a fonte diz quem afirmou");
        assertEquals(2.0 / 3, v1.confidence, 1e-9, "uma afirmação do dono: (1+1)/(1+0+2)");
        assertTrue(ai.memory.history(v1.id).isEmpty(), "sem versões anteriores");
        long created = v1.created;

        ask("lembre que minha cidade natal é Recife");
        Memory confirmed = only("cidade natal");
        assertEquals(1, confirmed.version, "confirmar não cria versão");
        assertTrue(confirmed.confirmed);
        assertTrue(confirmed.confidence > v1.confidence, "a confirmação sobe a confiança: " + confirmed.confidence);

        Response fixed = ask("lembre que minha cidade natal é Olinda");
        assertTrue(fixed.text.contains("antes: Recife"), fixed.text);
        Memory v2 = only("cidade natal");
        assertEquals(v1.id, v2.id, "a mesma memória, não uma duplicada");
        assertEquals(2, v2.version);
        assertEquals("Olinda", v2.value);
        assertEquals(1, v2.contradictions, "a troca de valor conta como contradição");
        assertTrue(v2.confidence < confirmed.confidence, "valor contestado tem confiança menor: " + v2.confidence);
        assertEquals(created, v2.created, "a criação original é preservada");
        assertTrue(v2.updated > created);
        List<String> history = ai.memory.history(v2.id);
        assertEquals(1, history.size(), history.toString());
        assertTrue(history.get(0).startsWith("v1: Recife (substituído por usuário:app)"), history.toString());
        assertEquals("Recife", ai.memory.valueAt("usuário", "cidade natal", created + 1), "o histórico responde pelo valor antigo");
    }

    @Test void aFactHeardInPassingIsLabelledAsSuchAndNeverOverwritesTheOwnersWord() {
        ask("oi, eu moro em Campinas");
        Memory heard = ai.memory.list(null, 10).stream().filter(m -> m.text.contains("Campinas")).findFirst().orElse(null);
        assertNotNull(heard, "fato dito de passagem guardado: " + ai.memory.list(null, 10));
        assertEquals("conversa (contexto)", heard.source, "a origem distingue o que foi dito de passagem");

        // A place or a food that merely contains "pin" is not a secret; a PIN still is.
        ask("lembre que eu gosto de espinafre");
        assertNotNull(ai.memory.lookup("usuário", "gosto: espinafre"), ai.memory.list(null, 10).toString());
        Response pin = ask("lembre que o PIN do cartão é 4321");
        assertEquals(Response.Route.REFUSE, pin.route, pin.text);
        assertTrue(ai.memory.list(null, 20).stream().noneMatch(m -> m.text.contains("4321")));

        ask("lembre que minha cor favorita é azul");
        ask("estou pensando nisso, minha cor favorita é vermelho");
        assertEquals("azul", only("cor favorita").value, "o que o dono pediu para lembrar não é trocado por uma frase de passagem");
        assertEquals(1, only("cor favorita").version);
    }

    @Test void sensitiveDataIsMarkedAndAppearsOnlyWhenAsked() {
        Response saved = ask("lembre que eu tomo remédio para pressão às 8h");
        assertTrue(saved.text.contains("Marquei como informação sensível"), saved.text);
        Memory health = ai.memory.list(null, 10).stream().filter(m -> m.text.contains("remédio")).findFirst().orElse(null);
        assertNotNull(health);
        assertEquals(1, health.sensitivity);

        ask("lembre que minha cor favorita é azul");
        assertEquals(0, only("cor favorita").sensitivity);

        // Said in passing, health data is never taken from ordinary talk.
        long before = ai.memory.size();
        ask("hoje eu tenho exame de sangue e estou com ansiedade");
        assertEquals(before, ai.memory.size(), "dado de saúde dito de passagem não vira memória");

        // An unrelated recall and an unrelated generation do not bring it up from the memory store.
        assertFalse(ask("qual é minha cor favorita?").text.contains("remédio"));
        ask("me conte uma curiosidade sobre o oceano Atlântico");
        assertFalse(llm.lastPrompt.contains("memória #" + health.id), "o sensível não entra como dado num pedido sem relação");
        // In a new session (same database, the turns of this conversation no longer in the window) it is not there at all.
        ai = new Intelligence(db, clock::get, () -> SP);
        ai.setLlmProvider(llm);
        ask("me conte uma curiosidade sobre o oceano Atlântico");
        assertFalse(llm.lastPrompt.contains("remédio"), "nada do dado sensível no prompt: " + llm.lastPrompt);

        // Asked about it, the owner gets it back.
        Response asked = ask("o que você sabe sobre mim?");
        assertTrue(asked.text.contains("remédio"), asked.text);

        // Another app without the memory grant gets nothing.
        Set<String> chatOnly = new HashSet<>(Collections.singletonList(Request.CHAT));
        Response other = ai.handle(new Request("x1", "o que você sabe sobre mim?", "com.exemplo.cliente", "s", true, 256, chatOnly), null);
        assertFalse(other.text.contains("remédio"), other.text);
    }

    // ---------------------------------------------------------------- 44 preference learning

    @Test void aPreferenceSaidInConversationIsKeptAndUsed() {
        ask("eu adoro café coado");
        Memory coffee = ai.memory.listCategory(MemoryTaxonomy.Category.PREFERENCE, 10).stream()
            .filter(m -> m.text.contains("café")).findFirst().orElse(null);
        assertNotNull(coffee, "a preferência dita de passagem foi guardada como preferência: " + ai.memory.list(null, 10));
        assertEquals(Layer.PREFERENCE, coffee.layer);
        assertEquals("conversa (contexto)", coffee.source);

        ask("lembre que minha comida favorita é lasanha");
        assertEquals(MemoryTaxonomy.Category.PREFERENCE, only("comida favorita").category);
        assertEquals("Sua comida favorita é lasanha.", ask("qual é minha comida favorita?").text);

        // Used: a request that mentions it gets the stored preference as data for the model.
        int loads = llm.loads;
        Response menu = ask("sugira um cardápio de domingo com a minha comida favorita");
        assertEquals(Response.Route.GENERATIVE, menu.route, menu.text);
        assertTrue(llm.loads > loads);
        assertTrue(llm.lastPrompt.contains("lasanha"), "a preferência chegou ao modelo como dado");
        assertTrue(menu.sources.stream().anyMatch(s -> s.startsWith("memória #")), menu.sources.toString());

        // A dislike is a preference too, and a later change keeps the previous one in the history.
        ask("lembre que eu não gosto de cebola");
        Memory onion = ai.memory.lookup("usuário", "gosto: cebola");
        assertNotNull(onion);
        assertEquals(MemoryTaxonomy.Category.PREFERENCE, onion.category);
        assertEquals("não gosta", onion.value);
        ask("lembre que eu gosto de cebola");
        Memory changed = ai.memory.lookup("usuário", "gosto: cebola");
        assertEquals("gosta", changed.value);
        assertEquals(2, changed.version);
        assertTrue(ai.memory.history(changed.id).get(0).contains("não gosta"), ai.memory.history(changed.id).toString());
    }
}
