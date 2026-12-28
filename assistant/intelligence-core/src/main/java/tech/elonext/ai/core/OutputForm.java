package tech.elonext.ai.core;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/** "Responda só com o número: …", "em letras maiúsculas: …", "em até três palavras: …": the shape is applied by the code. */
final class OutputForm {
    enum Kind { UPPER, NUMBER, WORDS }
    final Kind kind; final int words; final String core;
    private OutputForm(Kind k, int n, String c) { kind = k; words = n; core = c; }

    private static final String SAY = "(?:me )?(?:respond(?:a|e|er)|escrev(?:a|e)|diga|diz|fal(?:a|e))(?: (?:tudo|isso|para mim|a resposta))*";
    private static final Pattern UPPER = Pattern.compile("^" + SAY + " em (?:letras )?maiusculas ?[:,] ?(.+)$");
    private static final Pattern NUMBER = Pattern.compile("^" + SAY + " (?:so|apenas|somente) (?:com )?(?:o )?numero ?[:,] ?(.+)$");
    private static final Pattern WORDS = Pattern.compile("^" + SAY + " (?:em|com) (?:ate|no maximo) (\\d+|uma|duas|tres|quatro|cinco|seis|oito|dez) palavras? ?[:,] ?(.+)$");
    private static final List<String> COUNT = Arrays.asList("", "uma", "duas", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez");

    static OutputForm of(String original) {
        String f = Text.foldSameLength(original);
        Matcher m;
        if ((m = UPPER.matcher(f)).matches()) return new OutputForm(Kind.UPPER, 0, original.substring(m.start(1)));
        if ((m = NUMBER.matcher(f)).matches()) return new OutputForm(Kind.NUMBER, 0, original.substring(m.start(1)));
        if ((m = WORDS.matcher(f)).matches()) return new OutputForm(Kind.WORDS, m.group(1).matches("\\d+") ? Integer.parseInt(m.group(1)) : COUNT.indexOf(m.group(1)), original.substring(m.start(2)));
        return null;
    }

    /** The answer in the shape asked for; as it came when the shape does not fit it. */
    String apply(String text) {
        if (kind == Kind.UPPER) return text.toUpperCase(new Locale("pt", "BR"));
        String first = text.split("\\n")[0].trim();
        if (kind == Kind.NUMBER) {
            Matcher m = Pattern.compile("-?\\d+(?:\\.\\d{3})*(?:,\\d+)?").matcher(first);
            if (!m.find()) return text;
            String n = m.group();
            return m.find() ? text : n;   // two numbers: which one was meant is not guessed
        }
        if (first.split("\\s+").length <= words) return first;
        int is = Math.max(first.lastIndexOf(" é "), first.lastIndexOf(" são "));
        String tail = is < 0 ? "" : first.substring(first.indexOf(' ', is + 1) + 1).trim();
        if (tail.isEmpty() || tail.split("\\s+").length > words) return null;
        return Character.toUpperCase(tail.charAt(0)) + tail.substring(1);
    }
}
