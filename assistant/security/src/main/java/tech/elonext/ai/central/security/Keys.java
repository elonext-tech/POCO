package tech.elonext.ai.central.security;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** EC P-256 keys and ECDSA-SHA256 signatures. These keys identify a central and a phone; none of them signs an APK. */
public final class Keys {
    private Keys() {}
    private static final SecureRandom RANDOM = new SecureRandom();

    public static byte[] random(int n) { byte[] b = new byte[n]; RANDOM.nextBytes(b); return b; }

    public static String text(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    public static byte[] bytes(String s) { return Base64.getUrlDecoder().decode(s); }

    public static byte[] sha256(byte[] b) {
        try { return MessageDigest.getInstance("SHA-256").digest(b); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** The name of a public key: SHA-256 of its standard encoding. */
    public static String pin(PublicKey k) { return text(sha256(k.getEncoded())); }

    public static PublicKey publicKey(byte[] spki) throws GeneralSecurityException {
        PublicKey k = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(spki));
        if (((java.security.interfaces.ECPublicKey) k).getParams().getCurve().getField().getFieldSize() != 256) throw new GeneralSecurityException("chave fora do padrão P-256");
        return k;
    }

    public static byte[] sign(PrivateKey k, byte[] data) throws GeneralSecurityException {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(k);
        s.update(data);
        return s.sign();
    }

    public static boolean verify(PublicKey k, byte[] data, byte[] signature) {
        try {
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initVerify(k);
            s.update(data);
            return s.verify(signature);
        } catch (GeneralSecurityException | RuntimeException e) { return false; }
    }

    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
