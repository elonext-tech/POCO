package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.storage.Db;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** T49, objetivo 100: retorno útil/não útil por resposta, guardado no aparelho, e evidências locais por rota. Relógio simulado, sem modelo. */
class FeedbackMetricsTest {
    final AtomicLong now = new AtomicLong(1_800_000_000_000L);
    final Db db = JdbcDb.memory();
    final Intelligence ai = new Intelligence(db, now::get, () -> ZoneId.of("America/Sao_Paulo"));

    Response say(String t) { now.addAndGet(60_000); return ai.handle(Request.text(t), null); }

    @Test void ratingIsStoredPerAnswerAndNotUsefulBecomesOneDoubt() {
        Response a = say("quanto é 12 vezes 7");
        Response b = say("que dia é hoje");
        int doubts = ai.learning.candidates(50).size();
        assertTrue(ai.rate(a.requestId, true));
        assertTrue(ai.rate(b.requestId, false));
        assertTrue(ai.rate(b.requestId, false), "dar o mesmo retorno de novo é aceito");
        assertEquals(doubts + 1, ai.learning.candidates(50).size(), "não útil vira uma dúvida para revisar, uma vez por resposta");
        assertEquals(1, db.query("SELECT 1 FROM experiences WHERE feedback = 1").size());
        assertEquals(1, db.query("SELECT 1 FROM experiences WHERE feedback = -1").size());
        assertFalse(ai.rate("desconhecida", true));
        assertFalse(ai.rate(null, true));
    }

    @Test void otherClientsCannotRateAndOldAnswersExpire() {
        Response other = ai.handle(new Request("x1", "que dia é hoje", "tech.exemplo.cliente", "s", true, 64), null);
        assertFalse(ai.rate(other.requestId, true), "só respostas do dono no app podem ser avaliadas");
        Response first = say("quanto é 2 mais 2");
        for (int i = 0; i < 70; i++) say("quanto é " + i + " mais 1");
        assertFalse(ai.rate(first.requestId, true), "só as últimas 64 respostas continuam avaliáveis");
    }

    @Test void evidenceCountsPerRouteWithPercentilesAndNoText() {
        Response a = say("quanto é 12 vezes 7");
        say("quanto é 3 mais 4");
        Response c = say("que dia é hoje");
        ai.rate(a.requestId, true);
        ai.rate(c.requestId, false);
        LocalEvidence e = ai.evidence(30);
        assertFalse(e.isEmpty());
        assertEquals(3, e.total.answers);
        assertEquals(1, e.total.useful);
        assertEquals(1, e.total.notUseful);
        assertEquals(0.5, e.total.usefulShare(), 1e-9);
        int sum = 0;
        for (LocalEvidence.Route r : e.routes) { sum += r.answers; assertTrue(r.p50Ms <= r.p95Ms); }
        assertEquals(3, sum);
        now.addAndGet(31L * 86_400_000L);
        assertTrue(ai.evidence(30).isEmpty(), "fora da janela não conta");
        assertEquals(3, ai.evidence(90).total.answers);
    }

    @Test void erasingAllDataLeavesNoVerdictsAndOldAnswersCannotRateNewRows() {
        Response a = say("quanto é 12 vezes 7");
        ai.rate(a.requestId, false);
        tech.elonext.ai.security.DataEraser.eraseAll(db);
        assertTrue(ai.evidence(365).isEmpty());
        assertEquals(0, ai.learning.summary().doubts, "a dúvida vinda do retorno também é apagada");
        say("que dia é hoje");   // a new row may reuse the erased row's id
        assertFalse(ai.rate(a.requestId, true), "resposta de antes do apagamento não avalia a linha nova");
        assertEquals(0, db.query("SELECT 1 FROM experiences WHERE feedback IS NOT NULL").size());
    }

    @Test void learningDiagnosticsAuthorizedCorrectionAndUndoToday() {
        int baseActive = ai.learning.summary().activeTotal();
        say("deixa esse texto mais curto");
        Response r = say("não, isso era um resumo");
        assertTrue(r.text.startsWith("Entendido"), r.text);
        tech.elonext.ai.learning.LearningEngine.Summary s = ai.learning.summary();
        assertEquals(baseActive + 1, s.activeTotal(), s.active.toString());
        assertEquals(1, (int) s.active.get("intent_example"));
        assertTrue(s.canarySize > 0 && s.canaryCorrect >= s.canaryBaseline - 2, "o canário protege as frases de verificação");
        ai.learning.setPaused(true);
        say("deixa esse outro texto menor");
        assertFalse(say("não, isso era um lembrete").text.startsWith("Entendido"), "pausado não aprende");
        ai.learning.setPaused(false);
        assertEquals(1, ai.learning.rollbackSince(0));
        s = ai.learning.summary();
        assertEquals(0, s.activeTotal());
        assertEquals(1, s.rolledBack, "o desfeito continua no histórico");
    }

    @Test void percentileIsNearestRank() {
        assertEquals(0, LocalEvidence.percentile(Collections.<Long>emptyList(), 50));
        assertEquals(30, LocalEvidence.percentile(Arrays.asList(10L, 20L, 30L, 40L, 50L), 50));
        assertEquals(50, LocalEvidence.percentile(Arrays.asList(10L, 20L, 30L, 40L, 50L), 95));
        assertEquals(10, LocalEvidence.percentile(Collections.singletonList(10L), 95));
    }
}
