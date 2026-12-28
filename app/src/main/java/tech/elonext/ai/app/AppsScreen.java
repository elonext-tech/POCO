package tech.elonext.ai.app;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tech.elonext.ai.agent.AppRoles;
import tech.elonext.ai.util.Text;

/** Aplicativos: what is really installed and can be opened, found by name or by what it is for ("navegador"). */
final class AppsScreen {
    private AppsScreen() {}

    static View build(MainActivity a, Core core) {
        int m = Ui.margin(a);
        ListView list = new ListView(a);
        list.setDivider(null); list.setClipToPadding(false);
        list.setPadding(m, 0, m, Ui.dp(a, 16));
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        LinearLayout head = Ui.column(a);
        Ui.intro(head, "Seus aplicativos", "Abra os apps instalados neste aparelho.");
        EditText q = Ui.search(a, "Buscar aplicativo");
        LinearLayout.LayoutParams lp = Ui.full();
        lp.topMargin = Ui.dp(a, 12);
        head.addView(q, lp);
        TextView count = Ui.section(a, "Carregando…");
        head.addView(count);
        list.addHeaderView(head, null, false);
        TextView foot = Ui.muted(a, "A lista vem dos apps instalados. Confirme o envio no aplicativo de destino.");
        foot.setPadding(0, Ui.dp(a, 14), 0, 0);
        list.addFooterView(foot, null, false);

        List<String[]> all = new ArrayList<>(), shown = new ArrayList<>();
        Map<String, Drawable> icons = new java.util.concurrent.ConcurrentHashMap<>();
        BaseAdapter ad = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View old, ViewGroup p) {
                String[] app = shown.get(i);
                LinearLayout r = Ui.listRow(a, R.drawable.ic_modules, app[0], null, v -> open(a, app[0], app[1]));
                ImageView icon = (ImageView) r.getChildAt(0);
                icon.setLayoutParams(iconSize(a));
                Drawable d = icons.get(app[1]);
                if (d != null) { icon.setImageTintList(null); icon.setImageDrawable(d); }
                return r;
            }
        };
        list.setAdapter(ad);
        Runnable filter = () -> {
            String term = Text.fold(q.getText().toString()).trim(), role = AppRoles.of(term);
            shown.clear();
            String target = role == null || AppRoles.BANK.equals(role) ? null : AndroidDevice.packageFor(a, role);
            for (String[] s : all) if (term.isEmpty() || Text.fold(s[0]).contains(term) || s[1].equals(target) || role != null && role.equals(AppRoles.of(s[0]))) shown.add(s);
            count.setText(shown.isEmpty() ? "Nenhum aplicativo com esse nome. Confira se ele está instalado." : term.isEmpty() ? "Instalados · " + shown.size() : "Encontrados · " + shown.size());
            ad.notifyDataSetChanged();
        };
        q.addTextChangedListener(MainActivity.after(() -> { if (!all.isEmpty()) filter.run(); }));
        core.ioThread.execute(() -> {
            List<String[]> found = new ArrayList<>();
            for (Map.Entry<String, String> e : new AndroidDevice(a).launchableApps().entrySet()) found.add(new String[] {e.getKey(), e.getValue()});
            java.text.Collator c = java.text.Collator.getInstance(new java.util.Locale("pt", "BR"));
            found.sort((x, y) -> c.compare(x[0], y[0]));
            a.runOnUiThread(() -> { all.addAll(found); filter.run(); });
            for (int i = 0; i < found.size(); i++) {
                if (!list.isAttachedToWindow() && i > 20) return;   // left the screen: no more icons to read
                try { icons.put(found.get(i)[1], a.getPackageManager().getApplicationIcon(found.get(i)[1])); }
                catch (android.content.pm.PackageManager.NameNotFoundException e) { continue; }
                if (i % 12 == 11 || i == found.size() - 1) a.runOnUiThread(ad::notifyDataSetChanged);
            }
        });
        return list;
    }

    private static LinearLayout.LayoutParams iconSize(MainActivity a) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.dp(a, 32), Ui.dp(a, 32));
        p.setMarginEnd(Ui.dp(a, 16));
        return p;
    }

    private static void open(MainActivity a, String name, String pkg) {
        Intent i = a.getPackageManager().getLaunchIntentForPackage(pkg);
        try {
            if (i == null) throw new ActivityNotFoundException();
            a.startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) { a.toast("Não consegui abrir " + name + ". Veja se ele ainda está instalado e ativo."); }
    }
}
