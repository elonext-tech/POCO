package tech.elonext.ai.security;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Passphrase-encrypted files for exports and backups (§15): AES-256-GCM (authenticated) with a key derived
 * by PBKDF2-HMAC-SHA256. Only platform primitives (JCA, present on Android and the JDK); nothing hand-made.
 *
 * <p>Format, all big-endian: magic "ELXBOX" | version (1 byte) | iterations (int) | salt (16) | nonce (12) | ciphertext+tag.
 * The whole header is the GCM associated data, so changing the iteration count, salt or version breaks the tag.
 * A fresh random salt and nonce per file means a nonce never repeats under the same key.
 *
 * <p>Why a passphrase and not an Android Keystore key: a Keystore key never leaves the device, so a backup sealed
 * with it could not be opened on a new phone, which is the point of a backup. Argon2id (the recommended password
 * KDF) is not in the platform and would need a new library; PBKDF2 at {@link #ITERATIONS} follows the current
 * OWASP figure for PBKDF2-HMAC-SHA256.
 */
public final class SealedBox {
    private SealedBox() {}

    static final byte[] MAGIC = "ELXBOX".getBytes(StandardCharsets.US_ASCII);
    static final byte VERSION = 1;
    public static final int ITERATIONS = 600_000;
    static final int MIN_ITERATIONS = 100_000;
    static final int MIN_PASSPHRASE = 8;
    private static final int SALT = 16, NONCE = 12, TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    public static final class BadPassphraseOrTampered extends Exception {
        BadPassphraseOrTampered() { super("senha errada ou arquivo alterado"); }
    }

    public static byte[] seal(byte[] plain, char[] passphrase) throws GeneralSecurityException { return seal(plain, passphrase, ITERATIONS); }

    static byte[] seal(byte[] plain, char[] passphrase, int iterations) throws GeneralSecurityException {
        if (passphrase == null || passphrase.length < MIN_PASSPHRASE) throw new IllegalArgumentException("a senha precisa de pelo menos " + MIN_PASSPHRASE + " caracteres");
        byte[] salt = new byte[SALT], nonce = new byte[NONCE];
        RANDOM.nextBytes(salt);
        RANDOM.nextBytes(nonce);
        ByteBuffer head = ByteBuffer.allocate(MAGIC.length + 1 + 4 + SALT + NONCE);
        head.put(MAGIC).put(VERSION).putInt(iterations).put(salt).put(nonce);
        byte[] header = head.array();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key(passphrase, salt, iterations), new GCMParameterSpec(TAG_BITS, nonce));
        c.updateAAD(header);
        byte[] body = c.doFinal(plain);
        byte[] out = Arrays.copyOf(header, header.length + body.length);
        System.arraycopy(body, 0, out, header.length, body.length);
        return out;
    }

    public static boolean isSealed(byte[] data) {
        return data != null && data.length > MAGIC.length && Arrays.equals(Arrays.copyOf(data, MAGIC.length), MAGIC);
    }

    public static byte[] open(byte[] sealed, char[] passphrase) throws BadPassphraseOrTampered, GeneralSecurityException {
        int headLen = MAGIC.length + 1 + 4 + SALT + NONCE;
        if (!isSealed(sealed) || sealed.length < headLen + TAG_BITS / 8) throw new IllegalArgumentException("não é um arquivo cifrado do ELONEXT");
        ByteBuffer b = ByteBuffer.wrap(sealed);
        b.position(MAGIC.length);
        byte version = b.get();
        if (version != VERSION) throw new IllegalArgumentException("versão de arquivo cifrado desconhecida: " + version);
        int iterations = b.getInt();
        // A tampered header could ask for a huge (slow) or tiny (weak) count; both are refused before deriving.
        if (iterations < MIN_ITERATIONS || iterations > 10_000_000) throw new BadPassphraseOrTampered();
        byte[] salt = new byte[SALT], nonce = new byte[NONCE];
        b.get(salt); b.get(nonce);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(passphrase, salt, iterations), new GCMParameterSpec(TAG_BITS, nonce));
        c.updateAAD(sealed, 0, headLen);
        try {
            return c.doFinal(sealed, headLen, sealed.length - headLen);
        } catch (javax.crypto.AEADBadTagException e) {
            throw new BadPassphraseOrTampered();
        }
    }

    private static SecretKeySpec key(char[] passphrase, byte[] salt, int iterations) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(passphrase, salt, iterations, 256);
        try {
            return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
        } finally {
            spec.clearPassword();
        }
    }
}
