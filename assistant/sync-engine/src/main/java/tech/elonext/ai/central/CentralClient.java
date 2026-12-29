package tech.elonext.ai.central;

import tech.elonext.ai.central.security.*;
import tech.elonext.ai.knowledge.CentralSource;
import tech.elonext.ai.knowledge.OnlineSource;
import tech.elonext.ai.util.Json;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.function.*;

/**
 * The phone's side of the central: one pairing, then signed requests over a connection pinned to the central's key. Only
 * the small part that changed is downloaded. Everything fails quietly and soon: without the central the phone goes on
 * with what it has, and says so.
 */
public final class CentralClient implements CentralSource {
    /** The phone's identity. The private key never leaves the hardware that holds it. */
    public interface DeviceKey { PublicKey publicKey() throws Exception; byte[] sign(byte[] data) throws Exception; }

    /** Puts a checked file to use. Throws with the reason, in the owner's words, when it cannot be used. */
    public interface Applier { void apply(Manifest.Item item, File file) throws Exception; }

    /** The central took the authorization back. */
    public static final class Revoked extends IOException { Revoked(String why) { super(why); } }

    static final int CONNECT_MS = 1500, MAX_REPLY = 2 << 20;
    /** After a failure the phone does not wait for the central again for this long. */
    static final long REST_MS = 60_000;

    private final File downloads;
    private final Link link;
    private final DeviceKey device;
    private final LongSupplier clock;
    private final String appVersion;
    private volatile long quietUntil = System.nanoTime();
    private volatile int askMs = 4000;
    private PinnedTls tls;
    private String tlsFor = "";

    public CentralClient(File dir, DeviceKey device, String appVersion, LongSupplier clock) {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("sem pasta para a central");
        this.downloads = new File(dir, "baixando");
        this.device = device; this.clock = clock; this.appVersion = appVersion.replaceAll("[^0-9.].*$", "");
        link = new Link(new File(dir, "central.json"));
    }

    // ------------------------------------------------------------------ state, for the screen

    public synchronized boolean paired() { return link.paired(); }
    public synchronized String name() { return link.centralName; }
    public synchronized String address() { return link.host + ":" + link.port; }
    public synchronized long lastSync() { return link.lastSync; }
    public synchronized String revoked() { return link.revoked; }

    /** The licence kept on the phone, checked again here, without a connection. Null when there is none that holds. */
    public synchronized Licence licence() {
        if (!link.paired() || link.licence.isEmpty()) return null;
        try { return Licence.open(link.licence, link.key(), pin()); } catch (Exception e) { return null; }
    }

    public boolean allows(String permission) {
        Licence l = licence();
        synchronized (this) { if (!link.revoked.isEmpty()) return false; }
        return l != null && l.allows(permission, now());
    }

    /** What came from the central and is in use: id → version; and what could not be used: id → reason. */
    public synchronized Map<String, String> applied() { Map<String, String> m = new LinkedHashMap<>(); for (Map.Entry<String, Link.Applied> e : link.applied.entrySet()) if (e.getValue().problem.isEmpty()) m.put(e.getKey(), e.getValue().version); return m; }
    public synchronized Map<String, String> refused() { Map<String, String> m = new LinkedHashMap<>(); for (Map.Entry<String, Link.Applied> e : link.applied.entrySet()) if (!e.getValue().problem.isEmpty()) m.put(e.getKey(), e.getValue().problem); return m; }

    public void setAskTimeout(int ms) { askMs = Math.max(1000, Math.min(15_000, ms)); }

    private long now() { synchronized (this) { return clock.getAsLong() + link.clockOffset; } }
    private String pin() throws Exception { return Keys.pin(device.publicKey()); }

    // ------------------------------------------------------------------ pairing

    /** Connects to the central at this address with the code it is showing. Replaces any earlier connection. */
    public void pair(String host, int port, String code, String phoneName) throws IOException {
        if (Pairing.clean(code) == null) throw new IOException("O código tem " + Pairing.LENGTH + " letras e números. Confira na tela do computador.");
        try {
            PinnedTls first = PinnedTls.first();
            PublicKey mine = device.publicKey();
            String nonce = Keys.text(Keys.random(16));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nonce", nonce);
            Map<String, Object> hello = Json.object(text(plain(first, host, port, "/v1/pair/hello", m)));
            String central = Keys.pin(first.seen()), theirs = Json.str(hello, "nonce", "");
            byte[] key = Pairing.key(code, Keys.bytes(Json.str(hello, "salt", "")));
            m.clear();
            m.put("nonce", nonce); m.put("key", Keys.text(mine.getEncoded())); m.put("name", phoneName);
            m.put("proof", Keys.text(Pairing.proof(key, "celular", central, Keys.pin(mine), nonce, theirs)));
            Map<String, Object> done = Json.object(text(plain(first, host, port, "/v1/pair", m)));
            byte[] proof = Keys.bytes(Json.str(done, "proof", ""));
            if (!Pairing.same(proof, Pairing.proof(key, "central", central, Keys.pin(mine), nonce, theirs))) throw new IOException("O computador que respondeu não conhece o código. Nada foi conectado.");
            String licence = Json.str(done, "licence", "");
            Licence.open(licence, first.seen(), Keys.pin(mine));
            synchronized (this) {
                link.clear();
                link.host = host; link.port = port; link.central = Keys.text(first.seen().getEncoded());
                link.centralName = Json.str(done, "name", "Central"); link.licence = licence;
                link.clockOffset = Json.num(done, "time", clock.getAsLong()) - clock.getAsLong();
                link.save();
            }
            quietUntil = System.nanoTime();
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("Não consegui conectar: " + e.getMessage(), e); }
    }

    /** Forgets the central. What it sent stays in use until the owner removes it. */
    public synchronized void disconnect() throws IOException { link.clear(); link.save(); tls = null; tlsFor = ""; }

    // ------------------------------------------------------------------ requests

    private HttpURLConnection connect(PinnedTls t, String host, int port, String path, int readMs) throws IOException {
        HttpsURLConnection c = (HttpsURLConnection) new URL("https", host, port, path).openConnection(Proxy.NO_PROXY);
        t.apply(c);
        c.setConnectTimeout(CONNECT_MS);
        c.setReadTimeout(readMs);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        return c;
    }

    private HttpURLConnection plain(PinnedTls t, String host, int port, String path, Map<String, Object> body) throws IOException {
        HttpURLConnection c = connect(t, host, port, path, 15_000);
        send(c, Json.write(body).getBytes(StandardCharsets.UTF_8));
        return checked(c);
    }

    private static void send(HttpURLConnection c, byte[] body) throws IOException {
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setFixedLengthStreamingMode(body.length);
        try (OutputStream o = c.getOutputStream()) { o.write(body); }
    }

    /** One signed request to the paired central. {@code body} null = GET. Looks for the central again when its address changed. */
    private HttpURLConnection request(String path, byte[] body, int readMs, long from) throws IOException {
        try { return request1(path, body, readMs, from, true); }
        catch (ConnectException | SocketTimeoutException | NoRouteToHostException | UnknownHostException e) {
            if (!moved()) throw e;
            return request1(path, body, readMs, from, true);
        }
    }

    private HttpURLConnection request1(String path, byte[] body, int readMs, long from, boolean again) throws IOException {
        String host; int port; long time;
        PinnedTls t;
        try {
            synchronized (this) {
                if (!link.paired()) throw new IOException("nenhuma central conectada");
                if (tls == null || !tlsFor.equals(link.central)) { tls = PinnedTls.to(Keys.pin(link.key())); tlsFor = link.central; }
                host = link.host; port = link.port; t = tls;
            }
            time = now();
            HttpURLConnection c = connect(t, host, port, path, readMs);
            String nonce = Keys.text(Keys.random(16)), method = body == null ? "GET" : "POST";
            c.setRequestProperty(RequestSeal.DEVICE, pin());
            c.setRequestProperty(RequestSeal.TIME, String.valueOf(time));
            c.setRequestProperty(RequestSeal.NONCE, nonce);
            c.setRequestProperty(RequestSeal.SIGNATURE, Keys.text(device.sign(RequestSeal.body(method, path, time, nonce, body == null ? new byte[0] : body))));
            if (from > 0) c.setRequestProperty("Range", "bytes=" + from + "-");
            if (body != null) send(c, body);
            int code = c.getResponseCode();
            if (code == 409 && again) {   // the two clocks disagree: the central says its time, once
                long theirs = Json.num(Json.object(error(c)), "time", 0);
                synchronized (this) { link.clockOffset = theirs - clock.getAsLong(); link.save(); }
                return request1(path, body, readMs, from, false);
            }
            if (code == 403) {
                String why = Json.str(Json.object(error(c)), "error", "acesso retirado");
                synchronized (this) { link.revoked = why; link.save(); }
                throw new Revoked(why);
            }
            return checked(c);
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("chave do aparelho: " + e.getMessage(), e); }
    }

    /** The router gave the central another address: the one with the same key is the same central. */
    private boolean moved() {
        String pin;
        try { synchronized (this) { pin = Keys.pin(link.key()); } } catch (GeneralSecurityException e) { return false; }
        for (Discovery.Found f : Discovery.look(700)) if (f.pin.equals(pin)) synchronized (this) {
            if (f.host.equals(link.host) && f.port == link.port) return false;
            link.host = f.host; link.port = f.port;
            try { link.save(); } catch (IOException e) { return false; }
            return true;
        }
        return false;
    }

    private static HttpURLConnection checked(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code / 100 == 2) return c;
        String why;
        try { why = Json.str(Json.object(error(c)), "error", "erro " + code); } catch (RuntimeException e) { why = "erro " + code; }
        throw new IOException(why);
    }

    private static String error(HttpURLConnection c) throws IOException {
        try (InputStream in = c.getErrorStream()) { return in == null ? "{}" : new String(all(in), StandardCharsets.UTF_8); }
    }

    private static String text(HttpURLConnection c) throws IOException { try (InputStream in = c.getInputStream()) { return new String(all(in), StandardCharsets.UTF_8); } }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > MAX_REPLY) throw new IOException("resposta grande demais"); }
        return o.toByteArray();
    }

    // ------------------------------------------------------------------ synchronization

    public static final class Report {
        public final List<String> updated = new ArrayList<>(), refused = new ArrayList<>();
        public boolean current;
        @Override public String toString() { return current ? "nada novo" : "atualizados " + updated + ", recusados " + refused; }
    }

    /**
     * Renews the licence and brings only what is new. Each file goes on from where it stopped, is checked by size and
     * SHA-256 and only then put to use; a file that fails leaves the version in use as it was.
     */
    public Report sync(Applier applier, BooleanSupplier cancelled) throws IOException {
        long seq;
        PublicKey key;
        try { synchronized (this) { seq = link.seq; key = link.key(); } } catch (GeneralSecurityException e) { throw new IOException("nenhuma central conectada"); }
        Map<String, Object> reply = Json.object(text(request("/v1/sync?seq=" + seq, null, 15_000, 0)));
        Report r = new Report();
        Manifest m = null;
        try {
            String licence = Json.str(reply, "licence", "");
            Licence.open(licence, key, pin());
            String doc = Json.str(reply, "manifest", "");
            if (!doc.isEmpty()) {
                m = Manifest.open(doc, key);
                if (m.seq < seq) throw new GeneralSecurityException("a central mandou uma lista mais antiga que a já recebida");
            }
            synchronized (this) { link.licence = licence; link.revoked = ""; link.lastSync = clock.getAsLong(); link.save(); }
        } catch (Exception e) { throw new IOException(e.getMessage(), e); }
        quietUntil = System.nanoTime();
        if (m == null) { r.current = true; return r; }
        boolean complete = true;
        for (Manifest.Item i : m.items) {
            if (cancelled.getAsBoolean()) return r;
            Link.Applied a;
            synchronized (this) { a = link.applied.get(i.id); }
            if (a != null && a.sha256.equals(i.sha256)) continue;
            if (a != null && a.problem.isEmpty() && Manifest.compare(i.version, a.version) <= 0) continue;   // never goes back by itself
            if (!allows(i.permission())) { complete = false; continue; }
            String problem = i.bytes > Manifest.MAX_ITEM ? "grande demais para o celular: fica na central" : Manifest.compare(i.minApp, appVersion) > 0 ? "precisa do ELONEXT " + i.minApp : "";
            if (problem.isEmpty()) {
                File f = fetch(i, cancelled);
                if (f == null) return r;
                try { applier.apply(i, f); } catch (Exception e) { problem = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }
                f.delete();
            }
            // A refused update leaves the version in use as it was, and is written down so that it is not downloaded every day.
            synchronized (this) { link.applied.put(i.id, new Link.Applied(problem.isEmpty() || a == null ? i.version : a.version, i.sha256, problem)); link.save(); }
            (problem.isEmpty() ? r.updated : r.refused).add(i.title + (problem.isEmpty() ? "" : ": " + problem));
        }
        if (complete) synchronized (this) { link.seq = m.seq; link.save(); }
        r.current = r.updated.isEmpty() && r.refused.isEmpty();
        return r;
    }

    /** Null when cancelled; what arrived stays for the next time. */
    private File fetch(Manifest.Item i, BooleanSupplier cancelled) throws IOException {
        if (!downloads.isDirectory() && !downloads.mkdirs()) throw new IOException("sem pasta para baixar");
        File part = new File(downloads, i.sha256 + ".part");
        File[] old = downloads.listFiles();
        if (old != null) for (File f : old) if (f.getName().endsWith(".part") && !f.equals(part)) f.delete();
        if (part.length() > i.bytes) part.delete();
        if (part.length() < i.bytes) {
            if (downloads.getUsableSpace() < i.bytes * 4 + (128L << 20)) throw new IOException("sem espaço livre para " + i.title);
            HttpURLConnection c = request("/v1/item/" + i.sha256, null, 15_000, part.length());
            boolean goesOn = c.getResponseCode() == 206;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part, goesOn)) {
                byte[] b = new byte[1 << 16];
                long have = goesOn ? part.length() : 0;
                for (int n; (n = in.read(b)) > 0; ) {
                    if (cancelled.getAsBoolean()) return null;
                    if ((have += n) > i.bytes) throw new IOException(i.title + ": veio maior do que deveria");
                    out.write(b, 0, n);
                }
            }
        }
        if (part.length() < i.bytes) throw new IOException(i.title + ": o envio parou antes do fim");
        if (!i.sha256.equals(sha256(part))) { part.delete(); throw new IOException(i.title + ": a soma de verificação não confere"); }
        return part;
    }

    static String sha256(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
            StringBuilder s = new StringBuilder();
            for (byte x : d.digest()) s.append(String.format("%02x", x));
            return s.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    // ------------------------------------------------------------------ questions

    /** The computer keeps a library; it does not write. */
    @Override public boolean talks() { return false; }
    @Override public boolean ready() { return System.nanoTime() - quietUntil >= 0 && allows(Licence.ASK); }

    /** Looks for the central in the background when a question could need it, so the first one does not wait. */
    public boolean reachable() {
        if (!allows(Licence.ASK)) return false;
        try { request("/v1/hello", null, CONNECT_MS, 0).disconnect(); quietUntil = System.nanoTime(); return true; }
        catch (IOException e) { rest(); return false; }
    }

    private void rest() { quietUntil = System.nanoTime() + REST_MS * 1_000_000; }

    @Override public Answer ask(String question, Consumer<String> piece) throws IOException {
        if (!allows(Licence.ASK)) throw new IOException("a central não autorizou perguntas");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("question", question);
        StringBuilder text = new StringBuilder();
        List<OnlineSource.Page> pages = new ArrayList<>();
        boolean direct = false, ended = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(request1("/v1/ask", Json.write(m).getBytes(StandardCharsets.UTF_8), askMs, 0, true).getInputStream(), StandardCharsets.UTF_8))) {
            int total = 0;
            for (String line; (line = r.readLine()) != null; ) {
                if ((total += line.length()) > MAX_REPLY) throw new IOException("resposta grande demais");
                if (line.isEmpty()) continue;
                Map<String, Object> l = Json.object(line);
                switch (Json.str(l, "type", "")) {
                    case "page":
                        pages.add(new OnlineSource.Page(Json.str(l, "title", ""), Json.str(l, "text", ""), Json.str(l, "source", ""), Json.str(l, "date", null), Json.str(l, "license", null)));
                        direct |= Json.bool(l, "direct", false);
                        break;
                    case "text": String t = Json.str(l, "text", ""); text.append(t); if (piece != null) piece.accept(t); break;
                    case "end": ended = true; break;
                    default: break;
                }
            }
        } catch (Revoked e) { throw e; }
        catch (IOException e) { rest(); throw e; }
        catch (RuntimeException e) { rest(); throw new IOException("resposta da central ilegível"); }
        if (!ended) { rest(); throw new IOException("a resposta da central parou no meio"); }
        return new Answer(text.toString().trim(), direct, pages);
    }
}
