package tech.elonext.ai.voice;

import tech.elonext.ai.util.Text;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Word error rate on folded words (no case, accents or punctuation): edits / reference words. Whole
 * numbers 0-999 written with digits are spelled out in Portuguese on both sides, so "8" and "oito"
 * count as the same word for every engine alike.
 */
public final class Wer {
    private Wer() {}

    public static int[] edits(String reference, String hypothesis) {
        List<String> r = spell(Text.words(reference)), h = spell(Text.words(hypothesis));
        int[] prev = new int[h.size() + 1], cur = new int[h.size() + 1];
        for (int j = 0; j <= h.size(); j++) prev[j] = j;
        for (int i = 1; i <= r.size(); i++) {
            cur[0] = i;
            for (int j = 1; j <= h.size(); j++) {
                int c = r.get(i - 1).equals(h.get(j - 1)) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + c);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return new int[]{prev[h.size()], r.size()};
    }

    private static final String[] UNITS = {"zero", "um", "dois", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez",
            "onze", "doze", "treze", "catorze", "quinze", "dezesseis", "dezessete", "dezoito", "dezenove"};
    private static final String[] TENS = {"", "", "vinte", "trinta", "quarenta", "cinquenta", "sessenta", "setenta", "oitenta", "noventa"};
    private static final String[] HUNDREDS = {"", "cento", "duzentos", "trezentos", "quatrocentos", "quinhentos", "seiscentos", "setecentos", "oitocentos", "novecentos"};

    static List<String> spell(List<String> words) {
        List<String> out = new ArrayList<>();
        for (String w : words) {
            if (w.matches("\\d{1,3}")) out.addAll(Arrays.asList(number(Integer.parseInt(w)).split(" ")));
            else out.add(w);
        }
        return out;
    }

    static String number(int n) {
        if (n < 20) return UNITS[n];
        if (n == 100) return "cem";
        if (n < 100) return TENS[n / 10] + (n % 10 == 0 ? "" : " e " + UNITS[n % 10]);
        return HUNDREDS[n / 100] + (n % 100 == 0 ? "" : " e " + number(n % 100));
    }
}
