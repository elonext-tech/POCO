package tech.elonext.ai.app;

import android.app.admin.DevicePolicyManager;
import android.content.Context;

/** What protects the app's files at rest (§15), read from the system rather than assumed. */
final class Security {
    private Security() {}

    /**
     * The database and models live in the app's credential-encrypted storage: with file-based encryption, Android
     * encrypts it with a key bound to the lock-screen credential. The app adds Keystore AES-GCM on the memory copies
     * and password AES-GCM on exports; the database itself is not encrypted again by the app (DECISIONS.md ADR-035).
     */
    static String atRest(Context c) {
        String fbe;
        DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        int st = dpm == null ? -1 : dpm.getStorageEncryptionStatus();
        if (st == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER) fbe = "criptografia do Android por usuário ativa";
        else if (st == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE || st == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_DEFAULT_KEY) fbe = "criptografia do Android ativa";
        else if (st == DevicePolicyManager.ENCRYPTION_STATUS_INACTIVE) fbe = "ATENÇÃO: armazenamento do aparelho sem criptografia";
        else fbe = "criptografia do aparelho desconhecida";
        boolean ce = !c.isDeviceProtectedStorage();
        return fbe + (ce ? " · dados no armazenamento protegido pela senha da tela" : " · ATENÇÃO: dados em armazenamento sem proteção da senha");
    }
}
