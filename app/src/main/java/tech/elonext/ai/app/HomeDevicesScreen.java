package tech.elonext.ai.app;

import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import java.util.List;
import tech.elonext.ai.home.HomeControl;
import tech.elonext.ai.home.HomeDevice;
import tech.elonext.ai.home.HomeStore;

/**
 * Módulos › Casa inteligente: turning the house on, where it is, its key, and which devices may be used. Off by default;
 * the key is written once, kept sealed and never shown again. Belongs behind the Control Center lock.
 */
final class HomeDevicesScreen {
    private HomeDevicesScreen() {}

    static final String SCREEN = "Casa inteligente";

    static View build(MainActivity a, Core core) {
        ScrollView sv = new ScrollView(a);
        LinearLayout col = Ui.column(a);
        col.setPadding(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), Ui.dp(a, 24));
        sv.addView(col);
        HomeControl home = core.ai.home();
        // The file is sealed by the Keystore, so it is opened off the main thread.
        core.ioThread.execute(() -> { home.store.enabled(); a.runOnUiThread(() -> { if (!a.isDestroyed()) fill(a, core, home, col); }); });
        return sv;
    }

    private static void fill(MainActivity a, Core core, HomeControl home, LinearLayout col) {
        HomeStore store = home.store;
        Switch on = Ui.target(new Switch(a));
        on.setText("Controlar minha casa");
        on.setTextColor(Ui.TEXT);
        on.setChecked(store.enabled());
        on.setOnCheckedChangeListener((v, yes) -> save(a, core, () -> store.setEnabled(yes)));
        Ui.add(col, Ui.card(a, on, Ui.muted(a, "Falo só com a central da sua casa, no endereço que você informar. Nada passa por servidores do ELONEXT. Só mexo nos aparelhos que você liberar abaixo; portão, fechadura, garagem e alarme pedem sua confirmação toda vez.")));

        Ui.add(col, Ui.title(a, "Home Assistant"));
        EditText at = field(a, "Endereço, como 192.168.0.10", store.homeAssistant(), false);
        EditText key = field(a, store.homeAssistant().isEmpty() ? "Chave de acesso" : "Chave guardada (escreva só para trocar)", "", true);
        Ui.add(col, Ui.card(a, at, key, Ui.muted(a, "A chave é criada no Home Assistant: seu perfil, Segurança, Tokens de acesso de longa duração."),
            Ui.actions(a, Ui.button(a, "Conectar", true, v -> connect(a, core, home, () -> store.setHomeAssistant(at.getText().toString(), key.getText().toString()))))));

        Ui.add(col, Ui.fold(a, "MQTT, sem Home Assistant", c -> {
            EditText host = field(a, "Endereço, como 192.168.0.10", store.mqtt(), false), user = field(a, "Usuário (se houver)", store.mqttUser(), false),
                pw = field(a, store.mqttUser().isEmpty() ? "Senha (se houver)" : "Senha guardada (escreva só para trocar)", "", true);
            Ui.add(c, Ui.card(a, host, user, pw, Ui.muted(a, "Sem https ou mqtts, a chave e a senha passam abertas pela rede da casa. Use só no seu Wi-Fi."),
                Ui.actions(a, Ui.button(a, "Conectar", true, v -> connect(a, core, home, () -> store.setMqtt(host.getText().toString(), user.getText().toString(), pw.getText().toString()))))));
        }));

        Ui.add(col, Ui.actions(a, Ui.button(a, "Procurar na minha rede", false, v -> {
            v.setEnabled(false);
            a.toast("Procurando por alguns segundos…");
            new HomeFinder(a).search(found -> {
                if (a.isDestroyed()) return;
                v.setEnabled(true);
                if (found.isEmpty()) { Ui.info(a, "Procurar na rede", "Nenhuma central respondeu. Confira se o celular está no Wi-Fi da casa ou escreva o endereço."); return; }
                String[] names = new String[found.size()];
                for (int i = 0; i < names.length; i++) names[i] = found.get(i).name + (found.get(i).mqtt ? " (MQTT), " : ", ") + found.get(i).address;
                Ui.dialog(a).setTitle("Encontrei na rede").setItems(names, (d, i) -> {
                    if (found.get(i).mqtt) Ui.info(a, "MQTT", "Escreva este endereço em \"MQTT, sem Home Assistant\": " + found.get(i).address);
                    else { at.setText(found.get(i).address); key.requestFocus(); }
                }).setNegativeButton("Fechar", null).show();
            });
        })));

        List<HomeDevice> devices = store.devices();
        Ui.add(col, Ui.title(a, "Aparelhos"));
        if (devices.isEmpty()) col.addView(Ui.muted(a, "Nenhum ainda. Conecte uma central para ver a lista."));
        for (HomeDevice d : devices) {
            Switch s = Ui.target(new Switch(a));
            s.setText(d.name);
            s.setTextColor(Ui.TEXT);
            s.setChecked(d.allowed);
            s.setOnCheckedChangeListener((v, yes) -> save(a, core, () -> store.allow(d.key(), yes)));
            Ui.add(col, Ui.card(a, s, Ui.muted(a, d.kind.label + (d.area.isEmpty() ? "" : ", " + d.area) + (d.kind.sensitive() ? ", pede confirmação" : ""))));
        }
        boolean any = !store.homeAssistant().isEmpty() || !store.mqtt().isEmpty();
        if (any) Ui.add(col, Ui.actions(a, Ui.button(a, "Atualizar lista", false, v -> connect(a, core, home, () -> { })),
            Ui.button(a, "Apagar tudo", false, v -> Ui.confirm(a, "Apagar a casa", "Apaga o endereço, a chave e a lista de aparelhos deste celular. A central da casa não muda.", "Apagar",
                () -> core.ioThread.execute(() -> { store.erase(); core.ai.audit.record("home", "app", "configuração da casa apagada"); show(a); })))));
    }

    private static EditText field(MainActivity a, String hint, String value, boolean secret) {
        EditText e = Ui.input(a, hint, false);
        e.setInputType(secret ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (secret) e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setSaveEnabled(!secret);
        e.setText(value);
        return e;
    }

    private interface Step { void run() throws Exception; }

    private static void show(MainActivity a) { a.runOnUiThread(() -> { if (!a.isDestroyed()) a.show(SCREEN); }); }

    private static void save(MainActivity a, Core core, Step s) {
        core.ioThread.execute(() -> { try { s.run(); } catch (Exception e) { a.toast("Não consegui guardar: " + e.getMessage()); show(a); } });
    }

    /** Keeps what was written, turns the house on and brings its devices. */
    private static void connect(MainActivity a, Core core, HomeControl home, Step keep) {
        a.toast("Conectando…");
        core.ioThread.execute(() -> {
            String said;
            try {
                keep.run();
                home.store.setEnabled(true);
                HomeControl.Result r = home.refresh();
                core.ai.audit.record("home", "app", r.ok ? "casa conectada (" + r.detail + ")" : "a casa não conectou: " + r.detail);
                said = r.text;
            } catch (Exception e) { said = e instanceof tech.elonext.ai.home.HomeException ? e.getMessage() : "Não consegui guardar: " + e.getMessage(); }
            a.toast(said);
            show(a);
        });
    }
}
