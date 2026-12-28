package tech.elonext.ai.home;

import tech.elonext.ai.util.Json;
import tech.elonext.ai.util.Text;
import java.util.*;

/** One thing in the house. It obeys only after the owner allows it, one by one. */
public final class HomeDevice {
    public enum Kind {
        LIGHT("luz"), PLUG("tomada"), SWITCH("interruptor"), FAN("ventilador"), CLIMATE("ar-condicionado"), SCENE("cena"),
        LOCK("fechadura"), GATE("portão"), GARAGE("garagem"), ALARM("alarme");
        public final String label;
        Kind(String l) { label = l; }
        /** Opens the house or leaves it unprotected: asks for a confirmation every time and never runs in a routine. */
        public boolean sensitive() { return this == LOCK || this == GATE || this == GARAGE || this == ALARM; }
    }

    public static final String HOME_ASSISTANT = "ha", MQTT = "mqtt";

    /** {@code id} is the entity id of Home Assistant or, in MQTT, the command topic. */
    public final String source, id, name, area; public final Kind kind; public final boolean allowed;
    /** MQTT only: state topic, the payloads and the field of a JSON state; absent ones are left out. */
    public final Map<String, String> mqtt;

    public HomeDevice(String source, String id, String name, String area, Kind kind, boolean allowed, Map<String, String> mqtt) {
        this.source = source; this.id = id; this.name = name; this.area = area == null ? "" : area; this.kind = kind; this.allowed = allowed;
        this.mqtt = mqtt == null ? Collections.<String, String>emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(mqtt));
    }

    public HomeDevice allow(boolean on) { return new HomeDevice(source, id, name, area, kind, on, mqtt); }
    public String key() { return source + ":" + id; }

    /** The kind, corrected by the name: a gate wired to an ordinary switch is still a gate. */
    static Kind bySafety(Kind k, String name, String id) {
        String t = " " + Text.fold(name + " " + id).replaceAll("[^a-z0-9]+", " ") + " ";
        if (k == Kind.SCENE || k.sensitive()) return k;
        if (t.matches(".* (?:garagem|garage) .*")) return k == Kind.LIGHT ? k : Kind.GARAGE;   // "luz da garagem" is a light
        if (t.matches(".* (?:portao|portoes|gate|cancela) .*")) return k == Kind.LIGHT ? k : Kind.GATE;
        if (t.matches(".* (?:fechadura|tranca|trava|lock|porta|door|eletroima) .*")) return k == Kind.LIGHT ? k : Kind.LOCK;
        if (t.matches(".* (?:alarme|alarm|sirene) .*")) return k == Kind.LIGHT ? k : Kind.ALARM;
        return k;
    }

    private static final Set<String> SMALL = new HashSet<>(Arrays.asList("a", "o", "as", "os", "da", "do", "de", "das", "dos", "na", "no", "em", "the"));

    static Set<String> words(String s) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : Text.fold(s == null ? "" : s).split("[^a-z0-9]+")) if (!w.isEmpty() && !SMALL.contains(w)) out.add(w);
        return out;
    }

    Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", source); m.put("id", id); m.put("name", name); m.put("area", area); m.put("kind", kind.name()); m.put("allowed", allowed);
        if (!mqtt.isEmpty()) m.put("mqtt", new LinkedHashMap<String, Object>(mqtt));
        return m;
    }

    static HomeDevice fromMap(Map<String, Object> m) {
        Map<String, String> q = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : Json.map(m, "mqtt").entrySet()) q.put(e.getKey(), String.valueOf(e.getValue()));
        return new HomeDevice(Json.str(m, "source", ""), Json.str(m, "id", ""), Json.str(m, "name", ""), Json.str(m, "area", ""), Kind.valueOf(Json.str(m, "kind", "")), Json.bool(m, "allowed", false), q);
    }
}
