package tech.elonext.ai.app;

import android.app.Activity;
import android.app.Fragment;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.SystemClock;
import java.util.function.Consumer;

/**
 * The owner's lock for sensitive screens: Android's own prompt with strong biometrics or the phone's PIN, pattern or
 * password. The app never sees the fingerprint, the face or the PIN; voice and the camera are never accepted here. One
 * confirmation is worth five minutes and ends when the app leaves the front ({@link #drop}).
 */
final class OwnerLock {
    private OwnerLock() {}

    static final String PREF = "center_lock";
    private static final long VALID_MS = 5 * 60_000;
    private static volatile long until;

    /** The phone has a screen lock to check against. */
    static boolean available(Context c) {
        KeyguardManager k = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
        return k != null && k.isDeviceSecure();
    }

    static boolean on(SharedPreferences prefs) { return prefs.getBoolean(PREF, false); }

    /** Confirmed less than five minutes ago and still in front. */
    static boolean open() { return SystemClock.elapsedRealtime() < until; }

    static void drop() { until = 0; }

    /** Runs {@code ok} after the owner is confirmed (at once while {@link #open}), or {@code refused} with one sentence. */
    static void require(Activity a, String motivo, Runnable ok, Consumer<String> refused) {
        if (open()) { ok.run(); return; }
        if (!available(a)) { refused.accept("Este celular está sem bloqueio de tela. Crie uma senha ou digital nos ajustes do Android para usar esta proteção."); return; }
        if (Build.VERSION.SDK_INT < 29) { Credential.ask(a, motivo, ok, refused); return; }
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(a).setTitle("Confirme que é você").setSubtitle(motivo);
        // With the phone's credential allowed Android shows its own "use PIN" and refuses a negative button.
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        else b.setDeviceCredentialAllowed(true);
        b.build().authenticate(new CancellationSignal(), a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            private boolean done;
            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) { if (!done) { done = true; granted(ok); } }
            @Override public void onAuthenticationError(int code, CharSequence why) {
                if (done) return;
                done = true;
                refused.accept(code == BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT || code == BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT
                    ? "Muitas tentativas seguidas. Espere um pouco e tente de novo." : "Não confirmei que é você, então não abri.");
            }
        });
    }

    private static void granted(Runnable ok) { until = SystemClock.elapsedRealtime() + VALID_MS; ok.run(); }

    /** Android 8 and 9: the phone's own credential screen, whose result needs a fragment of the calling activity. */
    public static final class Credential extends Fragment {
        private Runnable ok; private Consumer<String> refused; private Intent screen;

        static void ask(Activity a, String motivo, Runnable ok, Consumer<String> refused) {
            Intent i = ((KeyguardManager) a.getSystemService(Context.KEYGUARD_SERVICE)).createConfirmDeviceCredentialIntent("Confirme que é você", motivo);
            if (i == null) { refused.accept("Este celular está sem bloqueio de tela."); return; }
            Credential f = new Credential();
            f.ok = ok; f.refused = refused; f.screen = i;
            a.getFragmentManager().beginTransaction().add(f, "owner_lock").commitAllowingStateLoss();
        }

        @Override public void onCreate(Bundle saved) { super.onCreate(saved); if (screen != null && saved == null) startActivityForResult(screen, 1); }

        @Override public void onActivityResult(int request, int result, Intent data) {
            Runnable yes = ok; Consumer<String> no = refused;
            ok = null; refused = null;
            if (isAdded()) getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
            if (result == Activity.RESULT_OK && yes != null) granted(yes);
            else if (no != null) no.accept("Não confirmei que é você, então não abri.");
        }
    }
}
