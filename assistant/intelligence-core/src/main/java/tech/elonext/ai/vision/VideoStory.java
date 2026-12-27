package tech.elonext.ai.vision;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a video shows, in order of time (module 64): the scenes the vision model described, the text read in the frames
 * and what was said. Each part arrives from its own step, so the video is never whole in memory. The story is kept in
 * the Library as text, one line per moment, and questions about it are answered from those lines, with their times.
 */
public final class VideoStory {
    public enum Kind {
        SEEN("cena"), WRITTEN("texto na tela"), SAID("fala");
        final String label;
        Kind(String label) { this.label = label; }
    }

    static final class Moment {
        final long ms; final Kind kind; final String text;
        Moment(long ms, Kind kind, String text) { this.ms = ms; this.kind = kind; this.text = text; }
        String line() { return "[" + clock(ms) + "] " + kind.label + ": " + text; }
    }

    /** Topic of the videos in the Library. */
    public static final String TOPIC = "vídeo";
    /** A question about an instant accepts what happened up to this far from it. */
    static final long NEAR_MS = 15_000;
    static final int MAX_LINES = 8;

    private static final Pattern LINE = Pattern.compile("\\[(\\d{1,3}):(\\d{2})\\] (cena|texto na tela|fala): (.+)");
    private static final Pattern ABOUT = Pattern.compile("\\b(?:o|no|do|desse|desta|deste|nesse|neste|esse|este|daquele|naquele|aquele|ultimo) (?:ultimo )?video\\b");
    private static final Pattern ASKS = Pattern.compile("^(?:e )?(?:o que|que|quem|quando|onde|qual|quais|quantas? pessoas?|em que|resum\\w+|faz(?:er)? um resumo|me (?:conta|diz|fala|resume)|conta|tem|aparec\\w+|algu?em|fala\\w*|do que|sobre o que)\\b");
    private static final Pattern CLOCK = Pattern.compile("\\b(\\d{1,3}):(\\d{2})\\b");
    private static final Pattern MINUTE = Pattern.compile("\\b(?:minuto (\\d{1,3})|(\\d{1,3}) minutos?)(?: e (\\d{1,2})(?: segundos?)?)?\\b");
    private static final Pattern SECOND = Pattern.compile("\\b(?:segundo (\\d{1,3})|(\\d{1,3}) segundos?)\\b");
    private static final Pattern SPOKEN = Pattern.compile("\\b(?:fal\\w+|diz\\w*|disse\\w*|dito|conversa\\w*|cont\\w+)\\b");
    private static final Pattern WRITING = Pattern.compile("\\b(?:escrit[oa]s?|textos?|letreiros?|legendas?|placas?)\\b");
    private static final Set<String> EMPTY = new HashSet<>(Arrays.asList("video", "videos", "aparece", "aparecem", "acontece", "acontecem", "momento", "quando",
        "sobre", "nesse", "neste", "desse", "deste", "daquele", "naquele", "ultimo", "parte", "mostra", "falam", "falou", "fala", "dizem", "disse", "minuto",
        "minutos", "segundo", "segundos", "alguem", "alguma", "algum", "coisa", "resumo", "resume", "onde", "qual", "quais", "quem", "tem",
        "esta", "estao", "este", "esse", "essa", "isso", "isto", "aquele", "voce", "para", "como", "mais", "dele", "dela", "eles", "elas", "depois", "antes", "fazendo", "usa", "usam",
        "escrito", "escrita", "escritos", "texto", "textos", "letreiro", "letreiros", "legenda", "legendas", "tela", "contam", "conta", "conversam", "falando", "dito"));

    private final List<Moment> moments = new ArrayList<>();
    private long lengthMs;

    public VideoStory length(long ms) { lengthMs = Math.max(lengthMs, ms); return this; }

    /** Adds one moment; the same text on screen in frames in a row counts once. */
    public void add(Kind kind, long ms, String text) {
        String t = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return;
        if (kind != Kind.SAID) for (int i = moments.size() - 1; i >= 0; i--) {
            Moment m = moments.get(i);
            if (m.kind != kind) continue;
            if (m.text.equalsIgnoreCase(t)) return;
            break;
        }
        for (Moment m : moments) if (m.kind == kind && m.ms == ms && m.text.equals(t)) return;   // sections of the Library overlap
        moments.add(new Moment(Math.max(0, ms), kind, t));
        lengthMs = Math.max(lengthMs, ms);
    }

    public boolean isEmpty() { return moments.isEmpty(); }

    private List<Moment> ordered() {
        List<Moment> l = new ArrayList<>(moments);
        l.sort(Comparator.comparingLong(m -> m.ms));
        return l;
    }

    int count(Kind k) { int n = 0; for (Moment m : moments) if (m.kind == k) n++; return n; }

    /** The text kept in the Library, one section per minute that has something. It does not say "vídeo", so a sentence about videos in general does not land on it. */
    public String document(String name) {
        StringBuilder b = new StringBuilder("# ").append(name).append("\n");
        long minute = -1;
        for (Moment m : ordered()) {
            if (m.ms / 60_000 != minute) {
                minute = m.ms / 60_000;
                b.append("\n## De ").append(minute).append(":00 a ").append(minute).append(":59\n\n");
            }
            b.append(m.line()).append('\n');
        }
        return b.toString();
    }

    /** Reads a kept story back; empty when the text holds no moment. */
    public static VideoStory read(String document) {
        VideoStory s = new VideoStory();
        // The Library may have joined the lines of a section, so the next mark ends a moment as well as the line end.
        String src = document == null ? "" : document.replaceAll("(?<!\\n)(?=\\[\\d{1,3}:\\d{2}\\] (?:cena|texto na tela|fala): )", "\n");
        Matcher m = LINE.matcher(src);
        while (m.find()) {
            Kind k = Kind.SEEN;
            for (Kind x : Kind.values()) if (x.label.equals(m.group(3))) k = x;
            s.add(k, (Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 1000, m.group(4));
        }
        return s;
    }

    /** The order of events in a few lines: every scene, with the first words said during it. */
    public String summary() {
        if (moments.isEmpty()) return "Não encontrei cena, texto nem fala nesse vídeo.";
        List<Moment> all = ordered();
        List<String> parts = new ArrayList<>();
        int seen = count(Kind.SEEN), written = count(Kind.WRITTEN), said = count(Kind.SAID);
        if (seen > 0) parts.add(seen == 1 ? "uma cena" : seen + " cenas");
        if (said > 0) parts.add(said == 1 ? "um trecho de fala" : said + " trechos de fala");
        if (written > 0) parts.add(written == 1 ? "um texto na tela" : written + " textos na tela");
        StringBuilder b = new StringBuilder("O vídeo tem ").append(String.join(", ", parts)).append(lengthMs >= 1000 ? " em " + clock(lengthMs) : "").append(".\n");
        List<Moment> marks = new ArrayList<>();
        for (Moment m : all) if (m.kind == Kind.SEEN) marks.add(m);
        if (marks.isEmpty()) return b.append(lines(spread(all, MAX_LINES))).toString().trim();
        marks = spread(marks, MAX_LINES);
        for (int i = 0; i < marks.size(); i++) {
            Moment m = marks.get(i);
            long from = i == 0 ? 0 : m.ms, to = i + 1 < marks.size() ? marks.get(i + 1).ms : Long.MAX_VALUE;
            b.append("\n").append(m.line());
            for (Moment s : all) if (s.kind == Kind.SAID && s.ms >= from && s.ms < to) { b.append("\n").append(s.line()); break; }
        }
        return b.toString();
    }

    /** Whether a normalized sentence asks about a video that was already read. */
    public static boolean asksAbout(String norm) { return ABOUT.matcher(norm).find() && ASKS.matcher(norm).find(); }

    /** The moments that answer a normalized question; null when nothing in the video matches it. */
    public String answer(String norm) {
        if (moments.isEmpty()) return null;
        List<Moment> all = ordered();
        long at = instant(norm);
        boolean spoken = SPOKEN.matcher(norm).find(), writing = WRITING.matcher(norm).find();
        if (at >= 0) {
            List<Moment> near = new ArrayList<>();
            for (Moment m : all) if (Math.abs(m.ms - at) <= NEAR_MS && (!spoken || m.kind == Kind.SAID) && (!writing || m.kind == Kind.WRITTEN)) near.add(m);
            // A scene goes on until the next one, so the last one before the instant is what was on screen.
            if (!spoken && !writing) { Moment on = null; for (Moment m : all) if (m.kind == Kind.SEEN && m.ms <= at) on = m; if (on != null && !near.contains(on)) near.add(0, on); }
            return near.isEmpty() ? "Não tenho nada anotado perto de " + clock(at) + " do vídeo." : lines(spread(near, MAX_LINES));
        }
        Set<String> words = new LinkedHashSet<>();
        for (String w : norm.split("[^a-z0-9]+")) if (w.length() >= 4 && !EMPTY.contains(w)) words.add(stem(w));
        List<Moment> hits = new ArrayList<>();
        if (!words.isEmpty()) for (Moment m : all) {
            Set<String> have = new HashSet<>();
            for (String w : plain(m.text).split("[^a-z0-9]+")) have.add(stem(w));
            for (String w : words) if (have.contains(w)) { hits.add(m); break; }
        }
        if (!hits.isEmpty()) return lines(spread(hits, MAX_LINES));
        if (writing) return only(all, Kind.WRITTEN, "Não li nenhum texto na tela desse vídeo.");
        if (norm.contains("resum") || norm.matches(".*\\b(?:acontece\\w*|mostra|sobre o que|do que se trata|o que tem|conta)\\b.*") && words.isEmpty()) return summary();
        if (spoken && words.isEmpty()) return only(all, Kind.SAID, "Não ouvi fala nesse vídeo.");
        return null;
    }

    private static String only(List<Moment> all, Kind k, String none) {
        List<Moment> l = new ArrayList<>();
        for (Moment m : all) if (m.kind == k) l.add(m);
        return l.isEmpty() ? none : lines(spread(l, MAX_LINES));
    }

    /** At most {@code max} moments, evenly taken, first and last included. */
    private static List<Moment> spread(List<Moment> l, int max) {
        if (l.size() <= max) return l;
        List<Moment> out = new ArrayList<>();
        for (int i = 0; i < max; i++) out.add(l.get((int) Math.round(i * (l.size() - 1) / (double) (max - 1))));
        return out;
    }

    private static String lines(List<Moment> l) {
        StringBuilder b = new StringBuilder();
        for (Moment m : l) b.append(b.length() == 0 ? "" : "\n").append(m.line());
        return b.toString();
    }

    static long instant(String norm) {
        Matcher m = CLOCK.matcher(norm);
        if (m.find()) return (Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 1000;
        m = MINUTE.matcher(norm);
        if (m.find()) return (Long.parseLong(m.group(1) != null ? m.group(1) : m.group(2)) * 60 + (m.group(3) == null ? 0 : Long.parseLong(m.group(3)))) * 1000;
        m = SECOND.matcher(norm);
        if (m.find()) return Long.parseLong(m.group(1) != null ? m.group(1) : m.group(2)) * 1000;
        return -1;
    }

    private static String plain(String s) { return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT); }

    private static String stem(String w) { return w.length() > 4 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w; }

    static String clock(long ms) { long s = ms / 1000; return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60; }
}
