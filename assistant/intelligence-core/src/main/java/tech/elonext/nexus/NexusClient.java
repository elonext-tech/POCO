package tech.elonext.nexus;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Cliente da central ELONEXT NEXUS. Bloqueia: chame fora da linha de execução da tela. Nenhum comando do aparelho depende
 * dele; sem conexão, o aplicativo segue com o que tem. Depois de uma falha, descansa um pouco em vez de insistir.
 */
public final class NexusClient {
    /** Acompanha o download. Devolver falso interrompe; o que já chegou fica guardado para continuar depois. */
    public interface Progress { boolean at(long received, long total); }
    /** Onde a credencial fica. No Android: arquivo cifrado com chave do Android Keystore, fora do backup. */
    public interface TokenStore { String load(); void save(String tokenOrNull); }
    public interface Listener { default void status(String s) { } default void piece(String s) { } /** Troca tudo o que já foi mostrado. */ default void replace(String s) { } }

    private static final int MAX_REPLY = 2 << 20;
    private static final long REST_MS = 30_000, MAX_REST_MS = 3_600_000, KEEP_MS = 30L * 86_400_000;
    private final String base;
    private final TokenStore tokens;
    private final AnswerCache cache;
    private final LongSupplier clock;
    private volatile int connectMs = 3000, readMs = 25_000;
    private volatile long restUntil;
    private int failures;
    private volatile java.util.function.Supplier<String> proof;

    public NexusClient(String baseUrl, TokenStore tokens, AnswerCache cache, LongSupplier clock) {
        URI u = URI.create(baseUrl);
        boolean here = "127.0.0.1".equals(u.getHost()) || "localhost".equals(u.getHost());
        if (!"https".equals(u.getScheme()) && !("http".equals(u.getScheme()) && here)) throw new IllegalArgumentException("a central exige https");
        base = baseUrl.replaceAll("/+$", ""); this.tokens = tokens; this.cache = cache; this.clock = clock;
    }
    /** Prova do aplicativo (App Check), sem segredo; null quando o aparelho não consegue uma. Chamada fora da linha da tela. */
    public NexusClient proof(java.util.function.Supplier<String> p) { proof = p; return this; }
    public NexusClient timeouts(int connect, int read) { connectMs = connect; readMs = read; return this; }

    /** Cadastrado e fora do período de descanso. Nunca espera a rede. */
    public boolean ready() { return tokens.load() != null && clock.getAsLong() >= restUntil; }
    public boolean registered() { return tokens.load() != null; }

    /** Usa o convite, ou o código mostrado em outro aparelho para entrar na mesma conta. */
    public void register(String appVersion, String deviceName, String invite, String linkCode) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("platform", "android"); m.put("app_version", appVersion); m.put("name", deviceName);
        if (invite != null) m.put("invite", invite);
        if (linkCode != null) m.put("link_code", linkCode);
        enter(m);
    }
    /** Entra com o Google sem convite nem código. {@code idToken} é o do Firebase Auth do aplicativo, com até dez minutos; nunca é guardado. */
    public void registerGoogle(String appVersion, String deviceName, String idToken) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("platform", "android"); m.put("app_version", appVersion); m.put("name", deviceName); m.put("id_token", idToken); enter(m);
    }
    /** Junta a conta deste aparelho à do Google. O que ele já sincronizou vai junto. */
    public void linkGoogle(String idToken) throws IOException { json("POST", "/v1/account/firebase", Collections.<String, Object>singletonMap("id_token", idToken), null, null); }
    /** Tira este aparelho da conta e esquece a credencial. Falso quando a central não confirmou: a credencial sai daqui, e o aparelho pode ser removido pela página da conta. */
    public boolean signOut() {
        try { String id = MiniJson.text(json("GET", "/v1/devices", null, null, null).get("current")); if (id.isEmpty()) return false; json("DELETE", "/v1/devices/" + id, null, null, null); return true; }
        catch (IOException e) { return false; }
        finally { tokens.save(null); if (cache != null) cache.clear(); }
    }
    private void enter(Map<String, Object> m) throws IOException {
        String token = MiniJson.text(json("POST", "/v1/devices/register", m, null, null).get("token"));
        if (token.isEmpty()) throw new IOException("a central não enviou a credencial");
        tokens.save(token); restUntil = 0;
    }

    /** Pergunta. Com {@code listener}, as partes chegam enquanto são escritas. Sem conexão, devolve o que o aparelho guardou. */
    public NexusAnswer ask(NexusQuestion q, Listener listener) throws IOException {
        try {
            requireReady();
            Map<String, Object> m = listener == null ? json("POST", "/v1/ask", q.body(), q, null) : stream(q, listener);
            NexusAnswer a = new NexusAnswer(m, false);
            if (cache != null && a.answered() && a.verified && q.plain()) cache.put(q.text, MiniJson.write(m), clock.getAsLong() + KEEP_MS);
            return a;
        } catch (IOException e) {
            if (q.cancelled()) { InterruptedIOException x = new InterruptedIOException("cancelado"); x.initCause(e); throw x; }
            String kept = cache == null || !q.plain() ? null : cache.get(q.text, clock.getAsLong());
            if (kept == null) throw e;
            NexusAnswer a = new NexusAnswer(MiniJson.object(kept), true);
            if (listener != null) listener.piece(a.text);
            return a;
        }
    }

    public static Map<String, Object> change(String collection, String id, long baseRev, Map<String, ?> dataOrNullToDelete) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("collection", collection); m.put("id", id); m.put("base_rev", baseRev);
        if (dataOrNullToDelete == null) m.put("deleted", true); else m.put("data", dataOrNullToDelete);
        return m;
    }
    /** Envia até 100 mudanças e recebe as novidades desde {@code since}. Conflitos voltam em "conflicts", com a cópia do servidor. */
    public Map<String, Object> sync(long since, List<Map<String, Object>> changes) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("since", since); if (changes != null && !changes.isEmpty()) m.put("changes", changes);
        String key = UUID.randomUUID().toString();
        try { return json("POST", "/v1/sync", m, null, key); }
        catch (NexusException e) { if (e.status < 500) throw e; }
        catch (IOException e) { /* a resposta pode ter se perdido: a mesma chave não repete o efeito */ }
        return json("POST", "/v1/sync", m, null, key);
    }
    /** verdict: good, wrong, outdated ou unsafe. */
    public void feedback(String answerId, String verdict) throws IOException { feedback(answerId, verdict, null, null); }
    /** Com a pergunta e o texto, a resposta contestada vai para revisão mesmo quando a central não a guardou, e sai do cache do aparelho. A central descarta o que tiver dado pessoal. */
    public void feedback(String answerId, String verdict, String question, String text) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("answer_id", answerId); m.put("verdict", verdict); if (question != null) m.put("question", question); if (text != null) m.put("text", text);
        if (question != null && cache != null && !"good".equals(verdict)) cache.remove(question);
        json("POST", "/v1/feedback", m, null, null);
    }
    /** A versão mais nova que serve neste aparelho, ou null. {@code channel}: stable ou beta. {@code abis}: Build.SUPPORTED_ABIS. */
    public NexusUpdate update(String packageName, long versionCode, int sdk, String[] abis, String channel) throws IOException {
        Object u = json("GET", "/v1/updates?platform=android&package=" + enc(packageName) + "&channel=" + enc(channel) + "&version_code=" + versionCode + "&sdk=" + sdk + "&abi=" + enc(String.join(",", abis)), null, null, null).get("update");
        return u instanceof Map ? new NexusUpdate(MiniJson.map(u)) : null;
    }
    /**
     * Baixa para {@code target}, continuando de onde parou, e só devolve o arquivo com o tamanho e a soma certos. O parcial leva a soma no nome,
     * para uma versão nunca continuar a outra. Falso quando {@code progress} mandou parar.
     */
    public boolean download(NexusUpdate u, File target, Progress progress) throws IOException { return download(u.path, u.sha256, u.size, target, progress); }
    /** Baixa um pacote opcional do aplicativo, com as mesmas regras de {@link #download}. O tamanho e a soma vêm do aplicativo, nunca da central. */
    public boolean pack(String name, String sha256, long size, File target, Progress progress) throws IOException {
        if (tokens.load() == null) throw new IOException("aparelho não cadastrado na central");
        return download("/v1/packs/" + enc(name), sha256, size, target, progress);
    }
    private boolean download(String path, String sha256, long size, File target, Progress progress) throws IOException {
        File part = new File(target.getParentFile(), target.getName() + "." + sha256.substring(0, 16) + ".part");
        for (boolean again = true; ; again = false) {
            if (part.length() > size) Files.delete(part.toPath());
            if (part.length() < size && !fetch(path, sha256, size, part, progress)) return false;
            if (part.length() != size) throw new EOFException("o download parou antes do fim");
            if (sha256.equals(sum(part))) break;
            Files.delete(part.toPath());   // corrompido ou adulterado: não sobra nada para instalar
            if (!again) throw new IOException("o arquivo baixado não confere com a versão oficial");
        }
        Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING); return true;
    }
    private boolean fetch(String path, String sha256, long size, File part, Progress progress) throws IOException {
        HttpURLConnection c = null; long have = part.length();
        try {
            c = open("GET", path, null, null, null, "*/*"); if (have > 0) { c.setRequestProperty("Range", "bytes=" + have + "-"); c.setRequestProperty("If-Range", "\"" + sha256 + "\""); }
            check(c); boolean resumed = c.getResponseCode() == 206; if (!resumed) have = 0;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part, resumed)) {
                byte[] b = new byte[64 << 10];
                for (int n; (n = in.read(b)) > 0; ) { if ((have += n) > size) throw new IOException("o arquivo veio maior que o anunciado"); out.write(b, 0, n); if (progress != null && !progress.at(have, size)) return false; }
            }
            worked(); return true;
        } catch (IOException e) { failed(e, null); throw e; }
        finally { if (c != null) c.disconnect(); }
    }
    private static String sum(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            java.security.MessageDigest d = java.security.MessageDigest.getInstance("SHA-256"); byte[] b = new byte[64 << 10]; for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
            StringBuilder s = new StringBuilder(64); for (byte x : d.digest()) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16)); return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }
    private static String enc(String s) throws IOException { return URLEncoder.encode(s, "UTF-8"); }

    /** Operações da conta que mudaram desde {@code since}: "rev", "more" e "items". Chame ao abrir, ao voltar a rede e junto da sincronização; não consulte em laço. */
    public Map<String, Object> operations(long since) throws IOException { return json("GET", "/v1/operations?since=" + since, null, null, null); }
    /** Pede uma operação a este ou a outro aparelho da conta. Grave o {@code id} (UUID) antes de chamar: repetir com o mesmo não duplica. */
    public Map<String, Object> createOperation(String id, String title, String command, Map<String, ?> args, String targetOrNull) throws IOException {
        Map<String, Object> c = new LinkedHashMap<>(), m = new LinkedHashMap<>(); c.put("name", command); c.put("args", args); m.put("id", id); m.put("title", title); m.put("command", c); if (targetOrNull != null) m.put("target", targetOrNull);
        return json("POST", "/v1/operations", m, null, null);
    }
    /** Pega a operação para executar aqui. Só um aparelho consegue: os outros recebem {@link NexusException} 409. Guarde o "lease" devolvido. */
    public Map<String, Object> claimOperation(String id) throws IOException { return json("POST", "/v1/operations/" + id, Collections.<String, Object>singletonMap("state", "claim"), null, null); }
    /** running, waiting, paused, done e failed exigem o {@code lease}; canceled e queued (tentar de novo) valem de qualquer aparelho. 409: outro assumiu ou alguém cancelou, então pare. */
    public Map<String, Object> changeOperation(String id, String state, String leaseOrNull, String codeOrNull, String resultOrNull) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("state", state); if (leaseOrNull != null) m.put("lease", leaseOrNull); if (codeOrNull != null) m.put("code", codeOrNull); if (resultOrNull != null) m.put("result", resultOrNull);
        return json("POST", "/v1/operations/" + id, m, null, null);
    }
    /** Envia o relatório técnico depois de a pessoa ver o conteúdo e autorizar. Só códigos e números; a central recusa texto livre. Devolve o número do relatório. */
    public String report(Map<String, ?> bodyWithoutConsent) throws IOException { Map<String, Object> m = new LinkedHashMap<>(bodyWithoutConsent); m.put("consent", true); return MiniJson.text(json("POST", "/v1/diagnostics", m, null, null).get("id")); }
    public Map<String, Object> capabilities() throws IOException { return json("GET", "/v1/capabilities", null, null, null); }
    public void setConsent(String setting, boolean on) throws IOException { json("PATCH", "/v1/account", Collections.<String, Object>singletonMap(setting, on), null, null); }
    /** Apaga a conta e tudo o que foi sincronizado, e esquece a credencial. */
    public void deleteAccount() throws IOException { json("DELETE", "/v1/account", null, null, null); tokens.save(null); if (cache != null) cache.clear(); }

    public static final String CONSENT = "consent_required";
    /** Segundos de som que cabem em {@link #transcribe}. */
    public static final int TRANSCRIBE_SECONDS = 15;
    /** Escreve o que foi dito: WAV PCM de 16 bits, 16 kHz, mono, até 15 segundos. Vazio quando não entendeu. {@code autorizado} é o sim da pessoa para enviar a voz: sem ele nada sai do aparelho. */
    public String transcribe(byte[] wav, boolean autorizado, int waitMs) throws IOException {
        if (!autorizado) throw new NexusException(403, CONSENT, "falta a autorização para enviar a voz", 0);
        requireReady();
        if (wav.length > 44 + TRANSCRIBE_SECONDS * 32_000) throw new IOException("a fala passou de " + TRANSCRIBE_SECONDS + " segundos");
        HttpURLConnection c = null;
        try {
            c = connect("POST", "/v1/transcribe", "application/json", waitMs); prove(c, "/v1/transcribe"); c.setDoOutput(true); c.setRequestProperty("Content-Type", "audio/wav"); c.setRequestProperty("X-Elonext-Voice-Consent", "1"); c.setFixedLengthStreamingMode(wav.length);
            try (OutputStream o = c.getOutputStream()) { o.write(wav); }
            check(c); String t = MiniJson.text(MiniJson.object(all(c.getInputStream())).get("text")); worked(); return t.trim();
        } catch (IOException e) { failed(e, null); throw e; }
        finally { if (c != null) c.disconnect(); }
    }

    private void requireReady() throws IOException {
        if (tokens.load() == null) throw new IOException("aparelho não cadastrado na central");
        if (clock.getAsLong() < restUntil) throw new IOException("a central está em descanso depois de uma falha");
    }
    private HttpURLConnection connect(String method, String path, String accept, int wait) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create(base + path).toURL().openConnection();
        c.setConnectTimeout(connectMs); c.setReadTimeout(wait); c.setUseCaches(false); c.setInstanceFollowRedirects(false);
        // HttpURLConnection não conhece PATCH; a central aceita o método pelo cabeçalho.
        if ("PATCH".equals(method)) { c.setRequestMethod("POST"); c.setRequestProperty("X-HTTP-Method-Override", "PATCH"); } else c.setRequestMethod(method);
        c.setRequestProperty("Accept", accept);
        String token = tokens.load(); if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }
    private void prove(HttpURLConnection c, String path) {
        java.util.function.Supplier<String> p = proof;
        if (p != null && (path.equals("/v1/devices/register") || path.startsWith("/v1/ask") || path.equals("/v1/transcribe"))) {   // só onde a central confere
            String v = null; try { v = p.get(); } catch (RuntimeException e) { /* sem Play Services: segue sem a prova */ }
            if (v != null && !v.isEmpty()) c.setRequestProperty("X-Firebase-AppCheck", v);
        }
    }
    private HttpURLConnection open(String method, String path, Map<String, ?> body, NexusQuestion q, String key, String accept) throws IOException {
        HttpURLConnection c = connect(method, path, accept, q != null && q.waitMs > 0 ? q.waitMs : readMs);
        if (q != null) q.using(c);
        if (key != null) c.setRequestProperty("Idempotency-Key", key);
        prove(c, path);
        if (body != null) {
            byte[] b = MiniJson.write(body).getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/json; charset=utf-8"); c.setFixedLengthStreamingMode(b.length);
            try (OutputStream o = c.getOutputStream()) { o.write(b); }
        }
        return c;
    }
    private Map<String, Object> json(String method, String path, Map<String, ?> body, NexusQuestion q, String key) throws IOException {
        HttpURLConnection c = null;
        try { c = open(method, path, body, q, key, "application/json"); check(c); Map<String, Object> m = MiniJson.object(all(c.getInputStream())); worked(); return m; }
        catch (IOException e) { failed(e, q); throw e; }
        finally { if (q != null) q.using(null); if (c != null && q != null && q.cancelled()) c.disconnect(); }
    }
    private Map<String, Object> stream(NexusQuestion q, Listener l) throws IOException {
        HttpURLConnection c = null;
        try {
            c = open("POST", "/v1/ask/stream", q.body(), q, null, "text/event-stream"); check(c);
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String event = "", line; int n = 0;
                while ((line = r.readLine()) != null) {
                    if ((n += line.length()) > MAX_REPLY) throw new IOException("resposta grande demais");
                    if (line.startsWith("event: ")) { event = line.substring(7); continue; }
                    if (!line.startsWith("data: ")) continue;
                    Map<String, Object> m = MiniJson.object(line.substring(6));
                    switch (event) {
                        case "status": l.status(MiniJson.text(m.get("text"))); break;
                        case "delta": l.piece(MiniJson.text(m.get("text"))); break;
                        case "replace": l.replace(MiniJson.text(m.get("text"))); break;
                        case "done": worked(); return m;
                        case "error": throw new NexusException(500, MiniJson.text(m.get("code")), MiniJson.text(m.get("title")), 0);
                        default: break;   // evento novo de uma versão futura
                    }
                }
            }
            throw new EOFException("a resposta parou antes do fim");
        } catch (IOException e) { failed(e, q); throw e; }
        finally { q.using(null); if (c != null) c.disconnect(); }
    }
    private void check(HttpURLConnection c) throws IOException {
        int s = c.getResponseCode(); if (s / 100 == 2) return;
        Map<String, Object> m = Collections.emptyMap();
        try (InputStream in = c.getErrorStream()) { if (in != null) m = MiniJson.object(all(in)); } catch (IOException e) { /* erro sem corpo legível */ }
        int retry = 0; try { String h = c.getHeaderField("Retry-After"); if (h != null) retry = Integer.parseInt(h.trim()); } catch (NumberFormatException e) { /* data: ignorada */ }
        String code = MiniJson.text(m.get("code")), title = MiniJson.text(m.get("title"));
        if (s == 401) tokens.save(null);
        throw new NexusException(s, code.isEmpty() ? "http_" + s : code, title.isEmpty() ? "a central respondeu " + s : title, retry);
    }
    private static String all(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > MAX_REPLY) throw new IOException("resposta grande demais"); }
        return new String(o.toByteArray(), StandardCharsets.UTF_8);
    }
    private synchronized void worked() { failures = 0; restUntil = 0; }
    /** Pedido errado ou cancelado não é falha da central. O descanso dobra a cada falha seguida, até uma hora. */
    private synchronized void failed(IOException e, NexusQuestion q) {
        if (q != null && q.cancelled()) return;
        if (e instanceof NexusException) { NexusException x = (NexusException) e; if (x.status != 429 && x.status < 500) return; if (x.retryAfter > 0) { restUntil = clock.getAsLong() + Math.min(MAX_REST_MS, x.retryAfter * 1000L); return; } }
        restUntil = clock.getAsLong() + Math.min(MAX_REST_MS, REST_MS << Math.min(7, failures++));
    }
}
