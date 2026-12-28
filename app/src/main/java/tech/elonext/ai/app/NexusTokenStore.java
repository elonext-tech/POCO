package tech.elonext.ai.app;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import tech.elonext.nexus.NexusClient;

/** A credencial da NEXUS, cifrada com uma chave que não sai do Android Keystore e fora do backup. */
final class NexusTokenStore implements NexusClient.TokenStore {
    private static final String ALIAS = "elonext-nexus";
    private final File file;
    private String token;
    private boolean read;

    NexusTokenStore(Context c) { file = new File(c.getNoBackupFilesDir(), "nexus.bin"); }

    private static SecretKey key() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        SecretKey k = (SecretKey) ks.getKey(ALIAS, null); if (k != null) return k;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    /** Lido uma vez: ready() é chamado antes de cada pergunta e não pode esperar o Keystore. */
    @Override public synchronized String load() {
        if (read) return token;
        read = true;
        if (!file.isFile()) return null;
        try {
            byte[] b = Files.readAllBytes(file.toPath()); Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Arrays.copyOf(b, 12)));
            token = new String(c.doFinal(b, 12, b.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IOException | RuntimeException e) { token = null; }   // chave perdida: a pessoa conecta de novo
        return token;
    }
    @Override public synchronized void save(String t) {
        token = t; read = true;
        if (t == null) { file.delete(); return; }
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV(), body = c.doFinal(t.getBytes(StandardCharsets.UTF_8)), all = Arrays.copyOf(iv, iv.length + body.length); System.arraycopy(body, 0, all, iv.length, body.length);
            File next = new File(file.getPath() + ".novo"); Files.write(next.toPath(), all); Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (GeneralSecurityException | IOException e) { file.delete(); }   // vale só até o aplicativo fechar; nunca é gravada em claro
    }
}
