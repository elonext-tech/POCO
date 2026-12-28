package tech.elonext.ai.central;

import tech.elonext.ai.knowledge.packs.KnowledgePackSpec;
import tech.elonext.ai.models.ModelSpec;
import tech.elonext.ai.util.*;
import java.util.*;

/**
 * What an update may say besides knowledge. Closed lists: names for installed apps, a few bounded numbers, new entries for
 * the two catalogs. Nothing here can create an action, a permission or a program.
 */
public final class Payloads {
    private Payloads() {}

    /** Numbers the central may adjust, each inside limits that keep the app working: name → {smallest, largest}. */
    private static final Map<String, long[]> SETTINGS = new LinkedHashMap<>();
    public static final String ASK_MS = "ask_timeout_ms", SYNC_HOURS = "sync_hours";
    static { SETTINGS.put(ASK_MS, new long[] {1000, 8000}); SETTINGS.put(SYNC_HOURS, new long[] {1, 168}); }

    public static void check(String type, String text) {
        switch (type) {
            case Manifest.VOCABULARY: vocabulary(text); break;
            case Manifest.SETTINGS: settings(text); break;
            case Manifest.MODELS: models(null, text); break;
            case Manifest.PACKS: packs(null, text); break;
            default: throw new IllegalArgumentException("tipo desconhecido: " + type);
        }
    }

    /** Other names people say for an app: {"apps": {"zapzap": "whatsapp"}} → folded name → folded label. */
    public static Map<String, String> vocabulary(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : Json.map(Json.object(text), "apps").entrySet()) {
            String said = Text.fold(e.getKey()).trim(), app = Text.fold(String.valueOf(e.getValue())).trim();
            if (!said.matches("[a-z0-9][a-z0-9 ]{1,29}") || !app.matches("[a-z0-9][a-z0-9 .+&-]{0,39}")) throw new IllegalArgumentException("nome inválido: " + e.getKey());
            out.put(said, app);
        }
        if (out.isEmpty() || out.size() > 500) throw new IllegalArgumentException("o vocabulário precisa ter de 1 a 500 nomes");
        return out;
    }

    public static Map<String, Long> settings(String text) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : Json.map(Json.object(text), "values").entrySet()) {
            long[] limits = SETTINGS.get(e.getKey());
            if (limits == null || !(e.getValue() instanceof Number)) throw new IllegalArgumentException("ajuste não permitido: " + e.getKey());
            long v = ((Number) e.getValue()).longValue();
            if (v < limits[0] || v > limits[1]) throw new IllegalArgumentException(e.getKey() + " fora do limite");
            out.put(e.getKey(), v);
        }
        if (out.isEmpty()) throw new IllegalArgumentException("nenhum ajuste");
        return out;
    }

    /** The app's list with what the central added or renewed; {@code base} null only checks. The central never removes an entry. */
    public static List<ModelSpec> models(String base, String extra) { return ModelSpec.parseManifest(join(base, extra, "models")); }
    public static List<KnowledgePackSpec> packs(String base, String extra) { return KnowledgePackSpec.parse(join(base, extra, "packs")); }

    @SuppressWarnings("unchecked")
    private static String join(String base, String extra, String key) {
        Map<String, Object> root = Json.object(base == null ? extra : base);
        Map<String, Object> all = new LinkedHashMap<>();
        for (String s : base == null ? new String[] {extra} : new String[] {base, extra})
            for (Object o : Json.list(Json.object(s), key)) all.put(Json.str((Map<String, Object>) o, "id", ""), o);
        if (all.isEmpty()) throw new IllegalArgumentException("catálogo vazio");
        root.put(key, new ArrayList<Object>(all.values()));
        return Json.write(root);
    }
}
