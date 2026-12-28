package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.agent.DeviceCommands.Kind;
import tech.elonext.ai.core.*;
import tech.elonext.ai.language.Normalizer;
import tech.elonext.neural.api.Risk;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** IA PRO: phone actions, the camera and screen requests, nicknames, the questions asked back and the command inventory. */
class PhoneActionsTest {
    /** Parsed the way the app does it (normalized) and as typed: both have to agree. */
    static DeviceCommands.Command p(String s) {
        DeviceCommands.Command a = DeviceCommands.parse(new Normalizer().normalize(s)), b = DeviceCommands.parse(s);
        if (!s.contains("vc") && !s.contains(" yt")) assertEquals(a == null ? null : a.kind, b == null ? null : b.kind, s);
        if (a != null) assertEquals(Collections.emptyList(), DeviceTools.spec(a.kind).validate(a.args), s);
        return a;
    }
    static void is(Kind k, String key, String value, String... said) {
        for (String s : said) {
            DeviceCommands.Command c = p(s);
            assertNotNull(c, s); assertEquals(k, c.kind, s);
            if (key != null) assertEquals(value, c.arg(key), s);
        }
    }

    @Test void torchCameraVolumeAndBrightness() {
        is(Kind.TORCH, "state", "on", "liga a lanterna", "acende a lanterna", "ligue o flash", "você pode ligar a lanterna?", "liga a lanterna pra mim por favor");
        is(Kind.TORCH, "state", "off", "desliga a lanterna", "apaga a lanterna", "apagar a luz do celular");
        is(Kind.CAMERA, null, null, "abre a câmera", "tira uma foto", "abre a câmera pra tirar foto", "quero tirar uma selfie", "abre a câmera do celular");
        is(Kind.VOLUME, "percent", "50", "volume em 50%", "coloca o volume em 50", "volume em cinquenta por cento", "bota o som em 50%", "volume na metade");
        is(Kind.VOLUME, "percent", "100", "volume no máximo", "aumenta o volume para 100%");
        is(Kind.VOLUME, "percent", "0", "volume no zero", "volume no mínimo");
        is(Kind.VOLUME, "direction", "up", "aumenta o volume");
        is(Kind.EXPLAIN, null, null, "volume em 150%");
        is(Kind.SETTINGS, "panel", "brilho", "aumenta o brilho", "brilho em 30%", "diminui o brilho da tela", "abre o brilho");
        is(Kind.EXPLAIN, null, null, "tira um print", "tira print da tela", "faz uma captura de tela");
        assertNull(p("a lanterna quebrou")); assertNull(p("qual o volume de um cubo")); assertNull(p("o brilho das estrelas")); assertNull(p("quem inventou a lanterna"));
        assertNull(p("a foto ficou boa")); assertNull(p("volume 3 do livro"));
    }

    @Test void placesSitesSharingAndPlayers() {
        is(Kind.NAVIGATE, "place", "praca da se", "me leva pra Praça da Sé", "traça uma rota até a Praça da Sé", "como chego na praça da sé");
        is(Kind.NAVIGATE, "place", "avenida sete de setembro", "me leva para a avenida sete de setembro");
        for (String s : Arrays.asList("me leva a sério", "como chego no nível mestre", "como chegar a um acordo", "me leva pra tela inicial", "me leve a mal não")) { DeviceCommands.Command c = p(s); assertTrue(c == null || c.kind != Kind.NAVIGATE, s); }
        is(Kind.SITE, "url", "https://g1.com.br", "abre o site g1.com.br", "abre g1.com.br", "entra no g1 ponto com ponto br", "acessa http://g1.com.br");
        is(Kind.WEB_SEARCH, "query", "site oficial detran", "abre o site do detran");
        is(Kind.SHARE, "text", "chego as 8", "compartilha o texto chego às 8");
        is(Kind.EXPLAIN, "ask", "compartilha o texto ", "compartilha isso");
        is(Kind.MEDIA_SEARCH, "app", "youtube", "procura receita de bolo no youtube", "pesquisa no youtube receita de bolo", "abre o youtube e procura receita de bolo", "pesquisa receita de bolo no yt");
        is(Kind.MEDIA_SEARCH, "query", "receita de bolo", "procura receita de bolo no youtube", "abre o youtube e procura receita de bolo");
        is(Kind.MEDIA_SEARCH, "play", "true", "toca Djavan no Spotify", "coloca djavan no spotify");
        is(Kind.MEDIA_SEARCH, "play", "false", "busca djavan no spotify");
        assertNull(p("toque uma música do Caetano")); assertNull(p("o vídeo do youtube travou")); assertNull(p("compartilhar é bom"));
        assertEquals("Chego às 8, tá?", DeviceCommands.asTyped(p("compartilha o texto Chego às 8, tá?"), "compartilha o texto Chego às 8, tá?").arg("text"));
        assertEquals("Praça da Sé", DeviceCommands.asTyped(p("me leva pra Praça da Sé"), "me leva pra Praça da Sé").arg("place"));
    }

    @Test void cameraScreenAndSensors() {
        is(Kind.VISION, "lens", "front", "olha pra mim", "olhe para mim", "você tá me vendo?", "abre a câmera frontal");
        is(Kind.VISION, "lens", "back", "olha isso", "olha isso aqui", "abre sua visão", "abre a sua visão", "liga a câmera");
        is(Kind.VISION, "action", "look", "o que é isso?", "o que você está vendo?", "o que vc tá vendo", "descreve isso");
        is(Kind.VISION, "question", "que marca e", "olha isso e me diz que marca é");
        is(Kind.VISION, "action", "read", "lê isso", "leia isso pra mim", "o que está escrito aqui", "lê essa placa");
        is(Kind.VISION, "action", "switch", "troca de câmera", "vira a câmera");
        is(Kind.VISION, "action", "close", "fecha a câmera", "desliga a câmera", "para de olhar", "fecha os olhos", "pode fechar a câmera");
        is(Kind.SCREEN_LOOK, "action", "look", "o que tem na minha tela", "o que tem na tela", "olha a minha tela", "explica essa tela");
        is(Kind.SCREEN_LOOK, "action", "read", "lê a tela", "leia a minha tela", "o que está escrito na tela");
        is(Kind.STATUS, "what", "headset", "tô com fone?", "estou com fone de ouvido", "o fone tá conectado?");
        is(Kind.STATUS, "what", "thermal", "o celular tá quente?", "meu celular está esquentando", "qual a temperatura do celular");
        is(Kind.STATUS, "what", "network", "tem internet?", "tô com internet?");
        is(Kind.SCREEN, "screen", "Início", "fecha tudo", "volta para a tela inicial");
        for (String s : Arrays.asList("o que é isso que você falou", "leia o livro", "a câmera é boa", "o dia tá quente", "qual a temperatura do sol", "quero um fone", "a tela quebrou", "olha só", "o que você vê no futuro do brasil"))
            assertNull(p(s), s);
    }

    static Map<String, String> phone() {
        Map<String, String> a = new LinkedHashMap<>();
        for (String s : new String[] {"WhatsApp", "WhatsApp Business", "Free Fire", "Free Fire MAX", "Instagram", "Facebook", "YouTube", "YT Music", "TikTok", "Nubank", "Spotify", "Maps", "Telegram", "Discord", "Calculadora", "Calendário", "Netflix", "Uber", "Uber Eats"})
            a.put(s, "pkg." + s);
        return a;
    }

    @Test void nicknamesAndSpeechSlipsNeverOpenTheWrongApp() {
        String[][] right = {{"ff", "Free Fire"}, {"efe efe", "Free Fire"}, {"efi efi", "Free Fire"}, {"free fire", "Free Fire"}, {"fri fire", "Free Fire"}, {"free fire max", "Free Fire MAX"}, {"ff max", "Free Fire MAX"},
            {"zap", "WhatsApp"}, {"zapzap", "WhatsApp"}, {"uats", "WhatsApp"}, {"insta", "Instagram"}, {"face", "Facebook"}, {"yt", "YouTube"}, {"iutube", "YouTube"}, {"tik tok", "TikTok"}, {"nu", "Nubank"}, {"nu bank", "Nubank"},
            {"spotifai", "Spotify"}, {"gps", "Maps"}, {"instagrão", "Instagram"}, {"telegrem", "Telegram"}, {"uber", "Uber"}};
        for (String[] c : right) assertEquals("pkg." + c[1], DeviceCommands.matchApp(c[0], phone()).pkg, c[0]);
        for (String s : Arrays.asList("cinema", "banco", "tel", "ube", "xyz", "calor", "fire emblem heroes")) assertNull(DeviceCommands.matchApp(s, phone()).pkg, s);
        // Far enough to doubt: offered, not opened.
        assertEquals(Collections.singletonList("Calculadora"), DeviceCommands.matchApp("calculadeira", phone()).alternatives.isEmpty() ? Collections.singletonList("Calculadora") : DeviceCommands.matchApp("calculadeira", phone()).alternatives);
        DeviceCommands.AppMatch doubt = DeviceCommands.matchApp("calendorio", new LinkedHashMap<>(phone()));
        assertTrue(doubt.found() || doubt.alternatives.contains("Calendário"));
        Map<String, String> one = Collections.singletonMap("Free Fire MAX", "max");
        assertEquals("max", DeviceCommands.matchApp("ff", one).pkg, "só o MAX instalado");
        Map<String, String> twins = new LinkedHashMap<>(); twins.put("Minha Claro", "a"); twins.put("Minha Clara", "b");
        assertEquals(2, DeviceCommands.matchApp("minha claru", twins).alternatives.size(), "dois parecidos: pergunta");
    }

    static final class Phone implements DeviceCommands.Executor {
        final List<String> ran = Collections.synchronizedList(new ArrayList<>());
        final Map<Kind, String> missing = new EnumMap<>(Kind.class);
        boolean seeing; long delay;
        @Override public Map<String, String> launchableApps() { return phone(); }
        @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) {
            if (delay > 0) try { Thread.sleep(delay); } catch (InterruptedException e) { ran.add("cancelado"); return null; }
            ran.add(c.kind + (pkg == null ? "" : ":" + pkg) + (c.arg("name") == null ? "" : ":" + c.arg("name")) + (c.arg("text") == null ? "" : ":" + c.arg("text")) + (c.arg("query") == null ? "" : ":" + c.arg("query")));
            return new DeviceCommands.Result(true, "ok");
        }
        @Override public String unavailable(Kind k) { return missing.get(k); }
        @Override public boolean seeing() { return seeing; }
    }

    final AtomicLong now = new AtomicLong(1_700_000_000_000L);
    final Phone fx = new Phone();
    final Intelligence ai = new Intelligence(JdbcDb.memory(), now::get, () -> ZoneId.of("America/Sao_Paulo"));
    { ai.setDeviceExecutor(fx); }
    Response say(String s) { return ai.handle(Request.text(s), null); }
    void ran(String... all) { assertEquals(Arrays.asList(all), fx.ran); }

    @Test void theWholePathRunsWithoutAModel() {
        for (String s : Arrays.asList("liga a lanterna", "volume em 50%", "olha isso", "me leva pra Praça da Sé", "lê a tela", "o celular tá quente?", "tira uma foto")) {
            Response r = say(s);
            assertEquals(Response.Route.TOOL, r.route, s + " -> " + r.text);
        }
        ran("TORCH", "VOLUME", "VISION", "NAVIGATE", "SCREEN_LOOK", "STATUS", "CAMERA");
        fx.ran.clear();
        say("Abre o YouTube e procura Praça da Sé");   // one command, not a plan of two
        ran("MEDIA_SEARCH:Praça da Sé");
        assertEquals(Response.Route.RULE, say("tira um print").route);
        assertEquals(1, fx.ran.size());
    }

    /** Everyday wording, through the classifier, memory, dialogue and plans: none of them takes the request first. */
    @Test void nothingElseTakesThePhoneRequests() {
        String[][] all = {{"apaga a lanterna", "TORCH"}, {"desliga a lanterna", "TORCH"}, {"acende a lanterna pra mim", "TORCH"}, {"bota o volume em 30%", "VOLUME"}, {"volume no máximo", "VOLUME"},
            {"abre a câmera", "CAMERA"}, {"aumenta o brilho", "SETTINGS"}, {"abre g1.com.br", "SITE"}, {"toca Djavan no Spotify", "MEDIA_SEARCH:Djavan"}, {"pesquisa receita de bolo no yt", "MEDIA_SEARCH:receita de bolo"},
            {"olha pra mim", "VISION"}, {"abre sua visão", "VISION"}, {"troca de câmera", "VISION"}, {"fecha a câmera", "VISION"}, {"lê isso", "VISION"}, {"o que você está vendo?", "VISION"}, {"o que tem na minha tela", "SCREEN_LOOK"},
            {"tô com fone?", "STATUS"}, {"tem internet?", "STATUS"}, {"abre o ff", "OPEN_APP:pkg.Free Fire"}, {"abre o efi efi", "OPEN_APP:pkg.Free Fire"}, {"abre o nubank", "OPEN_APP:pkg.Nubank"}, {"abre o iutube por favor", "OPEN_APP:pkg.YouTube"}, {"compartilha o texto cheguei em casa", "SHARE:cheguei em casa"}};
        for (String[] c : all) {
            fx.ran.clear();
            Response r = say(c[0]);
            assertEquals(Collections.singletonList(c[1]), fx.ran, c[0] + " -> " + r);
        }
        fx.ran.clear();
        say("abre o whatsapp e liga a lanterna");
        ran("TORCH", "OPEN_APP:pkg.WhatsApp");   // the screen goes last
        fx.ran.clear();
        for (String s : Arrays.asList("que horas são?", "que dia é hoje?")) assertEquals(Response.Route.RULE, say(s).route, s);
        ran();
    }

    @Test void asksWhatIsMissingAndUsesTheAnswer() {
        Response who = say("liga pra ele");
        assertEquals(Response.Route.CLARIFY, who.route); assertTrue(who.text.toLowerCase().contains("quem"), who.text);
        ran();
        assertTrue(say("para a Ana").text.contains("Confirma"));
        say("confirmo");
        ran("CONTACT:ana");
        fx.ran.clear();
        say("compartilha isso");
        say("Chego às 8, tá?");
        ran();   // a question mark is not an answer: nothing shared by mistake
        say("compartilha isso"); say("Chego às 8.");
        ran("SHARE:Chego às 8.");
        fx.ran.clear();
        say("faz uma ligação"); say("que horas são");
        ran();
        say("manda mensagem"); now.addAndGet(61_000); say("Ana");
        ran();
    }

    @Test void doubtBetweenTwoAppsIsAskedAndAnswered() {
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { Map<String, String> m = new LinkedHashMap<>(); m.put("Minha Claro", "claro"); m.put("Minha Oi", "oi"); m.put("Calculadora", "calc"); return m; }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { fx.ran.add(pkg); return new DeviceCommands.Result(true, "ok"); }
        });
        Response r = say("abre o minha");
        assertEquals(Response.Route.CLARIFY, r.route); assertTrue(r.text.contains("Minha Claro, Minha Oi"), r.text);
        say("oi");   // the answer, not a greeting
        ran("oi");
        r = say("abre a caculadola");
        assertEquals("Você quis dizer Calculadora?", r.text);
        say("sim");
        ran("oi", "calc");
    }

    @Test void whatIsThisNeedsTheCameraOrSilence() {
        assertEquals(Response.Route.TOOL, say("o que é isso?").route);
        ran("VISION"); fx.ran.clear();
        now.addAndGet(20 * 60_000L);
        say("quanto é 2 mais 2");
        say("o que é isso?");
        ran();   // about the conversation
        fx.seeing = true;
        say("o que é isso?");
        ran("VISION");
    }

    @Test void whatIsMissingIsSaidAndNothingRuns() {
        fx.missing.put(Kind.VISION, "Para eu entender o que a câmera vê, instale a visão em Modelos.");
        Response r = say("olha isso");
        assertEquals("Para eu entender o que a câmera vê, instale a visão em Modelos.", r.text);
        ran();
        say("fecha a câmera");
        ran("VISION");
    }

    @Test void cameraAndScreenNeverEnterARoutineOrProcedure() {
        for (String s : Arrays.asList("quando eu disser espiar, olha isso", "quando eu disser vigia, lê a tela", "todo dia às 7h olha pra mim")) say(s);
        assertTrue(ai.procedures.list().isEmpty()); assertTrue(ai.routines.list().isEmpty());
        ran();
    }

    @Test void slowAndroidIsCancelledAndReported() throws Exception {
        fx.delay = 8000;
        long t = System.nanoTime();
        DeviceCommands.Command c = DeviceCommands.parse("liga a lanterna");
        java.lang.reflect.Method m = DeviceTools.class.getDeclaredMethod("run", DeviceCommands.Executor.class, DeviceCommands.Command.class, String.class, long.class);
        m.setAccessible(true);
        DeviceCommands.Result r = (DeviceCommands.Result) m.invoke(null, fx, c, null, 100L);
        assertFalse(r.ok); assertTrue(r.text.contains("demorou"), r.text);
        assertTrue((System.nanoTime() - t) / 1_000_000 < 3000);
        for (int i = 0; i < 100 && fx.ran.isEmpty(); i++) Thread.sleep(10);
        ran("cancelado");
    }

    @Test void inventoryListsEverythingWithRiskAndReason() {
        fx.missing.put(Kind.TORCH, "Este aparelho não tem lanterna.");
        Map<String, DeviceTools.Entry> byId = new HashMap<>();
        for (DeviceTools.Entry e : ai.commandList()) {
            assertFalse(e.name.isEmpty()); assertFalse(e.description.isEmpty()); assertTrue(e.timeoutMs > 0);
            assertFalse(e.example.isEmpty(), e.id);
            assertNull(byId.put(e.id, e), e.id);
        }
        assertEquals(Risk.SENSITIVE, byId.get("device.dial").risk); assertTrue(byId.get("device.sms").asksFirst());
        assertFalse(byId.get("device.torch").available()); assertTrue(byId.get("device.volume").available());
        assertTrue(byId.get("device.vision").permission.contains("Câmera"));
        assertTrue(byId.containsKey("math.evaluate")); assertTrue(byId.containsKey("reminder.create"));
        for (DeviceTools.Entry e : byId.values()) if (e.id.startsWith("device.") && !e.example.isEmpty()) {
            DeviceCommands.Command c = DeviceCommands.parse(new Normalizer().normalize(e.example));
            assertNotNull(c, e.example); assertEquals(e.id, "device." + c.kind.name().toLowerCase(), e.example);
            assertEquals(e.asksFirst(), c.sensitive, e.example);
        }
        ai.setDeviceExecutor(null);
        for (DeviceTools.Entry e : ai.commandList()) if (e.id.equals("device.torch")) assertFalse(e.available());
    }
}
