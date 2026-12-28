package tech.elonext.ai.central.security;

import tech.elonext.ai.util.Json;
import java.security.*;
import java.util.*;

/**
 * A text signed by the central: licences and manifests. The payload travels as the exact text that was signed, so
 * nothing depends on how JSON is written. The kind is part of what is signed: a licence never passes as a manifest.
 */
public final class Signed {
    private Signed() {}
    public static final String FORMAT = "elonext-central-1";

    public static String seal(String kind, String payload, PrivateKey key) throws GeneralSecurityException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("format", FORMAT);
        m.put("kind", kind);
        m.put("payload", payload);
        m.put("signature", Keys.text(Keys.sign(key, body(kind, payload))));
        return Json.write(m);
    }

    /** The payload, only when the document is of this kind and signed by this key. */
    public static Map<String, Object> open(String kind, String document, PublicKey key) throws GeneralSecurityException {
        Map<String, Object> m;
        try { m = Json.object(document); } catch (RuntimeException e) { throw new GeneralSecurityException("documento assinado ilegível"); }
        String payload = Json.str(m, "payload", ""), signature = Json.str(m, "signature", "");
        if (!FORMAT.equals(Json.str(m, "format", ""))) throw new GeneralSecurityException("formato desconhecido");
        if (!kind.equals(Json.str(m, "kind", ""))) throw new GeneralSecurityException("documento de outro tipo");
        byte[] sig;
        try { sig = Keys.bytes(signature); } catch (IllegalArgumentException e) { throw new GeneralSecurityException("assinatura ilegível"); }
        if (!Keys.verify(key, body(kind, payload), sig)) throw new GeneralSecurityException("a assinatura não é desta central");
        try { return Json.object(payload); } catch (RuntimeException e) { throw new GeneralSecurityException("conteúdo assinado ilegível"); }
    }

    private static byte[] body(String kind, String payload) { return Keys.utf8(FORMAT + "\n" + kind + "\n" + payload); }
}
