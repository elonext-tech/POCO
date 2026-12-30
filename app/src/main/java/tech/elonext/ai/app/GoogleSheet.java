package tech.elonext.ai.app;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.CancellationSignal;

import androidx.credentials.ClearCredentialStateRequest;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.ClearCredentialException;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.exceptions.NoCredentialException;

import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * Android's own account sheet (Credential Manager). It opens only when the owner touches "Entrar com Google"; phones
 * without Google services answer {@link Result#unavailable} and the page in the browser stays as the way in.
 */
final class GoogleSheet {
    interface Result {
        void token(String googleIdToken);
        void cancelled();
        void unavailable(String why);
    }

    private GoogleSheet() {}

    /** Google answers a refusal of the app (certificate not registered, project not ready) with the same exception of who closes the sheet; only the text differs. */
    static boolean refused(String said) {
        String t = said == null ? "" : said.toLowerCase(Locale.ROOT);
        return !t.isEmpty() && (!t.contains("cancel") || t.contains("blocked"));
    }

    static void open(Activity a, String clientId, Executor ex, Result r) {
        GetCredentialRequest ask = new GetCredentialRequest.Builder().addCredentialOption(new GetSignInWithGoogleOption.Builder(clientId).build()).build();
        CredentialManager.create(a).getCredentialAsync(a, ask, new CancellationSignal(), ex, new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
            @Override public void onResult(GetCredentialResponse got) {
                Credential c = got.getCredential();
                if (!(c instanceof CustomCredential) || !GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(c.getType())) { r.unavailable("outro tipo de conta"); return; }
                String t;
                try { t = GoogleIdTokenCredential.createFrom(c.getData()).getIdToken(); }
                catch (RuntimeException e) { r.unavailable("conta ilegível"); return; }
                r.token(t);
            }
            @Override public void onError(GetCredentialException e) {
                CharSequence said = e.getErrorMessage();
                if (e instanceof GetCredentialCancellationException && !refused(said == null ? null : said.toString())) r.cancelled();
                else if (e instanceof GetCredentialCancellationException) r.unavailable("o Google recusou este aplicativo: " + said);
                else r.unavailable(e instanceof NoCredentialException ? "nenhuma conta do Google disponível para este aplicativo" : e.getClass().getSimpleName());
            }
        });
    }

    /** After leaving the account, the sheet offers every account again instead of the last one. */
    static void forget(Activity a, Executor ex) {
        CredentialManager.create(a).clearCredentialStateAsync(new ClearCredentialStateRequest(), null, ex, new CredentialManagerCallback<Void, ClearCredentialException>() {
            @Override public void onResult(Void v) { }
            @Override public void onError(ClearCredentialException e) { /* without Google services there is nothing to forget */ }
        });
    }

    /** What identifies this app to Google: both are public and are the ones registered in the project. */
    static Map<String, String> identity(Activity a) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("X-Android-Package", a.getPackageName());
        try {
            Signature s = signature(a);
            if (s != null) {
                StringBuilder b = new StringBuilder();
                for (byte x : MessageDigest.getInstance("SHA-1").digest(s.toByteArray())) b.append(String.format(Locale.ROOT, "%02X", x));
                m.put("X-Android-Cert", b.toString());
            }
        } catch (GeneralSecurityException | PackageManager.NameNotFoundException e) { /* goes without it and Google decides */ }
        return m;
    }

    private static Signature signature(Activity a) throws PackageManager.NameNotFoundException {
        PackageManager pm = a.getPackageManager();
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo p = pm.getPackageInfo(a.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            return p.signingInfo == null || p.signingInfo.getApkContentsSigners().length == 0 ? null : p.signingInfo.getApkContentsSigners()[0];
        }
        PackageInfo p = pm.getPackageInfo(a.getPackageName(), PackageManager.GET_SIGNATURES);
        return p.signatures == null || p.signatures.length == 0 ? null : p.signatures[0];
    }
}
