package tech.elonext.ai.voice;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Deterministic prosody planner (capability 64): each sentence of an answer gets a style from its speech act
 * (question, exclamation) and its content (alert or error, comfort, confirmation, a long reading). The style
 * sets a speed factor, a pause factor and the extra emphasis pause after "!" or "?"; the words are never
 * changed. The Kokoro voice id changes only when the owner chose an alternative voice for that style. The
 * owner's speed is multiplied by the style's ({@link SpeechOutput}, {@link UtteranceOutput}). Neutral text
 * leaves the chunks as they were. One instance per answer: it counts how long the answer has grown.
 */
public final class ExpressiveSpeech {
    public static final float MIN_SPEED = 0.7f, MAX_SPEED = 1.3f;
    /** From this many characters of an answer on, a neutral sentence is read as a long text. */
    public static final int LONG_READING_CHARS = 400;
    static final int MAX_PAUSE_MS = 1500;

    public enum Style {
        NEUTRAL(1.00f, 1.00f, 0),
        QUESTION(0.97f, 1.00f, 120),
        JOY(1.06f, 0.90f, 60),
        ALERT(0.92f, 1.15f, 180),
        COMFORT(0.88f, 1.30f, 0),
        CONFIRMATION(1.05f, 0.85f, 0),
        LONG_READING(0.95f, 1.15f, 0);

        final float speed, pause; final int emphasisMs;
        Style(float speed, float pause, int emphasisMs) { this.speed = speed; this.pause = pause; this.emphasisMs = emphasisMs; }
    }

    private static final Pattern ALERT = words("atencao", "cuidado", "perigo", "alerta", "aviso", "urgente", "emergencia",
            "erro", "falha", "falhou", "nao consegui", "nao foi possivel", "bateria baixa", "bloquead[oa]", "negad[oa]");
    private static final Pattern COMFORT = words("sinto muito", "lamento", "que pena", "calma", "fique tranquil[oa]",
            "vai ficar tudo bem", "estou aqui", "nao se preocupe", "respire", "entendo como", "imagino como");
    private static final Pattern CONFIRMATION = Pattern.compile(
            "^(pronto|feito|ok|certo|combinado|anotado|confirmado|concluido|entendido|perfeito|claro)\\b.*");
    private static final Pattern JOY = words("parabens", "que bom", "que otimo", "que otima", "otima noticia", "incrivel",
            "maravilh\\w*", "feliz");

    private final Map<Style, Float> speeds = new EnumMap<>(Style.class);
    private final Map<Style, Integer> voices = new EnumMap<>(Style.class);
    private int answerChars;

    public ExpressiveSpeech() { for (Style s : Style.values()) speeds.put(s, s.speed); }

    /** The owner's alternative Kokoro voice for a style; a negative id undoes the choice. Neutral keeps the default voice. */
    public synchronized ExpressiveSpeech voiceFor(Style s, int speakerId) {
        if (s == Style.NEUTRAL) return this;
        if (speakerId < 0) voices.remove(s); else voices.put(s, speakerId);
        return this;
    }

    /** -1 = the default voice. */
    public synchronized int voice(Style s) { Integer v = voices.get(s); return v == null ? -1 : v; }

    /** The style's speed factor, kept within {@link #MIN_SPEED}–{@link #MAX_SPEED}. */
    public synchronized ExpressiveSpeech speed(Style s, float factor) { speeds.put(s, clampSpeed(factor)); return this; }
    public synchronized float speed(Style s) { return speeds.get(s); }

    public static float clampSpeed(float f) { return Float.isNaN(f) ? 1f : Math.max(MIN_SPEED, Math.min(MAX_SPEED, f)); }

    /** The style of the next sentence of the answer (stateful: counts the answer's length). */
    public synchronized Style classify(String sentence) {
        String raw = sentence == null ? "" : sentence.trim();
        answerChars += raw.length();
        String t = fold(raw);
        if (t.isEmpty()) return Style.NEUTRAL;
        if (ALERT.matcher(t).find()) return Style.ALERT;
        if (COMFORT.matcher(t).find()) return Style.COMFORT;
        if (raw.endsWith("?")) return Style.QUESTION;
        if (CONFIRMATION.matcher(t).matches()) return Style.CONFIRMATION;
        if (raw.endsWith("!") || JOY.matcher(t).find()) return Style.JOY;
        if (answerChars > LONG_READING_CHARS) return Style.LONG_READING;
        return Style.NEUTRAL;
    }

    /** Applies the style of {@code sentence} to its chunks; neutral chunks are returned as they are. */
    public List<SpeechPlanner.Chunk> shape(String sentence, List<SpeechPlanner.Chunk> chunks) {
        Style s = classify(sentence);
        if (s == Style.NEUTRAL || chunks.isEmpty()) return chunks;
        float speed; int voice;
        synchronized (this) { speed = speeds.get(s); voice = voice(s); }
        List<SpeechPlanner.Chunk> out = new ArrayList<>(chunks.size());
        for (SpeechPlanner.Chunk c : chunks) {
            char end = c.text.isEmpty() ? ' ' : c.text.charAt(c.text.length() - 1);
            int pause = Math.round(c.pauseAfterMs * s.pause) + (end == '!' || end == '?' ? s.emphasisMs : 0);
            out.add(SpeechPlanner.Chunk.styled(c.text, Math.min(MAX_PAUSE_MS, pause), speed, voice));
        }
        return out;
    }

    private static Pattern words(String... w) { return Pattern.compile("\\b(" + String.join("|", w) + ")\\b"); }

    private static String fold(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }
}
