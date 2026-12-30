package tech.elonext.ai.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import tech.elonext.ai.onnx.OnnxSession;
import tech.elonext.ai.voice.LightWakeSpotter;
import tech.elonext.ai.voice.WakeExamples;
import tech.elonext.ai.voice.WakeSpotter;
import tech.elonext.ai.voice.WakeWord;

/**
 * Opens the light detector of names that comes in the app (3 to 4 MB, only the processor, no network). The recordings of
 * a name the owner chose are kept only as a short list of numbers, in the app's own settings.
 */
final class LightNames {
    /** The digit changes when names.bin is trained again: numbers of one do not serve the other. */
    static final String NUMBERS = "voice_wake_numbers1:";

    /** Turns three recordings of a name into its numbers. The unit tests, without the native runtime, put their own. */
    interface Learner { WakeExamples learn(Core core, String name, List<float[]> takes) throws IOException; }
    static volatile Learner learner = LightNames::learn;
    private static volatile List<String> ready;

    private LightNames() {}

    static boolean recorded(Core core, String name) { return core.prefs.contains(key(name)); }

    static boolean isReady(Core core, String name) {
        List<String> l = ready;
        if (l == null) try { ready = l = LightWakeSpotter.readyNames(core.context.getAssets().open("wake/names.bin")); } catch (IOException e) { return false; }
        return LightWakeSpotter.isReady(l, name);
    }

    /** A name this short gives the detector little to go on: the owner's own recording adds to it. */
    static boolean small(String name) { return tech.elonext.ai.util.Text.fold(name).replaceAll("[^a-z0-9]", "").length() <= 3; }

    /** The recording of a name lives as long as the name. */
    static void prune(Core core) {
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (String n : WakeWord.names(core.prefs.getString("voice_wake", null))) keep.add(key(n));
        android.content.SharedPreferences.Editor e = null;
        for (String k : core.prefs.getAll().keySet()) if (k.startsWith(NUMBERS) && !keep.contains(k)) e = (e == null ? core.prefs.edit() : e).remove(k);
        if (e != null) e.apply();
    }

    private static WakeExamples learn(Core core, String name, List<float[]> takes) throws IOException {
        OnnxSession model = OnnxSession.open(file(core), 1, true);
        try (LightWakeSpotter s = new LightWakeSpotter(model, core.context.getAssets().open("wake/names.bin"), java.util.Collections.singletonList("Elonext"), new ArrayList<>())) {
            return s.learn(name, takes);
        }
    }

    /** Null when none of the owner's names can be heard this way; the recognizer then looks for them, as before. */
    static WakeSpotter open(Core core) {
        List<String> wanted = WakeWord.names(core.prefs.getString("voice_wake", null));
        List<WakeExamples> own = new ArrayList<>();
        for (String n : wanted) {
            WakeExamples e = read(core, n);
            if (e != null) own.add(e);
        }
        boolean any = !own.isEmpty();
        for (String n : wanted) any |= isReady(core, n);
        if (!any) return null;
        OnnxSession model = null;
        try {
            model = OnnxSession.open(file(core), 1, true);
            return new LightWakeSpotter(model, core.context.getAssets().open("wake/names.bin"), wanted, own);
        } catch (IOException | IllegalArgumentException e) {
            if (model != null) model.close();
            if (e instanceof IOException) core.ai.audit.record("voice", "app", "detector de nomes não abriu: " + e.getClass().getSimpleName());
            return null;
        }
    }

    static void keep(Core core, WakeExamples e) {
        StringBuilder b = new StringBuilder();
        for (float v : e.numbers()) b.append(b.length() == 0 ? "" : " ").append(v);
        core.prefs.edit().putString(key(e.name), b.toString()).apply();
    }

    /** By the letters, not the sound: "Zé" and "Sé" are two names. */
    private static String key(String name) { return NUMBERS + String.join("", tech.elonext.ai.util.Text.words(name)); }

    private static WakeExamples read(Core core, String name) {
        String s = core.prefs.getString(key(name), null);
        if (s == null) return null;
        String[] p = s.split(" ");
        float[] v = new float[p.length];
        try { for (int i = 0; i < v.length; i++) v[i] = Float.parseFloat(p[i]); } catch (NumberFormatException e) { return null; }
        return new WakeExamples(name, v);
    }

    /** The runtime reads models from a file: the one in the app is copied once for each version. */
    private static File file(Core core) throws IOException {
        File dir = new File(core.context.getNoBackupFilesDir(), "wake"), out = new File(dir, "embed-" + BuildConfig.VERSION_CODE + ".onnx");
        if (out.isFile()) return out;
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
        dir.mkdirs();
        File part = new File(dir, "part");
        try (InputStream in = core.context.getAssets().open("wake/embed.onnx"); OutputStream to = new FileOutputStream(part)) {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) to.write(b, 0, n);
        }
        if (!part.renameTo(out)) throw new IOException("sem espaço");
        return out;
    }
}
