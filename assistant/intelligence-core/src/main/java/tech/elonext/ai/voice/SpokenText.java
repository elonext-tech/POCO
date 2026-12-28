package tech.elonext.ai.voice;

import java.text.Normalizer;

/**
 * The last gate before a native voice: only characters the Portuguese phoneme data can read go through.
 *
 * <p>Why: the phonemizer (espeak-ng) looks a symbol without a Portuguese name up in its English table, which the
 * Portuguese-only data does not carry, and the lookup reads invalid memory: "• item", "— item", an emoji, "x²" or a
 * text that opens with "..." ended the whole app process (reproduced on the host, 2026-12-22). Symbols that mean
 * something are said in words, the others are dropped, and a text never opens with punctuation.
 */
public final class SpokenText {
    private SpokenText() {}

    private static final String[][] WORDS = {
        {"²", " ao quadrado "}, {"³", " ao cubo "}, {"√", " raiz de "}, {"×", " vezes "}, {"÷", " dividido por "},
        {"±", " mais ou menos "}, {"≈", " aproximadamente "}, {"≤", " menor ou igual a "}, {"≥", " maior ou igual a "},
        {"≠", " diferente de "}, {"½", " meio "}, {"¼", " um quarto "}, {"¾", " três quartos "}, {"π", " pi "},
        {"°", " graus "}, {"€", " euros "}, {"£", " libras "}, {"§", " parágrafo "}, {"@", " arroba "}, {"%", " por cento "},
        {"&", " e "}, {"+", " mais "}, {"=", " igual a "}, {"$", " cifrão "}, {"…", ". "}, {"/", " "}, {"_", " "},
        {"ø", "o"}, {"Ø", "O"}, {"ß", "ss"}, {"æ", "ae"}, {"œ", "oe"}, {"ł", "l"}, {"đ", "d"}, {"ı", "i"}
    };
    private static final String PORTUGUESE = "áàâãéêíóôõúüçñÁÀÂÃÉÊÍÓÔÕÚÜÇÑºª";

    /** Text the voice can say, or an empty string when nothing in it can be spoken. */
    public static String safe(String text) {
        if (text == null) return "";
        String s = Normalizer.normalize(text, Normalizer.Form.NFC);
        for (String[] w : WORDS) if (s.contains(w[0])) s = s.replace(w[0], w[1]);
        s = s.replaceAll("\\s*[–—―]\\s*", ", ");
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (c == '’' || c == '‘') c = '\'';
            if (speakable(c)) b.appendCodePoint(c);
            else if (Character.isLetter(c)) {   // "ø", "š": the closest plain letters, or nothing for another script
                String plain = Normalizer.normalize(new String(Character.toChars(c)), Normalizer.Form.NFD);
                boolean any = false;
                for (int k = 0; k < plain.length(); k++) if (plain.charAt(k) < 128 && Character.isLetter(plain.charAt(k))) { b.append(plain.charAt(k)); any = true; }
                if (!any) b.append(' ');
            } else b.append(' ');
        }
        return b.toString()
                .replaceAll("\\.{2,}", ".").replaceAll("([,;:!?])\\1+", "$1")
                .replaceAll("\\s+", " ").replaceAll(" +([,.!?;:])", "$1").replaceAll("([.!?,;:])(?:[,;:])+", "$1")
                .replaceAll("(^|\\s)[^\\p{L}\\p{N}\\s]+(?=\\s|$)", "$1")                // a mark standing alone is not a word
                .replaceAll("^[^\\p{L}\\p{N}]+", "").replaceAll("\\s+", " ").trim();
    }

    private static boolean speakable(int c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                || " .,;:!?'-()".indexOf(c) >= 0 || PORTUGUESE.indexOf(c) >= 0;
    }
}
