package tech.elonext.ai.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.widget.Toast;

/**
 * "O que tem na minha tela?", "lê a tela": shows Android's own capture request (every time) and, once the owner agrees,
 * hands that one consent to {@link ScreenCapture} and steps back so the owner's app is what gets read.
 */
public final class ScreenAsk extends Activity {
    private static final int ASK = 1;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return;   // recreated while the request is open: wait for its result
        try { startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), ASK); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "Este aparelho não oferece a leitura da tela.", Toast.LENGTH_LONG).show(); finish(); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == ASK && result == RESULT_OK && data != null) {
            startForegroundService(new Intent(this, ScreenCapture.class).putExtra("code", result).putExtra("data", data)
                .putExtra("action", "read".equals(getIntent().getStringExtra("action")) ? "read" : "look"));
            moveTaskToBack(true);
        } else Toast.makeText(this, "Tudo bem, não li a tela.", Toast.LENGTH_SHORT).show();
        finish();
    }
}
