package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.util.Json;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How the fields of a licensed dataset become the four columns a pack is built from (id, url, title, text), for sources
 * whose names differ from wikimedia/wikipedia (catalog field "columns"). Each of url, title and text is a template with
 * {field} placeholders; "text" may be a list of templates, one paragraph each, and a paragraph whose fields are all empty
 * is left out (no "Situação: null"). "skip" drops rows by field value (e.g. laws the source marks as not in force), and
 * "markdown" turns Markdown into the plain paragraphs the chunker understands; "tags" removes HTML tags left in the text
 * (some Wikisource pages). Read as data only: nothing is executed.
 *
 * <pre>{"id": "id", "url": "{fonte}", "title": "{titulo}", "text": ["{ementa}", "{texto}"],
 *  "skip": {"situacao": ["NotInForce"]}, "markdown": true}</pre>
 */
public final class ColumnMap {
    private static final Pattern FIELD = Pattern.compile("\\{([A-Za-z0-9_.-]{1,64})\\}");

    final String id, url, title;
    final List<String> text;
    final Map<String, Set<String>> skip;
    final boolean markdown, tags;

    private ColumnMap(String id, String url, String title, List<String> text, Map<String, Set<String>> skip, boolean markdown, boolean tags) {
        this.id = id; this.url = url; this.title = title; this.text = text; this.skip = skip; this.markdown = markdown; this.tags = tags;
    }

    /** The layout of wikimedia/wikipedia and wikimedia/wikisource: columns id, url, title, text as they are. */
    public static final ColumnMap WIKIMEDIA = new ColumnMap("id", "{url}", "{title}", Collections.singletonList("{text}"), Collections.<String, Set<String>>emptyMap(), false, false);

    /** Parses the catalog object (or its JSON text); null or empty gives {@link #WIKIMEDIA}. */
    public static ColumnMap parse(String json) {
        if (json == null || json.trim().isEmpty()) return WIKIMEDIA;
        return of(Json.object(json));
    }

    public static ColumnMap of(Map<String, Object> m) {
        String id = Json.str(m, "id", "");
        String title = Json.str(m, "title", "");
        if (title.isEmpty()) throw new IllegalArgumentException("mapeamento de colunas sem title");
        List<String> text = new ArrayList<>();
        Object t = m.get("text");
        if (t instanceof String) text.add((String) t);
        else if (t instanceof List) for (Object o : (List<?>) t) if (o instanceof String) text.add((String) o);
        if (text.isEmpty()) throw new IllegalArgumentException("mapeamento de colunas sem text");
        Map<String, Set<String>> skip = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : Json.map(m, "skip").entrySet()) {
            Set<String> values = new HashSet<>();
            if (e.getValue() instanceof List) for (Object o : (List<?>) e.getValue()) values.add(String.valueOf(o));
            else values.add(String.valueOf(e.getValue()));
            skip.put(e.getKey(), values);
        }
        ColumnMap c = new ColumnMap(id, Json.str(m, "url", ""), title, Collections.unmodifiableList(text), skip, Json.bool(m, "markdown", false), Json.bool(m, "tags", false));
        if (c.fields().isEmpty()) throw new IllegalArgumentException("mapeamento de colunas sem campos {campo}");
        return c;
    }

    /** Every source field the map reads (the columns to ask a Parquet file for). */
    public List<String> fields() {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (!id.isEmpty()) out.add(id);
        for (String tpl : templates()) { Matcher x = FIELD.matcher(tpl); while (x.find()) out.add(x.group(1)); }
        out.addAll(skip.keySet());
        return new ArrayList<>(out);
    }

    private List<String> templates() {
        List<String> l = new ArrayList<>(text);
        l.add(url); l.add(title);
        return l;
    }

    /**
     * The row {id, url, title, text} for a record, or null when the record is skipped or has no title or text.
     * A non-numeric (or absent) id becomes the record's ordinal in the file (1-based), stable for a pinned file.
     */
    public String[] row(Map<String, ?> record, long ordinal) {
        for (Map.Entry<String, Set<String>> e : skip.entrySet()) {
            Object v = record.get(e.getKey());
            if (v != null && e.getValue().contains(String.valueOf(v))) return null;
        }
        String ttl = fill(title, record);
        if (ttl == null || ttl.trim().isEmpty()) return null;
        StringBuilder body = new StringBuilder();
        for (String tpl : text) {
            String p = fill(tpl, record);
            if (p == null || p.trim().isEmpty()) continue;
            if (tags) p = TAG.matcher(p).replaceAll("");
            if (markdown) p = plain(p);
            if (body.length() > 0) body.append("\n\n");
            body.append(p.trim());
        }
        if (body.length() == 0) return null;
        Object raw = id.isEmpty() ? null : record.get(id);
        String rid = raw instanceof Number && ((Number) raw).longValue() >= 0 ? String.valueOf(((Number) raw).longValue())
            : raw instanceof String && ((String) raw).matches("\\d{1,18}") ? (String) raw : String.valueOf(ordinal);
        String u = url.isEmpty() ? null : fill(url, record);
        return new String[] {rid, u == null || u.isEmpty() ? null : u, ttl.trim(), body.toString()};
    }

    /** The template with its fields filled in; null when every field it names is empty. */
    static String fill(String tpl, Map<String, ?> record) {
        Matcher x = FIELD.matcher(tpl);
        StringBuffer b = new StringBuffer();
        boolean any = false, fields = false;
        while (x.find()) {
            fields = true;
            Object v = record.get(x.group(1));
            String s = v == null ? "" : v instanceof Double && ((Double) v) == Math.rint((Double) v) ? String.valueOf(((Double) v).longValue()) : String.valueOf(v);
            if (!s.trim().isEmpty()) any = true;
            x.appendReplacement(b, Matcher.quoteReplacement(s));
        }
        x.appendTail(b);
        return fields && !any ? null : b.toString();
    }

    private static final Pattern TAG = Pattern.compile("</?[A-Za-z][A-Za-z0-9]{0,15}(?:\\s[^<>]{0,400})?/?>");
    private static final Pattern MD_HEADING = Pattern.compile("(?m)^\\s{0,3}#{1,6}\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]\\n]{1,300})\\]\\((?:https?://|/)[^)\\s]{0,500}\\)");
    private static final Pattern BARE_URL = Pattern.compile("\\s*\\(?https?://[^\\s)]{1,500}\\)?");
    private static final Pattern MD_EMPHASIS = Pattern.compile("(\\*\\*|__|\\*|`)(\\S(?:.{0,300}?\\S)?)\\1");
    private static final Pattern MD_QUOTE = Pattern.compile("(?m)^\\s{0,3}>\\s?");
    private static final Pattern MD_RULE = Pattern.compile("(?m)^\\s*(?:[-*_]\\s*){3,}$");

    /** Markdown as plain paragraphs: heading marks, emphasis, quotes and rules removed, links reduced to their text, bare URLs dropped. */
    static String plain(String md) {
        String s = md.replace("\r\n", "\n");
        s = MD_HEADING.matcher(s).replaceAll("\n\n$1\n\n");
        s = MD_LINK.matcher(s).replaceAll("$1");
        s = BARE_URL.matcher(s).replaceAll("");
        s = MD_EMPHASIS.matcher(s).replaceAll("$2");
        s = MD_QUOTE.matcher(s).replaceAll("");
        s = MD_RULE.matcher(s).replaceAll("");
        return s.replaceAll("[ \\t]+\n", "\n").replaceAll("\n{3,}", "\n\n").trim();
    }
}
