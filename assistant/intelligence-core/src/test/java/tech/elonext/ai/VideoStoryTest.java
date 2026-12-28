package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.vision.VideoStory;
import tech.elonext.ai.vision.VideoStory.Kind;
import java.nio.charset.StandardCharsets;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

/** Module 64: a video read in steps becomes a story in order of time that answers questions later. */
class VideoStoryTest {
    private long now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli();
    private Intelligence ai;

    @BeforeEach void start() {
        ai = new Intelligence(JdbcDb.memory(), () -> now, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm(); llm.installed = false; ai.setLlmProvider(llm);
    }
    private Response say(String s) { now += 1000; return ai.handle(Request.text(s), null); }

    /** The steps arrive one after the other, so the moments are out of order on purpose. */
    static VideoStory lesson() {
        VideoStory s = new VideoStory().length(150_000);
        s.add(Kind.SEEN, 2_000, "Uma pessoa mostra uma furadeira azul.");
        s.add(Kind.SEEN, 40_000, "A furadeira abre um buraco na parede.");
        s.add(Kind.SEEN, 95_000, "Um quadro está pendurado na parede.");
        s.add(Kind.WRITTEN, 2_000, "COMO PENDURAR UM QUADRO");
        s.add(Kind.WRITTEN, 40_000, "COMO PENDURAR UM QUADRO");
        s.add(Kind.WRITTEN, 95_000, "INSCREVA-SE");
        s.add(Kind.SAID, 5_000, "hoje eu vou ensinar a pendurar um quadro");
        s.add(Kind.SAID, 45_000, "use uma broca de seis milímetros");
        s.add(Kind.SAID, 100_000, "e pronto, ficou nivelado");
        return s;
    }

    @Test void theSummaryFollowsTheVideoInOrder() {
        String t = lesson().summary();
        assertTrue(t.startsWith("O vídeo tem 3 cenas, 3 trechos de fala, 2 textos na tela em 2:30."), t);
        int a = t.indexOf("furadeira azul"), b = t.indexOf("broca de seis"), c = t.indexOf("pendurado");
        assertTrue(a > 0 && b > a && c > b, t);
    }

    @Test void theKeptTextReadsBackTheSame() {
        VideoStory s = lesson();
        assertEquals(s.document("quadro.mp4"), VideoStory.read(s.document("quadro.mp4")).document("quadro.mp4"));
        assertTrue(VideoStory.read(s.document("a") + s.document("a")).document("a").equals(s.document("a")), "sections that overlap count once");
    }

    @Test void questionsAnswerWithTheMoment() throws Exception {
        assertNull(VideoStory.read("").answer("o que falam no video"));
        ai.knowledge.importDocument("quadro.mp4.md", lesson().document("quadro.mp4").getBytes(StandardCharsets.UTF_8), "vídeo", VideoStory.TOPIC, "própria");
        String when = say("em que momento aparece a parede no vídeo?").text;
        assertTrue(when.contains("[0:40]") && when.contains("[1:35]") && !when.contains("[0:02]"), when);
        assertTrue(say("o que acontece no vídeo aos 45 segundos?").text.contains("buraco na parede"));
        String at = say("o que falam no vídeo em 1:40?").text;
        assertTrue(at.contains("nivelado") && !at.contains("quadro está"), at);
        String said = say("o que falam no vídeo?").text;
        assertTrue(said.contains("hoje eu vou ensinar") && said.contains("broca") && !said.contains("INSCREVA"), said);
        String written = say("o que está escrito no vídeo?").text;
        assertTrue(written.contains("INSCREVA-SE") && !written.contains("fala:"), written);
        assertTrue(say("resume o vídeo").text.contains("3 cenas"));
        assertTrue(say("qual broca ele usa no vídeo?").text.contains("seis milímetros"));
    }

    @Test void askingAboutVideosInGeneralIsLeftAlone() throws Exception {
        ai.knowledge.importDocument("quadro.mp4.md", lesson().document("quadro.mp4").getBytes(StandardCharsets.UTF_8), "vídeo", VideoStory.TOPIC, "própria");
        for (String s : new String[] {"abre um vídeo de receita no youtube", "pausa o vídeo", "coloca um vídeo", "o que é vídeo?"})
            assertFalse(String.valueOf(say(s).text).contains("cena:"), s);
    }
}
