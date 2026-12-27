package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.governor.ResourceGovernor.Profile;

import java.time.ZonedDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** T40 · objective 50: work, rest and economy profiles beside Gamer, switched by hand, by voice and by routine. */
class ProfilesTest {
    static final DeviceSnapshot ROOMY = new DeviceSnapshot(8192, 6000, false, 0, 80, false, false, false, 8);

    @Test void workAndRestBudgetsDifferFromSmartAsDesigned() {
        ResourceGovernor g = new ResourceGovernor();
        ResourceGovernor.Budget smart = g.budget(ROOMY, Profile.SMART), work = g.budget(ROOMY, Profile.WORK), rest = g.budget(ROOMY, Profile.REST);
        assertEquals(Profile.WORK, work.effective);
        assertEquals(8192, work.contextTokens, "trabalho: contexto longo para documentos");
        assertTrue(work.contextTokens > smart.contextTokens);
        assertFalse(work.visualEffects);
        assertTrue(work.allowIndexing, "bateria acima de 30 %: indexa");
        assertEquals(Profile.REST, rest.effective);
        assertTrue(rest.maxModelRamMb <= 900 && rest.maxModelRamMb < smart.maxModelRamMb, "descanso: só modelo leve");
        assertFalse(rest.allowIndexing, "descanso fora da tomada não indexa");
        assertTrue(g.budget(new DeviceSnapshot(8192, 6000, false, 0, 80, true, false, false, 8), Profile.REST).allowIndexing, "descanso carregando indexa");
        assertFalse(rest.visualEffects);
        assertTrue(rest.keepAliveMs < smart.keepAliveMs);
        DeviceSnapshot hot = new DeviceSnapshot(8192, 6000, false, 3, 80, false, false, false, 8);
        assertEquals(Profile.THERMAL, g.budget(hot, Profile.WORK).effective, "o calor tem prioridade sobre a escolha");
        assertEquals(Profile.THERMAL, g.budget(hot, Profile.REST).effective);
    }

    @Test void theOwnerSwitchesByVoiceAndTheChoiceIsReported() {
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_800_000_000_000L, () -> RoutinesTest.SP);
        List<Profile> saved = new ArrayList<>();
        ai.setProfileListener(saved::add);
        Response r = ai.handle(Request.text("Modo trabalho"), null);
        assertEquals(Response.Route.TOOL, r.route, r.text);
        assertEquals(Profile.WORK, ai.profile());
        assertTrue(r.text.startsWith("Perfil trabalho ativo"), r.text);
        assertEquals(Profile.REST, profileAfter(ai, "ativa o perfil descanso"));
        assertEquals(Profile.ECONOMIC, profileAfter(ai, "coloca no modo economia"));
        assertEquals(Profile.AUTO, profileAfter(ai, "volta ao modo automático"));
        assertEquals(Arrays.asList(Profile.WORK, Profile.REST, Profile.ECONOMIC, Profile.AUTO), saved, "o app guarda cada troca");
        assertTrue(ai.events.drain(5000));
        Set<String> published = new HashSet<>();
        for (tech.elonext.ai.core.EventBus.Event ev : ai.events.recent(50)) if (ev.topic.equals("governor.profile")) published.add(ev.data.get("profile"));
        assertTrue(published.contains("WORK") && published.contains("AUTO"), "troca publicada no barramento: " + published);
        assertTrue(ai.handle(Request.text("modo trabalho"), null).text.startsWith("Perfil trabalho ativo"));
        assertTrue(ai.handle(Request.text("modo trabalho"), null).text.startsWith("O perfil trabalho já estava ativo"));

        Response client = ai.handle(new Request("c1", "modo descanso", "com.exemplo.cliente", "s", true, 256, Request.ALL), null);
        assertEquals(Profile.WORK, ai.profile(), "app cliente não muda o perfil: " + client.text);
        for (String s : new String[]{"modo foco", "modo aviao", "trabalho de casa"}) {
            DeviceCommands.Command c = DeviceCommands.parse(s);
            assertTrue(c == null || c.kind != DeviceCommands.Kind.PROFILE, s);
        }
    }

    static Profile profileAfter(Intelligence ai, String said) { ai.handle(Request.text(said), null); return ai.profile(); }

    @Test void aRoutineSwitchesTheProfileInTheBackground() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        Response r = e.say("de segunda a sexta às 9h modo trabalho");
        assertEquals(Response.Route.RULE, r.route, r.text);
        assertTrue(r.text.contains("mudar para o perfil trabalho"), r.text);
        e.at(9, 3);
        assertEquals(1, e.ai.fireDueRoutines());
        List<String> steps = e.ai.routines.stepsOf(e.fired.get(0));
        assertTrue(Intelligence.backgroundSafe(steps), "trocar o perfil não abre tela: roda sem toque");
        Response run = e.ai.runRoutine(e.fired.get(0).id);
        assertEquals(Response.Route.PLAN, run.route, run.text);
        assertEquals(Profile.WORK, e.ai.profile());
        assertTrue(e.fx.ran.isEmpty(), "nada foi pedido ao Android");
        assertEquals(ZonedDateTime.of(2026, 12, 22, 9, 0, 0, 0, RoutinesTest.SP).toInstant().toEpochMilli(), e.ai.nextRoutineTime());
    }
}
