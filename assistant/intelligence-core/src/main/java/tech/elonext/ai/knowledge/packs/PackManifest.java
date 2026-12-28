package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.util.Json;
import java.util.*;

/**
 * What one version of an installed pack is: name, origin, license, date, version, size and SHA-256 of the source it was
 * built from. For an imported file every field is read from the file itself; what the file does not say stays
 * {@link #UNSTATED}, never guessed.
 */
public final class PackManifest {
    public static final String UNSTATED = "não informada pelo arquivo";

    public final String id, name, source, license, date, version, language, sha256, url, revision;
    /** Bytes of the source file, and of the pack built on the device (0 until it is built). */
    public final long sourceBytes, packBytes, articles;
    public final int parts;

    private PackManifest(Map<String, Object> m) {
        id = Json.str(m, "id", ""); name = Json.str(m, "name", id); source = Json.str(m, "source", UNSTATED); license = Json.str(m, "license", UNSTATED);
        date = Json.str(m, "date", ""); version = Json.str(m, "version", ""); language = Json.str(m, "language", ""); sha256 = Json.str(m, "sha256", "");
        url = Json.str(m, "url", ""); revision = Json.str(m, "revision", "");
        sourceBytes = Json.num(m, "sourceBytes", 0); packBytes = Json.num(m, "packBytes", 0); articles = Json.num(m, "articles", 0);
        parts = (int) Json.num(m, "parts", 1);
        if (!id.matches("[a-z0-9][a-z0-9.-]{1,63}") || !revision.matches("[a-z0-9-]{0,40}") || parts < 1 || parts > 1000) throw new IllegalArgumentException("manifesto de pacote inválido");
    }

    public static PackManifest of(Map<String, Object> m) { return m == null || m.isEmpty() ? null : new PackManifest(m); }

    public Map<String, Object> map() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id); m.put("name", name); m.put("source", source); m.put("license", license); m.put("date", date); m.put("version", version);
        m.put("language", language); m.put("sha256", sha256); m.put("url", url); m.put("revision", revision);
        m.put("sourceBytes", sourceBytes); m.put("packBytes", packBytes); m.put("articles", articles); m.put("parts", parts);
        return m;
    }

    PackManifest built(long bytes, long count, String realDate) {
        Map<String, Object> m = map();
        m.put("packBytes", bytes); m.put("articles", count);
        if (realDate != null) m.put("date", realDate);
        return new PackManifest(m);
    }

    /** Label and value of each field, for the details screen. */
    public List<String[]> lines() {
        List<String[]> l = new ArrayList<>();
        l.add(new String[] {"Origem", source});
        l.add(new String[] {"Licença", license});
        l.add(new String[] {"Data do conteúdo", date.isEmpty() ? UNSTATED : date});
        l.add(new String[] {"Versão", version.isEmpty() ? UNSTATED : version});
        if (!language.isEmpty()) l.add(new String[] {"Idioma", language});
        if (articles > 0) l.add(new String[] {"Textos", String.valueOf(articles)});
        l.add(new String[] {"Tamanho no aparelho", size(packBytes)});
        if (sourceBytes > 0) l.add(new String[] {"Tamanho do arquivo de origem", size(sourceBytes)});
        if (!sha256.isEmpty()) l.add(new String[] {"SHA-256 do arquivo de origem", sha256});
        if (!url.isEmpty()) l.add(new String[] {"Endereço", url});
        return l;
    }

    /** "3,2 GB", "55 MB", "12 KB". */
    public static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.ROOT, "%.1f GB", bytes / (double) (1L << 30)).replace('.', ',');
        return bytes >= 1L << 20 ? (bytes >> 20) + " MB" : (bytes + 1023) / 1024 + " KB";
    }
}
