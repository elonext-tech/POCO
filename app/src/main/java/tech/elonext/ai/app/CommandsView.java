package tech.elonext.ai.app;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;
import tech.elonext.ai.agent.DeviceTools;

/** The content of "Comandos e ferramentas": what can be asked, how to say it, its risk, and what is missing right now. */
final class CommandsView {
    private CommandsView() {}

    static View build(Activity a, Core core) {
        LinearLayout col = Ui.column(a);
        section(a, col, core, "No celular", true);
        section(a, col, core, "No próprio ELONEXT", false);
        return col;
    }

    private static void section(Activity a, LinearLayout col, Core core, String title, boolean device) {
        col.addView(Ui.section(a, title));
        for (DeviceTools.Entry e : core.ai.commandList()) {
            if (e.id.startsWith("device.") != device || !AppEdition.lists(e.id)) continue;
            LinearLayout card = Ui.card(a, Ui.text(a, e.name, 15.5f, Ui.TEXT, true));
            if (!e.name.equals(e.description)) card.addView(Ui.text(a, e.description, 14, Ui.TEXT, false));
            if (!e.example.isEmpty()) card.addView(Ui.muted(a, "Diga: \"" + e.example + "\""));
            card.addView(Ui.muted(a, Character.toUpperCase(e.riskLabel().charAt(0)) + e.riskLabel().substring(1) + (e.permission.isEmpty() ? "" : " · " + e.permission)));
            if (!e.available()) card.addView(Ui.text(a, "Indisponível agora: " + e.unavailable, 13, Ui.WARN, false));
            Ui.add(col, card);
        }
    }
}
