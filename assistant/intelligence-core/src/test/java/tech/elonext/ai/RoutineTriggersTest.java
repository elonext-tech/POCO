package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.Routines;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.storage.Db;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** IA PRO: gatilhos novos, frases naturais, avisos, edição, pedido manual e histórico das rotinas. */
class RoutineTriggersTest {
    private static String created(RoutinesTest.Env e, String text) {
        Response r = e.say(text);
        assertEquals(Response.Route.RULE, r.route, text + " → " + r);
        List<Routines.Routine> all = e.ai.routines.list();
        return all.get(all.size() - 1).describe();
    }

    /** drain() empties the queue; the last delivery may still be running. */
    private static void sleep() { try { Thread.sleep(80); } catch (InterruptedException e) { throw new AssertionError(e); } }

    @Test void naturalSentencesBecomeTheRightTrigger() {
        String[][] cases = {
            {"quando eu conectar o carregador, muda pro modo descanso", "quando o carregador for ligado: mudar para o perfil descanso"},
            {"Quando a bateria ficar abaixo de 20, me avisa", "quando a bateria ficar abaixo de 20%: avisar você"},
            {"quando a bateria ficar abaixo de vinte por cento me avisa", "quando a bateria ficar abaixo de 20%: avisar você"},
            {"me avisa quando a bateria chegar em 80%", "quando a bateria chegar a 80%: avisar você"},
            {"quando a bateria passar de 80% me avisa que já pode tirar da tomada", "quando a bateria chegar a 80%: avisar \"já pode tirar da tomada\""},
            {"assim que a bateria estiver cheia me avisa", "quando a bateria estiver cheia: avisar você"},
            {"quando eu tirar do carregador volta ao modo automático", "quando o carregador for tirado: mudar para o perfil automático"},
            {"quando o celular começar a carregar silencia o som", "quando o carregador for ligado: silenciar o som"},
            {"abaixa o volume quando eu colocar o fone", "quando conectar um fone: diminuir o volume"},
            {"quando conectar o fone bluetooth abre o spotify", "quando conectar um fone Bluetooth: abrir spotify"},
            {"quando eu abrir o whatsapp silencia o som", "quando abrir WhatsApp: silenciar o som"},
            {"quando eu sair do spotify volta ao modo automatico", "quando sair de Spotify: mudar para o perfil automático"},
            {"quando entrar no modo gamer silencia o som", "quando entrar no modo gamer: silenciar o som"},
            {"quando o modo gamer desligar aumenta o volume", "quando sair do modo gamer: aumentar o volume"},
            {"quando o celular esquentar muda para o modo economia", "quando o celular esquentar: mudar para o perfil economia"},
            {"quando a internet cair me avisa", "quando a internet cair: avisar você"},
            {"cria uma rotina: todo dia às 7h abre o spotify", "todo dia às 07:00: abrir spotify"},
            {"cria a rotina estudo: silencia o som e coloca um timer de 25 minutos", "quando você pedir \"estudo\": silenciar o som; iniciar um timer de 25 minutos"},
        };
        for (String[] c : cases) assertEquals(c[1], created(new RoutinesTest.Env(), c[0]), c[0]);
    }

    @Test void ordinarySentencesAreNotRoutines() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        for (String t : new String[]{"quando a bateria descarrega o celular desliga?", "quando foi a independência do brasil", "me lembra de pagar a conta todo dia às 8h",
                "o que acontece quando eu conectar o carregador?", "quando eu disser modo foco silencia o som", "me avisa amanhã às 8h da reunião"}) e.say(t);
        assertEquals(0, e.ai.routines.count(), String.valueOf(e.ai.routines.list().isEmpty() ? "" : e.ai.routines.list().get(0).describe()));
    }

    @Test void theOwnerIsToldWhenATriggerNeedsTheAssistantOn() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        assertTrue(e.say("quando conectar o fone aumenta o volume").text.contains("só funciona com o assistente ligado"));
        assertTrue(e.say("quando eu conectar o carregador muda pro modo descanso").text.contains("alguns minutos"));
        assertFalse(e.say("todo dia às 7h silencia o som").text.contains("assistente ligado"));
    }

    @Test void batteryAboveFiresOnceOnTheWayUp() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        e.say("quando a bateria chegar a 80% me avisa");
        e.event("battery.changed", "level", 85, "charging", true);
        assertEquals(0, e.fired.size(), "já acima ao ligar: não dispara");
        e.event("battery.changed", "level", 60, "charging", false);
        e.event("battery.changed", "level", 79, "charging", true);
        e.event("battery.changed", "level", 80, "charging", true);
        e.event("battery.changed", "level", 81, "charging", true);
        assertEquals(1, e.fired.size());
        Response run = e.ai.runRoutine(e.fired.get(0).id);
        assertTrue(run.text.contains("Você pediu para avisar quando a bateria chegar a 80%."), run.text);
        assertTrue(Intelligence.backgroundSafe(e.ai.routines.stepsOf(e.fired.get(0))), "aviso não precisa de toque");
        assertTrue(e.fx.ran.isEmpty(), "aviso não mexe no aparelho");
    }

    @Test void oneAppAndHeadsetFireOnTheChangeOnly() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        e.say("quando eu abrir o whatsapp silencia o som");
        e.say("quando eu sair do whatsapp aumenta o volume");
        e.say("quando conectar o fone me avisa");
        assertTrue(e.ai.routines.needsForeground());
        e.ai.foregroundApp("com.whatsapp");
        assertEquals(0, e.fired.size(), "o app já aberto só registra o estado");
        e.ai.foregroundApp("com.miui.home");
        e.ai.foregroundApp(null);
        e.ai.foregroundApp("com.whatsapp");
        e.ai.foregroundApp("com.whatsapp");
        assertEquals(2, e.fired.size());
        e.event("audio.device_changed", "bluetooth", true, "connected", false, "wired", false);
        e.event("audio.device_changed", "bluetooth", true, "connected", false, "wired", true);
        assertEquals(3, e.fired.size(), "fone com fio também conta como fone");
    }

    @Test void appTriggerIsRefusedWithoutUsageAccessAndUnknownAppIsNotInvented() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        AtomicBoolean allowed = new AtomicBoolean(false);
        e.ai.routines.setUsageAccess(allowed::get);
        Response r = e.say("quando eu abrir o whatsapp silencia o som");
        assertEquals(Response.Route.CLARIFY, r.route);
        assertTrue(r.text.contains("Acesso ao uso"), r.text);
        assertEquals(0, e.ai.routines.count());
        allowed.set(true);
        assertEquals(Response.Route.RULE, e.say("quando eu abrir o whatsapp silencia o som").route);
        e.say("quando eu abrir o aplicativo inexistente silencia o som");
        assertEquals(1, e.ai.routines.count());
    }

    @Test void gamerModeFiresByChoiceAndByAnOpenGame() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        e.say("quando entrar no modo gamer silencia o som");
        e.event("game.changed", "on", false);
        e.event("game.changed", "on", true);
        assertEquals(1, e.fired.size(), "jogo aberto no modo automático");
        e.event("game.changed", "on", false);
        e.plusMinutes(11);
        e.ai.setProfile(ResourceGovernor.Profile.GAMER);
        assertTrue(e.ai.events.drain(5000)); e.settle();
        assertEquals(2, e.fired.size(), "modo escolhido pelo dono");
    }

    @Test void theSavedProfileSetAgainAtStartDoesNotFire() {
        Db db = JdbcDb.memory();
        AtomicLong now = new AtomicLong(RoutinesTest.MONDAY_6H);
        Intelligence a = new Intelligence(db, now::get, () -> RoutinesTest.SP);
        a.handle(Request.text("quando entrar no modo descanso silencia o som"), null);
        a.setProfile(ResourceGovernor.Profile.REST);
        assertTrue(a.events.drain(5000)); sleep();
        assertEquals(1, a.routines.history(0, 9).size());
        now.addAndGet(3600_000L);
        Intelligence b = new Intelligence(db, now::get, () -> RoutinesTest.SP);
        b.setProfile(ResourceGovernor.Profile.REST);   // what the app does when it opens
        assertTrue(b.events.drain(5000)); sleep();
        assertEquals(1, b.routines.history(0, 9).size());
    }

    @Test void chargerAndBatterySeenByABackgroundJobStillCount() {
        Db db = JdbcDb.memory();
        AtomicLong now = new AtomicLong(RoutinesTest.MONDAY_6H);
        Intelligence a = new Intelligence(db, now::get, () -> RoutinesTest.SP);
        a.handle(Request.text("quando eu conectar o carregador muda pro modo descanso"), null);
        a.handle(Request.text("quando a bateria ficar abaixo de 20% me avisa"), null);
        assertTrue(a.routines.needsBattery());
        a.events.publish("battery.changed", "t", "level", 40, "charging", false);
        assertTrue(a.events.drain(5000)); sleep();
        // The process died; hours later a job wakes the app with 15%, then with the charger.
        now.addAndGet(5 * 3600_000L);
        Intelligence b = new Intelligence(db, now::get, () -> RoutinesTest.SP);
        List<String> fired = new ArrayList<>();
        b.setRoutineSink(r -> fired.add(r.trigger.type.name()));
        b.events.publish("battery.changed", "job", "level", 15, "charging", false);
        assertTrue(b.events.drain(5000)); sleep();
        assertEquals(Collections.singletonList("BATTERY_BELOW"), fired);
        now.addAndGet(5 * 3600_000L);
        Intelligence c = new Intelligence(db, now::get, () -> RoutinesTest.SP);
        c.setRoutineSink(r -> fired.add(r.trigger.type.name()));
        c.events.publish("battery.changed", "android", "level", 15, "charging", true);   // the sticky reading comes first
        assertTrue(c.events.drain(5000)); sleep();
        c.events.publish("battery.changed", "job", "level", 15, "charging", true, "plugged_now", true);
        assertTrue(c.events.drain(5000)); sleep();
        c.events.publish("battery.changed", "job", "level", 16, "charging", true, "plugged_now", true);
        assertTrue(c.events.drain(5000)); sleep();
        assertEquals(Arrays.asList("BATTERY_BELOW", "CHARGER"), fired);
    }

    @Test void routinesAreEditedByVoice() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        e.say("de segunda a sexta às 7h abre o spotify");
        assertTrue(e.say("muda a rotina 1 para 8h30").text.contains("de segunda a sexta às 08:30: abrir spotify"));
        assertTrue(e.say("muda a rotina 1 para todo dia às 9h").text.contains("todo dia às 09:00: abrir spotify"));
        assertTrue(e.say("muda a rotina 1 para silencia o som").text.contains("todo dia às 09:00: silenciar o som"));
        assertTrue(e.say("troca a rotina 1 para quando eu conectar o carregador abaixa o volume").text.contains("quando o carregador for ligado: diminuir o volume"));
        Response bad = e.say("muda a rotina 1 para fazer um café");
        assertEquals(Response.Route.CLARIFY, bad.route, bad.text);
        assertEquals(Response.Route.CLARIFY, e.say("muda a rotina 1 para liga para 71 99999-1234").route);
        assertEquals("quando o carregador for ligado: diminuir o volume", e.ai.routines.byNumber(1).describe(), "recusa não muda nada");
        assertEquals(1, e.ai.routines.count());
        assertTrue(e.say("cancela a rotina 1").text.contains("apagada"));
    }

    @Test void manualRoutineRunsByNameAndByNumber() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        e.say("cria a rotina estudo: silencia o som e coloca um timer de 25 minutos");
        assertTrue(e.fx.ran.isEmpty());
        assertEquals(Response.Route.PLAN, e.say("roda a rotina estudo").route);
        assertEquals(Response.Route.PLAN, e.say("executa a rotina 1 agora").route);
        assertEquals(Arrays.asList("VOLUME", "TIMER", "VOLUME", "TIMER"), e.fx.ran);
        assertEquals(Response.Route.CLARIFY, e.say("roda a rotina academia").route);
        assertEquals(Response.Route.CLARIFY, e.say("cria a rotina estudo: abaixa o volume").route, "nome repetido");
        assertEquals(Response.Route.CLARIFY, e.say("cria uma rotina legal").route);
    }

    @Test void historySaysWhenWhatAndWhy() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        e.say("quando a bateria ficar abaixo de 20% abaixa o volume");
        assertTrue(e.say("por que a rotina 1 não rodou").text.contains("Ainda não aconteceu"));
        assertTrue(e.say("histórico das rotinas").text.contains("Nenhuma rotina rodou"));
        e.event("battery.changed", "level", 50, "charging", false);
        e.event("battery.changed", "level", 19, "charging", false);
        assertTrue(e.say("histórico das rotinas").text.contains("avisada, esperando seu toque"));
        e.ai.runRoutine(e.fired.get(0).id);
        String t = e.say("histórico da rotina 1").text;
        assertTrue(t.contains("21/12 às 06:00: rodou (bateria em 19%)"), t);
        e.fx.accept = false;
        e.say("roda a rotina 1");
        t = e.say("o que as rotinas fizeram").text;
        assertTrue(t.contains("não rodou: O Android recusou."), t);
        assertEquals(2, e.ai.routines.history(0, 10).size());
    }
}
