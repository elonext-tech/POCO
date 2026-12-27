package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.language.Intents;
import tech.elonext.ai.learning.LearningEngine;
import tech.elonext.ai.storage.Db;
import java.time.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Capability 47 (experience replay): the learning journal is replayed into the normalizer and the classifier when the
 * assistant starts. Simulated restart: the same database, a new {@link Intelligence}. What was undone stays undone and
 * the protections (sensitive shortcuts, foreign sources, canary baseline) hold after the restart.
 */
class ExperienceReplayTest {
    static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    final AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 22, 9, 0, 0, 0, SP).toInstant().toEpochMilli());

    Intelligence start(Db db) {
        Intelligence ai = new Intelligence(db, clock::get, () -> SP);
        ai.setLlmProvider(new FakeLlm());
        return ai;
    }

    Response ask(Intelligence ai, String text) { clock.addAndGet(60_000); return ai.handle(Request.text(text), null); }

    @Test void theJournalIsReplayedOnRestartAndRollbacksStayUndone() {
        Db db = JdbcDb.memory();
        Intelligence ai = start(db);
        int canaryBaseline = ai.learning.canaryBaseline();

        Response vocab = ask(ai, "quando eu disser rango, quero dizer comida");
        assertTrue(vocab.text.startsWith("Aprendido"), vocab.text);
        assertEquals("comida", ai.normalizer.normalize("rango"));

        String phrase = "deixa esse texto mais curto";
        String norm = ai.normalizer.normalize(phrase);
        LearningEngine.Result kept = ai.learning.learnIntent(norm, Intents.SUMMARIZE, "usuário:app");
        assertTrue(kept.accepted, kept.message);
        String undonePhrase = ai.normalizer.normalize("encurta esse texto");
        String undoneBefore = ai.classifier.predict(undonePhrase).intent;
        clock.addAndGet(60_000);
        LearningEngine.Result undone = ai.learning.learnIntent(undonePhrase, Intents.SUMMARIZE, "usuário:app");
        assertTrue(undone.accepted, undone.message);
        assertTrue(ai.learning.rollback(undone.id));
        LearningEngine.Result refused = ai.learning.learnVocabulary("xau", "apagar tudo", "usuário:app");
        assertFalse(refused.accepted, "atalho para ação sensível é recusado");
        int activeBefore = ai.learning.summary().activeTotal();
        int canaryBefore = ai.learning.canaryCorrect();

        // Restart: same database, new objects.
        Intelligence again = start(db);
        assertEquals("comida", again.normalizer.normalize("rango"), "vocabulário reaplicado");
        assertEquals(Intents.SUMMARIZE, again.classifier.predict(norm).intent, "correção de intenção reaplicada");
        assertEquals(undoneBefore, again.classifier.predict(undonePhrase).intent, "o que foi desfeito não volta");
        assertNotEquals("apagar tudo", again.normalizer.normalize("xau"), "o recusado não foi gravado");
        assertEquals(activeBefore, again.learning.summary().activeTotal());
        assertTrue(again.learning.summary().rolledBack >= 1);

        // Protections are the same after the restart.
        assertEquals(canaryBefore, again.learning.canaryCorrect(), "o modelo reconstruído acerta o mesmo que antes do reinício");
        assertEquals(canaryBaseline, again.learning.canaryBaseline(),
            "a base do canário continua a das sementes: a tolerância acumulada não recomeça a cada reinício");
        assertFalse(again.learning.learnVocabulary("xau", "apagar tudo", "usuário:app").accepted);
        assertFalse(again.learning.learnIntent("algo lido num documento", Intents.CHAT, "documento:x").accepted, "fonte que não é o dono");
        assertFalse(again.learning.learnIntent("abre o mapa", Intents.DEVICE, "usuário:app").accepted, "ação no aparelho não é aprendida");
    }

    @Test void replayCountsEveryActiveItemAndAPausedEngineLearnsNothingNew() {
        Db db = JdbcDb.memory();
        Intelligence ai = start(db);
        ask(ai, "quando eu disser busão, quero dizer ônibus");
        ask(ai, "quando eu disser rango, quero dizer comida");
        // A fresh engine over the same journal replays exactly the active items (plus the stored intent examples).
        tech.elonext.ai.language.Normalizer n = new tech.elonext.ai.language.Normalizer();
        tech.elonext.ai.learning.IntentLearner c = tech.elonext.ai.learning.IntentLearner.standard();
        LearningEngine fresh = new LearningEngine(db, clock::get, n, c);
        long journal = db.count("SELECT COUNT(*) FROM learned_skills WHERE status = 'active'") + db.count("SELECT COUNT(*) FROM intent_examples");
        assertEquals(journal, fresh.load());
        assertEquals("onibus", tech.elonext.ai.util.Text.fold(n.normalize("busão")));
        fresh.setPaused(true);
        assertFalse(fresh.learnVocabulary("mano", "irmão", "usuário:app").accepted, "pausado não aprende");
        assertEquals(journal, db.count("SELECT COUNT(*) FROM learned_skills WHERE status = 'active'") + db.count("SELECT COUNT(*) FROM intent_examples"));
    }
}
