package tech.elonext.ai;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.storage.Db;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.Callable;
import static org.junit.jupiter.api.Assertions.*;

/** Module 71: the process dies at every single write of a task; the database is opened again and the task goes on. */
class HalfDoneTasksTest {
    @TempDir File dir;
    private final List<String> ran = new ArrayList<>();
    private final long[] now = {1_798_000_000_000L};

    /** The process killed: not an Exception, so nothing in the core can catch it and tidy up. */
    private static final class Killed extends Error { private static final long serialVersionUID = 1L; Killed() { super("killed"); } }

    /** Real SQLite that stops the process before a chosen write. */
    private static final class DyingDb implements Db {
        final JdbcDb db; int left = Integer.MAX_VALUE;
        DyingDb(JdbcDb db) { this.db = db; }
        private void write() { if (left-- <= 0) { left = 0; throw new Killed(); } }
        @Override public void exec(String s, Object... a) { write(); db.exec(s, a); }
        @Override public long insert(String s, Object... a) { write(); return db.insert(s, a); }
        @Override public int update(String s, Object... a) { write(); return db.update(s, a); }
        @Override public List<Row> query(String s, Object... a) { return db.query(s, a); }
        @Override public <T> T transaction(Callable<T> b) {
            Killed[] k = {null};
            try { return db.transaction(() -> { try { return b.call(); } catch (Killed e) { k[0] = e; throw new RuntimeException(e); } }); }
            catch (RuntimeException e) { if (k[0] != null) throw k[0]; throw e; }
        }
    }

    private Intelligence open(Db db) {
        Intelligence ai = new Intelligence(db, () -> now[0], () -> ZoneId.of("America/Sao_Paulo"));
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return Collections.singletonMap("Spotify", "com.spotify.music"); }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe()); return new DeviceCommands.Result(true, "Feito."); }
        });
        return ai;
    }
    private Response say(Intelligence ai, String s) { now[0] += 5_000; return ai.handle(Request.text(s), null); }
    private JdbcDb file(String n) { return new JdbcDb("jdbc:sqlite:" + new File(dir, n)); }

    @Test void killedAtEveryWriteNoStepRunsTwiceAndNoneIsLost() throws Exception {
        List<String> all = Arrays.asList("silenciar o som", "iniciar um timer de 25 minutos", "abrir spotify");
        int deaths = 0, doubts = 0, halfway = 0;
        for (int at = 0; at < 200; at++) {
            ran.clear();
            JdbcDb raw = file("t" + at + ".db");
            DyingDb db = new DyingDb(raw);
            Intelligence ai = open(db);
            say(ai, "quando eu disser modo foco silencia o som coloca um timer de 25 minutos e abre o spotify");
            db.left = at;
            boolean died = false;
            try { say(ai, "modo foco"); } catch (Killed e) { died = true; }
            raw.close();
            if (!died) { assertEquals(all, ran); break; }
            deaths++;
            List<String> before = new ArrayList<>(ran);
            try (JdbcDb again = file("t" + at + ".db")) {
                Intelligence next = open(again);
                assertEquals(before, ran, "abrir de novo não executa nada sozinho");
                List<OpenTasks.Task> open = next.openTasks.unfinished();
                if (open.isEmpty()) {   // died before the task existed, or after its last step was settled
                    assertTrue(before.isEmpty() || before.equals(all), at + ": " + before);
                    continue;
                }
                halfway++;
                String half = say(next, "o que ficou pela metade?").text;
                assertTrue(half.contains("modo foco"), half);
                Response r = say(next, "continua o que estava fazendo");
                if (r.text.contains("não sei se chegou a acontecer")) {   // the timer, taken but never settled
                    doubts++;
                    assertEquals(before, ran, "na dúvida, pergunta antes");
                    r = say(next, before.contains(all.get(1)) ? "pula" : "faz de novo");
                }
                assertEquals(Response.Route.PLAN, r.route, at + ": " + r);
                assertEquals(1, Collections.frequency(ran, all.get(1)), at + ": o timer é criado uma vez só: " + ran);
                assertTrue(ran.containsAll(all), at + ": " + ran);
                assertTrue(next.openTasks.unfinished().isEmpty(), at + ": terminou");
                int n = ran.size();
                say(next, "o que ficou pela metade?"); assertEquals(n, ran.size());
            }
        }
        assertTrue(deaths > 10 && halfway > 6 && doubts > 0, deaths + " mortes, " + halfway + " pela metade, " + doubts + " dúvidas");
    }

    @Test void aSensitiveStepIsAskedAgainAfterTheRestart() throws Exception {
        try (JdbcDb db = file("s.db")) {
            Intelligence ai = open(db);
            say(ai, "quando eu disser aviso geral silencia o som e liga para 71 99999-1234"); say(ai, "sim");
            assertEquals(Response.Route.CLARIFY, say(ai, "aviso geral").route);
        }
        try (JdbcDb db = file("s.db")) {
            Intelligence ai = open(db);
            ran.clear();
            say(ai, "confirmo");
            assertTrue(ran.isEmpty(), "uma confirmação de antes do reinício não vale");
            Response r = say(ai, "continua o que você estava fazendo");
            assertEquals(Response.Route.CLARIFY, r.route, r.toString()); assertTrue(ran.isEmpty(), "sem som repetido nem ligação sem confirmar");
            say(ai, "confirmo"); assertEquals(1, ran.size()); assertTrue(ran.get(0).contains("discador"));
        }
    }

    @Test void cancelEndsItAndNothingLeftSaysSo() throws Exception {
        try (JdbcDb db = file("c.db")) {
            Intelligence ai = open(db);
            assertTrue(say(ai, "o que ficou pela metade?").text.contains("Não tem nada"));
            long t = ai.openTasks.begin("pedido", "abre e conta", Arrays.asList("silencia o som", "calcule 2 mais 3"));
            ai.openTasks.start(t, 0); ai.openTasks.step(t, 0, OpenTasks.DONE, "");
            ai = open(db);
            assertTrue(say(ai, "cancela a tarefa pela metade").text.startsWith("Cancelei"));
            assertTrue(ai.openTasks.unfinished().isEmpty());
        }
    }

    @Test void aCompoundRequestIsAlsoPickedUp() throws Exception {
        try (JdbcDb db = file("p.db")) {
            Intelligence ai = open(db);
            say(ai, "calcule 2 mais 3 e depois converta 5 km em metros");
            assertTrue(ai.openTasks.unfinished().isEmpty());
            long t = ai.openTasks.begin("pedido", "conta e conversão", Arrays.asList("calcule 2 mais 3", "converta 5 km em metros"));
            ai.openTasks.start(t, 0); ai.openTasks.step(t, 0, OpenTasks.DONE, ""); ai.openTasks.start(t, 1);
            ai = open(db);
            Response r = say(ai, "continua o que estava fazendo");
            assertTrue(r.text.contains("5.000") || r.text.contains("5000"), r.text);
            assertFalse(r.text.contains("resultado é 5."), "a conta já feita não se repete");
        }
    }

    @Test void aStepIsTakenOnlyOnce() {
        OpenTasks o = new OpenTasks(migrated(), () -> now[0]);
        long t = o.begin("pedido", "x", Collections.singletonList("silencia o som"));
        assertTrue(o.start(t, 0)); assertFalse(o.start(t, 0), "em andamento");
        o.step(t, 0, OpenTasks.DONE, ""); assertFalse(o.start(t, 0), "feito");
        assertNotEquals(o.get(t).steps.get(0).key, o.get(o.begin("pedido", "x", Collections.singletonList("silencia o som"))).steps.get(0).key);
    }
    private static JdbcDb migrated() { JdbcDb d = JdbcDb.memory(); tech.elonext.ai.storage.Schema.migrate(d); return d; }
}
