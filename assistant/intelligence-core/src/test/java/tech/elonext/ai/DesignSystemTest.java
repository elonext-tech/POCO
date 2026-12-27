package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.design.*;
import tech.elonext.ai.design.PlanetMotion.State;
import tech.elonext.ai.governor.DeviceSnapshot;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * ELONEXT ULTRA redesign (Titanium Edition): tokens and contrast, navigation that keeps every former screen,
 * planet states driven only by real inputs, adaptive quality that never outranks the AI, and the reference renderer.
 */
class DesignSystemTest {
    static final Palette.Theme[] THEMES = {Palette.DARK, Palette.LIGHT};

    @Test void brandPrimitivesAreTheOwnersColors() {
        assertEquals(0xFF0C0F12, Palette.OBSIDIAN);
        assertEquals(0xFF181D20, Palette.CARBON);
        assertEquals(0xFF343940, Palette.TITANIUM);
        assertEquals(0xFF267DFF, Palette.BLUE);
        assertEquals(0xFF6FB1FF, Palette.BLUE_ACTIVE);
        assertEquals(0xFFFF893D, Palette.ORANGE);
        assertEquals(0xFFDFE2E5, Palette.PLATINUM);
        assertEquals(Palette.OBSIDIAN, Palette.DARK.bg);
        assertEquals(Palette.CARBON, Palette.DARK.surface);
        assertEquals(Palette.TITANIUM, Palette.DARK.line);
        assertEquals(Palette.PLATINUM, Palette.DARK.text);
    }

    @Test void everyThemeMeetsWcagAa() {
        for (Palette.Theme t : THEMES) {
            for (int bg : new int[] {t.bg, t.surface, t.surfaceRaised}) {
                assertTrue(Palette.contrast(t.text, bg) >= 7, t.name + " text " + Palette.contrast(t.text, bg));
                assertTrue(Palette.contrast(t.textMuted, bg) >= 4.5, t.name + " muted " + Palette.contrast(t.textMuted, bg));
                assertTrue(Palette.contrast(t.warn, bg) >= 4.5, t.name + " warn " + Palette.contrast(t.warn, bg));
                assertTrue(Palette.contrast(t.danger, bg) >= 4.5, t.name + " danger " + Palette.contrast(t.danger, bg));
                assertTrue(Palette.contrast(t.accent, bg) >= 3, t.name + " accent as a control " + Palette.contrast(t.accent, bg));
            }
            assertTrue(Palette.contrast(t.onAccent, t.accent) >= 4.5, t.name + " primary button " + Palette.contrast(t.onAccent, t.accent));
        }
        assertEquals(21.0, Palette.contrast(0xFF000000, 0xFFFFFFFF), 0.01);
    }

    @Test void theHomeSaysWhatHoldsTheAssistantBack() {
        assertEquals("", tech.elonext.ai.design.AssistantState.mode(tech.elonext.ai.governor.ResourceGovernor.Profile.SMART, true));
        assertEquals("Offline", tech.elonext.ai.design.AssistantState.mode(tech.elonext.ai.governor.ResourceGovernor.Profile.SMART, false));
        assertEquals("Modo econômico · Offline", tech.elonext.ai.design.AssistantState.mode(tech.elonext.ai.governor.ResourceGovernor.Profile.ECONOMIC, false));
        assertEquals("Modo jogo", tech.elonext.ai.design.AssistantState.mode(tech.elonext.ai.governor.ResourceGovernor.Profile.GAMER, true));
    }

    @Test void motionTokensStayInTheOwnersRanges() {
        assertTrue(Motion.NAV >= 200 && Motion.NAV <= 300 && Motion.NAV_EXIT >= 200 && Motion.NAV_EXIT < Motion.NAV);
        assertTrue(Motion.PRESS >= 100 && Motion.PRESS <= 150);
        assertTrue(Motion.PANEL >= 250 && Motion.PANEL <= 350 && Motion.PANEL_EXIT < Motion.PANEL);
        assertTrue(Motion.PLANET_STATE >= 400 && Motion.PLANET_STATE <= 700);
        assertTrue(Motion.INTRO <= 1000);
        assertEquals(0, Motion.scaled(Motion.NAV, 0f));
        assertEquals(Motion.NAV, Motion.scaled(Motion.NAV, 1f));
        assertEquals(0f, Motion.easeOut(0f), 1e-6); assertEquals(1f, Motion.easeOut(1f), 1e-6);
        assertEquals(0.5f, Motion.easeInOut(0.5f), 1e-6);
    }

    @Test void theControlCenterKeepsEveryFormerScreenInEightCategories() {
        assertEquals(Arrays.asList("Assistente", "Inteligência", "Conhecimento", "Identidade e memória", "Visão", "Automações", "Privacidade", "Sistema"),
            Navigation.CATEGORIES.stream().map(c -> c.name).collect(java.util.stream.Collectors.toList()));
        List<String> all = Navigation.screens();
        assertEquals(all.size(), new HashSet<>(all).size(), "cada tela tem um lugar só");
        for (String old : Navigation.LEGACY_SCREENS) assertTrue(all.contains(Navigation.resolve(old)) && !Navigation.HOME.equals(Navigation.resolve(old)), "perdeu a tela " + old);
        assertEquals(Navigation.HOME, Navigation.resolve("desconhecida"));
        for (String s : all) {   // back always ends at the home, in at most two steps
            String b = s; int steps = 0;
            while (Navigation.backFrom(b) != null) { b = Navigation.backFrom(b); steps++; }
            assertEquals(Navigation.HOME, b); assertTrue(steps <= 2);
        }
        for (Navigation.Category c : Navigation.CATEGORIES) assertTrue(c.items.size() <= 5, c.name);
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
        String[][] cases = {{"mostra a conversa", "Conversa"}, {"abre minhas memórias", "Memórias"}, {"mostra os modelos", "Modelos"}, {"abre configurações", "Central de controle"}, {"fecha tudo", "Início"}};
        for (String[] c : cases) {
            tech.elonext.ai.agent.DeviceCommands.Command k = tech.elonext.ai.agent.DeviceCommands.parse(c[0]);
            assertNotNull(k, c[0]); assertEquals(tech.elonext.ai.agent.DeviceCommands.Kind.SCREEN, k.kind, c[0]); assertEquals(c[1], k.arg("screen"));
        }
        assertEquals(tech.elonext.ai.agent.DeviceCommands.Kind.SETTINGS, tech.elonext.ai.agent.DeviceCommands.parse("abre as configurações do celular").kind);
        assertEquals(tech.elonext.ai.agent.DeviceCommands.Kind.SETTINGS, tech.elonext.ai.agent.DeviceCommands.parse("abre as configurações de wifi").kind);
    }

    // ------------------------------------------------------------------ planet states

    @Test void restRotatesSlowlyAndProcessingSpeedsUp() {
        PlanetMotion m = new PlanetMotion();
        m.frame(0);
        PlanetMotion.Frame rest = m.frame(1000);
        assertEquals(State.REPOUSO, rest.state);
        assertTrue(rest.spinDegPerSec > 0 && rest.spinDegPerSec < 10);
        assertTrue(rest.rotationDeg > 0, "turns while visible");
        m.set(State.PROCESSANDO, 1000);
        PlanetMotion.Frame mid = m.frame(1000 + Motion.PLANET_STATE / 2);
        PlanetMotion.Frame done = m.frame(1000 + Motion.PLANET_STATE + 1000);
        assertTrue(mid.spinDegPerSec > rest.spinDegPerSec && mid.spinDegPerSec < done.spinDegPerSec, "eased, not a jump");
        assertEquals(1f, done.blend, 1e-6);
        // Real pipeline events add a kick that decays when they stop: no pretend work.
        m.event(3000);
        float kicked = m.frame(3000).spinDegPerSec;
        float calm = m.frame(4000).spinDegPerSec;
        assertTrue(kicked > calm);
    }

    @Test void listeningWavesFollowTheMeasuredMicrophoneOnly() {
        PlanetMotion m = new PlanetMotion();
        m.micLevel(-10, true, 0);                         // ignored: not listening
        m.set(State.OUVINDO, 0);
        assertEquals(0f, m.frame(10).wave, 1e-6);
        m.micLevel(-70, false, 100);
        assertEquals(0f, m.frame(110).wave, 1e-6, "silence makes no wave");
        m.micLevel(-15, true, 200);
        float loud = m.frame(210).wave;
        assertTrue(loud > 0.8f);
        assertEquals(0f, m.frame(200 + 400).wave, 1e-6, "levels stopped arriving: the wave stops");
    }

    @Test void answeringPulsesOnlyWithTheAudioPlayed() {
        PlanetMotion m = new PlanetMotion();
        m.set(State.FALANDO, 0);
        PlanetMotion.Frame sys = m.frame(800);
        assertEquals(0f, sys.pulse, 1e-6, "system voice gives no level: steady glow, no guessed pulse");
        assertTrue(sys.energy > 0.5f);
        m.speechLevel(0.2f, 900);
        assertTrue(m.frame(910).pulse > 0.4f);
        m.speechLevel(0f, 1000);
        assertTrue(m.frame(1010).pulse < 0.4f);
    }

    @Test void executingShowsOnlyRealProgress() {
        PlanetMotion m = new PlanetMotion();
        m.progress(0.5f);                                 // ignored outside a measurable state
        m.set(State.EXECUTANDO_TAREFA, 0);
        assertEquals(-1f, m.frame(10).progress, 1e-6);
        assertEquals("Planeta: executando tarefa", m.frame(10).label);
        m.progress(0.42f);
        assertEquals(0.42f, m.frame(20).progress, 1e-6);
        assertEquals("Planeta: executando tarefa, 42 %", m.frame(20).label);
        m.set(State.REPOUSO, 30);
        assertEquals(-1f, m.frame(40).progress, 1e-6);
    }

    @Test void doneIsABriefPulseThenRest() {
        PlanetMotion m = new PlanetMotion();
        m.set(State.CONCLUIDO, 1000);
        assertEquals(State.CONCLUIDO, m.frame(1000).state);
        assertTrue(m.frame(1000 + Motion.PLANET_DONE_PULSE / 2).pulse > 0.9f);
        PlanetMotion.Frame after = m.frame(1000 + Motion.PLANET_DONE_PULSE + 50);
        assertEquals(State.REPOUSO, after.state);
        assertEquals(0f, after.pulse, 1e-6);
    }

    @Test void errorIsDiscreetAmberAndStopsMoving() {
        PlanetMotion m = new PlanetMotion();
        m.set(State.ERRO, 0);
        PlanetMotion.Frame f = m.frame(Motion.PLANET_STATE + 10);
        assertEquals(1f, f.amber, 1e-6);
        assertEquals(0f, f.spinDegPerSec, 1e-6);
        assertFalse(m.animating(Motion.PLANET_STATE + 10), "no frames once the amber has settled");
        assertEquals("Planeta: erro", f.label);
        m.set(State.REPOUSO, 2000);
        assertEquals(0f, m.frame(2000 + Motion.PLANET_STATE).amber, 1e-6);
    }

    @Test void reducedMotionMeansNoRotationAndInstantStates() {
        PlanetMotion m = new PlanetMotion();
        m.motionScale(0f);
        m.set(State.PROCESSANDO, 0);
        PlanetMotion.Frame f = m.frame(1);
        assertEquals(1f, f.blend, 1e-6);
        assertEquals(0f, f.spinDegPerSec, 1e-6);
        assertEquals(0f, m.frame(5000).rotationDeg, 1e-6);
        assertFalse(m.animating(5000));
    }

    // ------------------------------------------------------------------ quality

    static DeviceSnapshot dev(int availMb, boolean low, int thermal, int battery, boolean charging, boolean saver, boolean game) {
        return new DeviceSnapshot(7600, availMb, low, thermal, battery, charging, saver, game, 8);
    }

    @Test void qualityProfilesAndTheirCaps() {
        PlanetQuality.Conditions ok = new PlanetQuality.Conditions();
        DeviceSnapshot fine = dev(3000, false, 0, 80, false, false, false);
        assertEquals(PlanetQuality.Mode.STATIC, PlanetQuality.plan(PlanetQuality.Profile.ECO, fine, ok).mode);
        PlanetQuality.Plan smart = PlanetQuality.plan(PlanetQuality.Profile.SMART, fine, ok);
        assertEquals(PlanetQuality.Mode.ANIMATED, smart.mode); assertEquals(30, smart.maxFps);
        PlanetQuality.Plan ultra = PlanetQuality.plan(PlanetQuality.Profile.ULTRA, fine, ok);
        assertEquals(60, ultra.maxFps); assertEquals(1f, ultra.resolution, 1e-6);
        assertEquals(30, PlanetQuality.fpsFor(ultra, State.REPOUSO), "slow rest rotation needs no 60 fps");
        assertEquals(60, PlanetQuality.fpsFor(ultra, State.PROCESSANDO));
        PlanetQuality.Plan gamer = PlanetQuality.plan(PlanetQuality.Profile.GAMER, fine, ok);
        assertEquals(24, gamer.maxFps); assertEquals(0.5f, gamer.resolution, 1e-6);
        assertEquals(12, PlanetQuality.plan(PlanetQuality.Profile.GAMER, fine, new PlanetQuality.Conditions().generating(true)).maxFps);
        assertEquals(PlanetQuality.Profile.SMART, PlanetQuality.parse("qualquer"));
        assertEquals(PlanetQuality.Profile.GAMER, PlanetQuality.parse("gamer"));
    }

    @Test void theAiComesFirst() {
        DeviceSnapshot fine = dev(3000, false, 0, 80, false, false, false);
        PlanetQuality.Plan gen = PlanetQuality.plan(PlanetQuality.Profile.ULTRA, fine, new PlanetQuality.Conditions().generating(true));
        assertEquals(30, gen.maxFps);
        assertTrue(gen.reason.contains("modelo gerando resposta"), gen.reason);
        assertEquals(15, PlanetQuality.plan(PlanetQuality.Profile.SMART, fine, new PlanetQuality.Conditions().generating(true)).maxFps);
    }

    @Test void protectionsAlwaysWin() {
        PlanetQuality.Conditions ok = new PlanetQuality.Conditions();
        for (PlanetQuality.Profile p : PlanetQuality.Profile.values()) {
            assertEquals(PlanetQuality.Mode.SUSPENDED, PlanetQuality.plan(p, null, new PlanetQuality.Conditions().visible(false)).mode);
            assertEquals(PlanetQuality.Mode.SUSPENDED, PlanetQuality.plan(p, null, new PlanetQuality.Conditions().screenOn(false)).mode);
            assertEquals(PlanetQuality.Mode.STATIC, PlanetQuality.plan(p, dev(3000, false, 0, 80, false, false, false), new PlanetQuality.Conditions().memoryPressure(true)).mode);
            assertEquals(PlanetQuality.Mode.STATIC, PlanetQuality.plan(p, dev(300, true, 0, 80, false, false, false), ok).mode);
            assertEquals(PlanetQuality.Mode.STATIC, PlanetQuality.plan(p, dev(3000, false, 3, 80, false, false, false), ok).mode);
            assertEquals(PlanetQuality.Mode.STATIC, PlanetQuality.plan(p, dev(3000, false, 0, 80, false, true, false), ok).mode);
            assertEquals(PlanetQuality.Mode.STATIC, PlanetQuality.plan(p, dev(3000, false, 0, 80, false, false, true), ok).mode);
            assertEquals(PlanetQuality.Mode.STATIC, PlanetQuality.plan(p, dev(3000, false, 0, 80, false, false, false), new PlanetQuality.Conditions().reduceMotion(true)).mode);
        }
        assertEquals("aparelho quente", PlanetQuality.plan(PlanetQuality.Profile.ULTRA, dev(3000, false, 4, 80, false, false, false), ok).reason);
        assertEquals(20, PlanetQuality.plan(PlanetQuality.Profile.ULTRA, dev(3000, false, 2, 80, false, false, false), ok).maxFps);
        assertEquals(15, PlanetQuality.plan(PlanetQuality.Profile.ULTRA, dev(3000, false, 0, 10, false, false, false), ok).maxFps);
        assertEquals(15, PlanetQuality.plan(PlanetQuality.Profile.SMART, dev(900, false, 0, 80, false, false, false), ok).maxFps);
        assertEquals(15, PlanetQuality.plan(PlanetQuality.Profile.ULTRA, null, ok).maxFps, "unknown device: cautious");
    }

    @Test void limitsAreCumulativeWhileGenerating() {
        // 0.6.0: a generation used to hide the thermal, battery and RAM limits (else-if chain). Now they stack.
        PlanetQuality.Conditions gen = new PlanetQuality.Conditions().generating(true);
        PlanetQuality.Plan hot = PlanetQuality.plan(PlanetQuality.Profile.ULTRA, dev(3000, false, 2, 80, false, false, false), gen);
        assertEquals(10, hot.maxFps);
        assertEquals(0.75f, hot.resolution, 1e-6, "moderate heat lowers the resolution even while generating");
        assertTrue(hot.reason.contains("modelo gerando resposta") && hot.reason.contains("temperatura moderada"), hot.reason);
        PlanetQuality.Plan all = PlanetQuality.plan(PlanetQuality.Profile.ULTRA, dev(900, false, 2, 10, false, false, false), gen);
        assertEquals(10, all.maxFps);
        assertEquals(0.5f, all.resolution, 1e-6);
        assertTrue(all.reason.contains("bateria") && all.reason.contains("RAM"), all.reason);
        // Without a generation the single limits keep their 0.5.0 values.
        assertEquals(15, PlanetQuality.plan(PlanetQuality.Profile.ULTRA, dev(3000, false, 2, 10, false, false, false), new PlanetQuality.Conditions()).maxFps);
        for (PlanetQuality.Profile p : PlanetQuality.Profile.values())
            for (int th = 0; th <= 2; th++) for (int bat : new int[] {80, 10}) for (int av : new int[] {3000, 900}) {
                DeviceSnapshot d = dev(av, false, th, bat, false, false, false);
                PlanetQuality.Plan idle = PlanetQuality.plan(p, d, new PlanetQuality.Conditions());
                PlanetQuality.Plan busy = PlanetQuality.plan(p, d, gen);
                assertTrue(busy.maxFps <= idle.maxFps && busy.resolution <= idle.resolution, p + " " + th + " " + bat + " " + av);
            }
    }

    @Test void fifteenStatesFromRealStages() {
        assertEquals(15, State.values().length);
        assertEquals(State.INTERPRETANDO, State.ofStage("entendendo"));
        assertEquals(State.RECUPERANDO_MEMORIAS, State.ofStage("lembrando"));
        assertEquals(State.PESQUISANDO, State.ofStage("pesquisando"));
        assertEquals(State.PROCESSANDO, State.ofStage("pensando"));
        assertEquals(State.PROCESSANDO, State.ofStage("raciocinando"));
        assertEquals(State.EXECUTANDO_TAREFA, State.ofStage("executando"));
        assertEquals(State.OUVINDO, State.ofStage("ouvindo"));
        assertEquals(State.FALANDO, State.ofStage("falando"));
        assertNull(State.ofStage("qualquer coisa"), "unknown stage: keep the state, never invent one");
        java.util.Set<String> labels = new java.util.HashSet<>();
        for (State st : State.values()) {
            PlanetMotion m = new PlanetMotion();
            m.set(st, 0);
            PlanetMotion.Frame f = m.frame(100);
            assertTrue(labels.add(PlanetMotion.label(st, -1)), "label repeated for " + st);
            assertFalse(f.label.contains("%"), "no percentage without real progress: " + st);
            if (st.working() || st.measurable()) assertTrue(f.sweep >= 0 && f.sweep < 1, "indeterminate arc in " + st);
            else assertEquals(-1f, f.sweep, 0f, "no arc in " + st);
        }
    }

    @Test void realProgressReplacesTheSweepAndReducedMotionStopsIt() {
        PlanetMotion m = new PlanetMotion();
        m.set(State.BAIXANDO_MODELO, 0);
        m.progress(0.4f);
        PlanetMotion.Frame f = m.frame(500);
        assertEquals(0.4f, f.progress, 1e-6);
        assertEquals(-1f, f.sweep, 0f);
        assertEquals("Planeta: baixando modelo, 40 %", f.label);
        PlanetMotion still = new PlanetMotion();
        still.motionScale(0);
        still.set(State.INDEXANDO, 0);
        assertEquals(-1f, still.frame(700).sweep, 0f, "reduced motion: no moving arc");
        PlanetMotion wait = new PlanetMotion();
        wait.set(State.AGUARDANDO_CONFIRMACAO, 0);
        wait.event(10);   // not a working state: no kick
        assertTrue(wait.frame(1500).spinDegPerSec <= 6f);
    }

    @Test void sweepLightsAnArcOfTheRing() {
        PlanetMotion.Frame base = frame(State.REPOUSO, 2000);
        PlanetMotion.Frame arc = frame(State.REPOUSO, 2000);
        arc.sweep = 0.0f;
        int[] a = render(base, 96), b = render(arc, 96);
        int differ = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) differ++;
        assertTrue(differ > 20 && differ < a.length / 4, "the arc changes only part of the ring: " + differ);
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

    // ------------------------------------------------------------------ renderer

    static int[] render(PlanetMotion.Frame f, int size) {
        int[] px = new int[size * size];
        PlanetRaster.render(px, size, size, f, new PlanetRaster.Look(Palette.OBSIDIAN, 3));
        return px;
    }

    static PlanetMotion.Frame frame(State s, long settle) {
        PlanetMotion m = new PlanetMotion();
        m.frame(0);
        m.set(s, 0);
        return m.frame(settle);
    }

    /** Determinism and background are exact; the brightness bounds are sanity checks chosen loosely, not a look test. */
    @Test void rendererIsDeterministicOpaqueAndOnBrand() {
        PlanetMotion.Frame f = frame(State.REPOUSO, 2000);
        int[] a = render(f, 96), b = render(f, 96);
        assertArrayEquals(a, b);
        for (int p : a) assertEquals(0xFF, p >>> 24);
        assertEquals(Palette.OBSIDIAN, a[0], "corners are the page background: the planet sits on it seamlessly");
        int center = a[48 * 96 + 48];
        assertNotEquals(Palette.OBSIDIAN, center);
        // Premium dark: the obsidian surface stays dark on average, with a highlight somewhere.
        long sum = 0; int max = 0, n = 0;
        for (int y = 30; y < 66; y++) for (int x = 30; x < 66; x++) { int p = a[y * 96 + x]; int l = ((p >> 16) & 255) + ((p >> 8) & 255) + (p & 255); sum += l; max = Math.max(max, l); n++; }
        assertTrue(sum / n < 3 * 90, "average " + sum / n);
        assertTrue(max > 3 * 150, "specular highlight " + max);
    }

    /** Sanity check of direction (amber shifts red over green; full progress adds green light), not of appearance. */
    @Test void errorTintsAmberAndProgressLightsTheRing() {
        int[] rest = render(frame(State.REPOUSO, 2000), 128), err = render(frame(State.ERRO, 2000), 128);
        long redRest = 0, redErr = 0, greenRest = 0, greenErr = 0;
        for (int i = 0; i < rest.length; i++) {
            redRest += (rest[i] >> 16) & 255; redErr += (err[i] >> 16) & 255;
            greenRest += (rest[i] >> 8) & 255; greenErr += (err[i] >> 8) & 255;
        }
        assertTrue(redErr - greenErr > redRest - greenRest, "amber shifts red over green");
        PlanetMotion m = new PlanetMotion();
        m.set(State.EXECUTANDO_TAREFA, 0);
        PlanetMotion.Frame unknown = m.frame(2000);
        int[] none = render(unknown, 128);
        m.progress(1f);
        int[] full = render(m.frame(2001), 128);
        int brighter = 0;
        for (int i = 0; i < none.length; i++) if (((full[i] >> 8) & 255) > ((none[i] >> 8) & 255) + 20) brighter++;
        assertTrue(brighter > 50, "a complete progress lights the ring: " + brighter);
    }

    /** Sanity check only: the ring reaches past the sphere on the left (occlusion front/back is checked by eye). */
    @Test void ringExtendsPastTheSphere() {
        int size = 200;
        int[] px = render(frame(State.REPOUSO, 2000), size);
        int ringOutside = 0;
        for (int x = 0; x < 20; x++) for (int y = 0; y < size; y++) {
            int p = px[y * size + x];
            if (p != Palette.OBSIDIAN && ((p >> 8) & 255) > 40) ringOutside++;
        }
        assertTrue(ringOutside > 0, "the ring extends past the sphere on the left");
    }

    @Test void softwareFrameCostIsMeasured() {
        // Host measurement only (JIT on x86): recorded in docs/PERFORMANCE_REPORT.md as a host number, never as a device one.
        PlanetMotion.Frame f = frame(State.PROCESSANDO, 2000);
        int[] px = new int[256 * 256];
        for (int i = 0; i < 3; i++) PlanetRaster.render(px, 256, 256, f, new PlanetRaster.Look(Palette.OBSIDIAN, 3));
        long t0 = System.nanoTime();
        int runs = 5;
        for (int i = 0; i < runs; i++) PlanetRaster.render(px, 256, 256, f, new PlanetRaster.Look(Palette.OBSIDIAN, 3));
        double ms = (System.nanoTime() - t0) / 1e6 / runs;
        System.out.printf(Locale.ROOT, "planeta em software, 256x256, host: %.1f ms por quadro%n", ms);
        assertTrue(ms < 2000, "regression ceiling only (an accidental loop), not a performance target: " + ms);
    }
}
