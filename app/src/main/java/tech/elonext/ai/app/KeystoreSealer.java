package tech.elonext.ai.app;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import tech.elonext.ai.memory.Snapshots;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.security.KeyStore;
import java.util.Arrays;

/**
 * AES-256-GCM with a key generated inside the Android Keystore (§15). The key is not exportable: the app can
 * use it but never read it, and it is erased with the app's data. The Keystore picks a random 12-byte IV for
 * every encryption (randomized encryption is required by default), stored in front of the ciphertext.
 * Used for the local recovery copies of the memories, which only need to open on this device.
 */
final class KeystoreSealer implements Snapshots.Sealer {
    private static final String ALIAS = "elonext-local-copies";
    private static final int IV = 12;

    private static synchronized SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry e = ks.getEntry(ALIAS, null);
        if (e instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) e).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
        return g.generateKey();
    }

    @Override public byte[] seal(byte[] plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV(), body = c.doFinal(plain);
        if (iv.length != IV) throw new IllegalStateException("IV inesperado");
        byte[] out = Arrays.copyOf(iv, IV + body.length);
        System.arraycopy(body, 0, out, IV, body.length);
        return out;
    }

    @Override public byte[] open(byte[] sealed) throws Exception {
        if (sealed.length < IV + 16) throw new IllegalArgumentException("cópia truncada");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, sealed, 0, IV));
        return c.doFinal(sealed, IV, sealed.length - IV);
    }
}
