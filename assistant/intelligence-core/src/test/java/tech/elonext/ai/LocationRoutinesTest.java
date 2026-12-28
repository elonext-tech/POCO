package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.PlaceTrigger;
import tech.elonext.ai.agent.Routines;
import tech.elonext.ai.core.*;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** T64, objetivo 47: rotinas por lugar autorizado (chegar e sair), com histerese, intervalo mínimo e permissão. */
class LocationRoutinesTest {
    static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    static final long MONDAY_9H = ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0, SP).toInstant().toEpochMilli();
    static final double LAT = -12.9714, LON = -38.5014;
    /** Graus de latitude por metro. */
    static final double M = 1 / 111_195.0;

    static final class FakeAccess implements PlaceTrigger.Access {
        boolean granted; int requests; double[] fix = {LAT, LON, 20};
        @Override public boolean granted() { return granted; }
        @Override public void request() { requests++; }
        @Override public double[] fix() { return fix; }
    }

    static final class Env {
        final AtomicLong now = new AtomicLong(MONDAY_9H);
        final ProceduresTest.Fake fx = new ProceduresTest.Fake();
        final Intelligence ai = new Intelligence(JdbcDb.memory(), now::get, () -> SP);
        final FakeAccess access = new FakeAccess();
        final List<Routines.Routine> fired = new ArrayList<>();
        Env() { ai.setDeviceExecutor(fx); ai.setRoutineSink(fired::add); ai.setPlaceAccess(access); }
        Response say(String t) { return ai.handle(Request.text(t), null); }
        void minutes(long m) { now.addAndGet(m * 60_000L); }
        /** Uma posição a {@code north} metros ao norte da casa. */
        int at(double north) { return ai.onLocation(LAT + north * M, LON, 20); }
        Env home() { access.granted = true; assertEquals(Response.Route.RULE, say("aqui é minha casa").route); return this; }
    }

    @Test void haversineDistance() {
        assertEquals(100, PlaceTrigger.distance(LAT, LON, LAT + 100 * M, LON), 0.5);
        // Valores fechados da esfera de raio médio 6 371 008,8 m: 1° no equador e um quarto de meridiano.
        assertEquals(111_195.08, PlaceTrigger.distance(0, 0, 0, 1), 0.05);
        assertEquals(10_007_557, PlaceTrigger.distance(0, 0, 90, 0), 1);
        assertEquals(0, PlaceTrigger.distance(LAT, LON, LAT, LON), 1e-9);
    }

    @Test void savingAPlaceAsksForPermissionFirstAndKeepsCoordinatesOutOfAuditAndReplies() {
        Env e = new Env();
        Response ask = e.say("aqui é minha casa");
        assertEquals(Response.Route.CLARIFY, ask.route, ask.text);
        assertTrue(ask.text.contains("permissão"), ask.text);
        assertEquals(1, e.access.requests, "pede a permissão só ao salvar o lugar");
        assertTrue(e.ai.routines.places().isEmpty(), "sem permissão nada é guardado");

        e.access.granted = true;
        Response ok = e.say("Salva este lugar como trabalho");
        assertEquals(Response.Route.RULE, ok.route, ok.text);
        assertTrue(ok.text.contains("\"trabalho\"") && ok.text.contains("150 m") && ok.text.contains("no trabalho"), ok.text);
        assertEquals(1, e.ai.routines.places().size());
        assertEquals(LAT, e.ai.routines.places().get(0).lat, 1e-6);
        String audit = String.join("\n", e.ai.audit.recent(20));
        assertTrue(audit.contains("lugar salvo: trabalho"), audit);
        assertFalse(audit.contains("12.97") || ok.text.contains("12.97"), "coordenadas não vão para auditoria nem resposta");
        assertTrue(e.say("quais são meus lugares").text.contains("trabalho"));
        assertEquals(1, e.access.requests, "já concedida: não pede de novo");
    }

    @Test void arrivalFiresOnceAndTheFirstReadingOnlySetsTheState() {
        Env e = new Env().home();
        Response r = e.say("quando eu chegar em casa abaixa o volume");
        assertEquals(Response.Route.RULE, r.route, r.text);
        assertTrue(r.text.contains("quando chegar em casa: "), r.text);
        assertEquals(0, e.at(0), "primeira leitura já em casa não é chegada");
        assertEquals(0, e.at(1000));
        e.minutes(20);
        assertEquals(1, e.at(40));
        assertEquals(0, e.at(10), "continua dentro: não repete");
        assertEquals("quando chegar em casa", e.fired.get(0).trigger.describe());
        assertTrue(Intelligence.backgroundSafe(e.ai.routines.stepsOf(e.fired.get(0))));
        assertEquals(Response.Route.PLAN, e.ai.runRoutine(e.fired.get(0).id).route);
    }

    @Test void departureFiresOnlyForTheLeavingRoutine() {
        Env e = new Env().home();
        e.say("quando eu chegar em casa abaixa o volume");
        e.say("quando eu sair de casa silencia o som");
        assertEquals(0, e.at(0));
        e.minutes(20);
        assertEquals(1, e.at(800));
        assertEquals("quando sair de casa", e.fired.get(0).trigger.describe());
    }

    @Test void hysteresisBandDoesNotFlapAndMinimumIntervalHolds() {
        Env e = new Env().home();
        e.say("quando eu sair de casa silencia o som");
        e.say("quando eu chegar em casa abaixa o volume");
        assertEquals(0, e.at(0));
        e.minutes(20);
        assertEquals(0, e.at(170), "entre 150 e 200 m: continua dentro");
        assertEquals(0, e.at(190));
        assertEquals(1, e.at(260), "passou de raio + histerese: saiu");
        assertEquals(0, e.at(170), "na faixa de fora: continua fora");
        assertEquals(0, e.at(100), "voltou antes do intervalo mínimo: não dispara");
        e.minutes(PlaceTrigger.MIN_INTERVAL_MS / 60_000 + 1);
        assertEquals(1, e.at(800), "depois do intervalo, nova saída dispara");
        assertEquals(2, e.fired.size(), "só as duas saídas");
        assertFalse(e.fired.get(0).trigger.on || e.fired.get(1).trigger.on);
    }

    @Test void evaluatorIgnoresImpreciseFixesAndForgottenPlacesStartOver() {
        PlaceTrigger t = new PlaceTrigger();
        List<PlaceTrigger.Place> ps = Collections.singletonList(new PlaceTrigger.Place("casa", LAT, LON, 150));
        assertTrue(t.update(ps, LAT, LON, 20, 0).isEmpty(), "primeira leitura");
        assertTrue(t.update(ps, LAT + 900 * M, LON, 900, 60_000).isEmpty(), "imprecisa demais: ignorada");
        assertEquals("[saiu: casa]", t.update(ps, LAT + 900 * M, LON, 30, 120_000).toString());
        assertTrue(t.update(ps, Double.NaN, LON, 10, 0).isEmpty());
        assertTrue(t.update(Collections.<PlaceTrigger.Place>emptyList(), LAT, LON, 10, 30 * 60_000L).isEmpty());
        assertTrue(t.update(ps, LAT, LON, 10, 60 * 60_000L).isEmpty(), "lugar esquecido recomeça pela primeira leitura");
    }

    @Test void unknownPlaceIsAskedAndNothingIsStored() {
        Env e = new Env().home();
        Response r = e.say("quando eu chegar na academia abre o spotify");
        assertEquals(Response.Route.CLARIFY, r.route, r.text);
        assertTrue(r.text.contains("\"academia\""), r.text);
        assertTrue(r.text.contains("Ainda não sei onde fica"), r.text);
        assertEquals(0, e.ai.routines.count());
    }

    @Test void sensitiveActionIsRefusedForAPlaceToo() {
        Env e = new Env().home();
        Response r = e.say("quando eu chegar em casa liga para 71 99999-1234");
        assertEquals(Response.Route.CLARIFY, r.route, r.text);
        assertTrue(r.text.contains("Ligar ou mandar mensagem") && r.text.contains("confirmação"), r.text);
        assertEquals(0, e.ai.routines.count());
        assertTrue(e.fx.ran.isEmpty());
    }

    @Test void withoutPermissionTheRoutineIsPausedExplainedAndTurnedOnWhenGranted() {
        Env e = new Env().home();
        e.access.granted = false;   // o dono revogou depois de salvar
        int before = e.access.requests;
        Response r = e.say("quando eu chegar em casa abaixa o volume");
        assertEquals(Response.Route.CLARIFY, r.route, r.text);
        assertTrue(r.text.contains("pausada") && r.text.contains("localização"), r.text);
        assertEquals(before + 1, e.access.requests, "pede ao criar a rotina");
        Routines.Routine rt = e.ai.routines.list().get(0);
        assertFalse(rt.active);
        assertTrue(e.ai.routines.waitingForPermission(rt.id));
        assertFalse(e.ai.routines.hasActivePlaceRoutine(), "o app não escuta a localização");
        e.at(1000); e.minutes(20);
        assertEquals(0, e.at(0), "pausada não dispara");

        assertEquals(1, e.ai.placePermissionGranted());
        assertTrue(e.ai.routines.list().get(0).active);
        assertFalse(e.ai.routines.waitingForPermission(rt.id));
        assertEquals(0, e.ai.placePermissionGranted(), "só uma vez");
        e.at(1000); e.minutes(20);
        assertEquals(1, e.at(0));
    }

    @Test void phraseWithoutLocationAccessIsRefusedAndNothingIsSaved() {
        Env e = new Env();
        e.ai.setPlaceAccess(null);
        Response r = e.say("aqui é minha casa");
        assertEquals(Response.Route.REFUSE, r.route, r.text);
        assertTrue(e.ai.routines.places().isEmpty());
        e.ai.setPlaceAccess(e.access);
        e.access.granted = true;
        e.access.fix = new double[]{LAT, LON, 900};
        Response vague = e.say("aqui é minha casa");
        assertEquals(Response.Route.CLARIFY, vague.route, vague.text);
        assertTrue(vague.text.contains("imprecisa"), vague.text);
        e.access.fix = null;
        assertEquals(Response.Route.CLARIFY, e.say("aqui é minha casa").route);
        assertTrue(e.ai.routines.places().isEmpty());
        assertNull(Routines.savePlacePhrase("aqui e muito frio"), "frase comum não vira lugar");
    }

    @Test void forgettingAndErasingAllDataRemoveTheCoordinates() {
        Env e = new Env().home();
        e.access.fix = new double[]{LAT + 0.05, LON, 15};
        e.say("salva este lugar como escola");
        assertEquals(2, e.ai.routines.places().size());
        Response gone = e.say("esquece o lugar escola");
        assertEquals(Response.Route.RULE, gone.route, gone.text);
        assertEquals(1, e.ai.routines.places().size());
        assertEquals(Response.Route.CLARIFY, e.say("esquece o lugar escola").route);
        e.say("quando eu sair de casa silencia o som");
        e.ai.eraseAllPersonalData("dono");
        assertTrue(e.ai.routines.places().isEmpty(), "apagar tudo leva as coordenadas");
        assertEquals(0, e.ai.routines.count());
        assertEquals(0, e.at(0));
    }

    @Test void placeTriggerSpecSurvivesStorageAndReadsWell() {
        Env e = new Env().home();
        e.access.fix = new double[]{LAT + 0.05, LON, 15};
        e.say("salva este lugar como meu trabalho");
        e.access.fix = new double[]{LAT - 0.05, LON, 15};
        e.say("salva este lugar como escola");
        e.say("quando eu sair do trabalho abaixa o volume");
        e.say("assim que eu chegar na escola silencia o som");
        List<Routines.Routine> all = e.ai.routines.list();
        assertEquals(2, all.size());
        assertEquals("quando sair do trabalho", all.get(0).trigger.describe());
        assertEquals("trabalho", all.get(0).trigger.arg);
        assertEquals("quando chegar na escola", all.get(1).trigger.describe());
        assertTrue(e.say("quais são minhas rotinas").text.contains("2. quando chegar na escola"));
    }
}
