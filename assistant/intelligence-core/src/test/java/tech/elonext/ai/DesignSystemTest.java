package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.design.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Universal Motion design: tokens and contrast, four tabs that keep every former screen, and a character driven only by real states. */
class DesignSystemTest {
    static final Palette.Theme[] THEMES = {Palette.DARK, Palette.LIGHT};

    @Test void brandPrimitivesAreTheOwnersTokens() {
        Palette.Theme d = Palette.DARK;
        int[] got = {d.bg, d.surface, d.text, d.textMuted, d.accent, d.onAccent, d.info, d.line, d.success, d.danger};
        int[] want = {0xFF101514, 0xFF161C1B, 0xFFF2F4F1, 0xFFA3AFA9, 0xFFFF973F, 0xFF191B18, 0xFFA0CCEF, 0xFF2B3431, 0xFF9ED0B1, 0xFFF19986};
        assertArrayEquals(want, got);
    }

    @Test void everyThemeMeetsWcagAa() {
        for (Palette.Theme t : THEMES) {
            for (int bg : new int[] {t.bg, t.surface, t.surfaceRaised}) {
                assertTrue(Palette.contrast(t.text, bg) >= 7, t.name + " text " + Palette.contrast(t.text, bg));
                assertTrue(Palette.contrast(t.textMuted, bg) >= 4.5, t.name + " muted " + Palette.contrast(t.textMuted, bg));
                assertTrue(Palette.contrast(t.warn, bg) >= 4.5, t.name + " warn " + Palette.contrast(t.warn, bg));
                assertTrue(Palette.contrast(t.danger, bg) >= 4.5, t.name + " danger " + Palette.contrast(t.danger, bg));
                assertTrue(Palette.contrast(t.success, bg) >= 4.5, t.name + " success " + Palette.contrast(t.success, bg));
                assertTrue(Palette.contrast(t.infoText, bg) >= 4.5, t.name + " info as text " + Palette.contrast(t.infoText, bg));
                assertTrue(Palette.contrast(t.accent, bg) >= 3, t.name + " accent as a control " + Palette.contrast(t.accent, bg));
            }
            assertTrue(Palette.contrast(t.onAccent, t.accent) >= 4.5, t.name + " primary button " + Palette.contrast(t.onAccent, t.accent));
        }
        assertEquals(21.0, Palette.contrast(0xFF000000, 0xFFFFFFFF), 0.01);
    }

    @Test void theHomeSaysWhatHoldsTheAssistantBack() {
        assertEquals("", tech.elonext.ai.design.AssistantState.mode(tech.elonext.ai.governor.ResourceGovernor.Profile.SMART, true));
        assertEquals("Modo local", tech.elonext.ai.design.AssistantState.mode(tech.elonext.ai.governor.ResourceGovernor.Profile.SMART, false));
        assertEquals("Modo econômico · Modo local", tech.elonext.ai.design.AssistantState.mode(tech.elonext.ai.governor.ResourceGovernor.Profile.ECONOMIC, false));
        assertEquals("Modo jogo", tech.elonext.ai.design.AssistantState.mode(tech.elonext.ai.governor.ResourceGovernor.Profile.GAMER, true));
    }

    @Test void motionTokensStayInTheOwnersRanges() {
        assertArrayEquals(new int[] {370, 300, 350, 550, 280},
            new int[] {Motion.NAV, Motion.PANEL, Motion.CHAT, Motion.CAPSULE, Motion.SWITCH}, "DESIGN_SYSTEM.json");
        assertArrayEquals(new float[] {.2f, .8f, .2f, 1f}, Motion.EASE);
        assertTrue(Motion.PRESS >= 100 && Motion.PRESS <= 150);
        assertTrue(Motion.PANEL >= 250 && Motion.PANEL <= 350 && Motion.PANEL_EXIT < Motion.PANEL);
        assertTrue(Motion.STATE >= 120 && Motion.STATE <= 220 && Motion.ONCE == 900 && Motion.LOOP == 3000);
        assertEquals(0, Motion.scaled(Motion.NAV, 0f));
        assertEquals(Motion.NAV, Motion.scaled(Motion.NAV, 1f));
        assertEquals(0f, Motion.easeOut(0f), 1e-6); assertEquals(1f, Motion.easeOut(1f), 1e-6);
        assertEquals(0.5f, Motion.easeInOut(0.5f), 1e-6);
    }

    @Test void fourTabsKeepEveryFormerScreen() {
        assertEquals(Arrays.asList("Início", "Conversa", "Capacidades", "Ajustes"), Navigation.TABS);
        List<String> all = Navigation.screens();
        for (String old : Navigation.LEGACY_SCREENS) assertTrue(all.contains(Navigation.resolve(old)) && !Navigation.HOME.equals(Navigation.resolve(old)), "perdeu a tela " + old);
        for (String s : new String[] {"Voz", "Conversa", "Assistente do Android", "Personalidade", "Ferramentas", "Armazenamento", "NEXUS", "Agentes", "Execuções", "Desempenho", "Diagnóstico", "Biblioteca",
            "Pesquisa online", "Memórias", "Aprendizado", "Minha voz", "Meu rosto", "Imagens", "Rotinas", "Habilidades", "Casa inteligente", "Permissões", "Privacidade", "Proteção", "Integrações", "Aparência", "Cópias", "Configuração"})
            assertEquals(s, Navigation.resolve(s), "tela da 0.13");
        assertEquals("Notas e tarefas", Navigation.resolve("Lembretes"));
        for (String gone : new String[] {"Modelos", "Pacotes"}) { assertEquals("Armazenamento", Navigation.resolve(gone)); assertFalse(all.contains(gone), gone); }
        assertEquals("Capacidades", Navigation.resolve("Central de controle"));
        assertEquals("Capacidades", Navigation.resolve("Módulos"), "atalho criado antes da 0.18");
        assertEquals(Navigation.HOME, Navigation.resolve("desconhecida"));
        for (String s : all) {   // back always ends at the home
            String b = s; int steps = 0;
            while (Navigation.backFrom(b) != null) { b = Navigation.backFrom(b); steps++; }
            assertEquals(Navigation.HOME, b); assertTrue(steps <= (Navigation.WAKE_NAMES.equals(s) ? 4 : 3), s);   // the names live inside Voz e fala, one level below the category
            assertTrue(Navigation.TABS.contains(Navigation.tabOf(s)));
        }
        assertEquals("Conversa", Navigation.tabOf(Navigation.VOICE));
        for (Navigation.Section c : Navigation.SECTIONS) { assertTrue(c.items.size() <= (Navigation.SETTINGS.equals(c.parent) ? 8 : 5), c.name); assertTrue(all.contains(c.parent), c.parent); }
        List<String> categories = new java.util.ArrayList<>();
        for (Navigation.Section c : Navigation.of(Navigation.SETTINGS)) for (Navigation.Item i : c.items) categories.add(i.title);
        assertEquals(Arrays.asList("Assistente", "Voz e personalidade", "Comandos e automações", "Inteligência e memória", "Sincronização NEXUS", "Privacidade e permissões", "Dispositivos e atualizações", "Ajuda"), categories);
        for (String hub : new String[] {"Conhecimento", "Automações", "Identidade", "Privacidade e dados", "Avançado"}) assertTrue(Navigation.isHub(Navigation.resolve(hub)), "grupo antigo: " + hub);
        assertFalse(Navigation.find("Voz").sensitive, "a voz nunca pede senha");
        assertFalse(Navigation.find("Privacidade").sensitive, "desligar sensores nunca pede senha");
        assertTrue(Navigation.find("Memórias").sensitive && Navigation.find("Cópias").sensitive && Navigation.find("Proteção").sensitive);
    }

    @Test void theSingleButtonFollowsTheRealState() {
        assertEquals(AssistantState.Action.ACTIVATE, AssistantState.of("STOPPED", false, null).action);
        assertEquals(AssistantState.Action.PAUSE, AssistantState.of("IDLE", false, null).action);
        assertEquals(AssistantState.Action.END_SESSION, AssistantState.of("IDLE", true, null).action);
        assertEquals(AssistantState.PESQUISANDO, AssistantState.of("THINKING", true, "pesquisando"));
        assertEquals(AssistantState.RACIOCINANDO, AssistantState.of("THINKING", true, null));
        assertEquals(AssistantState.Action.INTERRUPT, AssistantState.of("SPEAKING", true, null).action);
        for (tech.elonext.ai.governor.BackgroundEngine.State v : tech.elonext.ai.governor.BackgroundEngine.State.values()) assertNotNull(AssistantState.of(v.name(), false, null));
        for (AssistantState s : AssistantState.values()) assertTrue(s.text.length() <= 26 && !s.text.matches(".*(RAM|modelo|agente|%|\\d).*"), s.text);
    }

    @Test void theOwnerNavigatesByVoice() {
        String[][] cases = {{"mostra a conversa", "Conversa"}, {"abre minhas memórias", "Memórias"}, {"mostra os modelos", "Armazenamento"}, {"abre configurações", "Ajustes"}, {"abre a central", "Capacidades"}, {"abre os módulos", "Capacidades"}, {"abre as capacidades", "Capacidades"}, {"abre o ghost one", "GHOST ONE"}, {"fecha tudo", "Início"}};
        for (String[] c : cases) {
            tech.elonext.ai.agent.DeviceCommands.Command k = tech.elonext.ai.agent.DeviceCommands.parse(c[0]);
            assertNotNull(k, c[0]); assertEquals(tech.elonext.ai.agent.DeviceCommands.Kind.SCREEN, k.kind, c[0]); assertEquals(c[1], k.arg("screen"));
        }
        assertEquals(tech.elonext.ai.agent.DeviceCommands.Kind.SETTINGS, tech.elonext.ai.agent.DeviceCommands.parse("abre as configurações do celular").kind);
        assertEquals(tech.elonext.ai.agent.DeviceCommands.Kind.SETTINGS, tech.elonext.ai.agent.DeviceCommands.parse("abre as configurações de wifi").kind);
    }

    @Test void speechLevelFollowsThePlaybackHead() {
        float[] pcm = new float[300];
        for (int i = 100; i < 200; i++) pcm[i] = 0.5f;          // silence, voice, silence: 3 blocks of 100 samples
        SpeechEnvelope e = new SpeechEnvelope(pcm, 100, 1f);
        assertEquals(3, e.blocks());
        assertEquals(0f, e.at(50), 1e-6, "written ahead, but the head is still in the silence");
        assertEquals(0.5f, e.at(150), 1e-6);
        assertEquals(0f, e.at(250), 1e-6);
        assertEquals(0f, e.at(-5), 0f);
        assertEquals(0f, e.at(10_000), 0f, "after the end: silence, not the last level");
        assertEquals(0, new SpeechEnvelope(null, 100, 1f).blocks(), "no samples, no envelope");
    }

    // ------------------------------------------------------------------ the character

    static RobotDirector director(AssistantState s) { RobotDirector d = new RobotDirector(); d.live(s); return d; }

    @Test void theNineStatesComeFromRealStates() {
        assertEquals(9, RobotState.values().length);
        assertEquals(RobotState.IDLE, AssistantState.of("STOPPED", false, null).robot);
        assertEquals(RobotState.IDLE, AssistantState.of("IDLE", false, null).robot, "esperando a palavra não é escuta");
        assertEquals(RobotState.LISTENING, AssistantState.of("LISTENING", false, null).robot);
        assertEquals(RobotState.THINKING, AssistantState.of("THINKING", true, "pesquisando").robot);
        assertEquals(RobotState.EXECUTING, AssistantState.of("EXECUTING", true, null).robot);
        assertEquals(RobotState.RESPONDING, AssistantState.of("SPEAKING", true, null).robot);
        assertEquals(RobotState.ATTENTION, AssistantState.CONFIRMANDO.robot);
        assertEquals(RobotState.ERROR, AssistantState.ERRO.robot);
        for (RobotState r : RobotState.values()) { assertFalse(r.label.isEmpty()); assertEquals(r == RobotState.SUCCESS || r == RobotState.ATTENTION || r == RobotState.ERROR, r.oneShot()); }
    }

    @Test void soundOffShowsSilentOnlyAtRest() {
        for (AssistantState s : AssistantState.values()) {
            RobotDirector d = director(s); d.muted(true);
            assertEquals(s.robot == RobotState.IDLE ? RobotState.SILENT : s.robot, d.shown(0), s.name());
        }
    }

    @Test void anOutcomePlaysOnceAndNeverHidesTheMicrophoneForLong() {
        RobotDirector d = director(AssistantState.EXECUTANDO);
        assertEquals(RobotState.EXECUTING, d.shown(0));
        d.outcome(RobotState.SUCCESS, 1000);
        int one = d.serial();
        d.live(AssistantState.ESCUTANDO);
        assertEquals(RobotState.SUCCESS, d.shown(1500)); assertEquals(400, d.pending(1500));
        assertEquals(RobotState.LISTENING, d.shown(1900)); assertEquals(0, d.pending(1900));
        d.live(AssistantState.AGUARDANDO);
        assertEquals(RobotState.SUCCESS, d.shown(9000), "a confirmação continua parada no repouso");
        d.live(AssistantState.AGUARDANDO); d.muted(true);
        assertEquals(one, d.serial(), "mesmo estado não reinicia a animação");
        d.live(AssistantState.RACIOCINANDO);
        assertEquals(RobotState.THINKING, d.shown(9100), "pedido novo encerra o resultado anterior");
        d.live(AssistantState.AGUARDANDO);
        assertEquals(RobotState.SILENT, d.shown(9200));
        d.outcome(RobotState.SUCCESS, 9300); assertEquals(one + 1, d.serial());
    }

    @Test void cancelledListeningAndFailuresEndWhereTheyShould() {
        RobotDirector d = director(AssistantState.ESCUTANDO);
        d.live(AssistantState.DESATIVADO);
        assertEquals(RobotState.IDLE, d.shown(0));
        d.live(AssistantState.RACIOCINANDO); d.outcome(RobotState.ERROR, 10); d.live(AssistantState.AGUARDANDO);
        assertEquals(RobotState.ERROR, d.shown(5000));
        d.outcome(RobotState.IDLE, 6000);
        assertEquals(RobotState.IDLE, d.shown(6000), "resposta comum limpa o erro anterior");
    }

    static tech.elonext.ai.core.Response answer(tech.elonext.ai.core.Response.Route r, String text, String... tools) {
        return new tech.elonext.ai.core.Response("1", r, text, null, 1, null, Arrays.asList(tools), null, null, 1, null);
    }

    @Test void successOnlyWhenTheActionWasConfirmed() {
        tech.elonext.ai.core.Response.Route tool = tech.elonext.ai.core.Response.Route.TOOL;
        assertEquals(RobotState.SUCCESS, RobotState.outcome(answer(tool, "Lanterna ligada.", "device")));
        assertEquals(RobotState.ERROR, RobotState.outcome(answer(tool, "Não consegui abrir o aplicativo.", "device")));
        assertEquals(RobotState.ERROR, RobotState.outcome(answer(tool, "O Telegram não está instalado neste celular.", "device")));
        assertEquals(RobotState.IDLE, RobotState.outcome(answer(tool, "São 10 horas.")));
        assertEquals(RobotState.IDLE, RobotState.outcome(answer(tech.elonext.ai.core.Response.Route.DELEGATE, "Pedi ao outro aplicativo.", "x")));
        assertEquals(RobotState.ATTENTION, RobotState.outcome(answer(tech.elonext.ai.core.Response.Route.CLARIFY, "Confirma ligar?")));
        assertEquals(RobotState.ERROR, RobotState.outcome(answer(tech.elonext.ai.core.Response.Route.REFUSE, "Isso eu não faço.")));
        assertEquals(RobotState.IDLE, RobotState.outcome(answer(tech.elonext.ai.core.Response.Route.GENERATIVE, "Fotossíntese é…")));
        assertEquals(RobotState.IDLE, RobotState.outcome(null));
    }

    @Test void theCapsuleOnlySaysWhatIsTrue() {
        for (AssistantState a : AssistantState.values()) if (a.robot != RobotState.IDLE)   // work is never hidden by a game or by the network
            assertEquals(a.robot, GhostState.of(a.robot, true, true, false).face(), a.name());
        assertEquals(GhostState.IDLE, GhostState.of(RobotState.IDLE, false, false, true));
        assertEquals(GhostState.SILENT, GhostState.of(RobotState.SILENT, true, false, true));
        assertEquals(GhostState.OFFLINE, GhostState.of(RobotState.IDLE, true, false, false));
        assertEquals(GhostState.GAME, GhostState.of(RobotState.IDLE, false, true, false));
        assertEquals(GhostState.IDLE, GhostState.of(null, false, false, true));
        assertEquals(GhostState.DONE, GhostState.of(RobotState.outcome(answer(tech.elonext.ai.core.Response.Route.TOOL, "Lanterna ligada.", "device")), false, false, true));
        for (GhostState g : GhostState.values()) {
            assertTrue(g.label.length() <= 15, g.label);
            assertFalse((g.label + g.detail).matches(".*[%\\d].*"), "nenhum número que ninguém mediu");
            assertEquals(g.face() != RobotState.IDLE && g.face() != RobotState.SILENT, g.open(), g.name());
        }
    }
}
