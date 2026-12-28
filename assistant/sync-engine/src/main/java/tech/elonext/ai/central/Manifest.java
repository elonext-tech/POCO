package tech.elonext.ai.central;

import tech.elonext.ai.central.security.*;
import tech.elonext.ai.util.Json;
import java.security.*;
import java.util.*;

/** What the central offers now: a signed list of small files, each with its size and SHA-256. */
public final class Manifest {
    public static final String KIND = "manifest";
    /** Knowledge in text; declarative plugin; names for apps; bounded settings; entries for the model and pack catalogs. */
    public static final String PACK = "pack", PLUGIN = "plugin", VOCABULARY = "vocabulary", SETTINGS = "settings", MODELS = "models", PACKS = "packs";
    /** Nothing larger goes to the phone by itself. */
    public static final long MAX_ITEM = 64L << 20;

    public static final class Item {
        public final String id, type, version, title, source, license, date, sha256, minApp;
        public final long bytes;

        public Item(Map<String, Object> m) {
            id = Json.str(m, "id", ""); type = Json.str(m, "type", ""); version = Json.str(m, "version", ""); title = Json.str(m, "title", id);
            source = Json.str(m, "source", ""); license = Json.str(m, "license", ""); date = Json.str(m, "date", "");
            sha256 = Json.str(m, "sha256", ""); minApp = Json.str(m, "minApp", "0.0.0"); bytes = Json.num(m, "bytes", -1);
            if (!id.matches("[a-z0-9][a-z0-9-]{1,63}")) throw new IllegalArgumentException("item com nome inválido");
            if (!version.matches("\\d{1,8}(\\.\\d{1,8}){0,3}")) throw new IllegalArgumentException(id + ": versão inválida");
            if (!sha256.matches("[0-9a-f]{64}") || bytes < 1) throw new IllegalArgumentException(id + ": sem tamanho ou soma de verificação");
            if (PACK.equals(type) && (source.isEmpty() || license.isEmpty())) throw new IllegalArgumentException(id + ": conhecimento sem fonte ou sem licença");
        }

        public Map<String, Object> map() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("type", type); m.put("version", version); m.put("title", title); m.put("source", source); m.put("license", license);
            m.put("date", date); m.put("bytes", bytes); m.put("sha256", sha256); m.put("minApp", minApp);
            return m;
        }

        /** The permission of the licence this item needs. */
        public String permission() { return PACK.equals(type) ? Licence.KNOWLEDGE : PLUGIN.equals(type) || VOCABULARY.equals(type) ? Licence.COMMANDS : Licence.SETTINGS; }
    }

    public final long seq, created;
    public final List<Item> items;

    public Manifest(long seq, long created, List<Item> items) { this.seq = seq; this.created = created; this.items = Collections.unmodifiableList(new ArrayList<>(items)); }

    public String sign(PrivateKey central) throws GeneralSecurityException {
        Map<String, Object> m = new LinkedHashMap<>();
        List<Object> l = new ArrayList<>();
        for (Item i : items) l.add(i.map());
        m.put("seq", seq); m.put("created", created); m.put("items", l);
        return Signed.seal(KIND, Json.write(m), central);
    }

    @SuppressWarnings("unchecked")
    public static Manifest open(String document, PublicKey central) throws GeneralSecurityException {
        Map<String, Object> m = Signed.open(KIND, document, central);
        List<Item> l = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        try {
            for (Object o : Json.list(m, "items")) { Item i = new Item((Map<String, Object>) o); if (!ids.add(i.id)) throw new IllegalArgumentException(i.id + " repetido"); l.add(i); }
        } catch (ClassCastException | IllegalArgumentException e) { throw new GeneralSecurityException("lista da central com erro: " + e.getMessage()); }
        return new Manifest(Json.num(m, "seq", 0), Json.num(m, "created", 0), l);
    }

    /** Numeric, part by part: 1.10 is newer than 1.9. */
    public static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int c = Long.compare(i < x.length ? Long.parseLong(x[i]) : 0, i < y.length ? Long.parseLong(y[i]) : 0);
            if (c != 0) return c;
        }
        return 0;
    }
}
