package tech.elonext.ai.app;

import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import tech.elonext.ai.knowledge.packs.KnowledgePackManager;
import tech.elonext.ai.knowledge.packs.KnowledgePackSpec;
import tech.elonext.ai.knowledge.packs.PackManifest;
import tech.elonext.ai.knowledge.packs.PackProfile;
import tech.elonext.ai.knowledge.packs.PackView;

/**
 * "Pacotes de conhecimento": one line per pack, one thing to do on each, everything else behind a tap. Installing goes
 * on when the screen changes; only one pack is built at a time, away from the threads that answer and speak.
 */
final class PacksScreen {
    private interface Job { Object run(KnowledgePackManager.Listener l) throws Exception; }

    private static final java.util.concurrent.ExecutorService WORK = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "elx-packs"); t.setPriority(Thread.MIN_PRIORITY); return t; });
    private static volatile boolean stop;
    /** What is being done now, for whichever screen is open; null when idle. */
    private static volatile String progress;

    private final MainActivity a;
    private final Core core;
    private TextView status;

    PacksScreen(MainActivity a, Core core) { this.a = a; this.core = core; }

    void fill(LinearLayout col) {
        long used = core.packs.usedBytes() + core.installer.usedBytes(), limit = core.packs.limitBytes();
        col.addView(Ui.muted(a, "O que consulto quando você pergunta. Toda resposta diz de onde veio. Uso: " + PackManifest.size(used) + " de " + PackManifest.size(limit) + "."));
        status = Ui.body(a, progress == null ? "" : progress);
        LinearLayout working = Ui.card(a, status, Ui.actions(a, Ui.button(a, "Pausar", false, v -> pause())));
        working.setVisibility(progress == null ? View.GONE : View.VISIBLE);
        Ui.add(col, working);
        if (progress != null) watch(working);
        Ui.add(col, central());
        List<PackView> all = core.packs.views(core.packCatalog);
        List<PackView> mine = new ArrayList<>(), more = new ArrayList<>();
        for (PackView p : all) (p.state == PackView.State.AVAILABLE ? more : mine).add(p);
        for (PackView p : mine) Ui.add(col, row(p));
        Ui.add(col, Ui.actions(a, Ui.button(a, "Adicionar conhecimento", true, v -> profiles()), Ui.button(a, "Importar arquivo", false, v ->
            a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), MainActivity.REQ_PACK))));
        if (!more.isEmpty()) Ui.add(col, Ui.fold(a, "Catálogo", c -> { for (PackView p : more) Ui.add(c, row(p)); }));
        a.resting(col);
        Ui.add(col, Ui.fold(a, "Espaço", c -> {
            c.addView(Ui.muted(a, "Limite para modelos, conhecimento e memórias juntos. Mudar o limite não apaga nada."));
            List<View> b = new ArrayList<>();
            for (int gb : new int[] {15, 30, 60}) b.add(Ui.button(a, gb + " GB", limit == (long) gb << 30, v -> {
                try { core.packs.setLimitBytes((long) gb << 30); a.refresh(); } catch (Exception e) { a.toast(e.getMessage()); }
            }));
            Ui.add(c, Ui.actions(a, b.toArray(new View[0])));
        }));
    }

    // ------------------------------------------------------------------ the owner's central

    private View central() {
        tech.elonext.ai.central.CentralClient c = core.central.client;
        if (!c.paired()) return Ui.card(a, Ui.body(a, "Central no computador"), Ui.muted(a, "A biblioteca grande fica no seu computador e responde pelo Wi-Fi de casa."),
            Ui.actions(a, Ui.button(a, "Conectar à central", false, v -> connect())));
        String state = !c.revoked().isEmpty() ? c.revoked() : c.licence() == null ? "Autorização inválida. Conecte de novo." : !c.licence().valid(System.currentTimeMillis()) ? "Autorização vencida. Atualize perto do computador."
            : "Conectada a " + c.name() + ". " + (c.lastSync() == 0 ? "Ainda não atualizada." : "Atualizada em " + new java.text.SimpleDateFormat("dd/MM 'às' HH:mm", java.util.Locale.ROOT).format(new java.util.Date(c.lastSync())) + ".");
        LinearLayout card = Ui.card(a, Ui.body(a, "Central no computador"), Ui.muted(a, state), Ui.actions(a, Ui.button(a, "Atualizar", false, v -> sync()),
            Ui.button(a, "Desconectar", false, v -> Ui.confirm(a, "Desconectar", "O celular para de consultar a central. O que já veio dela continua aqui.", "Desconectar", () -> quick(core.central::disconnect)))));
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

    private void watch(View card) {
        card.postDelayed(new Runnable() {
            @Override public void run() {
                if (!card.isAttachedToWindow()) return;
                String p = progress;
                if (p == null) { a.refresh(); return; }
                status.setText(p);
                card.postDelayed(this, 700);
            }
        }, 700);
    }

    private View row(PackView p) {
        LinearLayout c = Ui.card(a, Ui.body(a, p.name), Ui.muted(a, p.state.label + (p.bytes > 0 ? ", " + PackManifest.size(p.bytes) : "")));
        c.setOnClickListener(v -> open(p));
        c.setContentDescription(p.name + ", " + p.state.label);
        return c;
    }

    private KnowledgePackSpec spec(String id) { for (KnowledgePackSpec s : core.packCatalog) if (s.id.equals(id)) return s; return null; }

    private void open(PackView p) {
        StringBuilder b = new StringBuilder();
        for (String[] l : core.packs.details(p.id, core.packCatalog)) if (l[1] != null && !l[1].isEmpty() && (AppEdition.test() || !l[0].startsWith("SHA-256"))) b.append(b.length() == 0 ? "" : "\n").append(l[0]).append(": ").append(l[1]);
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        KnowledgePackSpec s = spec(p.id);
        if (!p.action.isEmpty()) { names.add(p.action); acts.add(() -> act(p, s)); }
        if (p.state == PackView.State.INSTALLED) {
            names.add("Desativar"); acts.add(() -> quick(() -> core.packs.setEnabled(p.id, false, core.packCatalog)));
            if (s != null && !s.official.isEmpty()) { names.add("Procurar versão nova"); acts.add(() -> work("Procurando a versão nova…", l -> core.packs.update(s, l, () -> stop))); }
        }
        if (p.canRollBack) { names.add("Voltar à versão anterior"); acts.add(() -> quick(() -> { if (!core.packs.rollback(p.id)) throw new java.io.IOException("a versão anterior não está completa"); })); }
        if (p.state != PackView.State.AVAILABLE && p.state != PackView.State.BUILT_IN) {
            names.add("Remover"); acts.add(() -> Ui.confirm(a, "Remover " + p.name, "Apaga este pacote do celular. Suas memórias e documentos não mudam.", "Remover", () -> quick(() -> core.packs.remove(p.id, core.packCatalog))));
        }
        android.app.AlertDialog.Builder d = Ui.dialog(a).setTitle(p.name).setMessage(b);
        if (names.size() == 1) d.setPositiveButton(names.get(0), (x, w) -> acts.get(0).run());
        else if (names.size() > 1) d.setPositiveButton("Opções", (x, w) -> Ui.dialog(a).setTitle(p.name).setItems(names.toArray(new String[0]), (y, i) -> acts.get(i).run()).show());
        d.setNegativeButton("Fechar", null).show();
    }

    private void act(PackView p, KnowledgePackSpec s) {
        switch (p.state) {
            case DISABLED: quick(() -> core.packs.setEnabled(p.id, true, core.packCatalog)); break;
            case BROKEN: work("Reparando " + p.name + "…", l -> s == null ? core.packs.repair(p.id, l, () -> stop) : core.packs.repair(s, l, () -> stop)); break;
            default:   // a catalog pack continues where it stopped
                if (s != null) install(Collections.singletonList(s), p.name);
                else work("Continuando " + p.name + "…", l -> core.packs.resumeImport(p.id, l, () -> stop));
        }
    }

    private void install(List<KnowledgePackSpec> list, String title) {
        long down = 0, disk = 0;
        StringBuilder b = new StringBuilder();
        for (KnowledgePackSpec s : list) { down += s.downloadBytes(); disk += s.estimatedBytes; b.append("\n• ").append(s.title).append(" (").append(s.license).append(")"); }
        if (disk > core.packs.remainingBytes()) { Ui.info(a, title, "Não cabe no limite de " + PackManifest.size(core.packs.limitBytes()) + ". Remova algo ou aumente o limite em Espaço."); return; }
        Ui.confirm(a, title, "Baixa cerca de " + PackManifest.size(down) + " e ocupa cerca de " + PackManifest.size(disk) + " no fim." + b
            + "\n\nPrefira Wi-Fi e o celular carregando. Dá para pausar e continuar depois.", "Baixar", () -> {
                for (KnowledgePackSpec s : list) work("Preparando " + s.title + "…", l -> core.packs.install(s, t -> l.status(s.title + "\n" + t), () -> stop));
            });
    }

    /** Ready-made selections; the owner sees what each one has and its size before anything is downloaded. */
    private void profiles() {
        PackProfile[] all = {PackProfile.GENERAL, PackProfile.ADVANCED, PackProfile.PROFESSIONAL, PackProfile.UNIVERSAL};
        String[] names = new String[all.length];
        List<List<KnowledgePackSpec>> todo = new ArrayList<>();
        for (int i = 0; i < all.length; i++) {
            List<KnowledgePackSpec> l = new ArrayList<>();
            long bytes = 0;
            for (KnowledgePackSpec e : all[i].select(core.packCatalog, null).packs) {
                KnowledgePackSpec s = core.packs.effective(e);
                if (core.packs.builtParts(s) < s.parts()) { l.add(e); bytes += e.downloadBytes(); }
            }
            todo.add(l);
            names[i] = all[i].label + (l.isEmpty() ? " (já instalado)" : ", " + l.size() + (l.size() == 1 ? " pacote, " : " pacotes, ") + PackManifest.size(bytes));
        }
        Ui.dialog(a).setTitle("Quanto conhecimento?").setItems(names, (d, i) -> { if (!todo.get(i).isEmpty()) install(todo.get(i), all[i].label); }).setNegativeButton("Fechar", null).show();
    }

    void importFrom(Uri uri) {
        PackFile f = new PackFile(a, uri);
        work("Lendo " + f.name() + "…", l -> core.packs.importPack(f, l, () -> stop));
    }

    private void pause() {
        stop = true;
        for (KnowledgePackSpec s : core.packCatalog) for (tech.elonext.ai.models.ModelSpec src : core.packs.effective(s).sources) core.installer.pause(src.id);
        if (status != null) status.setText("Pausando…");
    }

    private interface Quick { void run() throws Exception; }

    private void quick(Quick q) {
        core.ioThread.execute(() -> {
            try { q.run(); a.runOnUiThread(a::refresh); } catch (Exception e) { a.toast("Não consegui: " + e.getMessage()); }
        });
    }

    private void work(String first, Job job) {
        if (progress == null) { stop = false; progress = first; }
        android.content.Context app = core.context;
        WORK.execute(() -> {
            if (stop) { progress = null; return; }   // paused: what was queued waits for the owner
            progress = first;
            String end;
            try {
                Object r = job.run(t -> progress = t);
                end = stop || r == null || Boolean.FALSE.equals(r) || r == KnowledgePackManager.Update.PAUSED ? "Pausado. Toque no pacote para continuar."
                    : r == KnowledgePackManager.Update.CURRENT ? "Já é a versão mais recente." : "Conhecimento pronto para uso.";
            } catch (Exception e) { end = "Não consegui: " + e.getMessage(); }
            progress = null;
            String shown = end;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> android.widget.Toast.makeText(app, shown, android.widget.Toast.LENGTH_LONG).show());
        });
        a.refresh();
    }
}
