package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.Routines;
import tech.elonext.ai.core.*;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** T26, objetivos 46 e 48: rotinas por horário, bateria, carregador, Wi-Fi, fone Bluetooth e jogo, só com comandos exatos. */
class RoutinesTest {
    static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    // 2026-12-21 é segunda-feira.
    static final long MONDAY_6H = ZonedDateTime.of(2026, 12, 21, 6, 0, 0, 0, SP).toInstant().toEpochMilli();

    static final class Env {
        final AtomicLong now = new AtomicLong(MONDAY_6H);
        final ProceduresTest.Fake fx = new ProceduresTest.Fake();
        final Intelligence ai = new Intelligence(JdbcDb.memory(), now::get, () -> SP);
        final List<Routines.Routine> fired = new ArrayList<>();
        Env() { ai.setDeviceExecutor(fx); ai.setRoutineSink(fired::add); }
        Response say(String t) { return ai.handle(Request.text(t), null); }
        void at(int h, int m) { now.set(ZonedDateTime.of(2026, 12, 21, h, m, 0, 0, SP).toInstant().toEpochMilli()); }
        void plusMinutes(long m) { now.addAndGet(m * 60_000L); }
        void event(String topic, Object... kv) { ai.events.publish(topic, "teste", kv); assertTrue(ai.events.drain(5000)); settle(); }
        void settle() { try { Thread.sleep(30); } catch (InterruptedException e) { throw new AssertionError(e); } }
    }

    @Test void timeRoutineIsTaughtFiresOncePerDayAndRunsOnlyWhenAsked() {
        Env e = new Env();
        Response r = e.say("Todo dia às 7h abre o Spotify e coloca um timer de 10 minutos");
        assertEquals(Response.Route.RULE, r.route, r.text);
        assertTrue(r.text.contains("todo dia às 07:00: abrir spotify; iniciar um timer de 10 minutos"), r.text);
        assertTrue(e.fx.ran.isEmpty(), "criar não executa");
        assertEquals(ZonedDateTime.of(2026, 12, 21, 7, 0, 0, 0, SP).toInstant().toEpochMilli(), e.ai.nextRoutineTime());

        assertEquals(0, e.ai.fireDueRoutines(), "antes da hora");
        e.at(7, 2);
        assertEquals(1, e.ai.fireDueRoutines());
        assertEquals(0, e.ai.fireDueRoutines(), "uma vez por dia");
        e.at(7, 30);
        assertEquals(0, e.ai.fireDueRoutines(), "fora da janela de 15 minutos não dispara atrasado");
        assertTrue(e.fx.ran.isEmpty(), "disparar só avisa; o app decide rodar");

        Response run = e.ai.runRoutine(e.fired.get(0).id);
        assertEquals(Response.Route.PLAN, run.route, run.text);
        assertEquals(Arrays.asList("OPEN_APP:com.spotify.music", "TIMER"), e.fx.ran);
        assertFalse(Intelligence.backgroundSafe(e.ai.routines.stepsOf(e.fired.get(0))), "abrir app pede um toque do dono");
        assertEquals(ZonedDateTime.of(2026, 12, 22, 7, 0, 0, 0, SP).toInstant().toEpochMilli(), e.ai.nextRoutineTime());
    }

    @Test void weekdaysWeekendAndAfternoonHoursAreParsed() {
        Env e = new Env();
        for (String[] c : new String[][]{{"de segunda a sexta às 7:30 silencia o som", "de segunda a sexta às 07:30"},
                {"no fim de semana às 9h aumenta o volume", "no fim de semana às 09:00"},
                {"toda quarta às 8h30 da noite abaixa o volume", "toda quarta às 20:30"}}) {
            String t = e.say(c[0]).text;
            assertTrue(t.contains(c[1]), t);
        }
        assertEquals(Response.Route.CLARIFY, e.say("todo dia às 25h abre o spotify").route);
        Response list = e.say("quais são minhas rotinas");
        assertTrue(list.text.contains("1. de segunda a sexta") && list.text.contains("3. toda quarta"), list.text);
        // Sábado 26/12 às 9h: só a de fim de semana.
        e.now.set(ZonedDateTime.of(2026, 12, 26, 9, 1, 0, 0, SP).toInstant().toEpochMilli());
        assertEquals(1, e.ai.fireDueRoutines());
        assertTrue(e.fired.get(0).describe().startsWith("no fim de semana"));
    }

    @Test void askingForTheRoutinesNeverQuotesTheSentenceThatTriedToCreateOne() {
        Env e = new Env();
        e.say("cria uma rotina: todo dia às 4h abre o aplicativo que não existe");
        assertTrue(e.say("quais são minhas rotinas").text.startsWith("Você ainda não tem rotinas"));
        e.say("todo dia às 4h abaixa o volume");
        assertTrue(e.say("quais são minhas rotinas").text.startsWith("Suas rotinas"));
    }

    @Test void forgettingByTheSubjectErasesOnlyTheMemoryThatHasEveryWord() {
        Env e = new Env();
        e.say("lembra que a cor do portão é turquesa");
        e.say("esquece a cor do telhado");
        assertTrue(e.say("qual é a cor do portão").text.contains("turquesa"));
        String t = e.say("esquece a cor do portão").text;
        assertTrue(t.startsWith("Pronto, esqueci"), t);
        assertFalse(e.say("qual é a cor do portão").text.contains("turquesa"));
    }

    @Test void batteryFiresOnceOnTheWayDownAndRearmsOnTheCharger() {
        Env e = new Env();
        assertEquals(Response.Route.RULE, e.say("quando a bateria ficar abaixo de 20% abaixa o volume").route);
        e.event("battery.changed", "level", 15, "charging", false);
        assertEquals(0, e.fired.size(), "já abaixo ao ligar: não dispara");
        e.event("battery.changed", "level", 40, "charging", true);
        e.plusMinutes(60);
        e.event("battery.changed", "level", 21, "charging", false);
        e.event("battery.changed", "level", 19, "charging", false);
        assertEquals(1, e.fired.size());
        e.plusMinutes(60);
        e.event("battery.changed", "level", 18, "charging", false);
        e.event("battery.changed", "level", 17, "charging", false);
        assertEquals(1, e.fired.size(), "continua baixa: não repete");
        e.event("battery.changed", "level", 22, "charging", false);
        e.event("battery.changed", "level", 19, "charging", false);
        assertEquals(1, e.fired.size(), "só rearma com +5 pontos ou no carregador");
        e.event("battery.changed", "level", 26, "charging", false);
        e.event("battery.changed", "level", 19, "charging", false);
        assertEquals(2, e.fired.size());
        assertTrue(Intelligence.backgroundSafe(e.ai.routines.stepsOf(e.fired.get(0))), "volume pode rodar em segundo plano");
    }

    @Test void chargerWifiBluetoothAndGameFireOnTheEdgeWithCooldown() {
        Env e = new Env();
        e.say("quando eu ligar o carregador toca musica");
        e.say("quando eu desligar do wi-fi abaixa o volume");
        e.say("quando conectar o fone bluetooth aumenta o volume");
        e.say("quando eu abrir um jogo silencia o som");
        assertEquals(4, e.ai.routines.count());
        e.event("battery.changed", "level", 50, "charging", false);
        e.event("network.changed", "online", true, "wifi", true);
        e.event("audio.device_changed", "bluetooth", true, "connected", true);
        e.event("game.changed", "on", false);
        assertEquals(0, e.fired.size(), "a primeira leitura só registra o estado");

        e.event("battery.changed", "level", 50, "charging", true);
        e.event("network.changed", "online", false);
        e.event("audio.device_changed", "bluetooth", true, "connected", false);
        e.event("audio.device_changed", "bluetooth", true, "connected", true);
        e.event("game.changed", "on", true);
        List<String> kinds = new ArrayList<>();
        for (Routines.Routine r : e.fired) kinds.add(r.trigger.type.name());
        assertEquals(Arrays.asList("CHARGER", "WIFI", "BLUETOOTH", "GAME"), kinds);

        e.event("network.changed", "online", true, "wifi", true);
        e.event("network.changed", "online", false);
        assertEquals(4, e.fired.size(), "Wi-Fi oscilando: espera " + Routines.COOLDOWN_MS / 60_000 + " minutos");
        e.plusMinutes(11);
        e.event("network.changed", "online", true, "wifi", true);
        e.event("network.changed", "online", false);
        assertEquals(5, e.fired.size());
    }

    @Test void pausedForgottenAndUnsafeRoutinesNeverRun() {
        Env e = new Env();
        Response dial = e.say("todo dia às 7h liga para 71 99999-1234");
        assertEquals(Response.Route.CLARIFY, dial.route, dial.text);
        assertTrue(dial.text.contains("Ligar ou mandar mensagem"), dial.text);
        assertEquals(Response.Route.CLARIFY, e.say("todo dia às 7h faz um cafe pra mim").route);
        Response home = e.say("quando eu chegar em casa abre o spotify");
        assertEquals(Response.Route.CLARIFY, home.route, "T64: lugar não salvo é perguntado");
        assertTrue(home.text.contains("localização") && home.text.contains("aqui é minha casa"), home.text);
        assertEquals(0, e.ai.routines.count());

        e.say("todo dia às 7h abre o spotify");
        assertTrue(e.say("pausa a rotina 1").text.contains("pausada"));
        e.at(7, 1);
        assertEquals(0, e.ai.fireDueRoutines(), "pausada não dispara");
        long id = e.ai.routines.list().get(0).id;
        assertEquals(Response.Route.REFUSE, e.ai.runRoutine(id).route, "pausada não roda nem pelo toque");
        assertTrue(e.say("ativa a rotina 1").text.contains("ativada"));
        assertEquals(1, e.ai.fireDueRoutines());
        assertTrue(e.say("apaga a rotina 1").text.contains("apagada"));
        assertEquals(Response.Route.REFUSE, e.ai.runRoutine(id).route);
        assertEquals(Response.Route.CLARIFY, e.say("apaga a rotina 7").route);
        assertTrue(e.fx.ran.isEmpty());
        assertTrue(String.join("\n", e.ai.audit.recent(20)).contains("criada: todo dia às 07:00"));
    }

    @Test void routineCanRunAProcedureThatIsReadAgainAtRunTime() {
        Env e = new Env();
        e.say("quando eu disser modo foco silencia o som e abre o spotify");
        Response r = e.say("de segunda a sexta às 8h roda o modo foco");
        assertTrue(r.text.contains("rodar o procedimento \"modo foco\""), r.text);
        e.at(8, 0);
        assertEquals(1, e.ai.fireDueRoutines());
        e.ai.runRoutine(e.fired.get(0).id);
        assertEquals(Arrays.asList("VOLUME", "OPEN_APP:com.spotify.music"), e.fx.ran);
        e.say("esqueça o procedimento modo foco");
        Response after = e.ai.runRoutine(e.fired.get(0).id);
        assertEquals(Response.Route.REFUSE, after.route, "procedimento esquecido: a rotina não roda passos antigos");
        assertEquals(2, e.fx.ran.size());
    }

    @Test void clientAppsCannotCreateRoutines() {
        Env e = new Env();
        Request fromClient = new Request("1", "todo dia às 7h abre o spotify", "com.exemplo.app", "s", true, 256);
        e.ai.handle(fromClient, null);
        assertEquals(0, e.ai.routines.count());
    }
}
