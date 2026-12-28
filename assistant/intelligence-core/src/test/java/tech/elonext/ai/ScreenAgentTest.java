package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.agent.ScreenAgent.Node;

/** The taps on other apps: what is verified, what is refused, and that nothing goes on forever. */
class ScreenAgentTest {
    static final class Fake implements ScreenAgent.Screen {
        String app = "com.google.android.youtube", refuse;
        List<Node> nodes = new ArrayList<>();
        final List<String> did = new ArrayList<>();
        Runnable onClick = () -> {}, onScroll = () -> {};
        boolean accepts = true, writes = true;
        long clock;
        @Override public String app() { return app; }
        @Override public List<Node> nodes() { return new ArrayList<>(nodes); }
        @Override public boolean click(Node n) { did.add("click " + n.text); onClick.run(); return accepts; }
        @Override public boolean type(Node n, String t) { did.add("type " + t); if (writes) nodes.replaceAll(o -> o == n ? new Node(t, true, true, false, false, n.ref) : o); return true; }
        @Override public boolean scroll(Node n, boolean down) { did.add(down ? "down" : "up"); onScroll.run(); return true; }
        @Override public boolean global(String a) { did.add(a); return true; }
        @Override public String refuse(String a) { return refuse; }
        @Override public void pause(long ms) { clock += ms; }
        @Override public long now() { return clock; }
    }

    static Node button(String t) { return new Node(t, true, false, false, false, t); }
    static Node field(boolean password) { return new Node("", true, true, password, false, "campo" + password); }
    static final Node LIST = new Node("", false, false, false, true, "lista");
    final Fake s = new Fake();
    DeviceCommands.Result run(String... steps) { try { return new ScreenAgent(s, () -> false).run(null, "tech.elonext.ai", Arrays.asList(steps)); } catch (InterruptedException e) { throw new AssertionError(e); } }

    @Test void clicksThenTypesAndSaysWhatItSaw() {
        s.nodes.add(button("Buscar"));
        s.onClick = () -> s.nodes = new ArrayList<>(Collections.singletonList(field(false)));
        DeviceCommands.Result r = run("click:buscar", "type:gatos fofos");
        assertTrue(r.ok && r.verified, r.text);
        assertEquals("Toquei em buscar, escrevi \"gatos fofos\".", r.text);
    }

    @Test void aTapThatChangesNothingIsToldAndARefusedOneFails() {
        s.nodes.add(button("Curtir"));
        assertTrue(run("click:curtir").text.contains("a tela não mudou"));
        s.accepts = false;
        assertFalse(run("click:curtir").ok);
    }

    @Test void looksDownTheListALimitedNumberOfTimes() {
        s.nodes.add(LIST);
        DeviceCommands.Result r = run("click:Bateria");
        assertFalse(r.ok);
        assertTrue(s.did.size() < ScreenAgent.TRIES && s.clock <= ScreenAgent.LIMIT_MS, s.did.toString());
        s.did.clear();
        s.onScroll = () -> s.nodes = new ArrayList<>(Arrays.asList(LIST, button("Bateria")));
        assertTrue(run("click:Bateria").text.startsWith("Toquei em Bateria"));
    }

    @Test void neverTouchesPasswordsBanksPermissionsGamesNorItself() {
        s.nodes.add(field(true));
        assertTrue(run("type:segredo").text.contains("senha"));
        s.nodes = new ArrayList<>(Collections.singletonList(button("Continuar")));
        for (String p : Arrays.asList("com.nu.production", "com.itau", "br.com.bradesco", "com.google.android.apps.walletnfcrel", "com.google.android.permissioncontroller", "com.google.android.apps.authenticator2", "tech.elonext.ai")) {
            s.app = p;
            assertFalse(run("click:Continuar").ok, p);
        }
        s.app = "com.dts.freefireth"; s.refuse = "dentro de jogo eu não toco na tela";
        assertFalse(run("click:Continuar").ok);
        s.app = null;
        assertFalse(run("click:Continuar").ok);
        assertTrue(s.did.isEmpty(), s.did.toString());
        s.app = "com.dts.freefireth";
        assertTrue(run("home:").ok, "sair do jogo pode");
    }

    @Test void asksInsteadOfGuessing() {
        s.nodes.addAll(Arrays.asList(new Node("Editar", true, false, false, false, 1), new Node("Editar", true, false, false, false, 2)));
        assertTrue(run("click:Editar").text.contains("mais de um"));
        s.nodes = new ArrayList<>(Collections.singletonList(button("Continuar e pagar")));
        assertTrue(run("click:Continuar").text.contains("Continuar e pagar"));
        assertTrue(s.did.isEmpty());
        s.nodes = new ArrayList<>(Arrays.asList(new Node("Buscar", true, false, false, false, 7), new Node("Buscar", true, false, false, false, 7)));
        assertTrue(run("click:Buscar").ok, "o texto dentro do botão e o botão são um só");
    }

    @Test void waitsForTheAppAndStopsWhenCancelled() throws Exception {
        DeviceCommands.Result r = new ScreenAgent(s, () -> false).run("com.outro", "tech.elonext.ai", Collections.singletonList("click:x"));
        assertTrue(!r.ok && r.text.contains("não abriu a tempo") && s.did.isEmpty());
        s.nodes.add(LIST);
        assertEquals("Você cancelou.", new ScreenAgent(s, () -> true).run(null, "tech.elonext.ai", Collections.singletonList("click:x")).text);
        assertFalse(run("back:", "back:", "back:", "back:", "back:", "back:", "back:").ok);
    }
}
