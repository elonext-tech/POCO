package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.agent.DeviceCommands.Kind;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** §25: exact device commands, app matching, confirmation of the sensitive one, and honest results. */
class DeviceCommandsTest {
    static DeviceCommands.Command p(String s) { return DeviceCommands.parse(s); }

    @Test void parsesTheSupportedForms() {
        assertEquals(Kind.OPEN_APP, p("abra o whatsapp").kind);
        assertEquals("whatsapp", p("abre o app whatsapp").arg("app"));
        assertEquals(Kind.CAMERA, p("abrir camera").kind, "a câmera do sistema abre pelo pedido oficial, sem depender do nome do app");
        assertEquals("previsao do tempo", p("pesquise previsao do tempo na internet").arg("query"));
        assertEquals("receita de bolo", p("pesquisar no google receita de bolo").arg("query"));
        DeviceCommands.Command a = p("crie um alarme para as 7 e 30");
        assertEquals(Kind.ALARM, a.kind); assertEquals("7", a.arg("hour")); assertEquals("30", a.arg("minute"));
        assertEquals("19", p("coloque um alarme para 7 da noite").arg("hour"));
        assertEquals("600", p("inicie um timer de dez minutos").arg("seconds"));
        // T31: the informal imperative ("coloca", "bota") was missing, so "abre o X e coloca um timer" swallowed the timer.
        assertEquals("1500", p("coloca um timer de 25 minutos").arg("seconds"));
        assertEquals("300", p("bota um timer de 5 minutos").arg("seconds"));
        assertEquals("7", p("coloca um alarme para as 7").arg("hour"));
        DeviceCommands.Command d = p("ligue para 71 99999-1234");
        assertEquals(Kind.DIAL, d.kind); assertEquals("71999991234", d.arg("number")); assertTrue(d.sensitive);
    }

    @Test void leavesEverythingElseAlone() {
        assertNull(p("abra a porta"));
        assertNull(p("o que e um alarme"));
        // T50: still no guessing: a name opens the Android picker for the owner to choose, after confirmation, with no number.
        assertEquals(DeviceCommands.Kind.CONTACT, p("ligue para minha mae").kind);
        assertTrue(p("ligue para minha mae").sensitive);
        assertNull(p("ligue para minha mae").arg("number"), "contacts are not resolved: no guessing");
        assertNull(p("crie um alarme para 25 horas"));
        assertNull(p("quanto e 2 mais 2"));
    }

    @Test void matchesInstalledApps() {
        Map<String, String> apps = new LinkedHashMap<>();
        apps.put("WhatsApp", "com.whatsapp"); apps.put("WhatsApp Business", "com.whatsapp.w4b");
        apps.put("Câmera", "com.android.camera"); apps.put("Free Fire", "com.dts.freefireth"); apps.put("Free Fire MAX", "com.dts.freefiremax");
        assertEquals("com.whatsapp", DeviceCommands.matchApp("whatsapp", apps).pkg, "exact label wins over longer ones");
        assertEquals("com.android.camera", DeviceCommands.matchApp("camera", apps).pkg);
        assertEquals("com.dts.freefiremax", DeviceCommands.matchApp("free fire max", apps).pkg);
        assertFalse(DeviceCommands.matchApp("instagram", apps).found());
        assertEquals("com.dts.freefireth", DeviceCommands.matchApp("ff", apps).pkg, "iniciais do rótulo, só sem outro casamento");
        assertEquals("com.dts.freefiremax", DeviceCommands.matchApp("ffm", apps).pkg);
        assertEquals("com.whatsapp.w4b", DeviceCommands.matchApp("wb", apps).pkg);
        assertFalse(DeviceCommands.matchApp("xz", apps).found(), "iniciais sem rótulo correspondente não abrem nada");
        assertFalse(DeviceCommands.matchApp("c", apps).found(), "uma letra só nunca vira apelido");
        apps.remove("WhatsApp");
        assertEquals("com.whatsapp.w4b", DeviceCommands.matchApp("whatsapp", apps).pkg);
    }

    /** Fake Android side: records what it was asked to do. */
    static final class Fake implements DeviceCommands.Executor {
        final List<String> ran = new ArrayList<>();
        boolean accept = true;
        @Override public Map<String, String> launchableApps() { return Collections.singletonMap("WhatsApp", "com.whatsapp"); }
        @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) {
            ran.add(c.kind + (pkg == null ? "" : ":" + pkg));
            return accept ? new DeviceCommands.Result(true, "Pedi ao Android: " + c.describe() + ".") : new DeviceCommands.Result(false, "O Android não tem um app para isso.");
        }
    }

    @Test void ownerCommandsRunAndSensitiveOnesWaitForConfirmation() {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        Intelligence ai = new Intelligence(JdbcDb.memory(), now::get, () -> ZoneId.of("America/Sao_Paulo"));
        Fake fx = new Fake();
        ai.setDeviceExecutor(fx);
        Response open = ai.handle(Request.text("abra o whatsapp"), null);
        assertEquals(Response.Route.TOOL, open.route, open.text);
        assertEquals(Collections.singletonList("OPEN_APP:com.whatsapp"), fx.ran);
        Response missing = ai.handle(Request.text("abra o instagram"), null);
        assertEquals(Response.Route.CLARIFY, missing.route, missing.text);

        Response ask = ai.handle(Request.text("ligue para 71 99999-1234"), null);
        assertEquals(Response.Route.CLARIFY, ask.route);
        assertTrue(ask.text.contains("71999991234"), ask.text);
        assertEquals(1, fx.ran.size(), "nothing dialed before the confirmation");
        ai.handle(Request.text("cancela"), null);
        assertEquals(1, fx.ran.size(), "cancelled");
        ai.handle(Request.text("ligue para 71 99999-1234"), null);
        assertEquals(Response.Route.TOOL, ai.handle(Request.text("confirmo"), null).route);
        assertEquals("DIAL", fx.ran.get(1));

        ai.handle(Request.text("ligue para 71 99999-1234"), null);
        now.addAndGet(121_000);
        ai.handle(Request.text("confirmo"), null);
        assertEquals(2, fx.ran.size(), "an expired confirmation runs nothing");

        fx.accept = false;
        Response fail = ai.handle(Request.text("pesquise previsao do tempo na internet"), null);
        assertEquals(Response.Route.ERROR, fail.route, "a refusal by the system is reported, not claimed as done");
    }

    /** Objetivo 36: os apelidos do dono abrem o app instalado, pelo caminho inteiro e sem modelo. */
    @Test void nicknamesOpenTheInstalledApp() {
        Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        Map<String, String> apps = new LinkedHashMap<>();
        apps.put("WhatsApp", "com.whatsapp"); apps.put("Instagram", "com.instagram.android"); apps.put("Free Fire", "com.dts.freefireth");
        List<String> ran = new ArrayList<>();
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return apps; }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.kind + ":" + pkg); return new DeviceCommands.Result(true, "ok"); }
        });
        String[][] cases = {{"abre o zap", "com.whatsapp"}, {"abre o wpp", "com.whatsapp"}, {"abra o insta", "com.instagram.android"}, {"abre o ff", "com.dts.freefireth"}};
        for (String[] c : cases) {
            ran.clear();
            Response r = ai.handle(Request.text(c[0]), null);
            assertEquals(Response.Route.TOOL, r.route, c[0] + " -> " + r.text);
            assertEquals(Collections.singletonList("OPEN_APP:" + c[1]), ran, c[0]);
        }
    }

    @Test void otherAppsNeverRunDeviceCommandsHere() {
        Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        Fake fx = new Fake();
        ai.setDeviceExecutor(fx);
        ai.handle(new Request("1", "abra o whatsapp", "com.exemplo.cliente", "s", true, 64), null);
        assertTrue(fx.ran.isEmpty());
    }

    /** 0.4.0: SMS, settings panels, media, volume and device status, by public intents or read-only APIs. */
    @Test void newKindsAndTheirNegatives() {
        DeviceCommands.Command sms = p("mande uma mensagem para 71 99999-1234");
        assertEquals(Kind.SMS, sms.kind); assertEquals("71999991234", sms.arg("number")); assertTrue(sms.sensitive, "SMS pede confirmação");
        assertEquals(Kind.SETTINGS, p("abra as configurações de wi-fi").kind);
        assertEquals("wifi", p("abra as configurações de wi-fi").arg("panel"));
        assertEquals("bluetooth", p("abrir configurações do bluetooth").arg("panel"));
        assertEquals(Kind.SCREEN, p("abra as configurações").kind, "sem dizer do celular, são as do ELONEXT");
        assertEquals(Kind.SETTINGS, p("abra as configurações do celular").kind);
        assertEquals("pause", p("pause a música").arg("action"));
        assertEquals("pause", p("pausa").arg("action"));
        assertEquals("play", p("continue a música").arg("action"));
        assertEquals("next", p("próxima música").arg("action"));
        assertEquals("previous", p("música anterior").arg("action"));
        assertEquals("up", p("aumenta o volume").arg("direction"));
        assertEquals("down", p("abaixa o som").arg("direction"));
        assertEquals("mute", p("silencia o celular").arg("direction"));
        assertEquals("battery", p("quanto de bateria eu tenho?").arg("what"));
        assertEquals("battery", p("qual a bateria do celular").arg("what"));
        assertEquals("memory", p("quanta memória ram livre").arg("what"));
        assertEquals("storage", p("quanto espaço livre no celular").arg("what"));
        assertEquals("network", p("estou com internet?").arg("what"));
        for (DeviceCommands.Command c : Arrays.asList(p("pause a música"), p("aumenta o volume"), p("quanto de bateria eu tenho?"))) assertFalse(c.sensitive);
        // Not commands: knowledge questions and chat that share words.
        assertNull(p("como funciona a internet"));
        assertNull(p("qual a carga horária do curso"));
        assertNull(p("o que é memória ram"));
        DeviceCommands.Command mae = p("mande uma mensagem para minha mãe");   // T50: seletor do Android, nunca um número adivinhado
        assertTrue(mae.kind == DeviceCommands.Kind.CONTACT && mae.sensitive && mae.arg("number") == null, "contato não é adivinhado");
        assertNull(p("quem inventou a bateria"));
        assertNull(p("toque uma música do Caetano"), "busca de música não é play");
    }
}
