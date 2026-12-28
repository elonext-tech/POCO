package tech.elonext.ai.home;

import tech.elonext.ai.home.HomeDevice.Kind;
import tech.elonext.ai.util.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Devices straight on an MQTT broker. They are found by the retained descriptions that Zigbee2MQTT, Tasmota, ESPHome and
 * others publish (Home Assistant's MQTT discovery format), or written by the owner. The state is what the device
 * publishes on its state topic; one without such a topic can be ordered but never confirmed.
 */
final class MqttHome implements HomeLink {
    private final HomeAddress at; private final String user, prefix; private final char[] password;
    private final long settleMs;

    MqttHome(HomeAddress at, String user, char[] password, String prefix, long settleMs) {
        this.at = at; this.user = user == null || user.isEmpty() ? null : user; this.password = password;
        this.prefix = prefix == null || prefix.isEmpty() ? "homeassistant" : prefix; this.settleMs = settleMs;
    }

    private MqttClient connect(java.util.function.BiConsumer<String, byte[]> l) throws HomeException {
        try { return new MqttClient(at, "elonext-" + UUID.randomUUID().toString().substring(0, 8), user, password, 30, HomeHttp.CONNECT_MS, l); }
        catch (MqttClient.Refused e) { throw e.code == 4 || e.code == 5 ? new HomeException(HomeException.Why.KEY, "A central da casa recusou o usuário ou a senha. Confira na tela Casa inteligente.") : HomeException.offline(); }
        catch (IOException e) { throw HomeException.offline(); }
    }

    private static HomeException failed(IOException e) {
        return e instanceof MqttClient.Refused ? new HomeException(HomeException.Why.REFUSED, "A central da casa não deixou eu ler esse aparelho.") : HomeException.offline();
    }

    void check() throws HomeException {
        try (MqttClient c = connect(null)) { if (!c.ping()) throw HomeException.offline(); }
        catch (IOException e) { throw failed(e); }
    }

    @Override public List<HomeDevice> discover() throws HomeException {
        Map<String, String> found = new ConcurrentHashMap<>();
        long[] last = {System.nanoTime()};
        try (MqttClient c = connect((t, b) -> { found.put(t, new String(b, StandardCharsets.UTF_8)); synchronized (last) { last[0] = System.nanoTime(); } })) {
            c.subscribe(prefix + "/+/+/config", prefix + "/+/+/+/config");
            synchronized (last) { last[0] = System.nanoTime(); }   // the quiet time counts from the subscription, not from a slow connection
            long end = System.nanoTime() + 5_000_000_000L;
            while (System.nanoTime() < end) {   // retained descriptions come in a burst: done when it goes quiet
                synchronized (last) { if (System.nanoTime() - last[0] > settleMs * 1_000_000L) break; }
                Thread.sleep(20);
            }
        } catch (IOException e) { throw failed(e); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw HomeException.offline(); }
        List<HomeDevice> out = new ArrayList<>();
        for (Map.Entry<String, String> e : new TreeMap<>(found).entrySet()) {
            HomeDevice d = described(e.getKey().substring(prefix.length() + 1).split("/")[0], e.getValue());
            if (d != null) out.add(d);
        }
        return out;
    }

    private static String get(Map<String, Object> m, String name, String shorter) {
        Object o = m.containsKey(name) ? m.get(name) : m.get(shorter);
        return o instanceof String || o instanceof Number || o instanceof Boolean ? String.valueOf(o) : null;
    }

    /** One discovery message → a device, or null when it is of a kind not handled. */
    static HomeDevice described(String component, String json) {
        Map<String, Object> m;
        try { m = Json.object(json); } catch (IllegalArgumentException e) { return null; }
        String c = get(m, "device_class", "dev_cla");
        Kind k = component.equals("light") ? Kind.LIGHT : component.equals("switch") ? "outlet".equals(c) ? Kind.PLUG : Kind.SWITCH : component.equals("fan") ? Kind.FAN
            : component.equals("scene") ? Kind.SCENE : component.equals("lock") ? Kind.LOCK
            : component.equals("cover") ? "garage".equals(c) ? Kind.GARAGE : "gate".equals(c) || "door".equals(c) ? Kind.GATE : null : null;
        String base = get(m, "~", "~"), command = topic(get(m, "command_topic", "cmd_t"), base), state = topic(get(m, "state_topic", "stat_t"), base);
        if (k == null || command == null || command.isEmpty() || command.matches(".*[+#].*")) return null;
        Map<String, Object> dev = Json.map(m, m.containsKey("device") ? "device" : "dev");
        String own = get(m, "name", "name"), box = get(dev, "name", "name"), area = get(dev, "suggested_area", "sa");
        String name = own == null || own.equals("null") ? box : box == null || own.toLowerCase(Locale.ROOT).startsWith(box.toLowerCase(Locale.ROOT)) ? own : box + " " + own;
        if (name == null) return null;
        Map<String, String> q = new LinkedHashMap<>();
        q.put("style", k == Kind.LOCK ? "lock" : k == Kind.GATE || k == Kind.GARAGE ? "cover" : "switch");
        if (state != null && !state.matches(".*[+#].*")) q.put("state", state);
        boolean lock = k == Kind.LOCK, cover = k == Kind.GATE || k == Kind.GARAGE;
        String on = get(m, lock ? "payload_unlock" : cover ? "payload_open" : "payload_on", lock ? "pl_unlk" : cover ? "pl_open" : "pl_on");
        String off = get(m, lock ? "payload_lock" : cover ? "payload_close" : "payload_off", lock ? "pl_lock" : cover ? "pl_cls" : "pl_off");
        q.put("on", on != null ? on : lock ? "UNLOCK" : cover ? "OPEN" : "ON");
        if (k != Kind.SCENE) q.put("off", off != null ? off : lock ? "LOCK" : cover ? "CLOSE" : "OFF");
        String son = get(m, lock ? "state_unlocked" : cover ? "state_open" : "state_on", lock ? "stat_unlocked" : cover ? "stat_open" : "stat_on");
        String soff = get(m, lock ? "state_locked" : cover ? "state_closed" : "state_off", lock ? "stat_locked" : cover ? "stat_clsd" : "stat_off");
        q.put("state_on", son != null ? son : lock ? "UNLOCKED" : cover ? "open" : q.get("on"));
        q.put("state_off", soff != null ? soff : lock ? "LOCKED" : cover ? "closed" : String.valueOf(q.get("off")));
        if ("json".equals(get(m, "schema", "schema"))) { q.put("on", "{\"state\":\"ON\"}"); q.put("off", "{\"state\":\"OFF\"}"); q.put("state_on", "ON"); q.put("state_off", "OFF"); q.put("field", "state"); }
        String tpl = get(m, "value_template", "val_tpl");
        if (tpl == null) tpl = get(m, "state_value_template", "stat_val_tpl");
        if (tpl != null) {
            java.util.regex.Matcher f = java.util.regex.Pattern.compile("^\\{\\{ *value_json(?:\\.([A-Za-z0-9_]+)|\\[ *['\"]([^'\"]+)['\"] *\\]) *\\}\\}$").matcher(tpl.trim());
            if (f.matches()) q.put("field", f.group(1) != null ? f.group(1) : f.group(2));
            else if (!tpl.trim().matches("\\{\\{ *value *\\}\\}")) q.remove("state");   // a template this app cannot read: no state is better than a wrong one
        }
        return new HomeDevice(HomeDevice.MQTT, command, name, area, HomeDevice.bySafety(k, name, ""), false, q);
    }

    private static String topic(String t, String base) { return t == null || base == null ? t : t.startsWith("~") ? base + t.substring(1) : t.endsWith("~") ? t.substring(0, t.length() - 1) + base : t; }

    /** What the device published, in the words every link uses; null when it is not one of its two states. */
    static String canonical(HomeDevice d, String payload) {
        String v = payload == null ? "" : payload.trim(), field = d.mqtt.get("field");
        if (field != null) {
            try { Object o = Json.object(v).get(field); v = o == null ? "" : String.valueOf(o); } catch (IllegalArgumentException e) { return null; }
        }
        boolean on = v.equalsIgnoreCase(d.mqtt.get("state_on")), off = v.equalsIgnoreCase(d.mqtt.get("state_off"));
        if (on == off) return v.matches("(?i)opening|closing|locking|unlocking") ? v.toLowerCase(Locale.ROOT) : null;
        boolean lock = "lock".equals(d.mqtt.get("style")), cover = "cover".equals(d.mqtt.get("style"));
        return lock ? on ? "unlocked" : "locked" : cover ? on ? "open" : "closed" : on ? "on" : "off";
    }

    @Override public Session open(List<HomeDevice> devices) throws HomeException {
        Map<String, String> last = new ConcurrentHashMap<>();
        Set<String> topics = new LinkedHashSet<>();
        for (HomeDevice d : devices) if (d.mqtt.get("state") != null) topics.add(d.mqtt.get("state"));
        MqttClient c = connect((t, b) -> { last.put(t, new String(b, StandardCharsets.UTF_8)); synchronized (last) { last.notifyAll(); } });
        try { c.subscribe(topics.toArray(new String[0])); }
        catch (IOException e) { c.close(); throw failed(e); }
        return new Session() {
            private boolean waited;

            @Override public Map<String, State> read() throws HomeException {
                if (!c.connected()) throw HomeException.offline();
                long end = System.nanoTime() + (waited ? 0 : settleMs * 1_000_000L);
                waited = true;
                synchronized (last) {
                    try { for (long left; last.size() < topics.size() && (left = (end - System.nanoTime()) / 1_000_000L) > 0; ) last.wait(left); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                Map<String, State> out = new HashMap<>();
                for (HomeDevice d : devices) {
                    String t = d.mqtt.get("state"), s = t == null || !last.containsKey(t) ? null : canonical(d, last.get(t));
                    if (s != null) out.put(d.key(), new State(s, false));
                    else if (t == null) out.put(d.key(), new State("unknown", true));
                }
                return out;
            }

            @Override public void send(String op, String value) throws HomeException {
                boolean off = op.equals("off") || op.equals("close") || op.equals("lock") || op.equals("disarm");
                for (HomeDevice d : devices) {
                    String p = op.equals("set") ? null : d.mqtt.get(off ? "off" : "on");
                    if (p == null) throw new HomeException(HomeException.Why.REFUSED, "Esse aparelho não aceita esse comando.");
                    try { c.publish(d.id, p.getBytes(StandardCharsets.UTF_8), 1, false); }
                    catch (IOException e) { throw failed(e); }
                }
            }

            @Override public void close() { c.close(); }
        };
    }
}
