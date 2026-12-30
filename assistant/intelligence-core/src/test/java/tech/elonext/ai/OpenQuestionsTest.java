package tech.elonext.ai;

import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.CentralSource;
import static org.junit.jupiter.api.Assertions.*;

/** "Há uma pergunta esperando" vem do que o núcleo guarda, em todas as origens; nunca das palavras do texto. */
class OpenQuestionsTest {
    private final AtomicLong now = new AtomicLong(1_798_000_000_000L);
    private final List<String> ran = new ArrayList<>(), sent = new ArrayList<>();
    private final AutonomousKnowledgeTest.FakeWeb web = new AutonomousKnowledgeTest.FakeWeb();
    private Intelligence ai;

    @BeforeEach void up() {
        ai = new Intelligence(JdbcDb.memory(), now::get, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return Collections.singletonMap("Nubank Empresas", "com.nu"); }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe()); return new DeviceCommands.Result(true, "Feito."); }
        });
    }
    private Response say(String s) { now.addAndGet(2_000); return ai.handle(Request.text(s), null); }
    private Response hear(String s) { now.addAndGet(2_000); return ai.handle(Request.spoken(s), null); }

    /** Every kind has a way to be asked; a new one without it does not compile or fails here. */
    private Response ask(Asked.Kind k) {
        switch (k) {
            case HEARD: return hear("Atuvar modos silencioso.");
            case APP: return say("abre o nubanc empresaz");
            case DOUBT: {
                long t = ai.openTasks.begin("comando", "foco", Arrays.asList("coloca um timer de 25 minutos", "silencia o som"));
                ai.openTasks.step(t, 0, "started", ""); ai.openTasks.recover();
                return say("continua o que estava fazendo");
            }
            case FORGET: say("lembra que minha vó se chama Rosa"); return say("esquece tudo sobre a minha vó");
            case DEVICE: return say("liga para 71 99999-1234");
            case STEP: say("quando eu disser aviso geral silencia o som e liga para 71 99999-1234"); say("sim"); ran.clear(); return say("aviso geral");
            case PLAN: return say("silencia o som, depois coloca um timer de 25 minutos e depois liga a lanterna");
            case LESSON: return say("quando eu disser aviso geral silencia o som e liga para 71 99999-1234");
            case ONLINE: ai.setOnlineSource(web); ai.setOnlineSearch(true); return say("Qual é a capital da Groenlândia?");
            case SEND: ai.setCentral(new CentralSource() {
                @Override public boolean ready() { return true; }
                @Override public Answer ask(String q, java.util.function.Consumer<String> l) { return null; }
                @Override public boolean talks() { return true; }
                @Override public Answer talk(String q, List<String[]> h, String l) { sent.add(q); return null; }
            }); return say("traduz para o inglês: meu e-mail é rosa@exemplo.com, me escreve");
            default: throw new AssertionError(k + " sem origem no teste");
        }
    }

    @ParameterizedTest @EnumSource(Asked.Kind.class) void everyOriginIsAnOpenQuestionWithWordsThatAnswerIt(Asked.Kind k) {
        Response r = ask(k);
        assertNotNull(r.asked, k + " não ficou como pergunta aberta: " + r);
        assertEquals(k, r.asked.kind, r.toString()); assertEquals(r.text, r.asked.text); assertSame(r.asked, ai.asked());
        assertTrue(ai.left(r.asked) >= 55_000, k + ": " + ai.left(r.asked));
        int done = ran.size() + sent.size() + web.queries.size();
        assertEquals(k.touch, ai.touchFor(k.yes) != null, k + ": o sim falado");
        assertNull(ai.touchFor("que horas são"));
        Response a = say(k.yes);
        assertEquals(0, ai.left(r.asked), k + ": a palavra do botão não respondeu: " + a);
        if (k == Asked.Kind.FORGET) assertTrue(a.text.startsWith("Pronto, esqueci"), a.text);
        else if (k == Asked.Kind.LESSON) assertTrue(a.text.startsWith("Aprendi"), a.text);
        else assertTrue(ran.size() + sent.size() + web.queries.size() > done, k + ": o sim não fez nada: " + a);
    }

    @ParameterizedTest @EnumSource(Asked.Kind.class) void theNoDoesNothingAndTheTimeIsRespected(Asked.Kind k) {
        Response r = ask(k);
        int done = ran.size() + sent.size() + web.queries.size();
        say(k.no);
        assertEquals(0, ai.left(r.asked), k + ": o não não fechou a pergunta");
        assertFalse(ran.size() + sent.size() + web.queries.size() > done && k != Asked.Kind.DOUBT, k + ": " + ran);   // skipping goes on with the rest
        up(); ran.clear(); sent.clear(); web.queries.clear();
        ask(k); now.addAndGet(k == Asked.Kind.LESSON ? 181_000 : 121_000);
        assertNull(ai.asked(), k + " passou do prazo"); assertNull(ai.touchFor(k.yes));
    }

    @Test void withoutAQuestionNoYesNeedsAnything() {
        for (String s : new String[] {"sim", "confirmo", "pode apagar", "pode enviar", "pode pesquisar", "faz"}) assertNull(ai.touchFor(s), s);
        assertNull(say("quanto é dois mais dois").asked);
        assertNull(say("quando eu disser descanso").asked, "falta dizer o que fazer: não é sim ou não");
    }

    /** What was asked back is not a way around: the sim of "você quis dizer" is that order, and what is sensitive asks for itself. */
    @Test void theSpokenYesToWhatWasHeardStillAsksForWhatIsSensitive() {
        ask(Asked.Kind.DEVICE);
        assertNotNull(ai.touchFor("Pode ligar.")); assertNotNull(ai.touchFor("Elonext, confirmo")); assertNull(ai.touchFor("não"));
        assertTrue(ran.isEmpty());
    }
}
