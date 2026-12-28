package tech.elonext.ai.app;

import android.content.Context;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.appcheck.FirebaseAppCheck;
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory;
import java.util.concurrent.TimeUnit;

/**
 * Prova do aplicativo para a central (App Check com Play Integrity). Só identificadores públicos do projeto Firebase
 * entram aqui; nenhum segredo. Sem Play Services, sem rede ou sem a prova: null, e a central só conta "missing".
 */
final class AppProof {
    private final FirebaseAppCheck check;

    AppProof(Context c, String appId, String apiKey, String projectId) {
        FirebaseAppCheck k = null;
        try {
            FirebaseApp app = FirebaseApp.initializeApp(c.getApplicationContext(), new FirebaseOptions.Builder().setApplicationId(appId).setApiKey(apiKey).setProjectId(projectId).build());
            k = FirebaseAppCheck.getInstance(app);
            k.installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance());
        } catch (RuntimeException ignored) { k = null; /* o aplicativo segue sem prova */ }
        check = k;
    }

    /** Fora da thread principal. A biblioteca guarda a prova e só renova quando vence. */
    String token() {
        if (check == null) return null;
        try { return Tasks.await(check.getAppCheckToken(false), 5, TimeUnit.SECONDS).getToken(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        catch (Exception e) { return null; }
    }
}
