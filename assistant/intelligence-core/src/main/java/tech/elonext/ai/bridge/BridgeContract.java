package tech.elonext.ai.bridge;

import tech.elonext.ai.core.Request;
import tech.elonext.ai.util.Json;
import java.util.*;

/**
 * The versioned contract of the Neural Bridge (§18), returned by {@code contract()} so a client discovers what this
 * ELONEXT offers instead of guessing. {@code protocolVersion()} stays 1: the binary layout of revision 1 never
 * changes and new methods are only appended, so clients built for revision 1 keep working. {@link #REVISION} counts
 * the additions; a client checks a feature here before calling it.
 */
public final class BridgeContract {
    public static final int PROTOCOL = 1, REVISION = 5;
    public static final int MAX_TEXT = 4000, MAX_TOKENS = 1024, REQUESTS_PER_MINUTE = 30;
    public static final long TIMEOUT_MS = 120_000;
    public static final long MAX_IMAGE_BYTES = 16L << 20;

    private BridgeContract() {}

    public static String json(boolean visionInstalled) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("protocol", PROTOCOL);
        m.put("revision", REVISION);
        m.put("methods", Arrays.<Object>asList("protocolVersion", "hello", "ask", "cancel", "status", "contract", "askImage", "health", "capabilities", "sessionStatus", "vocabulary", "suggestVocabulary", "currentSubject"));
        m.put("callbacks", Arrays.<Object>asList("onStage", "onPiece", "onResult", "onError", "onProgress"));
        m.put("capabilities", new ArrayList<Object>(Request.ALL));
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("streaming", true); f.put("cancel", true); f.put("timeoutMs", TIMEOUT_MS);
        f.put("vision", visionInstalled);
        f.put("progress", true);
        f.put("errorCodes", Arrays.<Object>asList("not_approved", "rate_limited", "invalid", "busy", "timeout", "cancelled", "unavailable", "internal"));
        m.put("features", f);
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("maxText", MAX_TEXT); l.put("maxTokens", MAX_TOKENS); l.put("requestsPerMinute", REQUESTS_PER_MINUTE);
        l.put("concurrentPerClient", RequestTracker.PER_CLIENT); l.put("concurrentTotal", RequestTracker.TOTAL);
        l.put("maxImageBytes", MAX_IMAGE_BYTES); l.put("imageTypes", Arrays.<Object>asList("image/png", "image/jpeg", "image/webp"));
        m.put("limits", l);
        return Json.write(m);
    }

    /** Revision a client declares in hello(): the capability list may carry "rev:3"; absent means revision 1 or 2. */
    public static int clientRevision(Collection<String> requested) {
        int r = 2;
        if (requested != null) for (String s : requested) if (s != null && s.matches("rev:\\d{1,2}")) r = Math.max(r, Integer.parseInt(s.substring(4)));
        return r;
    }

    /** health() payload: nothing personal, only whether a request can be answered now. */
    public static String health(boolean busy, int queued, String loaded, List<String> installed, boolean allowGeneration, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("busy", busy);
        m.put("queued", queued);
        m.put("loaded", loaded);
        m.put("installed", new ArrayList<Object>(installed));
        boolean available = !installed.isEmpty() && allowGeneration;
        m.put("available", available);
        if (!available) m.put("reason", installed.isEmpty() ? "nenhum modelo instalado (regras, memória e biblioteca continuam)" : reason);
        return Json.write(m);
    }

    /**
     * Checks an image sent through a ParcelFileDescriptor: declared type allowed, size within the limit and the
     * first bytes matching the declared type (a renamed file is refused). Returns null if acceptable, else the reason.
     */
    public static String checkImage(String mime, byte[] head, long size) {
        if (size <= 0) return "arquivo vazio";
        if (size > MAX_IMAGE_BYTES) return "imagem maior que " + (MAX_IMAGE_BYTES >> 20) + " MB";
        if (head == null || mime == null) return "tipo desconhecido";
        switch (mime) {
            case "image/png": return starts(head, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A) ? null : "conteúdo não é PNG";
            case "image/jpeg": return starts(head, 0xFF, 0xD8, 0xFF) ? null : "conteúdo não é JPEG";
            case "image/webp": return head.length >= 12 && starts(head, 'R', 'I', 'F', 'F') && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P' ? null : "conteúdo não é WebP";
            default: return "tipo não aceito: " + mime;
        }
    }

    private static boolean starts(byte[] b, int... sig) {
        if (b.length < sig.length) return false;
        for (int i = 0; i < sig.length; i++) if ((b[i] & 0xFF) != sig[i]) return false;
        return true;
    }
}
