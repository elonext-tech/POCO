package tech.elonext.ai.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import tech.elonext.ai.knowledge.OnlineSource;
import tech.elonext.ai.util.Json;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Optional online lookup in the Portuguese Wikipedia (etapa 53): free, public, CC BY-SA. Two small requests per page
 * (search, then the page summary), 8 s timeouts, at most 512 KB per response, generic user agent, no cookies and no
 * personal data: only the question's content words are sent. Used only when the owner turned it on.
 * Not exercised against the live service from the build machine (the host is not reachable there).
 */
final class WikipediaOnline implements OnlineSource {
    private static final String BASE = "https://pt.wikipedia.org";
    private static final int MAX_BYTES = 512 * 1024, TIMEOUT_MS = 8000;
    private final Context context;

    WikipediaOnline(Context context) { this.context = context.getApplicationContext(); }

    @Override public String name() { return "Wikipédia (online)"; }

    @Override public List<Page> search(String terms, int k) throws IOException {
        if (!online()) throw new IOException("sem conexão com a internet");
        String q = URLEncoder.encode(terms, "UTF-8");
        Map<String, Object> found = Json.object(get(BASE + "/w/rest.php/v1/search/page?q=" + q + "&limit=" + Math.max(1, Math.min(k, 5))));
        List<Page> out = new ArrayList<>();
        for (Object o : Json.list(found, "pages")) {
            if (!(o instanceof Map)) continue;
            @SuppressWarnings("unchecked") Map<String, Object> p = (Map<String, Object>) o;
            String key = Json.str(p, "key", null);
            if (key == null) continue;
            Map<String, Object> s = Json.object(get(BASE + "/api/rest_v1/page/summary/" + URLEncoder.encode(key, "UTF-8").replace("+", "%20")));
            String extract = Json.str(s, "extract", null), title = Json.str(s, "title", key);
            if (extract == null || extract.isEmpty() || "disambiguation".equals(Json.str(s, "type", ""))) continue;
            String ts = Json.str(s, "timestamp", null);
            String url = Json.str(Json.map(Json.map(s, "content_urls"), "mobile"), "page", BASE + "/wiki/" + key);
            out.add(new Page(title, extract, url, ts == null || ts.length() < 10 ? null : ts.substring(0, 10), "CC BY-SA 4.0"));
        }
        return out;
    }

    /** Weather and headlines: these public hosts and no other, with the same limits. */
    static tech.elonext.ai.knowledge.DayNews.Web pages(Context context) {
        WikipediaOnline w = new WikipediaOnline(context);
        return url -> {
            if (!url.matches("https://(?:agenciabrasil\\.ebc\\.com\\.br|news\\.un\\.org|api\\.met\\.no|pt\\.wikipedia\\.org)/.*")) throw new IOException("fonte não autorizada");
            if (!w.online()) throw new IOException("sem conexão com a internet");
            return get(url);
        };
    }

    private boolean online() {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities c = n == null ? null : cm.getNetworkCapabilities(n);
        return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) java.net.URI.create(url).toURL().openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "ELONEXT/" + BuildConfig.VERSION_NAME + " tech.elonext.ai");
        c.setRequestProperty("Accept", "application/json, application/rss+xml, text/xml");
        try {
            int code = c.getResponseCode();
            if (code == 429) throw new IOException("a fonte pediu para esperar (limite de uso)");
            if (code != 200) throw new IOException("a fonte respondeu " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    b.write(buf, 0, n);
                    if (b.size() > MAX_BYTES) throw new IOException("resposta grande demais");
                }
                return new String(b.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally { c.disconnect(); }
    }
}
