package tech.elonext.ai.knowledge.packs;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Size and SHA-256 of a source published by its maintainer (Kiwix) without a hash in our catalog: read from the
 * publisher's own files next to it, on the same host and over HTTPS: the Metalink (file.meta4, size and sha-256), or
 * file.sha256 plus the size the server declares. The result is pinned on the device: a later different answer is
 * refused, so a download that resumes is checked against the same values. Nothing here is trusted beyond that: the
 * pinned SHA-256 is verified over the whole downloaded file before it is converted.
 */
public final class Official {
    private Official() {}

    public interface Fetcher {
        String text(String url) throws IOException;
        /** Length the server declares for url (HEAD), or -1. */
        long length(String url) throws IOException;
    }

    public static final class Pin {
        public final String url, sha256; public final long sizeBytes;
        public Pin(String url, String sha256, long sizeBytes) { this.url = url; this.sha256 = sha256; this.sizeBytes = sizeBytes; }
        public String line() { return url + " " + sha256 + " " + sizeBytes; }
        public static Pin parse(String line) {
            String[] p = line.trim().split(" ");
            if (p.length != 3 || !p[1].matches("[0-9a-f]{64}")) throw new IllegalArgumentException("fixação inválida");
            return new Pin(p[0], p[1], Long.parseLong(p[2]));
        }
    }

    public static Pin resolve(String url, Fetcher f) throws IOException {
        if (!url.startsWith("https://")) throw new IOException("fonte sem HTTPS: " + url);
        String name = url.substring(url.lastIndexOf('/') + 1);
        IOException first = null;
        try {
            Pin p = fromMetalink(url, name, f.text(url + ".meta4"));
            if (p != null) return p;
        } catch (IOException e) { first = e; }
        String sha = fromSha256File(name, f.text(url + ".sha256"));
        long size = f.length(url);
        if (size <= 0) throw new IOException("o servidor não informou o tamanho de " + name + (first == null ? "" : " (Metalink: " + first.getMessage() + ")"));
        return new Pin(url, sha, size);
    }

    private static final Pattern FILE = Pattern.compile("<file\\s+name=\"([^\"]+)\"[^>]*>(.*?)</file>", Pattern.DOTALL);
    private static final Pattern SIZE = Pattern.compile("<size>\\s*(\\d+)\\s*</size>");
    private static final Pattern HASH = Pattern.compile("<hash\\s+type=\"sha-256\"\\s*>\\s*([0-9a-fA-F]{64})\\s*</hash>");

    /** Size and sha-256 of the file named 'name' in a Metalink 4 document, or null when it has no sha-256. */
    static Pin fromMetalink(String url, String name, String xml) throws IOException {
        Matcher m = FILE.matcher(xml);
        while (m.find()) {
            if (!m.group(1).equals(name)) continue;
            Matcher s = SIZE.matcher(m.group(2)), h = HASH.matcher(m.group(2));
            if (!s.find()) throw new IOException("Metalink sem tamanho para " + name);
            if (!h.find()) return null;
            return new Pin(url, h.group(1).toLowerCase(Locale.ROOT), Long.parseLong(s.group(1)));
        }
        throw new IOException("Metalink não descreve " + name);
    }

    /** The hash in a "hex  name" checksum file; the name must be the file's. */
    static String fromSha256File(String name, String text) throws IOException {
        for (String line : text.split("\n")) {
            String[] p = line.trim().split("\\s+\\*?");
            if (p.length >= 2 && p[0].matches("[0-9a-fA-F]{64}") && p[p.length - 1].replaceFirst("^\\*", "").equals(name)) return p[0].toLowerCase(Locale.ROOT);
        }
        throw new IOException("arquivo de soma não traz " + name);
    }

    /** Plain HTTPS fetcher (redirects only to HTTPS, text capped at 1 MB), the same rules as the model downloads. */
    public static Fetcher https() {
        return new Fetcher() {
            @Override public String text(String url) throws IOException {
                java.net.HttpURLConnection c = open(url, "GET");
                try (java.io.InputStream in = c.getInputStream()) {
                    java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) { b.write(buf, 0, n); if (b.size() > (1 << 20)) throw new IOException("resposta grande demais"); }
                    return new String(b.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
                } finally { c.disconnect(); }
            }
            @Override public long length(String url) throws IOException {
                java.net.HttpURLConnection c = open(url, "HEAD");
                try { return c.getContentLengthLong(); } finally { c.disconnect(); }
            }
        };
    }

    private static java.net.HttpURLConnection open(String url, String method) throws IOException {
        java.net.URL u = new java.net.URL(url);
        for (int redirects = 0; ; redirects++) {
            if (!"https".equals(u.getProtocol())) throw new IOException("conexão insegura recusada");
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(method);
            c.setConnectTimeout(20_000);
            c.setReadTimeout(30_000);
            c.setRequestProperty("User-Agent", "elonext-ai-model-manager");
            int code = c.getResponseCode();
            if (code / 100 == 3) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || redirects >= 8) throw new IOException("redirecionamento inválido");
                u = new java.net.URL(u, loc);
                continue;
            }
            if (code != 200) { c.disconnect(); throw new IOException("HTTP " + code + " em " + url); }
            return c;
        }
    }

    private static final Pattern LISTED = Pattern.compile("href=\"([a-z0-9_.-]+_(\\d{4})-(\\d{2})\\.zim)\"");

    /**
     * Newest file in a Kiwix directory listing whose name is prefix + "YYYY-MM.zim" (for example
     * "wikipedia_pt_all_nopic_"), or null. Only names actually listed are returned; nothing is guessed.
     */
    public static String newestListed(String html, String prefix) {
        Matcher m = LISTED.matcher(html);
        String best = null;
        while (m.find()) {
            String name = m.group(1);
            if (!name.startsWith(prefix) || !name.substring(prefix.length()).matches("\\d{4}-\\d{2}\\.zim")) continue;
            if (best == null || name.compareTo(best) > 0) best = name;
        }
        return best;
    }
}
