package tech.elonext.ai.voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Splits text into speakable chunks with the pause that follows each one. Sentences are synthesized one
 * at a time so the first words play while the rest is still being generated (streaming), and a long
 * sentence is cut at commas or semicolons. Prosody is controlled by these pauses, the speed and the
 * punctuation the model sees; intonation itself comes from the neural voice.
 */
public final class SpeechPlanner {
    public static final class Chunk {
        public final String text; public final int pauseAfterMs;
        /** Style speed (0.7–1.3), multiplied by the owner's; 1 = as the owner chose. */
        public final float speedFactor;
        /** The owner's voice for this style; -1 = the default voice. */
        public final int speaker;
        Chunk(String text, int pauseAfterMs) { this(text, pauseAfterMs, 1f, -1); }
        private Chunk(String text, int pauseAfterMs, float speedFactor, int speaker) {
            this.text = text; this.pauseAfterMs = pauseAfterMs; this.speedFactor = speedFactor; this.speaker = speaker;
        }
        /** A chunk shaped by {@link ExpressiveSpeech}. */
        public static Chunk styled(String text, int pauseAfterMs, float speedFactor, int speaker) {
            return new Chunk(text, Math.max(0, pauseAfterMs), ExpressiveSpeech.clampSpeed(speedFactor), speaker < 0 ? -1 : speaker);
        }
        @Override public String toString() { return text + " ⟨" + pauseAfterMs + "ms⟩"; }
    }

    public static final int MAX_CHARS = 180;
    private static final Set<String> ABBREV = new HashSet<>(Arrays.asList(
            "dr", "dra", "sr", "sra", "srta", "prof", "profa", "ex", "etc", "av", "n", "nº", "pág", "p", "vs", "obs", "aprox"));

    private final Pronunciation pron;
    private final ExpressiveSpeech expressive;

    public SpeechPlanner(Pronunciation pron) { this(pron, null); }

    /** With {@code expressive} (one per answer), each sentence gets the speed, pauses and voice of its style. */
    public SpeechPlanner(Pronunciation pron, ExpressiveSpeech expressive) { this.pron = pron; this.expressive = expressive; }

    public List<Chunk> plan(String text) {
        List<Chunk> out = new ArrayList<>();
        String[] paragraphs = (text == null ? "" : text).split("\\n\\s*\\n|\\n(?=\\s*(?:[-•]|\\d+[.)])\\s)");
        for (int p = 0; p < paragraphs.length; p++) {
            Incremental inc = new Incremental();
            List<String> sentences = new ArrayList<>(inc.push(paragraphs[p].replace('\n', ' ')));
            String rest = inc.finish();
            if (!rest.isEmpty()) sentences.add(rest);
            for (int i = 0; i < sentences.size(); i++) {
                boolean lastOfPara = i == sentences.size() - 1;
                List<Chunk> cs = speakable(sentences.get(i));
                if (expressive != null) cs = expressive.shape(sentences.get(i), cs);
                out.addAll(cs);
                if (lastOfPara && !out.isEmpty() && p < paragraphs.length - 1) {
                    Chunk l = out.remove(out.size() - 1);
                    out.add(new Chunk(l.text, Math.max(l.pauseAfterMs, 600), l.speedFactor, l.speaker));
                }
            }
        }
        return out;
    }

    /** Normalizes one sentence and cuts it at clause boundaries when it is too long for one synthesis call. */
    List<Chunk> speakable(String sentence) {
        String s = pron.normalize(sentence);
        List<Chunk> out = new ArrayList<>();
        if (s.isEmpty() || !s.matches("(?s).*[\\p{L}\\p{N}].*")) return out;
        while (s.length() > MAX_CHARS) {
            int cut = -1;
            for (int i = MAX_CHARS; i > MAX_CHARS / 3; i--) { char c = s.charAt(i); if (c == ',' || c == ';' || c == ':') { cut = i; break; } }
            if (cut < 0) cut = s.lastIndexOf(' ', MAX_CHARS);
            if (cut <= 0) cut = MAX_CHARS;
            char c = s.charAt(cut);
            out.add(new Chunk(s.substring(0, cut + (c == ' ' ? 0 : 1)).trim(), c == ',' ? 150 : c == ' ' ? 60 : 250));
            s = s.substring(cut + 1).trim();
        }
        if (!s.isEmpty()) out.add(new Chunk(s, pauseFor(s)));
        return out;
    }

    static int pauseFor(String s) {
        char c = s.charAt(s.length() - 1);
        return c == '?' || c == '!' ? 420 : c == '.' ? 360 : c == ':' || c == ';' ? 260 : c == ',' ? 150 : 300;
    }

    /**
     * Sentence boundaries over streamed text (LLM tokens): a sentence is released when its end mark is
     * followed by whitespace and is not an abbreviation or a decimal, so speech can start before the
     * answer is complete.
     */
    public static final class Incremental {
        private final StringBuilder buf = new StringBuilder();

        public List<String> push(String piece) {
            buf.append(piece);
            List<String> out = new ArrayList<>();
            int start = 0;
            for (int i = 0; i < buf.length() - 1; i++) {
                char c = buf.charAt(i), n = buf.charAt(i + 1);
                if ((c == '.' || c == '!' || c == '?' || c == '…') && Character.isWhitespace(n)) {
                    if (c == '.' && isAbbreviation(buf, start, i)) continue;
                    String sent = buf.substring(start, i + 1).trim();
                    if (sent.length() >= 2) { out.add(sent); start = i + 1; }
                }
            }
            buf.delete(0, start);
            // Very long text without punctuation (lists, run-ons): release at a clause boundary.
            if (buf.length() > MAX_CHARS * 2) {
                int cut = Math.max(buf.lastIndexOf(", "), buf.lastIndexOf("; "));
                if (cut > MAX_CHARS / 2) { out.add(buf.substring(0, cut + 1).trim()); buf.delete(0, cut + 1); }
            }
            return out;
        }

        public String finish() { String s = buf.toString().trim(); buf.setLength(0); return s; }

        private static boolean isAbbreviation(CharSequence b, int from, int dot) {
            int k = dot - 1;
            while (k >= from && Character.isLetterOrDigit(b.charAt(k))) k--;
            String word = b.subSequence(k + 1, dot).toString().toLowerCase(java.util.Locale.ROOT);
            if (word.isEmpty()) return false;
            if (ABBREV.contains(word)) return true;
            return word.length() == 1 && Character.isUpperCase(b.charAt(dot - 1));   // initials "J. Silva"
        }
    }
}
