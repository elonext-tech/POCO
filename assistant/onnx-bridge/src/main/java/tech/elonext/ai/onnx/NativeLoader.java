package tech.elonext.ai.onnx;

/**
 * Loads libelxort. On Android it sits next to libonnxruntime.so in the APK and the linker resolves it from
 * the app's namespace (the same runtime instance sherpa-onnx uses). On the JVM (tests) the absolute paths
 * come from the system properties elx.ort (libonnxruntime.so) and elx.elxort (libelxort.so).
 */
final class NativeLoader {
    private static boolean loaded;

    private NativeLoader() {}

    static synchronized void load() {
        if (loaded) return;
        String ort = System.getProperty("elx.ort", ""), bridge = System.getProperty("elx.elxort", "");
        if (!bridge.isEmpty()) {
            if (!ort.isEmpty()) System.load(ort);
            System.load(bridge);
        } else {
            System.loadLibrary("elxort");
        }
        loaded = true;
    }
}
