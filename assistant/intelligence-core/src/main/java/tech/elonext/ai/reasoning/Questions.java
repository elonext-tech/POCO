package tech.elonext.ai.reasoning;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/** Splits a message that asks several complete questions ("que horas são e que dia é hoje?"). At most {@link #MAX}; never nested. */
public final class Questions {
    private Questions() {}
    public static final int MAX = 4;

    private static final String ASK = "(?:o que|quem|qual|quais|quando|onde|como|por que|porque|quant[oa]s?|que (?:horas|dia|data)|em que)";
    private static final Pattern CUT = Pattern.compile("\\s*\\?+\\s*(?:(?:e|e tambem|ah e|alem disso)\\s+)?(?=\\S)|\\s*,?\\s+e\\s+(?:tambem\\s+|me diz\\s+)?(?=" + ASK + "\\b)");
    private static final Pattern OPENS = Pattern.compile("^(?:me (?:diz|diga|explica) )?" + ASK + "\\b.*");

    /** The questions as written, or an empty list when the message is one question or anything else. */
    public static List<String> split(String text) {
        String f = Text.foldSameLength(text);
        List<String> out = new ArrayList<>();
        if (text.length() > 500 || f.contains("diferenca entre")) return out;
        Matcher m = CUT.matcher(f);
        int last = 0;
        while (m.find()) { out.add(text.substring(last, m.start())); last = m.end(); }
        out.add(text.substring(last));
        List<String> parts = new ArrayList<>();
        for (String p : out) {
            String q = p.trim().replaceAll("[?!.,\\s]+$", "");
            if (q.isEmpty()) continue;
            if (Text.words(q).size() < 3 || !OPENS.matcher(Text.fold(q)).matches()) return Collections.emptyList();
            parts.add(q);
        }
        return parts.size() < 2 || parts.size() > MAX ? Collections.<String>emptyList() : parts;
    }
}
