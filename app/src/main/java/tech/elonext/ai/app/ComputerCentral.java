package tech.elonext.ai.app;

import android.view.View;
import android.widget.LinearLayout;
import java.util.List;

/** The owner's own central, on their computer, over the Wi-Fi at home: connecting, updating and leaving. */
final class ComputerCentral {
    private final MainActivity a;
    private final Core core;

    ComputerCentral(MainActivity a, Core core) { this.a = a; this.core = core; }

    View card() {
        tech.elonext.ai.central.CentralClient c = core.central.client;
        if (!c.paired()) return Ui.card(a, Ui.body(a, "Central no computador"), Ui.muted(a, "A biblioteca grande fica no seu computador e responde pelo Wi-Fi de casa."),
            Ui.actions(a, Ui.button(a, "Conectar à central", false, v -> connect())));
        String state = !c.revoked().isEmpty() ? c.revoked() : c.licence() == null ? "Autorização inválida. Conecte de novo." : !c.licence().valid(System.currentTimeMillis()) ? "Autorização vencida. Atualize perto do computador."
            : "Conectada a " + c.name() + ". " + (c.lastSync() == 0 ? "Ainda não atualizada." : "Atualizada em " + new java.text.SimpleDateFormat("dd/MM 'às' HH:mm", java.util.Locale.ROOT).format(new java.util.Date(c.lastSync())) + ".");
        LinearLayout card = Ui.card(a, Ui.body(a, "Central no computador"), Ui.muted(a, state), Ui.actions(a, Ui.button(a, "Atualizar", false, v -> sync()),
            Ui.button(a, "Desconectar", false, v -> Ui.confirm(a, "Desconectar", "O celular para de consultar a central. O que já veio dela continua aqui.", "Desconectar", () -> core.ioThread.execute(() -> {
                try { core.central.disconnect(); } catch (Exception e) { a.toast("Não consegui: " + e.getMessage()); }
                a.refresh();
            })))));
        for (java.util.Map.Entry<String, String> e : c.refused().entrySet()) card.addView(Ui.muted(a, "Não usado: " + e.getKey() + ", " + e.getValue()));
        return card;
    }

    private void connect() {
        android.widget.EditText code = Ui.input(a, "Código mostrado no computador", false), address = Ui.input(a, "Endereço (só se for pedido)", false);
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout box = Ui.column(a);
        int p = Ui.dp(a, 20);
        box.setPadding(p, p / 2, p, 0);
        Ui.add(box, Ui.muted(a, "No computador, use o comando conectar da central. Os dois precisam estar no mesmo Wi-Fi."));
        Ui.add(box, code);
        Ui.add(box, address);
        Ui.dialog(a).setTitle("Conectar à central").setView(box).setNegativeButton("Cancelar", null)
            .setPositiveButton("Conectar", (d, w) -> connect(code.getText().toString(), address.getText().toString().trim())).show();
    }

    private void connect(String code, String address) {
        a.toast("Procurando a central…");
        core.ioThread.execute(() -> {
            try {
                String host = address; int port = 47700;
                if (address.isEmpty()) {
                    List<tech.elonext.ai.central.Discovery.Found> found = tech.elonext.ai.central.Discovery.look(2000);
                    if (found.isEmpty()) throw new java.io.IOException("Não achei a central neste Wi-Fi. Confira se ela está ligada ou digite o endereço que ela mostra.");
                    if (found.size() > 1) throw new java.io.IOException("Há mais de uma central neste Wi-Fi. Digite o endereço da sua.");
                    host = found.get(0).host; port = found.get(0).port;
                } else if (address.matches("[^:]+:\\d{2,5}")) { host = address.substring(0, address.indexOf(':')); port = Integer.parseInt(address.substring(address.indexOf(':') + 1)); }
                core.central.connect(host, port, code);
                a.toast("Conectada. Buscando novidades…");
                a.runOnUiThread(() -> { a.refresh(); sync(); });
            } catch (Exception e) { a.runOnUiThread(() -> Ui.info(a, "Não conectou", String.valueOf(e.getMessage()))); }
        });
    }

    private void sync() {
        core.ioThread.execute(() -> {
            try {
                tech.elonext.ai.central.CentralClient.Report r = core.central.sync(() -> false);
                a.toast(r.current ? "Nada novo na central." : r.updated.isEmpty() ? "Nada pôde ser usado." : "Atualizado: " + String.join(", ", r.updated) + ".");
            } catch (Exception e) { a.toast("Não atualizei: " + e.getMessage()); }
            a.runOnUiThread(a::refresh);
        });
    }
}
