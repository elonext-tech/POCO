package tech.elonext.ai.voice;

import tech.elonext.ai.util.Text;

import java.util.*;

/**
 * Names that may be said here and that no recognizer can guess: how this assistant is called, the installed apps with
 * their everyday nicknames, and what the owner taught. Goes as one text with the audio of a sentence that was not
 * understood; it is not written to disk nor sent anywhere. Stateless.
 */
public final class SpokenNames {
    private SpokenNames() {}

    static final int MOST = 300, LONGEST = 30;
    private static final Map<String, List<String>> NICK = new HashMap<>();
    static {
        NICK.put("whatsapp", Arrays.asList("zap", "zapzap")); NICK.put("free fire", Collections.singletonList("FF"));
        NICK.put("instagram", Collections.singletonList("Insta"));
    }

    /** Names separated by "/", the owner's first, then the apps. */
    public static String list(Collection<String> wake, Collection<String> apps, Collection<String> own) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : wake) { String c = w.trim(); add(out, c.length() == 2 ? c.toUpperCase(Locale.ROOT) : c.isEmpty() ? c : c.substring(0, 1).toUpperCase(Locale.ROOT) + c.substring(1), 2); }
        for (String n : own) add(out, n, 4);
        for (String a : apps) for (String n : NICK.getOrDefault(Text.fold(a).trim(), Collections.<String>emptyList())) add(out, n, 2);
        for (String a : apps) add(out, a, 4);
        return String.join("/", out);
    }

    /** Only letters the engine can write: digits, "/", ":" and "#" mean something else to the engine, and a very short name attracts what was not said. */
    private static void add(Set<String> out, String name, int shortest) {
        String c = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (out.size() < MOST && c.length() >= shortest && c.length() <= LONGEST && c.matches("[a-zA-Zà-ïñ-öø-ýÀ-ÊÌ-ÎÓ-ÖØÚÜÝ][a-zA-Zà-ïñ-öø-ýÀ-ÊÌ-ÎÓ-ÖØÚÜÝ '.-]*")) out.add(c);
    }
}
