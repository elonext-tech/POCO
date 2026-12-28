package tech.elonext.ai.voice;

import tech.elonext.ai.util.Json;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text normalization before synthesis: markdown, links and emoji are removed (they are read badly or not
 * at all), abbreviations, units and symbols become words, and a pronunciation dictionary (defaults plus
 * entries the owner teaches, e.g. a name spoken wrong) rewrites whole words. Matching is case-insensitive
 * on whole words; the owner's entries take precedence over the defaults.
 */
public final class Pronunciation {
    private final Map<String, String> defaults = new LinkedHashMap<>();
    private final Map<String, String> owner = new LinkedHashMap<>();

    public Pronunciation() {
        put(defaults, "ELONEXT", "Elonéxt");
        put(defaults, "IA", "i á");
        put(defaults, "IAs", "i ás");
        put(defaults, "GB", "gigabytes"); put(defaults, "MB", "megabytes"); put(defaults, "KB", "kilobytes");
        put(defaults, "RAM", "ram"); put(defaults, "CPU", "cê pê u"); put(defaults, "GPU", "gê pê u"); put(defaults, "NPU", "ene pê u");
        put(defaults, "APK", "a pê cá"); put(defaults, "PDF", "pê dê éfe"); put(defaults, "OCR", "ó cê érre"); put(defaults, "Wi-Fi", "uai fai");
        put(defaults, "Dr.", "doutor"); put(defaults, "Dra.", "doutora"); put(defaults, "Sr.", "senhor"); put(defaults, "Sra.", "senhora");
        put(defaults, "km/h", "quilômetros por hora"); put(defaults, "km", "quilômetros"); put(defaults, "kg", "quilos");
        put(defaults, "ex.", "por exemplo"); put(defaults, "etc.", "etcétera"); put(defaults, "vc", "você"); put(defaults, "pq", "porque");
    }

    private static void put(Map<String, String> m, String k, String v) { m.put(k.toLowerCase(Locale.ROOT), v); }

    /** Teaches how a word must be spoken (owner entries override defaults). Empty spoken form removes it. */
    public synchronized void teach(String word, String spoken) {
        String k = word.trim().toLowerCase(Locale.ROOT);
        if (k.isEmpty() || k.length() > 60) throw new IllegalArgumentException("palavra inválida");
        if (spoken == null || spoken.trim().isEmpty()) owner.remove(k);
        else owner.put(k, spoken.trim());
    }

    public synchronized Map<String, String> ownerEntries() { return new LinkedHashMap<>(owner); }

    public synchronized String toJson() { return Json.write(new LinkedHashMap<String, Object>(owner)); }

    public synchronized void load(String json) {
        owner.clear();
        for (Map.Entry<String, Object> e : Json.object(json).entrySet()) if (e.getValue() instanceof String) owner.put(e.getKey(), (String) e.getValue());
    }

    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)\\]\\([^)]+\\)");
    private static final Pattern URL = Pattern.compile("https?://\\S+|www\\.\\S+");
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}./-]*\\.?");

    public String normalize(String text) {
        if (text == null) return "";
        String s = LINK.matcher(text).replaceAll("$1");
        s = URL.matcher(s).replaceAll("link");
        s = s.replaceAll("```[\\s\\S]*?```", " trecho de código omitido. ");
        s = s.replaceAll("[`*_#>|~]+", " ");
        s = s.replaceAll("(?m)^\\s*[-•]\\s+", "");                    // list bullets
        s = s.replaceAll("(?m)^\\s*(\\d+)[.)]\\s+", "$1. ");
        s = s.replaceAll("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}]", "");
        s = s.replaceAll("(\\d)\\s*%", "$1 por cento");
        s = s.replaceAll("(\\d)\\s*°C", "$1 graus Celsius");
        s = s.replaceAll("R\\$\\s*(\\d[\\d.,]*(?:\\s+(?:mil|milhão|milhões|bilhão|bilhões))?)", "$1 reais").replace("€", " euros").replace("&", " e ");
        s = s.replaceAll("(\\d+)h(\\d{2})\\b", "$1 e $2");
        s = s.replace("+", " mais ").replace("=", " igual a ");
        Map<String, String> o, d;
        synchronized (this) { o = new LinkedHashMap<>(owner); d = defaults; }
        Matcher m = TOKEN.matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            String w = m.group(), k = w.toLowerCase(Locale.ROOT);
            String rep = o.get(k);
            if (rep == null && k.endsWith(".") ) rep = o.get(k.substring(0, k.length() - 1));
            if (rep == null) rep = d.get(k);
            if (rep == null && k.endsWith(".") && d.containsKey(k.substring(0, k.length() - 1))) rep = d.get(k.substring(0, k.length() - 1)) + ".";
            m.appendReplacement(b, Matcher.quoteReplacement(rep == null ? w : rep));
        }
        m.appendTail(b);
        return b.toString().replaceAll("[ \\t]+", " ").replaceAll(" +([,.!?;:])", "$1").trim();
    }
}
