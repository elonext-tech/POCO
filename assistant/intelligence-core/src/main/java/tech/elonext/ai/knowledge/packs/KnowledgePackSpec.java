package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.models.ModelSpec;
import tech.elonext.ai.util.Json;
import java.util.*;

/**
 * Catalog entry of an offline knowledge pack (assets/knowledge-packs.json): what it is, its license and attribution,
 * the snapshot date, and the licensed source files (pinned URL, SHA-256, size) from which the phone builds it. Each
 * source becomes one pack part, so installation proceeds, resumes and frees space one source at a time.
 */
public final class KnowledgePackSpec {
    public final String id, title, source, license, licenseUrl, attribution, snapshot, language, notes;
    public final long estimatedBytes;
    public final List<ModelSpec> sources;
    /**
     * Sources published without a hash in the catalog (Kiwix: a new file every few months). Their size and SHA-256
     * are read from the publisher's own checksum files at install time and pinned on the device ({@link Official}).
     */
    public final List<String> official;
    /** "Keep the older base until this one is validated": the id of the pack this one replaces, or "". */
    public final String replaces;
    /** Subject areas the pack covers (catalog "areas"), as shown to the owner; empty when not stated. */
    public final List<String> areas;
    /** How the source's fields become pack rows ({@link ColumnMap}, JSON), or "" for the wikimedia layout. */
    public final String columns;
    /** "all" for collections where every question word must be in the passage ({@link KnowledgePacks.Pack#allTerms}); "" otherwise. */
    public final String match;
    /**
     * Regular expression over the question (lower case, no accents): the pack is searched only when it matches. For a
     * pack of one field (laws), so that "quem descobriu o Brasil" is not answered with a statute. "" = every question.
     */
    public final String cue;
    /** Newer file of the same series installed on this device ("202612"), or "" for the one in the catalog. */
    public final String revision;
    /** Size the publisher's listing shows for sources whose exact size is read only at install time. */
    public final long listedBytes;
    /** Profiles that include this pack ({@link PackProfile} labels, lower case, no accents). */
    public final List<String> profiles;
    private final Map<String, Object> raw;

    private KnowledgePackSpec(Map<String, Object> m) {
        raw = m;
        id = req(m, "id"); title = req(m, "title"); source = req(m, "source"); license = req(m, "license");
        licenseUrl = Json.str(m, "licenseUrl", ""); attribution = req(m, "attribution"); snapshot = req(m, "snapshot");
        language = Json.str(m, "language", "pt"); notes = Json.str(m, "notes", "");
        estimatedBytes = Json.num(m, "estimatedBytes", 0);
        areas = Collections.unmodifiableList(Json.strings(m, "areas"));
        columns = m.get("columns") instanceof Map ? Json.write(m.get("columns")) : "";
        if (!columns.isEmpty()) ColumnMap.parse(columns);
        match = Json.str(m, "match", "");
        cue = Json.str(m, "cue", "");
        if (!cue.isEmpty()) java.util.regex.Pattern.compile(cue);   // a bad expression is refused with the catalog
        if (!match.isEmpty() && !"all".equals(match)) throw new IllegalArgumentException(id + ": match desconhecido: " + match);   // a bad map is refused with the catalog, not at the end of a download
        listedBytes = Json.num(m, "listedBytes", 0);
        revision = Json.str(m, "revision", "");
        profiles = Collections.unmodifiableList(Json.strings(m, "profiles"));
        if (!snapshot.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IllegalArgumentException(id + ": snapshot deve ser AAAA-MM-DD");
        StringBuilder models = new StringBuilder("{\"schema\":1,\"models\":[");
        int n = 0;
        replaces = Json.str(m, "replaces", "");
        List<String> off = new ArrayList<>();
        for (Object o : Json.list(m, "sources")) {
            @SuppressWarnings("unchecked") Map<String, Object> s = (Map<String, Object>) o;
            if (Json.str(s, "sha256", null) == null && "official".equals(Json.str(s, "checksum", ""))) { off.add(req(s, "url")); continue; }
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("id", id + (revision.isEmpty() ? "" : "-" + revision) + "-fonte-" + (++n));
            spec.put("name", title + " — arquivo-fonte " + n);
            spec.put("source", source);
            spec.put("license", license);
            spec.put("url", req(s, "url"));
            spec.put("sha256", req(s, "sha256"));
            spec.put("sizeBytes", Json.num(s, "sizeBytes", -1));
            spec.put("role", "knowledge-source");
            spec.put("runtime", "none");
            if (n > 1) models.append(',');
            models.append(Json.write(spec));
        }
        if (n == 0 && off.isEmpty()) throw new IllegalArgumentException(id + ": pacote sem arquivos-fonte");
        if (n > 0 && !off.isEmpty()) throw new IllegalArgumentException(id + ": fontes com e sem SHA-256 no catálogo");
        // Once pinned, the entry still knows it comes from an official series, so a newer file can be looked for.
        official = Collections.unmodifiableList(n > 0 ? Json.strings(m, "official") : off);
        for (String u : off) if (!u.startsWith("https://")) throw new IllegalArgumentException(id + ": fonte sem HTTPS");
        sources = n == 0 ? Collections.<ModelSpec>emptyList() : Collections.unmodifiableList(ModelSpec.parseManifest(models.append("]}").toString()));
    }

    /** True while the official sources still need their size and SHA-256 from the publisher. */
    public boolean unresolved() { return sources.isEmpty() && !official.isEmpty(); }

    /** Number of parts (one per source). */
    public int parts() { return unresolved() ? official.size() : sources.size(); }

    /** This entry with its official sources pinned to the given sizes and SHA-256 values (same order). */
    public KnowledgePackSpec pinned(List<Official.Pin> pins) {
        if (pins.size() != official.size()) throw new IllegalArgumentException("fixação incompleta");
        Map<String, Object> m = new LinkedHashMap<>(raw);
        List<Object> src = new ArrayList<>();
        for (int i = 0; i < pins.size(); i++) {
            Official.Pin p = pins.get(i);
            if (!p.url.equals(official.get(i))) throw new IllegalArgumentException("fixação de outro arquivo: " + p.url);
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("url", p.url); x.put("sha256", p.sha256); x.put("sizeBytes", p.sizeBytes);
            src.add(x);
        }
        m.put("sources", src);
        m.put("official", new ArrayList<Object>(official));
        return new KnowledgePackSpec(m);
    }

    /** This entry pointed at another file of the same official series (one source). */
    KnowledgePackSpec withOfficial(String url, String date, String rev) {
        Map<String, Object> m = new LinkedHashMap<>(raw), x = new LinkedHashMap<>();
        x.put("url", url); x.put("checksum", "official");
        m.put("sources", Collections.<Object>singletonList(x));
        m.put("source", source.replaceAll("[A-Za-z0-9_.-]+_\\d{4}-\\d{2}\\.zim", url.substring(url.lastIndexOf('/') + 1)));
        m.put("snapshot", date); m.put("revision", rev);
        return new KnowledgePackSpec(m);
    }

    /** Exact when the sources are pinned; until then, what the publisher lists. */
    public long downloadBytes() { if (unresolved()) return listedBytes; long t = 0; for (ModelSpec s : sources) t += s.sizeBytes; return t; }

    /** Meta written into part n (1-based) of this pack. */
    public Map<String, String> meta(int part) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("id", partId(part)); m.put("title", title); m.put("source", source); m.put("license", license);
        m.put("attribution", attribution); m.put("snapshot", snapshot); m.put("language", language);
        m.put("part", part + "/" + sources.size());
        if (!areas.isEmpty()) m.put("areas", String.join(", ", areas));
        if (!columns.isEmpty()) m.put(PackBuilder.COLUMNS, columns);
        if (!match.isEmpty()) m.put("match", match);
        if (!cue.isEmpty()) m.put("cue", cue);
        return m;
    }

    public String partId(int part) { return id + "#" + part; }

    public static List<KnowledgePackSpec> parse(String json) {
        Map<String, Object> root = Json.object(json);
        if (Json.num(root, "schema", 0) != 1) throw new IllegalArgumentException("catálogo de pacotes: schema desconhecido");
        List<KnowledgePackSpec> out = new ArrayList<>();
        for (Object o : Json.list(root, "packs")) { @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) o; out.add(new KnowledgePackSpec(m)); }
        return out;
    }

    private static String req(Map<String, Object> m, String k) {
        String v = Json.str(m, k, null);
        if (v == null || v.isEmpty()) throw new IllegalArgumentException("catálogo de pacotes: campo ausente " + k);
        return v;
    }
}
