package tech.elonext.ai.diagnostics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tech.elonext.ai.util.Json;

/**
 * "Testar neste celular": the owner's own proof, in about three minutes and without a computer. It keeps what was
 * measured and what the person confirmed, judges each item by a fixed rule and writes a report. What was not done stays
 * "não testado"; what has no goal is only measured. Nothing that was said, heard or saved is part of it: only counts,
 * times and yes or no. It survives the app being ended, because that is one of the things it must notice.
 */
public final class PhoneTrial {
    public enum Verdict { PASSED("passou"), FAILED("não passou"), MEASURED("medido"), NOT_TESTED("não testado");
        public final String label;
        Verdict(String l) { label = l; }
    }
    public enum Item {
        LISTENING("Ligar a escuta"), CALL("Chamar pelo nome"), HEARD("Ouvir a resposta"), COMMANDS("Entender os pedidos"), SPEED("Tempo até agir"),
        OTHER_APP("Com outro aplicativo aberto"), SCREEN_OFF("Com a tela apagada"), ALIVE("Continuar ligado"), MEMORY("Memória"), BATTERY("Bateria");
        public final String title;
        Item(String t) { title = t; }
    }
    /** Where the phone was when the owner spoke, as the app itself saw it. */
    public enum Place { FRONT, OTHER_APP, SCREEN_OFF }

    /** From the words being recognized to the action or answer ready. The project's own goal. */
    public static final int SPEED_GOAL_MS = 1000;
    public static final int MIN_COMMANDS = 3, SCREEN_OFF_S = 20, ALIVE_S = 120;
    /** Growth from the start to the end of the test that would mean something is not being given back. */
    public static final int MEMORY_GROWTH_MB = 150;

    public static final class Line {
        public final Item item; public final Verdict verdict; public final String why;
        Line(Item i, Verdict v, String w) { item = i; verdict = v; why = w; }
    }

    private static final class Said { Place place; boolean right, sound; long actMs, waitMs; int offS; }

    private final List<Said> said = new ArrayList<>();
    private final Map<Place, Boolean> confirmed = new EnumMap<>(Place.class);
    private long began, ended, process;
    private Boolean listening;
    private String restarted;
    private int memoryFirst = -1, memoryLast = -1;
    private boolean lowMemory;
    private int chargeFirst = -1, chargeLast = -1;
    private boolean charged;

    /** {@code process}: when this process started, to notice another one later. */
    public synchronized void begin(long now, long process) { began = now; this.process = process; }
    public synchronized boolean begun() { return began > 0; }
    public synchronized boolean finished() { return ended > 0; }
    public synchronized void end(long now) { if (ended == 0) ended = now; }

    public synchronized void listening(boolean on) { listening = on; }

    /** One request read by the owner. {@code sound}: the answer really left as sound, by its measured level. */
    public synchronized void said(Place p, boolean right, long actMs, long waitMs, boolean sound) {
        add(p, right, actMs, waitMs, sound, 0);
    }
    /** The same with the screen off, and for how long it had been off when the owner spoke. */
    public synchronized void saidOff(int offS, boolean right, long actMs, long waitMs, boolean sound) { add(Place.SCREEN_OFF, right, actMs, waitMs, sound, offS); }

    private void add(Place p, boolean right, long actMs, long waitMs, boolean sound, int offS) {
        Said s = new Said();
        s.place = p; s.right = right; s.actMs = actMs; s.waitMs = waitMs; s.sound = sound; s.offS = offS;
        said.add(s);
    }
    /** The owner spoke and nothing was understood in the time given. */
    public synchronized void nothing(Place p) { said(p, false, 0, 0, false); }

    /** What only the person knows: it was heard (or it opened). */
    public synchronized void confirm(Place p, boolean yes) { confirmed.put(p, yes); }
    /** Seen every half second. Changing the audio path takes a moment, not a stop; a longer silence starts the count again, and so does time nobody watched. */
    private static final int BLINK_MS = 2000, UNSEEN_MS = 10_000;
    private long hearingFrom = -1, hearingLast, hearingMost;
    /** {@code now}: a clock that only goes forward. {@code on}: the listening is really going on, or answering. */
    public synchronized void hearing(long now, boolean on) {
        if (hearingFrom >= 0 && now - hearingLast > (on ? UNSEEN_MS : BLINK_MS)) hearingFrom = -1;
        if (!on) { missing = true; return; }
        if (missing && now - hearingLast > BLINK_MS || hearingFrom < 0) hearingFrom = now;
        missing = false; hearingLast = now;
        hearingMost = Math.max(hearingMost, now - hearingFrom);
    }
    private boolean missing;
    /** The test was left: whatever comes next is another stretch. */
    public synchronized void hearingEnds() { hearingFrom = -1; }

    /** Another process answers now: Android or the phone maker ended the app in the middle. */
    public synchronized void resumed(long process, String why) {
        if (!begun() || finished() || process == this.process) return;
        restarted = why == null ? "o aplicativo foi encerrado no meio do teste" : why;
        this.process = process;
    }

    public synchronized void memory(int mb, boolean low) { if (mb <= 0) return; if (memoryFirst < 0) memoryFirst = mb; memoryLast = mb; lowMemory |= low; }
    /** Charge left, in µAh as Android counts it; 0 or less when this phone does not tell. */
    public synchronized void battery(int microAh, boolean charging) { charged |= charging; if (microAh <= 0) return; if (chargeFirst < 0) chargeFirst = microAh; chargeLast = microAh; }

    // ------------------------------------------------------------------ julgamento

    private int count(Place p, boolean onlyRight) { int n = 0; for (Said s : said) if ((p == null || s.place == p) && (s.right || !onlyRight)) n++; return n; }

    private List<Long> times() {
        List<Long> t = new ArrayList<>();
        for (Said s : said) if (s.right && s.actMs > 0) t.add(s.actMs);
        Collections.sort(t);
        return t;
    }

    private Line away(Item i, Place p, String nothing) {
        if (count(p, false) == 0) return new Line(i, Verdict.NOT_TESTED, "");
        if (count(p, true) == 0) return new Line(i, Verdict.FAILED, nothing);
        Boolean yes = confirmed.get(p);
        if (yes == null) return new Line(i, Verdict.NOT_TESTED, "atendeu, mas falta a sua confirmação");
        return new Line(i, yes ? Verdict.PASSED : Verdict.FAILED, yes ? "atendeu e você confirmou" : "atendeu, mas você não percebeu o resultado");
    }

    private Line judge(Item i) {
        switch (i) {
            case LISTENING: return listening == null ? new Line(i, Verdict.NOT_TESTED, "") : new Line(i, listening ? Verdict.PASSED : Verdict.FAILED, listening ? "microfone aberto e recebendo som" : "o microfone não abriu ou veio mudo");
            case CALL: {
                int all = count(Place.FRONT, false), ok = count(Place.FRONT, true);
                return all == 0 ? new Line(i, Verdict.NOT_TESTED, "") : new Line(i, ok > 0 ? Verdict.PASSED : Verdict.FAILED, ok > 0 ? "atendeu pelo nome" : "não atendeu em " + all + (all == 1 ? " tentativa" : " tentativas"));
            }
            case HEARD: {
                Boolean yes = confirmed.get(Place.FRONT);
                if (yes == null) return new Line(i, Verdict.NOT_TESTED, "");
                if (count(Place.FRONT, true) == 0) return new Line(i, Verdict.NOT_TESTED, "não provado: nenhum pedido foi atendido");
                boolean out = false;
                for (Said s : said) out |= s.place == Place.FRONT && s.right && s.sound;
                if (yes && !out) return new Line(i, Verdict.NOT_TESTED, "não provado: o som da resposta não foi registrado");
                return new Line(i, yes ? Verdict.PASSED : Verdict.FAILED, yes ? "o som saiu e você ouviu" : out ? "o som saiu, mas você não ouviu" : "o som não saiu");
            }
            case COMMANDS: {
                int all = count(null, false), ok = count(null, true);
                if (all < MIN_COMMANDS) return new Line(i, Verdict.NOT_TESTED, all == 0 ? "" : "foram só " + all + " de " + MIN_COMMANDS + " pedidos");
                return new Line(i, ok == all ? Verdict.PASSED : Verdict.FAILED, ok + " de " + all + " entendidos");
            }
            case SPEED: {
                List<Long> t = times();
                if (t.size() < MIN_COMMANDS) return new Line(i, Verdict.NOT_TESTED, "");
                long middle = t.get((t.size() - 1) / 2);
                return new Line(i, middle <= SPEED_GOAL_MS ? Verdict.PASSED : Verdict.FAILED, "metade em até " + seconds(middle) + ", o mais lento em " + seconds(t.get(t.size() - 1)) + "; meta: " + seconds(SPEED_GOAL_MS));
            }
            case OTHER_APP: return away(i, Place.OTHER_APP, "não atendeu com outro aplicativo na frente");
            case SCREEN_OFF: {
                int most = -1, ok = -1;
                for (Said s : said) if (s.place == Place.SCREEN_OFF) { most = Math.max(most, s.offS); if (s.right) ok = Math.max(ok, s.offS); }
                if (most >= 0 && most < SCREEN_OFF_S) return new Line(i, Verdict.NOT_TESTED, "a tela ficou apagada só " + most + " s; são " + SCREEN_OFF_S);
                if (most >= 0 && ok < SCREEN_OFF_S) return new Line(i, Verdict.FAILED, "não atendeu depois de " + most + " s com a tela apagada");
                return away(i, Place.SCREEN_OFF, "");
            }
            case ALIVE: {
                if (restarted != null) return new Line(i, Verdict.FAILED, restarted);
                if (listening == null || !listening || !finished()) return new Line(i, Verdict.NOT_TESTED, "");
                long s = hearingMost / 1000;
                return s < ALIVE_S ? new Line(i, Verdict.NOT_TESTED, "ouviu sem parar só por " + s + " s; são " + ALIVE_S) : new Line(i, Verdict.PASSED, "ouviu sem parar durante " + s + " s");
            }
            case MEMORY: {
                if (memoryFirst < 0 || !finished()) return new Line(i, Verdict.NOT_TESTED, "");
                int more = memoryLast - memoryFirst;
                return new Line(i, !lowMemory && more < MEMORY_GROWTH_MB ? Verdict.PASSED : Verdict.FAILED, "de " + memoryFirst + " para " + memoryLast + " MB" + (lowMemory ? "; o celular ficou com pouca memória" : ""));
            }
            default: {
                if (charged) return new Line(i, Verdict.NOT_TESTED, "o celular estava carregando");
                long s = (ended - began) / 1000;
                if (chargeFirst < 0 || !finished() || s < ALIVE_S) return new Line(i, Verdict.NOT_TESTED, chargeFirst < 0 && finished() ? "este celular não informa o consumo" : "");
                int used = Math.max(0, chargeFirst - chargeLast);
                return new Line(i, Verdict.MEASURED, String.format(PT, "%.1f mAh em %d s, com a tela ligada na maior parte", used / 1000.0, s));   // three minutes give a hint, not a rate per hour
            }
        }
    }

    private static final Locale PT = new Locale("pt", "BR");
    private static String seconds(long ms) { return String.format(PT, "%.1f s", ms / 1000.0); }

    public synchronized List<Line> lines() { List<Line> l = new ArrayList<>(); for (Item i : Item.values()) l.add(judge(i)); return l; }

    public synchronized int count(Verdict v) { int n = 0; for (Line l : lines()) if (l.verdict == v) n++; return n; }

    /** {@code device}: maker, model and Android version. No serial number, account, place, name or sentence. */
    public synchronized String report(String version, String device, List<String> setting) {
        StringBuilder b = new StringBuilder("Teste do ELONEXT ").append(version).append("\n").append(device).append("\n\n");
        for (Line l : lines()) b.append(l.item.title).append(": ").append(l.verdict.label).append(l.why.isEmpty() ? "" : " (" + l.why + ")").append('\n');
        long most = 0;
        for (Said s : said) if (s.right) most = Math.max(most, s.waitMs);
        if (most > 0) b.append("Do fim da fala até entender, no pior caso: ").append(seconds(most)).append('\n');
        if (!setting.isEmpty()) b.append("\nComo o celular estava: ").append(String.join("; ", setting)).append(".\n");
        return b.append("\nFeito pela pessoa, neste celular. Sem áudio, sem o que foi dito e sem dados pessoais.").toString();
    }

    // ------------------------------------------------------------------ guardado entre processos

    public synchronized String toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("began", began); m.put("ended", ended); m.put("process", process); m.put("hearing", hearingMost);
        if (listening != null) m.put("listening", listening);
        if (restarted != null) m.put("restarted", restarted);
        m.put("m0", (long) memoryFirst); m.put("m1", (long) memoryLast); m.put("low", lowMemory);
        m.put("c0", (long) chargeFirst); m.put("c1", (long) chargeLast); m.put("charged", charged);
        for (Place p : Place.values()) if (confirmed.get(p) != null) m.put("yes" + p.name(), confirmed.get(p));
        List<Object> l = new ArrayList<>();
        for (Said s : said) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("place", s.place.name()); x.put("right", s.right); x.put("sound", s.sound); x.put("act", s.actMs); x.put("wait", s.waitMs); x.put("off", (long) s.offS);
            l.add(x);
        }
        m.put("said", l);
        return Json.write(m);
    }

    /** What an earlier process left; null when there is nothing or it cannot be read. */
    @SuppressWarnings("unchecked") public static PhoneTrial of(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            Map<String, Object> m = Json.object(json);
            PhoneTrial t = new PhoneTrial();
            t.began = Json.num(m, "began", 0); t.ended = Json.num(m, "ended", 0); t.process = Json.num(m, "process", 0); t.hearingMost = Json.num(m, "hearing", 0);
            if (m.containsKey("listening")) t.listening = Json.bool(m, "listening", false);
            t.restarted = Json.str(m, "restarted", null);
            t.memoryFirst = (int) Json.num(m, "m0", -1); t.memoryLast = (int) Json.num(m, "m1", -1); t.lowMemory = Json.bool(m, "low", false);
            t.chargeFirst = (int) Json.num(m, "c0", -1); t.chargeLast = (int) Json.num(m, "c1", -1); t.charged = Json.bool(m, "charged", false);
            for (Place p : Place.values()) if (m.containsKey("yes" + p.name())) t.confirmed.put(p, Json.bool(m, "yes" + p.name(), false));
            for (Object o : Json.list(m, "said")) {
                Map<String, Object> x = (Map<String, Object>) o;
                t.add(Place.valueOf(Json.str(x, "place", "")), Json.bool(x, "right", false), Json.num(x, "act", 0), Json.num(x, "wait", 0), Json.bool(x, "sound", false), (int) Json.num(x, "off", 0));
            }
            return t.begun() ? t : null;
        } catch (RuntimeException e) { return null; }
    }
}
