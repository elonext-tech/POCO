package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.learning.PreferencePredictor;
import tech.elonext.ai.learning.PreferencePredictor.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Capability 110 (preference prediction), with 102 and 103: a vague request ("toca uma música", "abre aquele jogo") is
 * filled from the owner's own history, weighted by recency and by the hour and day it is asked, and a preference the
 * owner said wins over the history. Below the support or confidence floor it asks; a sensitive slot is only suggested.
 * The floors are the class constants, fixed before these cases were written; the data here is synthetic (development).
 */
class PreferencePredictorTest {
    static final ZoneId Z = ZoneId.of("America/Sao_Paulo");
    static final LocalDate TUESDAY = LocalDate.of(2026, 12, 22), SATURDAY = LocalDate.of(2026, 12, 26);

    static long at(LocalDate d, int hour) { return d.atTime(hour, 5).atZone(Z).toInstant().toEpochMilli(); }

    /** {@code n} uses of {@code value}, one per day, the most recent {@code daysAgo} days before {@code day}, at {@code hour}. */
    static List<Use> uses(Slot slot, String value, int n, LocalDate day, int daysAgo, int hour) {
        List<Use> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(new Use(at(day.minusDays(daysAgo + i), hour), slot, value));
        return out;
    }

    static List<Use> all(List<Use> a, List<Use> b) { List<Use> out = new ArrayList<>(a); out.addAll(b); return out; }

    static Prediction predict(Slot s, List<Use> h, List<Stated> st, LocalDate day, int hour) {
        return PreferencePredictor.predict(s, h, st, Z, at(day, hour));
    }

    @Test void vagueRequestsAreRecognizedAndExactOnesAreLeftAlone() {
        assertEquals(Slot.MUSIC, PreferencePredictor.vague("toca uma musica"));
        assertEquals(Slot.MUSIC, PreferencePredictor.vague("coloca um som pra mim"));
        assertEquals(Slot.GAME, PreferencePredictor.vague("abre aquele jogo"));
        assertEquals(Slot.GAME, PreferencePredictor.vague("quero jogar"));
        assertEquals(Slot.VOLUME, PreferencePredictor.vague("coloca o volume de sempre"));
        assertEquals(Slot.CONTACT, PreferencePredictor.vague("liga pra quem eu sempre ligo"));
        assertNull(PreferencePredictor.vague("toca musica"), "continuar a mídia já é um comando exato");
        assertNull(PreferencePredictor.vague("abre o spotify"));
        assertNull(PreferencePredictor.vague("toca coldplay no spotify"));
    }

    @Test void commandsBecomeUsesOfTheRightSlot() {
        long t = at(TUESDAY, 21);
        Use u = PreferencePredictor.use(t, DeviceCommands.parse("toca coldplay no spotify"));
        assertEquals(Slot.MUSIC, u.slot); assertEquals("spotify", u.value);
        u = PreferencePredictor.use(t, DeviceCommands.parse("abre o deezer"));
        assertEquals(Slot.MUSIC, u.slot); assertEquals("deezer", u.value);
        u = PreferencePredictor.use(t, DeviceCommands.parse("abre o free fire"));
        assertEquals(Slot.GAME, u.slot); assertEquals("free fire", u.value);
        u = PreferencePredictor.use(t, DeviceCommands.parse("coloca o volume em 60"));
        assertEquals(Slot.VOLUME, u.slot); assertEquals("60", u.value);
        u = PreferencePredictor.use(t, DeviceCommands.parse("liga para a ana"));
        assertEquals(Slot.CONTACT, u.slot); assertEquals("ana", u.value);
        assertNull(PreferencePredictor.use(t, DeviceCommands.parse("abre o whatsapp")), "nem todo app é música ou jogo");
    }

    @Test void minimumSupportBeforeAnyPrediction() {
        Prediction p = predict(Slot.MUSIC, uses(Slot.MUSIC, "spotify", PreferencePredictor.MIN_SUPPORT - 1, TUESDAY, 1, 21), Collections.emptyList(), TUESDAY, 21);
        assertTrue(p.abstained(), p.toString());
        assertNotNull(p.question);
        p = predict(Slot.MUSIC, uses(Slot.MUSIC, "spotify", PreferencePredictor.MIN_SUPPORT, TUESDAY, 1, 21), Collections.emptyList(), TUESDAY, 21);
        assertFalse(p.abstained(), p.toString());
        assertEquals("spotify", p.value);
        assertEquals(PreferencePredictor.MIN_SUPPORT, p.support);
    }

    @Test void recentUseOutweighsOldHabitAndUsesOutsideTheWindowAreIgnored() {
        List<Use> h = all(uses(Slot.MUSIC, "deezer", 10, TUESDAY, 40, 21), uses(Slot.MUSIC, "spotify", 4, TUESDAY, 1, 21));
        Prediction p = predict(Slot.MUSIC, h, Collections.emptyList(), TUESDAY, 21);
        assertEquals("spotify", p.value, p.toString());
        assertTrue(p.confidence >= PreferencePredictor.MIN_CONFIDENCE && p.confidence < 1, p.toString());
        p = predict(Slot.MUSIC, uses(Slot.MUSIC, "deezer", 10, TUESDAY, PreferencePredictor.WINDOW_DAYS + 1, 21), Collections.emptyList(), TUESDAY, 21);
        assertTrue(p.abstained(), "fora da janela não conta: " + p);
    }

    @Test void statedPreferenceWinsOverHistoryAndADislikeRemovesACandidate() {
        List<Use> h = all(uses(Slot.MUSIC, "spotify", 8, TUESDAY, 1, 21), uses(Slot.MUSIC, "deezer", 4, TUESDAY, 1, 10));
        Prediction p = predict(Slot.MUSIC, h, Collections.singletonList(new Stated("o Deezer", true)), TUESDAY, 21);
        assertEquals("deezer", p.value);
        assertTrue(p.stated);
        assertTrue(p.reason.contains("disse"), p.reason);
        p = predict(Slot.MUSIC, h, Collections.singletonList(new Stated("spotify", false)), TUESDAY, 21);
        assertNotEquals("spotify", p.value, "o que o dono disse não gostar não é sugerido: " + p);
        p = predict(Slot.MUSIC, h, Collections.singletonList(new Stated("pizza", true)), TUESDAY, 21);
        assertEquals("spotify", p.value, "gosto que não é app de música não vale para música: " + p);
        assertFalse(p.stated);
    }

    @Test void abstainsAndAsksWhenTheHistoryIsSplit() {
        List<Use> h = all(uses(Slot.MUSIC, "spotify", 4, TUESDAY, 1, 21), uses(Slot.MUSIC, "deezer", 4, TUESDAY, 1, 21));
        Prediction p = predict(Slot.MUSIC, h, Collections.emptyList(), TUESDAY, 21);
        assertTrue(p.abstained(), p.toString());
        assertTrue(p.question.contains("Spotify") && p.question.contains("Deezer"), p.question);
        assertTrue(p.candidates.containsAll(Arrays.asList("spotify", "deezer")));
    }

    @Test void theHourOfTheRequestPicksTheHabitOfThatHour() {
        List<Use> h = all(uses(Slot.MUSIC, "spotify", 5, TUESDAY, 1, 21), uses(Slot.MUSIC, "youtube music", 5, TUESDAY, 1, 8));
        Prediction night = predict(Slot.MUSIC, h, Collections.emptyList(), TUESDAY, 21);
        assertEquals("spotify", night.value, night.toString());
        assertTrue(night.reason.contains("21h"), night.reason);
        Prediction morning = predict(Slot.MUSIC, h, Collections.emptyList(), TUESDAY, 8);
        assertEquals("youtube music", morning.value, morning.toString());
        assertTrue(morning.reason.contains("8h"), morning.reason);
    }

    @Test void theDayOfTheWeekSeparatesWeekendFromWeekdays() {
        List<Use> h = new ArrayList<>();
        for (int w = 1; w <= 4; w++) {
            h.add(new Use(at(SATURDAY.minusWeeks(w), 15), Slot.GAME, "free fire"));
            h.add(new Use(at(SATURDAY.minusWeeks(w).plusDays(1), 15), Slot.GAME, "free fire"));
            for (int d = 2; d <= 4; d++) h.add(new Use(at(SATURDAY.minusWeeks(w).plusDays(d), 15), Slot.GAME, "minecraft"));
        }
        Prediction sat = predict(Slot.GAME, h, Collections.emptyList(), SATURDAY, 15);
        assertEquals("free fire", sat.value, sat.toString());
        assertTrue(sat.reason.contains("fim de semana"), sat.reason);
        Prediction tue = predict(Slot.GAME, h, Collections.emptyList(), TUESDAY, 15);
        assertEquals("minecraft", tue.value, tue.toString());
        assertTrue(tue.reason.contains("dias de semana"), tue.reason);
    }

    @Test void aSensitiveSlotIsOnlySuggestedNeverTurnedIntoACommand() {
        Prediction p = predict(Slot.CONTACT, uses(Slot.CONTACT, "ana", 6, TUESDAY, 1, 19), Collections.emptyList(), TUESDAY, 19);
        assertEquals("ana", p.value);
        assertTrue(p.sensitive);
        assertNull(PreferencePredictor.command(p), "ligar é sensível: só sugere");
        Prediction music = predict(Slot.MUSIC, uses(Slot.MUSIC, "spotify", 5, TUESDAY, 1, 21), Collections.emptyList(), TUESDAY, 21);
        DeviceCommands.Command c = PreferencePredictor.command(music);
        assertEquals(DeviceCommands.Kind.OPEN_APP, c.kind);
        assertFalse(c.sensitive);
        Prediction vol = predict(Slot.VOLUME, uses(Slot.VOLUME, "60", 5, TUESDAY, 1, 21), Collections.emptyList(), TUESDAY, 21);
        c = PreferencePredictor.command(vol);
        assertEquals(DeviceCommands.Kind.VOLUME, c.kind);
        assertEquals("60", c.arg("percent"));
        assertFalse(c.sensitive);
        assertNull(PreferencePredictor.command(predict(Slot.MUSIC, Collections.emptyList(), Collections.emptyList(), TUESDAY, 21)), "sem previsão não há comando");
    }

    // ---- through the whole core, without a model ----

    @Test void throughTheCoreTheNightMusicAppOpensAndAnUnknownGameIsAskedAndACallIsOnlySuggested() {
        long[] now = {at(TUESDAY.minusDays(5), 21)};
        List<String> ran = new ArrayList<>();
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> now[0], () -> Z);
        FakeLlm llm = new FakeLlm();
        llm.installed = false;
        ai.setLlmProvider(llm);
        ai.setDevice(() -> new DeviceSnapshot(7680, 4000, false, 0, 80, false, false, false, 8, 216));
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() {
                Map<String, String> m = new LinkedHashMap<>();
                m.put("Spotify", "com.spotify.music"); m.put("Deezer", "deezer.android.app"); m.put("Free Fire", "com.dts.freefireth"); m.put("WhatsApp", "com.whatsapp");
                return m;
            }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe()); return new DeviceCommands.Result(true, "Feito."); }
        });
        Response first = ai.handle(Request.text("toca uma música"), null);
        assertEquals(Collections.singletonList("continuar a música"), ran, "sem histórico, continua o player como antes: " + first.text);
        now[0] += 60_000L;
        for (int d = 0; d < 4; d++) {
            ai.handle(Request.text("abre o Spotify"), null);
            now[0] += 3 * 60_000L;
            ai.handle(Request.text("liga para a Ana"), null);
            now[0] += 86_400_000L - 3 * 60_000L;
        }
        ran.clear();
        Response r = ai.handle(Request.text("toca uma música"), null);
        assertEquals(Response.Route.TOOL, r.route, r.toString());
        assertEquals(Collections.singletonList("abrir spotify"), ran, r.text);
        assertTrue(r.text.contains("costuma") && r.text.contains("21h"), r.text);

        now[0] += 60_000L; ran.clear();
        r = ai.handle(Request.text("abre aquele jogo"), null);
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertTrue(ran.isEmpty(), "sem histórico de jogos, pergunta: " + ran);

        now[0] += 60_000L; ran.clear();
        r = ai.handle(Request.text("liga pra quem eu sempre ligo"), null);
        assertEquals(Response.Route.CLARIFY, r.route, r.toString());
        assertTrue(r.text.contains("Ana"), r.text);
        assertTrue(ran.isEmpty(), "ligação nunca roda sozinha: " + ran);

        now[0] += 60_000L; ran.clear();
        ai.handle(Request.text("lembra que eu prefiro o Deezer"), null);
        now[0] += 60_000L; ran.clear();
        r = ai.handle(Request.text("toca uma música"), null);
        assertEquals(Collections.singletonList("abrir deezer"), ran, "a preferência dita vence o histórico: " + r.text);
    }
}
