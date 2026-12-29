package tech.elonext.nexus;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.*;
import java.util.*;

/**
 * Versões oficiais publicadas, sem conta e sem identificar o aparelho. Reaproveita do aplicativo instalado os pedaços que não mudaram, e
 * confere cada pedaço e o arquivo inteiro. O ELONEXT TESTE não é público: com a credencial de um aparelho ligado a uma conta, usa as rotas dela. Quem instala ainda confere o certificado: o Android recusa um arquivo de outra assinatura.
 */
public final class NexusReleases {
    /** Até este tanto, os pedaços baixados ficam guardados para continuar depois de uma queda. Acima, custaria o dobro do espaço. */
    static final long KEEP = 120L << 20;
    private final String base; private final java.util.function.Supplier<String> token;
    public NexusReleases(String baseUrl) { this(baseUrl, null); }
    /** {@code token}: a credencial do aparelho, só na edição de teste. Null: tudo é público e nada identifica quem pede. */
    public NexusReleases(String baseUrl, java.util.function.Supplier<String> token) {
        this.token = token;
        URI u = URI.create(baseUrl); boolean here = "127.0.0.1".equals(u.getHost());
        if (!"https".equals(u.getScheme()) && !("http".equals(u.getScheme()) && here)) throw new IllegalArgumentException("a central exige https"); base = baseUrl.replaceAll("/+$", "");
    }
    /** Do mais novo ao mais antigo, só o que serve a este pacote e a este aparelho. Quem está no Beta também vê as Stable. */
    public List<NexusUpdate> published(String packageName, int sdk, String[] abis, boolean beta) throws IOException {
        List<NexusUpdate> out = new ArrayList<>();
        if (token != null) {
            if (token.get() == null) throw new NexusException(401, "", "Ligue este celular à sua conta para receber versões de teste.", 0);
            Object u = MiniJson.object(new String(get("/v1/updates?platform=android&package=" + packageName + "&channel=" + (beta ? "beta" : "stable") + "&version_code=0&sdk=" + sdk + "&abi=" + String.join(",", abis), null, 1 << 20), StandardCharsets.UTF_8)).get("update");
            if (u instanceof Map) out.add(new NexusUpdate(MiniJson.map(u))); return out;
        }
        for (Object o : MiniJson.list(MiniJson.object(new String(get("/v1/downloads", null, 1 << 20), StandardCharsets.UTF_8)).get("items"))) {
            Map<String, Object> m = MiniJson.map(o); if (!"android".equals(m.get("platform")) || !packageName.equals(m.get("package")) || !beta && !"stable".equals(m.get("channel"))) continue;
            List<?> has = MiniJson.list(m.get("abis")); NexusUpdate u = new NexusUpdate(m); if (u.minSdk <= sdk && (has.isEmpty() || !Collections.disjoint(has, Arrays.asList(abis)))) out.add(u);
        }
        out.sort((a, b) -> Long.compare(b.versionCode, a.versionCode)); return out;
    }
    /** A mais nova acima de {@code versionCode}, ou null. */
    public static NexusUpdate newer(List<NexusUpdate> all, long versionCode) { return all.isEmpty() || all.get(0).versionCode <= versionCode ? null : all.get(0); }

    /** O que falta baixar, depois de olhar o que o aparelho já tem. */
    public static final class Plan { final NexusUpdate update; final int partSize; final List<String> hashes; final Map<String, Long> have; public final long bytes;
        Plan(NexusUpdate u, int partSize, List<String> hashes, Map<String, Long> have, long bytes) { update = u; this.partSize = partSize; this.hashes = hashes; this.have = have; this.bytes = bytes; } }

    public Plan plan(NexusUpdate u, File installed) throws IOException {
        Map<String, Object> m = MiniJson.object(new String(get("/v1/updates/" + u.id + "/pieces", null, 1 << 20), StandardCharsets.UTF_8)); List<String> hashes = new ArrayList<>(); for (Object h : MiniJson.list(m.get("hashes"))) hashes.add(MiniJson.text(h));
        Object p = m.get("part_size"); int part = p instanceof Number ? ((Number) p).intValue() : 0; if (part < 1 << 10 || part > 16 << 20 || !u.sha256.equals(m.get("sha256"))) throw new IOException("a central descreveu a versão de um jeito inválido");
        if (hashes.size() != (u.size + part - 1) / part) { hashes.clear(); for (long at = 0; at < u.size; at += part) hashes.add(""); }   // versão sem lista: baixa tudo e confere no fim
        Map<String, Long> have = new HashMap<>(); Set<String> wanted = new HashSet<>(hashes); byte[] b = new byte[part];
        if (installed != null && installed.canRead()) try (RandomAccessFile f = new RandomAccessFile(installed, "r")) { for (long at = 0; at + part <= f.length(); at += part) { f.readFully(b); String h = sum(b, part); if (wanted.contains(h)) have.put(h, at); } }
        long bytes = 0; for (int i = 0; i < hashes.size(); i++) if (!have.containsKey(hashes.get(i))) bytes += length(u, part, i); return new Plan(u, part, hashes, have, bytes);
    }
    private static int length(NexusUpdate u, int part, int i) { return (int) Math.min(part, u.size - (long) i * part); }

    /**
     * Escreve o arquivo inteiro em {@code out}, na ordem. Só devolve true com a soma certa; em qualquer outro caso, quem chamou descarta {@code out}.
     * {@code progress} conta só o que vem da rede; false manda parar, e o que já chegou fica em {@code cache} para a próxima vez.
     */
    public boolean write(Plan p, File installed, File cache, OutputStream out, NexusClient.Progress progress) throws IOException {
        MessageDigest all = sha(); long got = 0; boolean keep = p.bytes <= KEEP && (cache.isDirectory() || cache.mkdirs());
        if (cache.isDirectory()) for (File f : files(cache)) if (!p.hashes.contains(f.getName())) Files.deleteIfExists(f.toPath());   // sobras de outra versão
        try (RandomAccessFile old = p.have.isEmpty() ? null : new RandomAccessFile(installed, "r")) {
            for (int i = 0; i < p.hashes.size(); i++) {
                String h = p.hashes.get(i); int n = length(p.update, p.partSize, i); Long at = p.have.get(h); byte[] b;
                if (at != null && old != null) { b = new byte[n]; old.seek(at); old.readFully(b); }
                else {
                    File kept = new File(cache, h.isEmpty() ? "-" : h); b = keep && kept.length() == n ? Files.readAllBytes(kept.toPath()) : null; if (b != null && !h.equals(sum(b, n))) b = null;
                    if (b == null) { b = fetch(p.update, (long) i * p.partSize, n); if (!h.isEmpty() && !h.equals(sum(b, n))) throw new IOException("um pedaço baixado não confere com a versão oficial"); if (keep && !h.isEmpty()) Files.write(kept.toPath(), b); }
                    got += n; if (progress != null && !progress.at(got, p.bytes)) return false;
                }
                if (!h.isEmpty() && at != null && !h.equals(sum(b, n))) throw new IOException("o aplicativo instalado mudou durante a cópia");
                all.update(b); out.write(b);
            }
        }
        if (!p.update.sha256.equals(hex(all.digest()))) throw new IOException("o arquivo baixado não confere com a versão oficial");
        if (cache.isDirectory()) for (File f : files(cache)) Files.deleteIfExists(f.toPath()); return true;
    }
    private static File[] files(File d) { File[] f = d.listFiles(); return f == null ? new File[0] : f; }
    private byte[] fetch(NexusUpdate u, long from, int n) throws IOException {
        for (int i = 0; ; i++) try { byte[] b = get((token == null ? "/v1/downloads/" : "/v1/updates/") + u.id, "bytes=" + from + "-" + (from + n - 1), n); if (b.length != n) throw new EOFException("o download parou antes do fim"); return b; }
            catch (NexusException e) { if (e.status < 500 || i == 3) throw e; pause(i); } catch (IOException e) { if (i == 3) throw e; pause(i); }
    }
    private static void pause(int i) throws IOException { try { Thread.sleep(500L << i); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException(); } }
    private byte[] get(String path, String range, int max) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            c.setConnectTimeout(8000); c.setReadTimeout(30_000); c.setInstanceFollowRedirects(false); c.setUseCaches(false); if (range != null) c.setRequestProperty("Range", range); String t = token == null ? null : token.get(); if (t != null) c.setRequestProperty("Authorization", "Bearer " + t);
            int code = c.getResponseCode(); if (code != (range == null ? 200 : 206)) throw new NexusException(code, code == 429 ? "rate_limited" : "", code == 404 ? "Esta versão não está mais disponível." : code == 429 ? "O limite de downloads de hoje acabou. Tente amanhã." : "A central não entregou a versão.", 0);
            ByteArrayOutputStream o = new ByteArrayOutputStream(Math.min(max, 2 << 20)); byte[] b = new byte[64 << 10]; try (InputStream in = c.getInputStream()) { for (int n; (n = in.read(b)) > 0; ) { if (o.size() + n > max) throw new IOException("a resposta veio maior que o anunciado"); o.write(b, 0, n); } } return o.toByteArray();
        } finally { c.disconnect(); }
    }
    private static MessageDigest sha() throws IOException { try { return MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IOException(e); } }
    private static String sum(byte[] b, int n) throws IOException { MessageDigest d = sha(); d.update(b, 0, n); return hex(d.digest()); }
    private static String hex(byte[] d) { StringBuilder s = new StringBuilder(64); for (byte x : d) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16)); return s.toString(); }
}
