package tech.elonext.ai.app;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import tech.elonext.ai.vision.owner.OwnerProfile;

/**
 * The owner's face profile on disk: only the embedding vectors and the consent record (never a picture), sealed with
 * AES-256-GCM under a key of its own generated inside the Android Keystore (not exportable), in the app's no-backup
 * folder so it never leaves the phone through Android's backup or device transfer. Erasing deletes the file and the
 * key, so even a stray copy of the file could not be opened again.
 */
final class OwnerFaceStore {
    private static final String ALIAS = "elonext-owner-face";
    private static final int IV = 12;

    private final File file;

    OwnerFaceStore(Context c) { file = new File(c.getApplicationContext().getNoBackupFilesDir(), "owner-face.bin"); }

    boolean exists() { return file.isFile(); }

    synchronized void save(OwnerProfile p) throws Exception {
        byte[] plain = p.toBytes();
        byte[] sealed;
        try { sealed = seal(plain); } finally { Arrays.fill(plain, (byte) 0); }
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(sealed); o.getFD().sync(); }
        if (!tmp.renameTo(file)) { tmp.delete(); throw new IOException("não consegui gravar o cadastro do rosto"); }
    }

    /** The profile, or null when nobody is enrolled. A file that no longer opens (key replaced, damage) is removed. */
    synchronized OwnerProfile load() throws Exception {
        if (!file.isFile()) return null;
        byte[] plain;
        try { plain = open(Files.readAllBytes(file.toPath())); }
        catch (javax.crypto.AEADBadTagException | IllegalArgumentException e) { erase(); return null; }   // other Keystore errors propagate: may be transient
        try { return OwnerProfile.fromBytes(plain); }
        catch (IllegalArgumentException e) { erase(); return null; }
        finally { Arrays.fill(plain, (byte) 0); }
    }

    /** Deletes the profile and its key; true when something was there. */
    synchronized boolean erase() {
        boolean had = file.isFile();
        if (had && !file.delete()) file.deleteOnExit();
        new File(file.getParentFile(), file.getName() + ".tmp").delete();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
        } catch (Exception e) {
            // The file is already gone; a key without data opens nothing.
        }
        return had;
    }

    private static SecretKey key() throws Exception {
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

    private static byte[] seal(byte[] plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV(), body = c.doFinal(plain);
        if (iv.length != IV) throw new IllegalStateException("IV inesperado");
        byte[] out = Arrays.copyOf(iv, IV + body.length);
        System.arraycopy(body, 0, out, IV, body.length);
        return out;
    }

    private static byte[] open(byte[] sealed) throws Exception {
        if (sealed.length < IV + 16) throw new IllegalArgumentException("cadastro truncado");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, sealed, 0, IV));
        return c.doFinal(sealed, IV, sealed.length - IV);
    }
}
