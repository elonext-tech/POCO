package tech.elonext.ai.central.security;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.*;
import java.util.Locale;

/**
 * The single authorization of a phone. The central shows a one-time code on the owner's computer and the owner types it
 * on the phone. Each side proves it knows the code over the two public keys it sees, so a third computer answering in the
 * middle, which would have another key, cannot finish the pairing; from then on each side only accepts the other's key.
 */
public final class Pairing {
    private Pairing() {}
    /** No letters or digits that look alike. Twelve of them are about 59 random bits: not guessable from a recorded pairing. */
    static final String ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ23456789";
    public static final int LENGTH = 12, ROUNDS = 60_000;

    public static String newCode() {
        SecureRandom r = new SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < LENGTH; i++) { if (i > 0 && i % 4 == 0) b.append('-'); b.append(ALPHABET.charAt(r.nextInt(ALPHABET.length()))); }
        return b.toString();
    }

    /** As typed by a person: spaces, dashes and case do not matter. Null when it cannot be a code. */
    public static String clean(String typed) {
        StringBuilder b = new StringBuilder();
        for (char c : (typed == null ? "" : typed).toUpperCase(Locale.ROOT).toCharArray()) if (ALPHABET.indexOf(c) >= 0) b.append(c); else if (c != '-' && !Character.isWhitespace(c)) return null;
        return b.length() == LENGTH ? b.toString() : null;
    }

    public static byte[] key(String code, byte[] salt) throws GeneralSecurityException {
        String c = clean(code);
        if (c == null) throw new GeneralSecurityException("o código tem " + LENGTH + " letras e números");
        PBEKeySpec spec = new PBEKeySpec(c.toCharArray(), salt, ROUNDS, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }

    /** {@code side} is "celular" or "central": the answer of one cannot be sent back as the answer of the other. */
    public static byte[] proof(byte[] key, String side, String centralPin, String devicePin, String phoneNonce, String centralNonce) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(Keys.utf8("elonext-par-1\n" + side + "\n" + centralPin + "\n" + devicePin + "\n" + phoneNonce + "\n" + centralNonce));
    }

    public static boolean same(byte[] a, byte[] b) { return MessageDigest.isEqual(a, b); }
}
