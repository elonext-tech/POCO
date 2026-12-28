package tech.elonext.ai.home;

import tech.elonext.ai.memory.Snapshots;
import tech.elonext.ai.util.Json;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * The house as the owner set it up: addresses, access keys and the devices with their permission, in one file sealed by
 * the vault the app already uses (on the phone, a key of the Android Keystore). Off until the owner turns it on.
 */
public final class HomeStore {
    private final File file;
    private final Snapshots.Sealer sealer;
    private boolean loaded, enabled;
    private String haAddress = "", haToken = "", mqttAddress = "", mqttUser = "", mqttPassword = "";
    private List<HomeDevice> devices = new ArrayList<>();

    public HomeStore(File file, Snapshots.Sealer sealer) { this.file = file; this.sealer = sealer; }

    private void load() {
        if (loaded) return;
        loaded = true;
        if (!file.isFile()) return;
        byte[] plain = null;
        try {
            plain = sealer.open(Files.readAllBytes(file.toPath()));
            Map<String, Object> m = Json.object(new String(plain, StandardCharsets.UTF_8));
            List<HomeDevice> d = new ArrayList<>();
            for (Object o : Json.list(m, "devices")) if (o instanceof Map) { @SuppressWarnings("unchecked") Map<String, Object> x = (Map<String, Object>) o; d.add(HomeDevice.fromMap(x)); }
            haAddress = Json.str(m, "ha", ""); haToken = Json.str(m, "ha_key", ""); mqttAddress = Json.str(m, "mqtt", "");
            mqttUser = Json.str(m, "mqtt_user", ""); mqttPassword = Json.str(m, "mqtt_key", "");
            devices = d; enabled = Json.bool(m, "enabled", false);
        } catch (Exception e) { enabled = false; }   // the vault did not open: the house stays off, and the file stays for another try
        finally { if (plain != null) Arrays.fill(plain, (byte) 0); }
    }

    private void save() throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", enabled); m.put("ha", haAddress); m.put("ha_key", haToken); m.put("mqtt", mqttAddress); m.put("mqtt_user", mqttUser); m.put("mqtt_key", mqttPassword);
        List<Object> d = new ArrayList<>();
        for (HomeDevice x : devices) d.add(x.toMap());
        m.put("devices", d);
        byte[] plain = Json.write(m).getBytes(StandardCharsets.UTF_8), sealed;
        try { sealed = sealer.seal(plain); } catch (Exception e) { throw new IOException("o cofre do celular não abriu"); }
        finally { Arrays.fill(plain, (byte) 0); }
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(sealed); o.getFD().sync(); }
        if (!tmp.renameTo(file)) { tmp.delete(); throw new IOException("não consegui gravar"); }
    }

    public synchronized boolean enabled() { load(); return enabled; }
    public synchronized void setEnabled(boolean on) throws IOException { load(); enabled = on; save(); }
    /** Turned on and with at least one way into the house. */
    public synchronized boolean ready() { load(); return enabled && (!haAddress.isEmpty() || !mqttAddress.isEmpty()); }
    public synchronized String homeAssistant() { load(); return haAddress; }
    public synchronized String mqtt() { load(); return mqttAddress; }
    public synchronized String mqttUser() { load(); return mqttUser; }
    public synchronized List<HomeDevice> devices() { load(); return new ArrayList<>(devices); }

    /** A blank key keeps the stored one, unless the address changed: a key goes only to the place it was given for. */
    public synchronized void setHomeAssistant(String address, String token) throws HomeException, IOException {
        load();
        String at = address == null || address.trim().isEmpty() ? "" : HomeAddress.http(address).text(false), t = token == null ? "" : token.trim();
        if (!t.matches("[\\x21-\\x7e]{0,4096}")) throw new HomeException(HomeException.Why.KEY, "Essa chave tem caracteres que não valem. Copie de novo, sem espaços.");
        if (!at.isEmpty() && t.isEmpty() && (!at.equals(haAddress) || haToken.isEmpty())) throw new HomeException(HomeException.Why.KEY, "Falta a chave de acesso do Home Assistant.");
        if (!at.equals(haAddress)) drop(HomeDevice.HOME_ASSISTANT);
        haToken = at.isEmpty() ? "" : t.isEmpty() ? haToken : t;
        haAddress = at;
        save();
    }

    public synchronized void setMqtt(String address, String user, String password) throws HomeException, IOException {
        load();
        String at = address == null || address.trim().isEmpty() ? "" : HomeAddress.mqtt(address).text(true), u = user == null ? "" : user.trim();
        boolean same = at.equals(mqttAddress) && u.equals(mqttUser);
        if (!at.equals(mqttAddress)) drop(HomeDevice.MQTT);
        mqttPassword = at.isEmpty() ? "" : password != null && !password.isEmpty() ? password : same ? mqttPassword : "";
        mqttAddress = at; mqttUser = at.isEmpty() ? "" : u;
        save();
    }

    private void drop(String source) { devices.removeIf(d -> d.source.equals(source)); }

    /** What was found now replaces what was known from that source; the permissions already given stay, new devices come without. */
    synchronized int found(String source, List<HomeDevice> now) throws IOException {
        load();
        Map<String, HomeDevice> before = new HashMap<>();
        for (HomeDevice d : devices) before.put(d.key(), d);
        List<HomeDevice> next = new ArrayList<>();
        for (HomeDevice d : devices) if (!d.source.equals(source)) next.add(d);
        for (HomeDevice d : now) {
            HomeDevice b = before.get(d.key());
            // What became a lock or a gate since then asks for the permission again.
            next.add(d.allow(b != null && b.allowed && (b.kind == d.kind || !d.kind.sensitive())));
        }
        next.sort(Comparator.comparing((HomeDevice d) -> d.kind).thenComparing(d -> tech.elonext.ai.util.Text.fold(d.name)));
        devices = next;
        save();
        return now.size();
    }

    public synchronized void allow(String key, boolean on) throws IOException {
        load();
        for (int i = 0; i < devices.size(); i++) if (devices.get(i).key().equals(key)) devices.set(i, devices.get(i).allow(on));
        save();
    }

    /** Forgets the house: addresses, keys and devices. */
    public synchronized boolean erase() {
        boolean had = file.isFile();
        loaded = true; enabled = false;
        haAddress = haToken = mqttAddress = mqttUser = mqttPassword = "";
        devices = new ArrayList<>();
        new File(file.getParentFile(), file.getName() + ".tmp").delete();
        return had && file.delete();
    }

    synchronized Map<String, HomeLink> links(long settleMs) throws HomeException {
        load();
        Map<String, HomeLink> out = new LinkedHashMap<>();
        if (!haAddress.isEmpty()) out.put(HomeDevice.HOME_ASSISTANT, new HomeAssistant(HomeAddress.http(haAddress), haToken));
        if (!mqttAddress.isEmpty()) out.put(HomeDevice.MQTT, new MqttHome(HomeAddress.mqtt(mqttAddress), mqttUser, mqttPassword.toCharArray(), null, settleMs));
        return out;
    }
}
