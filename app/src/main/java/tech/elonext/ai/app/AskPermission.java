package tech.elonext.ai.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Toast;

/** Shows Android's own question for one permission, at the moment a request needs it; draws nothing and closes. */
public final class AskPermission extends Activity {
    private static final String FINE = android.Manifest.permission.ACCESS_FINE_LOCATION, NOTICES = android.Manifest.permission.POST_NOTIFICATIONS;

    static Intent of(Context c, String permission) { return new Intent(c, AskPermission.class).putExtra("permission", permission); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String p = getIntent().getStringExtra("permission");
        if (p == null) { finish(); return; }
        if (state == null) requestPermissions(FINE.equals(p) ? new String[] {p, android.Manifest.permission.ACCESS_COARSE_LOCATION} : new String[] {p}, 1);     // Android 12+ asks for the two together
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        String asked = getIntent().getStringExtra("permission");
        if (ok) { Core core = Core.get(this); core.ioThread.execute(() -> granted(core, asked)); }
        boolean notices = NOTICES.equals(asked);
        if (results.length > 0) Toast.makeText(this, ok ? (notices ? "Liberado. Os lembretes vão aparecer na hora." : "Liberado. Pode pedir de novo.")
            : FINE.equals(asked) && PlaceWatcher.approximate(this) ? "Só a localização aproximada foi liberada. As rotinas por lugar precisam da precisa."
            : notices ? "Sem isso, os lembretes não aparecem na hora. Você pode mudar em Ajustes › Privacidade e permissões." : "Sem essa permissão eu não consigo fazer isso. Você pode mudar em Ajustes › Privacidade e permissões.", Toast.LENGTH_LONG).show();
        finish();
    }

    /** What was waiting for it goes on by itself. */
    private static void granted(Core core, String permission) {
        if (NOTICES.equals(permission)) Reminders.schedule(core.context);
        if (FINE.equals(permission)) { core.ai.placePermissionGranted(); RoutineRunner.schedule(core.context, core); }
    }
}
