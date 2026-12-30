package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.JdbcDb;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.*;
import tech.elonext.ai.language.SaidOrders;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** Sentences written wrong by the recognizer: the ones below came out of real recordings of people. */
class HeardRepairTest {
    private final AtomicLong now = new AtomicLong(1_800_000_000_000L);
    private final List<String> ran = new ArrayList<>();
    private final JdbcDb db = JdbcDb.memory();
    private Intelligence ai = open();

    private Intelligence open() {
        Intelligence i = new Intelligence(db, now::get, () -> ZoneId.of("America/Sao_Paulo"));
        i.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return Collections.singletonMap("WhatsApp", "com.whatsapp"); }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.kind + (pkg == null ? " " + c.args : ":" + pkg)); return new DeviceCommands.Result(true, "Feito."); }
        });
        return i;
    }
    private String hear(String s) { now.addAndGet(3000); return ai.handle(Request.spoken(s), null).text; }

    @Test void sameSoundsAreTheOrder() {
        assertTrue(hear("kontinua.").startsWith("Não tem nada pela metade"), "kontinua");
        hear("Silensia");
        assertEquals("[VOLUME {direction=mute}]", ran.toString());
    }

    @Test void similarSoundsAreAskedAndLearnedEvenAfterRestart() {
        String q = hear("Atuvar modos silencioso.");
        assertTrue(q.startsWith("Não ouvi bem. Você quis dizer"), q);
        assertTrue(ran.isEmpty(), "nada roda antes da resposta");
        hear("Sim.");
        assertEquals(1, ran.size());
        ran.clear();
        ai = open();
        hear("Atuvar modos silencioso.");
        assertEquals("[VOLUME {direction=mute}]", ran.toString());
    }

    @Test void theQuestionMarkTheRecognizerGuessedDoesNotHideTheOrder() {
        hear("Pula essa?"); hear("Pula?");
        assertEquals("[MEDIA {action=next}, MEDIA {action=next}]", ran.toString());
    }

    @Test void aBadlyHeardNameKeepsTheTurnButDoesNotAnswer() {
        WakeWord w = WakeWord.defaults();
        assertTrue(w.maybe("É honesto, liga a lanterna"));
        assertFalse(w.find("É honesto, liga a lanterna").found);
        assertEquals("Abre o TikTok", w.find("Pelo Honest. Abre o TikTok").command);
        assertFalse(w.find("Pelo honesto trabalho dele").found);
        assertFalse(w.maybe("a gente podia sair mais cedo amanhã"));
    }

    @Test void noIsRespectedAndNotAskedAgain() {
        hear("Atuvar modos silencioso.");
        assertTrue(hear("Não.").contains("não fiz nada"));
        assertFalse(hear("Atuvar modos silencioso.").startsWith("Não ouvi bem"));
        assertTrue(ran.isEmpty());
    }

    @Test void neverBecomesAConfirmationNorItsOpposite() {
        for (String order : SaidOrders.forms().values()) assertFalse(order.matches("(?i)sim|confirmo.*|.*(?:liga para|manda|apaga tudo|exclui|paga).*"), order);
        assertNull(HeardRepair.guess("não aumenta o volume agora"));
        hear("liga para o João");
        hear("konfirma"); hear("comfirme isso"); hear("sin");
        assertTrue(ran.isEmpty(), ran.toString());
    }

    /** What the recognizer wrote for "Que horas são?" and "Pula essa" under noise as loud as the voice. */
    @Test void aSentenceInAnotherLanguageIsAskedAgainOnce() {
        assertTrue(hear("Can you get it so?").startsWith("Não ouvi bem: chegou"));
        assertFalse(hear("Can you get it so?").startsWith("Não ouvi bem"), "insistir vale");
        assertTrue(ran.isEmpty());
        for (String pt : new String[] {"Abre o zap", "toca the wall", "Free Fire", "it", "abre o prime video", "o que é", "Sim", "Djavan"}) assertFalse(HeardRepair.otherLanguage(pt), pt);
        for (String x : new String[] {"The wife", "Five things.", "Finally."}) assertTrue(HeardRepair.otherLanguage(x), x);
    }

    @Test void whatWasHeardComesWithTheAnswerThatNothingWasUnderstood() {
        assertTrue(hear("Minha tartaruga quer xadrez").startsWith("Ouvi \"Minha tartaruga quer xadrez\". "));
        assertFalse(ai.handle(Request.text("Minha tartaruga quer xadrez"), null).text.startsWith("Ouvi"));
    }

    @Test void regionalAndInformalRequests() {
        String[][] all = {{"Oxe, abre o zap aí", "OPEN_APP:com.whatsapp"}, {"Desliga o wi fi", "SETTINGS"}, {"Abaixa esse trem", "VOLUME {direction=down}"}, {"Ativa o não perturbe", "SETTINGS {panel=não perturbe"},
            {"Bota uma música do Djavan", "MEDIA_SEARCH {app=youtube_music, query=Djavan"}, {"Toca Marília Mendonça", "MEDIA_SEARCH {app=youtube_music, query=Marília Mendonça"}, {"Tá quantos de bateria?", "STATUS {what=battery}"},
            {"Quanto tem de RAM?", "STATUS {what=memory}"}};
        for (String[] x : all) { ran.clear(); String a = hear(x[0]); assertTrue(ran.size() == 1 && ran.get(0).startsWith(x[1]), x[0] + " → " + ran + " " + a); }
        ran.clear();
        assertEquals("Fico quieto. É só me chamar.", hear("Cala a boca!"));
        for (String no : new String[] {"toca aqui", "toca fogo no mato", "toca de novo o assunto", "não toca Marília Mendonça"}) { hear(no); assertTrue(ran.isEmpty(), no + " → " + ran); }
    }

    @Test void typedTextIsNeverDoubted() { assertFalse(ai.handle(Request.text("Atuvar modos silencioso."), null).text.startsWith("Não ouvi bem")); }

    @Test void breathsAreNotSpeech() {
        for (String s : new String[] {"Uh", "Oh.", "Yeah.", "P", "hmm", "..."}) assertTrue(HeardRepair.noise(s), s);
        for (String s : new String[] {"sim", "não", "FF", "7", "para"}) assertFalse(HeardRepair.noise(s), s);
        assertEquals("Que dia é hoje?", HeardRepair.trimmed("Uh. Que dia é hoje?"));
    }

    @Test void repeatedMissesAreLearned() {
        for (int i = 0; i < 3; i++) { hear("proximal bubika"); hear("próxima música"); }
        ran.clear();
        hear("proximal bubika");
        assertEquals("[MEDIA {action=next}]", ran.toString());
        assertFalse(ai.lexicon.export().contains("bubika"), "a voz do dono não sai do aparelho");
    }

    @Test void informalOrders() {
        String[][] c = {{"pula essa", "MEDIA {action=next}"}, {"modo silencioso", "VOLUME {direction=mute}"}, {"tá muito alto", "VOLUME {direction=down}"}, {"ajustes", "SCREEN {screen=Ajustes, whose=either}"},
            {"manda um zap pra Maria dizendo oi", "CHAT {app=whatsapp, name=Maria, text=oi}"}, {"aumenta o volume em 25%", "VOLUME {direction=up, percent=25}"}, {"aumenta o volume para 25%", "VOLUME {direction=set, percent=25}"}};
        for (String[] x : c) { ran.clear(); hear(x[0]); assertEquals("[" + x[1] + "]", ran.toString(), x[0]); }
        assertTrue(hear("para com isso").startsWith("Tudo bem"));
    }
}
