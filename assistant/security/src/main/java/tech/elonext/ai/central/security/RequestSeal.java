package tech.elonext.ai.central.security;

import java.security.PublicKey;
import java.util.*;

/** Every request of a phone is signed with the key that lives in its secure hardware, and is worth one use for a short time. */
public final class RequestSeal {
    public static final String DEVICE = "X-Elx-Device", TIME = "X-Elx-Time", NONCE = "X-Elx-Nonce", SIGNATURE = "X-Elx-Signature";
    public static final long WINDOW_MS = 5 * 60_000;

    public static byte[] body(String method, String path, long time, String nonce, byte[] content) {
        return Keys.utf8("elonext-pedido-1\n" + method + "\n" + path + "\n" + time + "\n" + nonce + "\n" + Keys.text(Keys.sha256(content)));
    }

    /** Requests already seen, forgotten once their time has passed. */
    private final Map<String, Long> seen = new LinkedHashMap<>();

    /** Null when the request is good; otherwise why not ("relogio" when only the clocks disagree). */
    public synchronized String problem(PublicKey device, String method, String path, long time, String nonce, byte[] content, byte[] signature, long now) {
        if (!Keys.verify(device, body(method, path, time, nonce, content), signature)) return "assinatura";
        if (Math.abs(now - time) > WINDOW_MS) return "relogio";
        for (Iterator<Long> i = seen.values().iterator(); i.hasNext(); ) if (now - i.next() > 2 * WINDOW_MS) i.remove();
        if (nonce == null || nonce.length() < 16 || nonce.length() > 64 || seen.size() > 50_000) return "repetido";
        return seen.putIfAbsent(Keys.pin(device) + nonce, now) == null ? null : "repetido";
    }
}
