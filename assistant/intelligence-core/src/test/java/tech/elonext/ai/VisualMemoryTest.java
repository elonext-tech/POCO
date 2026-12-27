package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.memory.Memory;
import tech.elonext.ai.vision.VisualMemory;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Module 62: what was seen is kept only when asked, the picture only when asked by name, and all of it can go. */
class VisualMemoryTest {
    private long now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli();
    private Intelligence ai;
    private final Set<Long> photos = new HashSet<>();
    private boolean cameraOpen = true;

    @BeforeEach void start() {
        ai = new Intelligence(JdbcDb.memory(), () -> now, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm(); llm.installed = false; ai.setLlmProvider(llm);
        ai.setPictures(new VisualMemory.Pictures() {
            @Override public boolean keep(long m) { return cameraOpen && photos.add(m); }
            @Override public boolean has(long m) { return photos.contains(m); }
            @Override public void drop(long m) { photos.remove(m); }
        });
    }
    private Response say(String s) { now += 1000; return ai.handle(Request.text(s), null); }
    private List<Memory> kept() { return ai.memory.fromSource(VisualMemory.SOURCE, 0, Long.MAX_VALUE, 50); }

    @Test void nothingIsKeptWithoutAsking() {
        ai.noteSeen(null, "Uma furadeira azul sobre a mesa.");
        say("legal");
        assertTrue(kept().isEmpty());
        assertTrue(say("o que você viu?").text.contains("furadeira"));
        now += VisualMemory.FRESH_MS + 1;
        say("guarda isso");
        assertTrue(kept().isEmpty(), "too late: \"isso\" is no longer what was seen");
    }

    @Test void keepsTheDescriptionAndFindsItLater() {
        ai.noteSeen(null, "Uma furadeira azul sobre a mesa da garagem.");
        Response r = say("guarda isso como furadeira do meu pai");
        assertEquals(Response.Route.MEMORY, r.route, r.text);
        assertEquals(1, kept().size());
        assertTrue(photos.isEmpty(), "no picture without asking for the picture");
        assertTrue(kept().get(0).text.toLowerCase().contains("furadeira do meu pai: uma furadeira azul"), kept().get(0).text);
        now += 86_400_000L;
        r = say("o que eu te mostrei ontem?");
        assertTrue(r.text.contains("furadeira azul"), r.text);
        assertTrue(ai.memory.search("furadeira", 3).size() > 0);
    }

    @Test void thePictureIsKeptOnlyByNameAndGoesWithTheMemory() {
        ai.noteSeen("que chave é essa", "Uma chave prateada com chaveiro vermelho.");
        Response r = say("guarda essa foto");
        assertEquals(1, photos.size(), r.text);
        assertTrue(r.text.contains("cifrada"), r.text);
        assertEquals(Response.Route.CLARIFY, say("apaga as fotos guardadas").route);
        assertEquals(1, photos.size(), "nothing goes before the confirmation");
        say("confirmo");
        assertTrue(photos.isEmpty());
        assertTrue(kept().isEmpty());
        cameraOpen = false;
        ai.noteSeen(null, "Um controle remoto preto.");
        r = say("salva essa imagem como controle da TV");
        assertTrue(photos.isEmpty());
        assertTrue(r.text.contains("já foi descartada"), r.text);
    }

    @Test void secretsAreRefused() {
        ai.noteSeen("lê isso", "Senha do wifi: abacaxi123");
        assertEquals(Response.Route.REFUSE, say("guarda isso").route);
        assertTrue(kept().isEmpty());
    }

    @Test void variants() {
        for (String s : new String[] {"guarda isso", "lembra disso", "guarda o que você viu", "isso é meu carregador, guarda", "salva esse texto", "pode guardar isso"}) assertEquals(VisualMemory.Kind.KEEP, VisualMemory.parse(s, true).kind, s);
        assertEquals("meu carregador", VisualMemory.parse("isso é o meu carregador, guarda", true).label);
        for (String s : new String[] {"guarda essa foto", "salva essa imagem como recibo", "guarde a foto"}) assertEquals(VisualMemory.Kind.KEEP_PICTURE, VisualMemory.parse(s, true).kind, s);
        for (String s : new String[] {"lembra que eu gosto de café", "me lembra disso amanhã", "o que você acha disso", "apaga a luz", "o que é isso", "grava um vídeo"}) assertNull(VisualMemory.parse(s, true), s);
        for (String s : new String[] {"guarda isso", "lembra disso"}) assertNull(VisualMemory.parse(s, false), s);
    }
}
