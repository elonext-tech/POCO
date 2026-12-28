package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.util.Text;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Knowledge pack written as plain text, the open format for new domains (IA PRO, módulos 04 to 06): anyone can write one
 * and import it without changes to the app. The file is read as data only.
 *
 * <pre>
 * @titulo: Título do pacote          (optional header lines, before the first domain)
 * @licenca: CC BY 4.0
 * # fisica | Física                  (domain id and name; ids are free)
 * ## Por que o céu é azul            (topic)
 * ? cor do céu; céu azul             (other ways to ask, separated by ";")
 * @fonte: https://…                  (optional address of this topic)
 * Text of the topic, in paragraphs.
 * </pre>
 */
public final class TextPack {
    private TextPack() {}

    /** Largest text pack accepted: enough for thousands of topics, small enough to be read safely on the phone. */
    public static final long MAX_BYTES = 32L * 1024 * 1024;
    static final int GROUP = 200;

    /** One topic: id (stable for the same domain and title), address, title, text, domain id, domain name, other questions. */
    static final int ID = 0, URL = 1, TITLE = 2, BODY = 3, DOMAIN = 4, DOMAIN_NAME = 5, ALIASES = 6;

    public static boolean isTextPack(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        return n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".elxpack");
    }

    /** Header lines (@titulo, @licenca, @fonte, @data, @idioma) before the first domain. */
    public static Map<String, String> header(String text) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String l : text.split("\r?\n")) {
            if (l.startsWith("#")) break;
            if (l.startsWith("@") && l.indexOf(':') > 1) m.put(Text.fold(l.substring(1, l.indexOf(':'))), l.substring(l.indexOf(':') + 1).trim());
        }
        return m;
    }

    /** Topics of the text, in order. A topic with no text, or a domain line without an id, is reported with its line number. */
    public static List<String[]> parse(String text) throws IOException {
        List<String[]> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        String domain = null, name = null, title = null, aliases = "", url = null;
        StringBuilder body = new StringBuilder();
        String[] lines = text.split("\r?\n", -1);
        for (int i = 0; i <= lines.length; i++) {
            String l = i < lines.length ? lines[i].replace("\uFEFF", "") : "# fim | fim";
            boolean topic = l.startsWith("## "), dom = !topic && l.startsWith("# ");
            if (topic || dom) {
                if (title != null) {
                    String t = body.toString().trim();
                    if (t.length() < 80) throw new IOException("linha " + (i + 1) + ": o tema \"" + title + "\" tem texto curto demais");
                    java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                    crc.update((domain + "|" + Text.fold(title)).getBytes(StandardCharsets.UTF_8));
                    String id = String.valueOf(crc.getValue() + 1);
                    if (!ids.add(id)) throw new IOException("linha " + (i + 1) + ": o tema \"" + title + "\" está repetido");
                    out.add(new String[] {id, url == null ? "" : url, title, t, domain, name, aliases});
                }
                title = null; aliases = ""; url = null; body.setLength(0);
                if (dom) {
                    String[] p = l.substring(2).split("\\|", 2);
                    domain = Text.fold(p[0]).replace(' ', '-');
                    name = p.length > 1 ? p[1].trim() : p[0].trim();
                    if (domain.isEmpty()) throw new IOException("linha " + (i + 1) + ": área sem nome");
                } else {
                    if (domain == null) { domain = "geral"; name = "Geral"; }
                    title = l.substring(3).trim();
                }
            } else if (title != null) {
                if (l.startsWith("? ")) aliases = aliases.isEmpty() ? l.substring(2).trim() : aliases + "; " + l.substring(2).trim();
                else if (l.startsWith("@fonte:")) url = l.substring(7).trim();
                else body.append(l).append('\n');
            }
        }
        if (out.isEmpty()) throw new IOException("nenhum tema encontrado: cada tema começa com \"## \"");
        return out;
    }

    static PackBuilder.Source open(File f) throws IOException {
        if (f.length() > MAX_BYTES) throw new IOException("pacote de texto maior que " + (MAX_BYTES >> 20) + " MB");
        List<String[]> rows = parse(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        return new PackBuilder.Source() {
            @Override public int groups() { return (rows.size() + GROUP - 1) / GROUP; }
            @Override public List<String[]> read(int g) { return rows.subList(g * GROUP, Math.min(rows.size(), (g + 1) * GROUP)); }
            @Override public void close() {}
        };
    }
}
