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
        assertNull(ai.asked(), k + " passou do prazo"); assertFalse(unchecked(k.yes).needsTouch());
    }

    @Test void withoutAQuestionNoYesNeedsAnything() {
        for (String s : new String[] {"sim", "confirmo", "pode apagar", "pode enviar", "pode pesquisar", "faz"}) assertFalse(unchecked(s).needsTouch(), s);
        assertNull(say("quanto é dois mais dois").asked);
        assertNull(say("quando eu disser descanso").asked, "falta dizer o que fazer: não é sim ou não");
    }

    private Response unchecked(String s) { now.addAndGet(2_000); return ai.handle(Request.spoken(s).withVoiceUnchecked(), null); }
    /** What acted, was erased, learned or left the phone; a sentence of its own sent to the central is another request. */
    private int done(Response r) {
        int kept = 0;
        for (String t : sent) if (t.contains("traduz")) kept++;
        return ran.size() + kept + web.queries.size() + (r.route == Response.Route.MEMORY && tech.elonext.ai.language.Intents.FORGET.equals(r.intent) || r.text.toLowerCase(Locale.ROOT).startsWith("aprendi o comando") ? 1 : 0);
    }

    /** Everything the core takes off a sentence before reading it, alone and together. */
    private static final String[] AROUND = {
        "%s", "%s.", "Elonext, %s", "Jarvis %s", "uh, %s", "hum %s hum", "%s, por favor", "%s mano", "ei mano, %s", "oxe, %s", "tá bom, %s", "então %s",
        "mudando de assunto, %s", "mudando o assunto: %s", "trocando de assunto, %s", "em outro assunto, %s", "outro assunto: %s", "sobre outro assunto, %s", "falando em outra coisa, %s",
        "vamos falar de outra coisa, %s", "agora outra coisa, %s", "outra coisa: %s",
        "na verdade, %s", "na verdade %s", "quer dizer, %s", "quis dizer, %s", "eu quis dizer %s", "ou melhor, %s", "corrigindo: %s", "digo, %s", "errei, %s", "não, %s", "não é isso, é %s",
        "responde em maiúsculas: %s", "me diga em letras maiúsculas: %s", "responda só com o número: %s", "responda em até três palavras: %s", "me lembra o que significa %s",
        "Elonext, mudando de assunto, %s", "Jarvis, responde em maiúsculas: %s", "responde em maiúsculas: mudando de assunto, %s", "responde em maiúsculas: responda só com o número: %s",
        "mudando de assunto, na verdade, %s", "uh, Elonext, responde em maiúsculas: na verdade, %s", "faz isso: %s", "eu disse %s", "\"%s\""};

    @ParameterizedTest @EnumSource(Asked.Kind.class) void theYesOfAVoiceNobodyCheckedNeverActsWhateverIsSaidAroundIt(Asked.Kind k) {
        if (!k.touch) { up(); Response q = ask(k); assertFalse(unchecked(k.yes).needsTouch()); assertEquals(0, ai.left(q.asked)); return; }
        Set<String> acted = new LinkedHashSet<>();
        for (String way : AROUND) for (String yes : new LinkedHashSet<>(Arrays.asList(k.yes, k == Asked.Kind.SEND ? "pode" : k == Asked.Kind.ONLINE ? "pesquisa" : k == Asked.Kind.LESSON ? "confirmo" : "pode"))) {
            String said = String.format(way, yes);
            up(); ask(k); int was = done(NOTHING);
            boolean acts = done(hear(said)) > was;     // with the filter off, or the voice compared, all is as it was
            if (acts) acted.add(way);
            up(); Response q = ask(k); was = done(NOTHING);
            Response r = unchecked(said);
            assertEquals(was, done(r), k + " agiu sem toque: " + said + " -> " + r);
            assertEquals(acts, r.needsTouch(), k + ": " + said + " -> " + r);
            if (!acts) continue;
            assertSame(q.asked, r.asked); assertSame(q.asked, ai.asked()); assertTrue(ai.left(q.asked) > 0, said);
            assertTrue(unchecked(said).needsTouch(), "a segunda vez: " + said);
            r = say(k.yes);
            assertTrue(done(r) > was, k + ": o toque não valeu depois de " + said + ": " + r);
        }
        assertTrue(acted.containsAll(Arrays.asList("%s", "Elonext, %s", "responde em maiúsculas: %s")), k + ": " + acted);
        if (k == Asked.Kind.DEVICE || k == Asked.Kind.PLAN || k == Asked.Kind.ONLINE) assertTrue(acted.contains("mudando de assunto, %s"), k + ": " + acted);
    }
    private static final Response NOTHING = new Response("", Response.Route.RULE, "", null, 1, null, null, null, null, 0, null);

    /** What was asked back is not a way around: the sim of "você quis dizer" is that order, and what is sensitive asks for itself. */
    @Test void theSpokenYesToWhatWasHeardStillAsksForWhatIsSensitive() {
        ask(Asked.Kind.DEVICE);
        assertTrue(unchecked("Pode ligar.").needsTouch()); assertTrue(ran.isEmpty());
        assertFalse(unchecked("não").needsTouch()); assertTrue(ran.isEmpty()); assertNull(ai.asked());
    }
}
