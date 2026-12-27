package tech.elonext.ai.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Toast;

/** Shows Android's own question for one permission, at the moment a request needs it; draws nothing and closes. */
public final class AskPermission extends Activity {
    static Intent of(Context c, String permission) { return new Intent(c, AskPermission.class).putExtra("permission", permission); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String p = getIntent().getStringExtra("permission");
        if (p == null) { finish(); return; }
        if (state == null) requestPermissions(new String[] {p}, 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (results.length > 0) Toast.makeText(this, ok ? "Liberado. Pode pedir de novo." : "Sem essa permissão eu não consigo fazer isso. Você pode mudar em Central, Privacidade, Permissões.", Toast.LENGTH_LONG).show();
        finish();
    }
}
