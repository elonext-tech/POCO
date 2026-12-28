package tech.elonext.ai.home;

import com.sun.net.httpserver.*;
import tech.elonext.ai.util.Json;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Home Assistant's REST endpoints on loopback, with the states kept here. */
final class FakeHomeAssistant implements AutoCloseable {
    static final String TOKEN = "chave.boa-1";
    final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
    final Map<String, Map<String, Object>> states = Collections.synchronizedMap(new LinkedHashMap<>());
    final Map<String, String> areas = new HashMap<>();
    /** Accepts the order and changes nothing. */
    final Set<String> stuck = ConcurrentHashMap.newKeySet();
    final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    volatile long delayMs;
    private final ScheduledExecutorService later = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });

    FakeHomeAssistant() throws IOException {
        server.createContext("/", this::serve);
        server.start();
    }

    String address() { return "127.0.0.1:" + server.getAddress().getPort(); }

    void add(String id, String name, String area, String state, Object... attr) {
        Map<String, Object> a = new LinkedHashMap<>(), s = new LinkedHashMap<>();
        a.put("friendly_name", name);
        for (int i = 0; i < attr.length; i += 2) a.put((String) attr[i], attr[i + 1]);
        s.put("entity_id", id); s.put("state", state); s.put("attributes", a); s.put("last_changed", "2026-12-22T10:00:00+00:00");
        states.put(id, s);
        if (area != null) areas.put(id, area);
    }

    String state(String id) { return (String) states.get(id).get("state"); }

    private void serve(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath(), body;
        try (InputStream in = x.getRequestBody()) { body = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        int status = 200;
        Object out = null;
        if (!("Bearer " + TOKEN).equals(x.getRequestHeaders().getFirst("Authorization"))) { status = 401; out = "401: Unauthorized"; }
        else if (path.equals("/api/")) out = Collections.singletonMap("message", "API running.");
        else if (path.equals("/api/states")) out = new ArrayList<>(states.values());
        else if (path.startsWith("/api/states/")) { out = states.get(path.substring(12)); if (out == null) { status = 404; out = Collections.singletonMap("message", "Entity not found."); } }
        else if (path.equals("/api/template")) { StringBuilder b = new StringBuilder(); for (String id : states.keySet()) b.append(id).append('=').append(areas.getOrDefault(id, "")).append('\n'); out = b.toString(); }
        else if (path.startsWith("/api/services/")) {
            String svc = path.substring(14);
            Map<String, Object> m = Json.object(body);
            for (Object id : Json.list(m, "entity_id")) {
                calls.add(svc + " " + id + (m.containsKey("temperature") ? " " + m.get("temperature") : ""));
                if (stuck.contains(id)) continue;
                Runnable change = () -> {
                    String s = svc.endsWith("turn_on") ? "on" : svc.endsWith("turn_off") ? "off" : svc.endsWith("unlock") ? "unlocked" : svc.endsWith("/lock") ? "locked"
                        : svc.endsWith("open_cover") ? "opening" : svc.endsWith("close_cover") ? "closed" : svc.endsWith("alarm_disarm") ? "disarmed" : svc.endsWith("arm_away") ? "armed_away" : null;
                    if (svc.startsWith("scene/")) s = "2026-12-22T11:00:00+00:00";
                    if (svc.equals("climate/set_temperature")) Json.map(states.get(id), "attributes").put("temperature", m.get("temperature"));
                    if (s != null) states.get(id).put("state", s);
                };
                if (delayMs > 0) later.schedule(change, delayMs, TimeUnit.MILLISECONDS); else change.run();
            }
            out = new ArrayList<>();
        } else status = 404;
        byte[] b = (out instanceof String ? (String) out : out == null ? "" : Json.write(out)).getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(status, path.equals("/api/states") ? 0 : b.length == 0 ? -1 : b.length);   // 0 → chunked, as a real server may answer
        try (OutputStream o = x.getResponseBody()) { o.write(b); }
    }

    @Override public void close() { server.stop(0); later.shutdownNow(); }
}
