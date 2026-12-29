package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.governor.DeviceSnapshot;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T67: "abre o WhatsApp" as the recognizer (Parakeet, five synthetic voices) really wrote it, up to the call to Android. */
class MisheardOrdersTest {
    private final List<String> ran = new ArrayList<>();
    private String said;

    private String run(String text) {
        ran.clear();
        ZonedDateTime at = ZonedDateTime.of(2026, 12, 22, 19, 0, 0, 0, ZoneId.of("America/Sao_Paulo"));
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> at.toInstant().toEpochMilli(), at::getZone);
        ai.setDevice(() -> new DeviceSnapshot(7680, 4000, false, 0, 80, false, false, false, 8, 216));
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() {
                Map<String, String> m = new TreeMap<>();
                for (String a : new String[] {"\u200eWhatsApp", "Free Fire", "Instagram", "YouTube", "Spotify", "Nubank", "Câmera", "Calculadora", "Relógio", "Galeria", "Chrome", "Conta Azul"}) m.put(a, a.replaceAll("\\p{Cf}", ""));
                return m;
            }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) {
                ran.add(pkg != null ? pkg : c.kind + ":" + c.args.values());
                return new DeviceCommands.Result(true, "Pedi ao Android para " + c.describe() + ".");
            }
        });
        Response r = ai.handle(Request.text(text), null);
        said = r.text;
        return ran.isEmpty() ? null : String.join("+", ran);
    }

    @Test void theOwnersFiveSentences() {
        for (String s : new String[] {"Abre o WhatsApp.", "Abre o Zap.", "Abre o WPP.", "Entra no WhatsApp.", "IT, abre o WhatsApp."}) assertEquals("WhatsApp", run(s), s);
        assertEquals("Pedi ao Android para abrir WhatsApp.", said);
    }

    @Test void whatTheRecognizerWroteForThem() {
        for (String s : new String[] {"Abri o WhatsApp.", "Abriu o WhatsApp.", "Aria o WhatsApp.", "Abri o Wpp.", "Abre o WP.", "Abre o WPC.", "Abre os API.", "Abre usar.", "Abriu zapy.", "Абрію зап.", "E te abriu o WhatsApp.",
                "E T. Abriu o WhatsApp.", "E T abriu o WhatsApp.", "I T. Abre o WhatsApp.", "Elonest abri o WhatsApp.", "Elonec te abriu o WhatsApp.", "Euneste abriu o WhatsApp.", "Pelo Neste abriu o WhatsApp.", "Eloneque Ste abre o WhatsApp.",
                "Pelonex te abre o WhatsApp.", "Elock este abre o WhatsApp.", "Elonese, abre o WhatsApp.", "Abre o What's App.", "Abre o What's Up.", "Abre o W P P.", "abre o dáblio pê pê", "Abri Zap", "Абри ватсап.", "Абри у вашап.", "Іте, абри у ватсап.", "Абри у, а чи запи.", "Абрів запіль."})
            assertEquals("WhatsApp", run(s), () -> s + " -> " + said);
    }

    @Test void theOtherAppsHadTheSameDefect() {
        String[][] cases = {{"Abriu o YouTube.", "YouTube"}, {"Abri o YouTube.", "YouTube"}, {"Abri o Insta.", "Instagram"}, {"Elonest abriu Free Feed.", "Free Fire"}, {"Elonest abriu Free Fearing.", "Free Fire"}, {"Pelo Neste, abri o Free Fear.", "Free Fire"},
            {"Абри ютубис.", "YouTube"}, {"Eloneste abriu Frifiri.", "Free Fire"}, {"Abre o Fee Fire.", "Free Fire"}, {"Eloness, abre o Feefee.", "Free Fire"}, {"Abre o Free Fires.", "Free Fire"}, {"Eonest abriu o FF.", "Free Fire"}, {"Euneste, abre o UFF.", "Free Fire"}, {"Pelo Nest abre o F F.", "Free Fire"},
            {"Elonest abriu relógio.", "Relógio"}, {"Elonest abriu o relógio.", "Relógio"}, {"Eloneste abre a galeria.", "Galeria"}, {"abri a calculadora", "Calculadora"}, {"abre pra mim o Spotify", "Spotify"}, {"abre o meu Nubank", "Nubank"}};
        for (String[] c : cases) assertEquals(c[1], run(c[0]), () -> c[0] + " -> " + said);
        assertEquals("TORCH:[on]", run("Acendi a lanterna."));
        assertEquals("VOLUME:[up]", run("Aumentou o volume."));
    }

    @Test void sentencesThatAreNotOrders() {
        for (String s : new String[] {"Ela abriu o WhatsApp.", "Eu abri o WhatsApp ontem.", "Quem abriu o WhatsApp?", "Abriu o WhatsApp?", "Não abre o WhatsApp.", "Eu abri uma conta no banco.", "Ele abriu a porta.", "Minha mãe abriu o Instagram dela", "Por que abriu o YouTube?",
                "Ele acendeu a lanterna.", "O volume aumentou.", "Абри у Пс.", "Она открыла ватсап."})
            assertEquals(null, run(s), s);
    }

    @Test void twoAppsAndAConversation() {
        assertEquals("WhatsApp", run("Abre o WhatsApp e o Free Fire"));
        assertTrue(said.contains("peça Free Fire"), said);
        assertEquals(null, run("abre o zap da minha mãe"));   // 0.19.0: her conversation, by Android's contact list, after "confirmo"
        assertTrue(said.contains("escolher mae") && said.contains("conversa no WhatsApp") && said.contains("confirmo"), said);
        assertEquals("WhatsApp", run("Abre a conversa no WhatsApp"));
        assertEquals("Conta Azul", run("abre o conta azul"));
    }

    @Test void anAppThatIsNotInstalledIsNamed() {
        assertEquals(null, run("Abri o Telegram."));
        assertNotEquals(-1, said.indexOf("telegram"), said);
    }
}
