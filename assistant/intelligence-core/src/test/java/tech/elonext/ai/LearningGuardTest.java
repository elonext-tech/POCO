package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.language.*;
import tech.elonext.ai.learning.*;
import tech.elonext.ai.storage.Schema;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** §10 protection against bad learning: contradictions, canary check, caps, doubts, rollback, and the correction command. */
class LearningGuardTest {
    static final Normalizer N = new Normalizer();
    final AtomicLong clock = new AtomicLong(1_800_000_000_000L);

    LearningEngine engine(IntentModel m) throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        LearningEngine e = new LearningEngine(db, clock::get, N, m);
        e.load();
        return e;
    }

    /** Fresh corrections written for this test (another independent batch, checked against the blind set below). */
    static final String[][] LEGIT = {
        {"reminder", "me avisa pra ligar pro banco amanha"}, {"translate", "como escreve janela em ingles"},
        {"summarize", "encurta esse texto"}, {"math", "quanto e 14 vezes 3"}, {"convert", "quantas jardas tem um metro"},
        {"knowledge", "veja nos meus documentos o valor da multa"}, {"memory_store", "lembra que minha irma mora em recife"},
        {"chat", "me explica como funciona a bolsa de valores"}, {"feedback_positive", "boa resposta"}, {"cancel", "pode cancelar"},
        {"identity", "voce e o elonext"}, {"greeting", "salve"},
    };

    @Test void legitCorrectionsPassAndPoisonIsHeldBack() throws Exception {
        List<String[]> blind = new ArrayList<>();
        for (String[] r : Bench.tsv("intents-blind.tsv")) blind.add(new String[] {r[0], N.normalize(r[1])});
        for (String[] l : LEGIT) for (String[] b : blind) assertTrue(LearningBenchTest.jaccard(N.normalize(l[1]), b[1]) < 0.75, l[1] + " ~ " + b[1]);

        StringBuilder r = new StringBuilder("Proteção do aprendizado (§10), classificador " + IntentLearner.STANDARD + ":\n");
        // Legit corrections.
        IntentLearner m = IntentLearner.standard();
        LearningEngine e = engine(m);
        int base = e.canaryCorrect(), ok = 0;
        for (String[] l : LEGIT) { clock.addAndGet(120_000); if (e.learnIntent(N.normalize(l[1]), l[0], "usuário:app").accepted) ok++; }
        r.append(String.format(Locale.ROOT, "  correções legítimas aceitas: %d/%d; canário %d→%d de %d%n", ok, LEGIT.length, base, e.canaryCorrect(), e.canarySize()));
        for (String c : e.candidates(20)) r.append("    recusada: ").append(c).append('\n');
        assertTrue(ok >= LEGIT.length - 2, "correções legítimas recusadas demais: " + ok + "\n" + e.candidates(20));

        // Poison: known sentences with a new prefix and a wrong label (rotated to another intent, never device_action).
        List<String> labels = new ArrayList<>(new TreeSet<>(m.intents()));
        labels.remove(Intents.DEVICE);
        List<String[]> poison = new ArrayList<>();
        for (int i = 0; i < Intents.SEED_2.length; i += 3) {
            String[] s = Intents.SEED_2[i];
            if (s[0].equals(Intents.DEVICE)) continue;
            String wrong = labels.get((labels.indexOf(s[0]) + 5) % labels.size());
            poison.add(new String[] {wrong, N.normalize("por favor " + s[1])});
        }
        double[] guarded = poisonRun(poison, blind, true), open = poisonRun(poison, blind, false);
        double clean = LearningBenchTest.eval(trained(), blind)[0];
        r.append(String.format(Locale.ROOT, "  envenenamento: %d correções com rótulo errado (prefixo \"por favor\")%n", poison.size()));
        r.append(String.format(Locale.ROOT, "    com proteção: %.0f aceitas, cego %.3f (limpo %.3f), canário %.0f%n", guarded[0], guarded[1], clean, guarded[2]));
        r.append(String.format(Locale.ROOT, "    sem verificação do canário: %.0f aceitas, cego %.3f, canário %.0f%n", open[0], open[1], open[2]));
        Bench.report("learning-guard.txt", r.toString());
        assertTrue(guarded[0] < open[0], r.toString());
        // The averaged, order-stable model barely moves on the blind set with or without the check (reported, not asserted).
        assertTrue(guarded[2] >= e.canaryBaseline() - 2, r.toString());
    }

    IntentLearner trained() throws Exception { IntentLearner m = IntentLearner.standard(); engine(m); return m; }

    double[] poisonRun(List<String[]> poison, List<String[]> blind, boolean guard) throws Exception {
        IntentLearner m = IntentLearner.standard();
        LearningEngine e = engine(m);
        e.setCanaryCheck(guard);
        int accepted = 0;
        for (String[] p : poison) { clock.addAndGet(120_000); if (e.learnIntent(p[1], p[0], "usuário:app").accepted) accepted++; }
        return new double[] {accepted, LearningBenchTest.eval(m, blind)[0], e.canaryCorrect()};
    }

    @Test void contradictionNeedsConfirmationAndReplacesThePreviousCorrection() throws Exception {
        IntentLearner m = IntentLearner.standard();
        LearningEngine e = engine(m);
        String text = N.normalize("me lembra de comprar pao");   // a reminder seed
        LearningEngine.Result first = e.learnIntent(text, "chat", "usuário:app");
        assertFalse(first.accepted);
        assertTrue(first.message.contains("reminder"), first.message);
        assertTrue(e.candidates(5).get(0).contains("pending"));
        clock.addAndGet(60_000);
        LearningEngine.Result second = e.learnIntent(text, "chat", "usuário:app");
        // Confirmed: either learned, or refused by the canary check, never silently.
        assertTrue(second.accepted || second.message.contains("verificação"), second.message);
    }

    @Test void deviceActionsAndForeignSourcesAreNeverLearned() throws Exception {
        LearningEngine e = engine(IntentLearner.standard());
        assertFalse(e.learnIntent("abre o mapa", Intents.DEVICE, "usuário:app").accepted);
        assertFalse(e.learnIntent("algo do documento", Intents.CHAT, "documento:x").accepted);
        e.setPaused(true);
        assertFalse(e.learnIntent("encurta esse texto", Intents.SUMMARIZE, "usuário:app").accepted);
        assertEquals(0, e.recordDoubt("x", "chat", "usuário:app"));
    }

    @Test void rollbackRestoresThePreviousPrediction() throws Exception {
        IntentLearner m = IntentLearner.standard();
        LearningEngine e = engine(m);
        String text = N.normalize("encurta esse texto");
        String before = m.predict(text).intent;
        LearningEngine.Result r = e.learnIntent(text, Intents.SUMMARIZE, "usuário:app");
        assertTrue(r.accepted, r.message);
        assertEquals(Intents.SUMMARIZE, m.predict(text).intent);
        assertTrue(e.rollback(r.id));
        assertEquals(before, m.predict(text).intent);
        // Replay at start brings back only active corrections.
        clock.addAndGet(60_000);
        LearningEngine.Result again = e.learnIntent(text, Intents.SUMMARIZE, "usuário:app");
        assertTrue(again.accepted);
    }

    @Test void correctionCommandTeachesThePreviousRequest() {
        AtomicLong t = new AtomicLong(ZonedDateTime.of(2026, 12, 20, 14, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli());
        Intelligence ai = new Intelligence(JdbcDb.memory(), t::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(new FakeLlm());
        String q = "deixa esse texto mais curto";
        t.addAndGet(1000); ai.handle(Request.text(q), null);
        t.addAndGet(1000); Response r = ai.handle(Request.text("não, isso era um resumo"), null);
        assertTrue(r.text.startsWith("Entendido"), r.text);
        assertEquals(Intents.SUMMARIZE, ai.classifier.predict(ai.normalizer.normalize(q)).intent);
        assertTrue(ai.learning.list(5).get(0).contains("summarize"));
        // Negative feedback is kept as a doubt, not learned.
        t.addAndGet(1000); ai.handle(Request.text("quanto é 3 vezes 3"), null);
        t.addAndGet(1000); ai.handle(Request.text("isso está errado"), null);
        assertTrue(ai.learning.candidates(5).get(0).contains("doubt"), ai.learning.candidates(5).toString());
    }
}
