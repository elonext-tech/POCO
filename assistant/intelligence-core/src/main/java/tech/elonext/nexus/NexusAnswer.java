package tech.elonext.nexus;

import java.io.IOException;
import java.util.*;

/** Resposta da central. Campos novos do servidor são ignorados. */
public final class NexusAnswer {
    public static final class Citation {
        public final String title, excerpt, url, source, license, author, date;
        Citation(Map<String, Object> m) { title = t(m, "title"); excerpt = t(m, "excerpt"); url = t(m, "url"); source = t(m, "source"); license = t(m, "license"); author = t(m, "author"); date = t(m, "date"); }
    }
    public final String id, kind, text, language, route, notice, model;
    public final double confidence;
    /** Conferida contra as fontes citadas. */
    public final boolean verified;
    /** O primeiro trecho responde sozinho. */
    public final boolean direct;
    public final List<Citation> citations;
    /** Nome do comando local, ou "" quando não é comando. O aplicativo decide se pode executar. */
    public final String command;
    public final Map<String, Object> commandArgs;
    public final boolean confirm;
    /** Veio do cache do aparelho, sem conexão. */
    public final boolean fromDevice;

    NexusAnswer(Map<String, Object> m, boolean fromDevice) throws IOException {
        id = t(m, "id"); kind = t(m, "kind"); text = t(m, "text"); language = t(m, "language"); route = t(m, "route"); notice = t(m, "notice"); model = t(m, "model");
        if (kind.isEmpty()) throw new IOException("resposta em formato inesperado");
        confidence = m.get("confidence") instanceof Number ? ((Number) m.get("confidence")).doubleValue() : 0;
        verified = Boolean.TRUE.equals(m.get("verified")); direct = Boolean.TRUE.equals(m.get("direct")); this.fromDevice = fromDevice;
        List<Citation> l = new ArrayList<>(); for (Object o : MiniJson.list(m.get("citations"))) l.add(new Citation(MiniJson.map(o))); citations = Collections.unmodifiableList(l);
        Map<String, Object> c = MiniJson.map(m.get("command")); command = t(c, "name"); commandArgs = Collections.unmodifiableMap(new LinkedHashMap<>(MiniJson.map(c.get("args")))); confirm = Boolean.TRUE.equals(c.get("confirm"));
    }
    private static String t(Map<String, Object> m, String k) { return MiniJson.text(m.get(k)); }
    public boolean answered() { return "answer".equals(kind) && !text.isEmpty(); }
}
