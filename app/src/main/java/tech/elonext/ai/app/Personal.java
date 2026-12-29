package tech.elonext.ai.app;

import android.content.SharedPreferences;
import tech.elonext.ai.context.Personality;
import tech.elonext.ai.util.Json;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The owner's choices that travel in the backup: names, way of answering, voice and wake word. Nothing here gives access
 * to anyone. Restoring fills only what was not chosen on this phone.
 */
final class Personal {
    private Personal() {}

    private static final String KEY = "personal", NAMES = "names";
    private static final String[] TEXTS = {VoiceStack.PROFILE, "voice_wake"}, SWITCHES = {"voice_speak", GhostScreen.PREF, MainActivity.CALM};

    static String pack(Core core, String backup) {
        Map<String, Object> root = Json.object(backup), mine = new LinkedHashMap<>();
        SharedPreferences p = core.prefs;
        for (String k : TEXTS) if (p.contains(k)) mine.put(k, p.getString(k, ""));
        for (String k : SWITCHES) if (p.contains(k)) mine.put(k, p.getBoolean(k, false));
        if (p.contains("voice_speed")) mine.put("voice_speed", (double) p.getFloat("voice_speed", 1f));
        mine.put(NAMES, core.ai.personality().toMap());
        root.put(KEY, mine);
        return Json.write(root);
    }

    /** True when something was filled in. A copy without this part, from an older version, changes nothing. */
    static boolean unpack(Core core, String backup) {
        Map<String, Object> root = Json.object(backup);
        if (!(root.get(KEY) instanceof Map)) return false;
        Map<String, Object> mine = Json.map(root, KEY);
        SharedPreferences p = core.prefs;
        SharedPreferences.Editor e = p.edit();
        boolean any = false;
        for (String k : TEXTS) if (!p.contains(k) && mine.get(k) instanceof String && ((String) mine.get(k)).length() <= 200) { e.putString(k, (String) mine.get(k)); any = true; }
        for (String k : SWITCHES) if (!p.contains(k) && mine.get(k) instanceof Boolean) { e.putBoolean(k, (Boolean) mine.get(k)); any = true; }
        if (!p.contains("voice_speed") && mine.get("voice_speed") instanceof Number) { e.putFloat("voice_speed", Math.max(0.6f, Math.min(1.6f, ((Number) mine.get("voice_speed")).floatValue()))); any = true; }
        e.apply();
        if (mine.get(NAMES) instanceof Map && core.ai.personality().toMap().equals(new Personality().toMap())) {
            Personality was = Personality.fromMap(Json.map(mine, NAMES));
            was.assistantName = tech.elonext.ai.util.Text.clip(was.assistantName, 40); was.ownerTreatment = tech.elonext.ai.util.Text.clip(was.ownerTreatment, 40);
            core.ai.setPersonality(was);
            any = true;
        }
        return any;
    }
}
