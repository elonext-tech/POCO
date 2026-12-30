package tech.elonext.ai.app;

import android.Manifest;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tech.elonext.ai.agent.Agenda;
import tech.elonext.ai.agent.Reminders.Item;
import tech.elonext.ai.util.Text;

/** Agenda: events of the phone's calendars, read when the screen opens and never kept, and the reminders of the same day. */
final class AgendaScreen {
    private static final Locale PT = new Locale("pt", "BR");
    private final MainActivity a;
    private final Core core;
    private LocalDate day = LocalDate.now(), opened = day;
    private boolean week;

    AgendaScreen(MainActivity a, Core core) { this.a = a; this.core = core; }

    View build() {
        LocalDate today = LocalDate.now();
        if (!today.equals(opened)) { opened = today; if (day.isBefore(today)) day = today; }   // left open past midnight
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        String name = day.getDayOfWeek().getDisplayName(TextStyle.FULL, PT).replace("-feira", "");
        Ui.intro(col, Text.capitalize(name) + ", " + day.getDayOfMonth(), Text.capitalize(day.getMonth().getDisplayName(TextStyle.FULL, PT)) + " de " + day.getYear());
        Ui.add(col, Ui.segmented(a, new String[] {"Hoje", "Amanhã", "Semana"}, week ? "Semana" : day.equals(today) ? "Hoje" : day.equals(today.plusDays(1)) ? "Amanhã" : "", pick -> {
            week = "Semana".equals(pick);
            day = "Amanhã".equals(pick) ? today.plusDays(1) : today;
            a.refresh();
        }));
        LinearLayout strip = Ui.row(a);
        LocalDate first = day.isBefore(today.plusDays(7)) ? today : day;
        for (int i = 0; i < 7; i++) strip.addView(cell(first.plusDays(i)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Ui.add(col, strip);
        LinearLayout events = Ui.column(a);
        col.addView(events);
        fill(events);
        return Ui.withFooter(a, root[0], Ui.wide(a, R.drawable.ic_add, "Novo lembrete", v -> TasksScreen.edit(a, core, null, day.isBefore(today) ? today : day)));
    }

    private View cell(LocalDate d) {
        boolean on = d.equals(day);
        LinearLayout c = Ui.column(a);
        c.setGravity(Gravity.CENTER);
        c.setMinimumHeight(Ui.dp(a, 60));
        if (on) c.setBackground(Ui.round(a, Ui.SURFACE, 12, 0));
        String full = d.getDayOfWeek().getDisplayName(TextStyle.FULL, PT);
        TextView l = Ui.text(a, full.substring(0, 1).toUpperCase(PT), 12, Ui.MUTED, false), n = Ui.text(a, String.valueOf(d.getDayOfMonth()), 16, on ? Ui.ACCENT : Ui.TEXT, true);
        l.setGravity(Gravity.CENTER); n.setGravity(Gravity.CENTER);
        c.addView(l); c.addView(n);
        c.setContentDescription(full + ", dia " + d.getDayOfMonth() + (on ? ", selecionado" : ""));
        c.setOnClickListener(v -> { day = d; week = false; a.refresh(); });
        return c;
    }

    private void fill(LinearLayout to) {
        final LocalDate from = day;
        final int days = week ? 7 : 1;
        if (!PhoneRead.calendar(a)) {
            to.addView(Ui.section(a, "Compromissos"));
            Ui.add(to, Ui.empty(a, "Sua agenda está fechada", "Com a sua permissão eu mostro os compromissos do celular. Só leio; não crio nem apago eventos.", "Permitir leitura",
                v -> PermissionCenter.ask(a, core, Manifest.permission.READ_CALENDAR)));
            reminders(to, from, days);
            return;
        }
        TextView wait = Ui.section(a, "Lendo a agenda…");
        to.addView(wait);
        core.ioThread.execute(() -> {
            List<Agenda.Event> all = null;
            try { all = PhoneRead.events(a, from, days); } catch (SecurityException e) { /* taken back while open: shown as an error below */ }
            final List<Agenda.Event> found = all;
            a.runOnUiThread(() -> {
                if (a.isDestroyed()) return;
                to.removeView(wait);
                if (found == null) { Ui.add(to, Ui.error(a, "Não consegui ler a agenda.", "Confira a permissão em Ajustes › Privacidade e permissões.", "Tentar de novo", v -> a.refresh())); reminders(to, from, days); return; }
                boolean any = false;
                for (int i = 0; i < days; i++) {
                    LocalDate d = from.plusDays(i);
                    List<Agenda.Event> l = Agenda.on(found, d, ZoneId.systemDefault());
                    if (l.isEmpty()) continue;
                    any = true;
                    to.addView(Ui.section(a, days == 1 ? "Compromissos" : Text.capitalize(d.getDayOfWeek().getDisplayName(TextStyle.FULL, PT)) + ", " + d.getDayOfMonth()));
                    for (int k = 0; k < l.size(); k++) to.addView(event(l.get(k), d, k));
                }
                if (!any) { to.addView(Ui.section(a, "Compromissos")); Ui.add(to, Ui.muted(a, days == 1 ? "Nada marcado para este dia." : "Nada marcado nos próximos sete dias.")); }
                reminders(to, from, days);
            });
        });
    }

    private static LocalTime time(long ms) { return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime(); }
    private static String clock(long ms) { LocalTime t = time(ms); return String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute()); }

    private View event(Agenda.Event e, LocalDate d, int index) {
        long start = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), end = d.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        String from = e.allDay || e.begin < start ? "" : clock(e.begin), to = e.end > end ? "" : e.end == end ? "24:00" : clock(e.end);
        String range = e.allDay || from.isEmpty() && to.isEmpty() ? "O dia todo" : from.isEmpty() ? "até " + to : to.isEmpty() ? "a partir de " + from : from + " – " + to;
        LinearLayout r = Ui.ruled(new Ui.Flat(a));
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 12));
        r.addView(Ui.metric(a, from.isEmpty() ? "" : from), new LinearLayout.LayoutParams(Ui.dp(a, 52), ViewGroup.LayoutParams.WRAP_CONTENT));
        View bar = new View(a);
        bar.setBackgroundColor(index % 2 == 0 ? Ui.ACCENT : Ui.theme.info);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Ui.dp(a, 3), ViewGroup.LayoutParams.MATCH_PARENT);
        bp.setMarginEnd(Ui.dp(a, 14));
        r.addView(bar, bp);
        LinearLayout t = Ui.stack(a);
        t.addView(Ui.label(a, e.title));
        t.addView(Ui.muted(a, range + (e.place.isEmpty() ? "" : " · " + e.place)));
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.setContentDescription(e.title + ", " + range + (e.place.isEmpty() ? "" : ", " + e.place));
        r.setFocusable(true);
        return r;
    }

    private void reminders(LinearLayout to, LocalDate from, int days) {
        List<Item> due = new ArrayList<>();
        for (Item i : core.ai.reminders.pending()) {
            if (i.due == null) continue;
            LocalDate d = Instant.ofEpochMilli(i.due).atZone(ZoneId.systemDefault()).toLocalDate();
            if (!d.isBefore(from) && d.isBefore(from.plusDays(days))) due.add(i);
        }
        if (due.isEmpty()) return;
        to.addView(Ui.section(a, "Lembretes"));
        for (Item i : due) to.addView(Ui.listRow(a, R.drawable.ic_bell, i.title, TasksScreen.when(i.due), v -> TasksScreen.edit(a, core, i, null)));
    }
}
