package tech.elonext.ai.voice;

import java.util.*;

/**
 * The owner reads a fixed list of everyday requests to the phone and it says how many were understood. Nothing is
 * executed and no audio is kept: only what was written down, whether it means the same, and how long it took.
 * This is the only measurement of the owner's voice in the owner's room; recordings of other people cannot replace it.
 */
public final class VoiceTrial {
    public enum Place {
        QUIET("Silêncio", 95), NOISE("Ruído moderado", 90), FAR("A dois metros", 0);
        public final String label; public final int goal;
        Place(String label, int goal) { this.label = label; this.goal = goal; }
    }
    /** WRONG is the one that matters most: it would have done something else. */
    public enum Outcome { RIGHT, ASKED, NOT_UNDERSTOOD, WRONG, SILENT }

    public static final List<String> PHRASES = Collections.unmodifiableList(Arrays.asList(
        "Elonext, que horas são?", "Abre o zap", "Aumenta o volume", "Próxima música", "Liga a lanterna", "Que dia é hoje?",
        "Elonext, abre a câmera", "Abre o YouTube", "Pula essa", "Coloca um alarme para as sete da manhã", "Tá muito alto", "Quanto é doze mais oito?",
        "Elonext, pausa a música", "Abre as configurações", "Timer de cinco minutos", "Liga para o João", "Volume em trinta por cento", "Desliga a lanterna",
        "Jarvis, próxima música", "Modo silencioso", "Quanto tem de bateria?", "Abre o Insta", "Cancela", "Abre o FF"));

    /** Where it failed: the microphone caught nothing, the words were written wrong, or right words were misunderstood. */
    public enum Cause { NONE(""), CAPTURE("captação"), TRANSCRIPTION("transcrição"), INTERPRETATION("interpretação");
        public final String label;
        Cause(String label) { this.label = label; }
    }

    public static final class Row {
        public final Place place; public final String asked, heard; public final Outcome outcome; public final boolean named, nameHeard;
        public final long recognizeMs; public final double speechDb, noiseDb;
        public final CaptureQuality quality;
        /** Microphone, source and effects used: two settings read with the same phrases can be compared. */
        public final String capture;
        /** A number in digits is not a writing error. */
        public Cause cause() {
            if (outcome == Outcome.RIGHT) return Cause.NONE;
            if (outcome == Outcome.SILENT) return Cause.CAPTURE;
            return Wer.edits(asked, heard)[0] == 0 ? Cause.INTERPRETATION : Cause.TRANSCRIPTION;
        }
        Row(Place p, String asked, String heard, Outcome o, boolean named, boolean nameHeard, VoiceDiagnostics.Turn d) {
            place = p; this.asked = asked; this.heard = heard; outcome = o; this.named = named; this.nameHeard = nameHeard; recognizeMs = d.recognizeMs; speechDb = d.speechDb; noiseDb = d.noiseDb; quality = CaptureQuality.of(d); capture = d.capture;
        }
    }

    /** What a sentence means to the assistant, without doing it; a leading "?" when it would ask first. Null: nothing. */
    public interface Meaning { String of(String text); }

    private final Meaning meaning;
    private final WakeWord wake;
    private final List<Row> rows = new ArrayList<>();

    public VoiceTrial(Meaning meaning, WakeWord wake) { this.meaning = meaning; this.wake = wake; }

    /** One phrase read; heard is null or empty when the microphone caught nothing. */
    public synchronized Row add(Place place, String phrase, String heard, VoiceDiagnostics.Turn turn) {
        String h = heard == null ? "" : heard.trim();
        String want = meaning.of(phrase), got = h.isEmpty() ? null : meaning.of(h);
        if (want == null) { want = phrase; if (got == null && tech.elonext.ai.util.Text.words(h).equals(tech.elonext.ai.util.Text.words(phrase))) got = phrase; }   // an app this phone does not have
        boolean ask = got != null && got.startsWith("?");
        Outcome o = h.isEmpty() ? Outcome.SILENT : got == null ? Outcome.NOT_UNDERSTOOD : ask ? Outcome.ASKED : got.equals(want) ? Outcome.RIGHT : Outcome.WRONG;
        Row r = new Row(place, phrase, h, o, wake.find(phrase).found, wake.find(h).found, turn);
        rows.add(r);
        return r;
    }

    public synchronized List<Row> rows() { return new ArrayList<>(rows); }
    public synchronized void clear() { rows.clear(); }

    public synchronized int count(Place p, Outcome o) { int n = 0; for (Row r : rows) if (r.place == p && (o == null || r.outcome == o)) n++; return n; }

    public synchronized int count(Cause c) { int n = 0; for (Row r : rows) if (r.cause() == c) n++; return n; }

    /** Percent understood at once; -1 before anything was read. */
    public synchronized int percent(Place p) { int n = count(p, null); return n == 0 ? -1 : (int) Math.floor(100.0 * count(p, Outcome.RIGHT) / n); }

    /** One sentence for the screen: a goal counts only with the whole list read. */
    public synchronized String line(Place p) {
        int n = count(p, null);
        if (n == 0) return p.label + ": não testado.";
        String s = p.label + ": " + count(p, Outcome.RIGHT) + " de " + n + " (" + percent(p) + "%).";
        if (p.goal > 0) s += n < PHRASES.size() ? " Faltam " + (PHRASES.size() - n) + " frases." : percent(p) >= p.goal ? " Meta de " + p.goal + "% atingida." : " Abaixo da meta de " + p.goal + "%.";
        int wrong = count(p, Outcome.WRONG);
        return wrong == 0 ? s : s + " Trocas por outra ação: " + wrong + ".";
    }

    private static String word(Outcome o) {
        switch (o) {
            case RIGHT: return "certo";
            case ASKED: return "pediria confirmação";
            case NOT_UNDERSTOOD: return "não entendido";
            case WRONG: return "outra ação";
            default: return "nada ouvido";
        }
    }

    public synchronized String report(String version, String device) {
        StringBuilder b = new StringBuilder("Teste de voz do ELONEXT " + version + " em " + device + "\nNenhuma ação foi executada e nenhum áudio foi guardado.\n\n");
        for (Place p : Place.values()) b.append(line(p)).append('\n');
        b.append("Falhas de captação: ").append(count(Cause.CAPTURE)).append("; de transcrição: ").append(count(Cause.TRANSCRIPTION)).append("; de interpretação: ").append(count(Cause.INTERPRETATION)).append(".\n");
        int named = 0, caught = 0;
        List<Long> ms = new ArrayList<>();
        for (Row r : rows) { if (r.named) { named++; if (r.nameHeard) caught++; } if (r.recognizeMs > 0) ms.add(r.recognizeMs); }
        if (named > 0) b.append("Nome reconhecido: ").append(caught).append(" de ").append(named).append(".\n");
        Collections.sort(ms);
        if (!ms.isEmpty()) b.append("Tempo de reconhecimento: mediana ").append(ms.get((ms.size() - 1) / 2)).append(" ms, maior ").append(ms.get(ms.size() - 1)).append(" ms.\n");
        Map<CaptureQuality, Integer> sound = new EnumMap<>(CaptureQuality.class);
        Map<String, int[]> by = new LinkedHashMap<>();
        for (Row r : rows) {
            if (r.quality != CaptureQuality.GOOD) sound.merge(r.quality, 1, Integer::sum);
            if (!r.capture.isEmpty()) { int[] n = by.computeIfAbsent(r.capture, k -> new int[2]); n[1]++; if (r.outcome == Outcome.RIGHT) n[0]++; }
        }
        for (Map.Entry<CaptureQuality, Integer> e : sound.entrySet()) b.append("Som: ").append(e.getKey().label).append(" em ").append(e.getValue()).append(e.getValue() == 1 ? " frase.\n" : " frases.\n");
        for (Map.Entry<String, int[]> e : by.entrySet()) b.append("Captação (").append(e.getKey()).append("): ").append(e.getValue()[0]).append(" de ").append(e.getValue()[1]).append(" certas.\n");
        for (Row r : rows)
            b.append(String.format(Locale.ROOT, "%n[%s] %s | pedido: %s | ouvido: %s | voz %.0f dBFS, ruído %.0f, %d ms", r.place.label, word(r.outcome) + (r.cause() == Cause.NONE ? "" : " (" + r.cause().label + ")"), r.asked, r.heard.isEmpty() ? "-" : r.heard, r.speechDb, r.noiseDb, r.recognizeMs));
        return b.append('\n').toString();
    }
}
