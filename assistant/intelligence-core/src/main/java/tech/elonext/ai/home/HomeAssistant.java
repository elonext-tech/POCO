package tech.elonext.ai.home;

import tech.elonext.ai.home.HomeDevice.Kind;
import tech.elonext.ai.util.Json;
import java.io.IOException;
import java.util.*;

/** Home Assistant's official REST API: /api/states to read, /api/services to act, with the owner's long-lived token. */
final class HomeAssistant implements HomeLink {
    private final HomeHttp http;

    HomeAssistant(HomeAddress at, String token) { http = new HomeHttp(at, token); }

    private String call(String path, String json) throws HomeException {
        HomeHttp.Reply r;
        try { r = http.request(path, json); } catch (IOException e) { throw HomeException.offline(); }
        if (r.status == 401 || r.status == 403) throw HomeException.key();
        if (r.status == 404) return null;
        if (r.status >= 500) throw new HomeException(HomeException.Why.REFUSED, "A central da casa teve um erro ao fazer isso. Confira nela se o aparelho está funcionando.");
        if (r.status != 200 && r.status != 201) throw new HomeException(HomeException.Why.REFUSED, "A central da casa não aceitou o pedido.");
        return r.body;
    }

    private Object read(String path) throws HomeException {
        String b = call(path, null);
        try { return b == null ? null : Json.parse(b); }
        catch (IllegalArgumentException e) { throw new HomeException(HomeException.Why.REFUSED, "Esse endereço respondeu, mas não parece ser o Home Assistant."); }
    }

    /** Throws when the address or the key is wrong. */
    void check() throws HomeException {
        Object o = read("/api/");
        if (!(o instanceof Map) || !((Map<?, ?>) o).containsKey("message")) throw new HomeException(HomeException.Why.REFUSED, "Esse endereço respondeu, mas não parece ser o Home Assistant.");
    }

    private static Kind kind(String entity, Map<String, Object> attr) {
        String domain = entity.substring(0, entity.indexOf('.')), c = Json.str(attr, "device_class", "");
        switch (domain) {
            case "light": return Kind.LIGHT;
            case "switch": return c.equals("outlet") ? Kind.PLUG : Kind.SWITCH;
            case "fan": return Kind.FAN;
            case "climate": return Kind.CLIMATE;
            case "scene": return Kind.SCENE;
            case "lock": return Kind.LOCK;
            case "alarm_control_panel": return Kind.ALARM;
            case "cover": return c.equals("garage") ? Kind.GARAGE : c.equals("gate") || c.equals("door") ? Kind.GATE : null;   // blinds and curtains are not handled yet
            default: return null;
        }
    }

    @Override public List<HomeDevice> discover() throws HomeException {
        check();
        Object all = read("/api/states");
        Map<String, String> areas = areas();
        List<HomeDevice> out = new ArrayList<>();
        if (all instanceof List) for (Object o : (List<?>) all) {
            if (!(o instanceof Map)) continue;
            @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) o;
            String id = Json.str(m, "entity_id", "");
            if (!id.matches("[a-z0-9_]+\\.[a-z0-9_]+")) continue;
            Map<String, Object> attr = Json.map(m, "attributes");
            Kind k = kind(id, attr);
            if (k == null) continue;
            String name = Json.str(attr, "friendly_name", id.substring(id.indexOf('.') + 1).replace('_', ' '));
            out.add(new HomeDevice(HomeDevice.HOME_ASSISTANT, id, name, areas.get(id), HomeDevice.bySafety(k, name, id), false, null));
        }
        return out;
    }

    /** Rooms are not in the state list; the template endpoint gives them. Optional: without it the names still say the room. */
    private Map<String, String> areas() {
        Map<String, String> out = new HashMap<>();
        try {
            String b = call("/api/template", Json.write(Collections.singletonMap("template",
                "{% for s in states if s.domain in ['light','switch','fan','climate','lock','cover','alarm_control_panel'] %}{{ s.entity_id }}={{ area_name(s.entity_id) or '' }}\n{% endfor %}")));
            if (b != null) for (String l : b.split("\n")) { int e = l.indexOf('='); if (e > 0 && e < l.length() - 1) out.put(l.substring(0, e).trim(), l.substring(e + 1).trim()); }
        } catch (HomeException ignored) { /* names only */ }
        return out;
    }

    @Override public Session open(List<HomeDevice> devices) {
        return new Session() {
            @Override public Map<String, State> read() throws HomeException {
                Map<String, State> out = new HashMap<>();
                if (devices.size() <= 4) { for (HomeDevice d : devices) put(out, d, HomeAssistant.this.read("/api/states/" + d.id)); return out; }
                Object all = HomeAssistant.this.read("/api/states");
                Map<String, Object> byId = new HashMap<>();
                if (all instanceof List) for (Object o : (List<?>) all) if (o instanceof Map) byId.put(String.valueOf(((Map<?, ?>) o).get("entity_id")), o);
                for (HomeDevice d : devices) put(out, d, byId.get(d.id));
                return out;
            }

            @Override public void send(String op, String value) throws HomeException {
                Map<String, List<String>> calls = new LinkedHashMap<>();   // one call per service, with every device in it
                for (HomeDevice d : devices) calls.computeIfAbsent(service(d, op), k -> new ArrayList<>()).add(d.id);
                for (Map.Entry<String, List<String>> e : calls.entrySet()) {
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("entity_id", new ArrayList<Object>(e.getValue()));
                    if (value != null) body.put("temperature", Integer.valueOf(value));
                    if (call("/api/services/" + e.getKey(), Json.write(body)) == null) throw new HomeException(HomeException.Why.REFUSED, "A central da casa não conhece esse comando para o aparelho.");
                }
            }

            @Override public void close() { }
        };
    }

    private static String service(HomeDevice d, String op) {
        String domain = d.id.substring(0, d.id.indexOf('.'));
        switch (domain) {
            case "lock": return "lock/" + (op.equals("off") || op.equals("unlock") || op.equals("open") ? "unlock" : "lock");
            case "cover": return "cover/" + (op.equals("on") || op.equals("open") || op.equals("unlock") ? "open_cover" : "close_cover");
            case "alarm_control_panel": return "alarm_control_panel/" + (op.equals("off") || op.equals("disarm") ? "alarm_disarm" : "alarm_arm_away");
            case "climate": if (op.equals("set")) return "climate/set_temperature"; break;
            default: break;
        }
        // A gate or a lock wired to a switch: opening it is turning it on.
        return domain + "/turn_" + (op.equals("off") || op.equals("close") || op.equals("lock") || op.equals("disarm") ? "off" : "on");
    }

    private static void put(Map<String, State> out, HomeDevice d, Object o) {
        if (!(o instanceof Map)) return;
        @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) o;
        String s = Json.str(m, "state", "");
        Map<String, Object> attr = Json.map(m, "attributes");
        if (s.isEmpty()) return;
        String domain = d.id.substring(0, d.id.indexOf('.'));
        if (domain.equals("climate") && !s.equals("off") && !s.startsWith("un")) {
            Object t = attr.get("temperature");
            s = "on" + (t instanceof Number ? ":" + Math.round(((Number) t).doubleValue()) : "");
        } else if (domain.equals("alarm_control_panel") && s.startsWith("arm")) s = s.equals("arming") ? "arming" : "armed";
        else if (d.kind != Kind.SCENE && s.equals("unknown")) s = "unavailable";
        out.put(d.key(), new State(s, Json.bool(attr, "assumed_state", false)));
    }
}
