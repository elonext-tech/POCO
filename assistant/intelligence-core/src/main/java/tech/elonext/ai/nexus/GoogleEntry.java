package tech.elonext.ai.nexus;

import tech.elonext.ai.util.Json;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Entering with Google without a web page: from the token Android's own account sheet gives to the Firebase token the
 * central checks. The public names of the project come from the central when they are needed, so nothing of it is in the
 * app and a change there needs no new version. No token is kept here: the central answers with this phone's credential.
 */
public final class GoogleEntry {
    private static final int LIMIT = 256 << 10;
    private final String central, identity;
    /** Package and certificate of the app, sent as the Firebase library does: a key restricted to them accepts the call. */
    private final Map<String, String> app;

    public GoogleEntry(String central, Map<String, String> app) { this(central, "https://identitytoolkit.googleapis.com", app); }

    GoogleEntry(String central, String identity, Map<String, String> app) {
        this.central = checked(central); this.identity = checked(identity); this.app = new LinkedHashMap<>(app);
    }

    private static String checked(String u) {
        URI x = URI.create(u);
        if (!"https".equals(x.getScheme()) && !("http".equals(x.getScheme()) && "127.0.0.1".equals(x.getHost()))) throw new IllegalArgumentException("a entrada com Google exige https");
        return u.replaceAll("/+$", "");
    }

    /** Said to the owner as it is; a network failure is a plain IOException, whose text is technical. */
    public static final class Refused extends IOException {
        Refused(String m) { super(m); }
    }

    /** What the account sheet needs: the project's public client name; and the key that goes with it. */
    public static final class Project {
        public final String clientId;
        private final String key, domain;
        Project(String clientId, String key, String domain) { this.clientId = clientId; this.key = key; this.domain = domain; }
    }

    /** Blocks. The central publishes the project; Google tells its client name. */
    public Project project() throws IOException {
        Map<String, Object> f = Json.map(call("GET", central + "/v1/config", null, Collections.<String, String>emptyMap()), "firebase");
        String key = Json.str(f, "apiKey", null), domain = Json.str(f, "authDomain", null);
        if (key == null || domain == null || !domain.matches("[a-z0-9.-]+")) throw new Refused("a central ainda não aceita entrada com Google");
        Map<String, Object> ask = new LinkedHashMap<>();
        ask.put("providerId", "google.com"); ask.put("continueUri", "https://" + domain + "/__/auth/handler");
        String uri = Json.str(call("POST", at("accounts:createAuthUri", key), ask, app), "authUri", "");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[?&]client_id=([0-9]+-[a-z0-9]+\\.apps\\.googleusercontent\\.com)(?:&|$)").matcher(uri);
        if (!m.find()) throw new Refused("a entrada com Google está desligada no projeto da central");
        return new Project(m.group(1), key, domain);
    }

    /** The account token of Google changed for the project's, good for some minutes. Blocks; keep neither. */
    public String token(Project p, String googleIdToken) throws IOException {
        Map<String, Object> ask = new LinkedHashMap<>();
        ask.put("postBody", "id_token=" + URLEncoder.encode(googleIdToken, "UTF-8") + "&providerId=google.com");
        ask.put("requestUri", "https://" + p.domain); ask.put("returnSecureToken", true); ask.put("returnIdpCredential", false);
        String t = Json.str(call("POST", at("accounts:signInWithIdp", p.key), ask, app), "idToken", "");
        if (t.isEmpty()) throw new Refused("o Google não confirmou a conta");
        return t;
    }

    private String at(String method, String key) throws IOException { return identity + "/v1/" + method + "?key=" + URLEncoder.encode(key, "UTF-8"); }

    private static Map<String, Object> call(String method, String url, Map<String, Object> body, Map<String, String> headers) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(5000); c.setReadTimeout(15_000); c.setInstanceFollowRedirects(false); c.setUseCaches(false);
            c.setRequestMethod(method); c.setRequestProperty("Accept", "application/json");
            for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
            if (body != null) {
                byte[] b = Json.write(body).getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/json; charset=utf-8"); c.setFixedLengthStreamingMode(b.length);
                c.getOutputStream().write(b);
            }
            int s = c.getResponseCode();
            String text = read(s < 400 ? c.getInputStream() : c.getErrorStream());
            if (s == 429) throw new Refused("muitas tentativas de entrada; espere alguns minutos");
            if (s >= 300) throw new Refused("a entrada com Google foi recusada (" + s + ")");   // never the body: it may repeat the token
            try { return Json.object(text); } catch (RuntimeException e) { throw new Refused("resposta inesperada na entrada com Google"); }
        } finally { c.disconnect(); }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > LIMIT) throw new Refused("resposta grande demais"); }
        return new String(o.toByteArray(), StandardCharsets.UTF_8);
    }
}
