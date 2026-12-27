package tech.elonext.ai.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import tech.elonext.ai.core.Response;

/** The owner tapped "Sim" on a suggestion: it runs now, with something visible, and says what happened. A sensitive step still asks, in the conversation. */
public final class ProactiveYes extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        long id = getIntent().getLongExtra(ProactiveJob.NOTICE, -1);
        ProactiveJob.clear(this);
        if (b != null || id < 0) { finish(); return; }   // recreated: the answer was already given
        Core core = Core.get(this);
        core.aiThread.execute(() -> { Response r = core.ai.answerNotice(id, true); runOnUiThread(() -> show(r)); });
    }

    private void show(Response r) {
        if (isFinishing() || isDestroyed()) return;
        android.app.AlertDialog.Builder d = Ui.dialog(this).setMessage(r.text).setOnCancelListener(x -> finish());
        if (r.route == Response.Route.CLARIFY)   // a question or a confirmation: answered in the conversation, in the owner's words
            d.setPositiveButton("Responder", (x, w) -> { startActivity(new Intent(this, MainActivity.class).putExtra("screen", "conversa")); finish(); }).setNegativeButton("Agora não", (x, w) -> finish());
        else d.setPositiveButton("OK", (x, w) -> finish());
        d.show();
    }
}
