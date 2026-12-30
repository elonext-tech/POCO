package tech.elonext.ai.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Starts listening from the tile, the widget or a shortcut. It draws nothing and closes at once: Android lets the
 * microphone service start only from something visible, and this is the visible thing the owner just opened.
 */
public final class ListenActivity extends Activity {
    /** true: a conversation now; false (default): continuous listening for the name. */
    static final String SESSION = "session";
    private boolean started;

    @Override protected void onResume() {
        super.onResume();
        if (started) return;
        started = true;
        if (!VoiceService.mayListen(this)) { requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1); return; }
        begin();
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) begin();
        else { Toast.makeText(this, "Sem o microfone eu não consigo ouvir você.", Toast.LENGTH_LONG).show(); finish(); }
    }

    private void begin() {
        boolean session = getIntent().getBooleanExtra(SESSION, false);
        VoiceStack v = Core.get(this).voice();
        if (session ? v.canHear() : v.canBeCalled()) VoiceService.start(this, session);
        else {
            Toast.makeText(this, session ? "Ainda não consigo ouvir. Veja como resolver." : "Para me chamar pelo nome, instale o pacote Voz sem internet.", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, MainActivity.class).putExtra("screen", "voz").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        finish();
    }

    @Override protected void onPause() { super.onPause(); overridePendingTransition(0, 0); }

    @Override protected void onCreate(Bundle b) { super.onCreate(b); started = b != null; }
}
