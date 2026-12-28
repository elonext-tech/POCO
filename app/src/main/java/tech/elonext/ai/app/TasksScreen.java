package tech.elonext.ai.app;

import android.Manifest;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.os.Build;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tech.elonext.ai.agent.Notes.Note;
import tech.elonext.ai.agent.Reminders.Item;
import tech.elonext.ai.util.Text;

/** Notas e tarefas: the same store the conversation writes to ("me lembra de…", "anota que…"), edited by hand. */
final class TasksScreen {
    private TasksScreen() {}

    static boolean notes;

    static View build(MainActivity a, Core core) {
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        Ui.intro(col, "Organize seu dia.", "Tudo o que você precisa lembrar.");
        Ui.add(col, Ui.segmented(a, new String[] {"Tarefas", "Notas"}, notes ? "Notas" : "Tarefas", p -> { notes = "Notas".equals(p); a.refresh(); }));
        if (notes) notes(a, core, col); else tasks(a, core, col);
        return Ui.withFooter(a, root[0], Ui.wide(a, R.drawable.ic_add, notes ? "Nova nota" : "Nova tarefa", v -> create(a, core)));
    }

    static void create(MainActivity a, Core core) { if (notes) note(a, core, null); else edit(a, core, null, null); }

    static String when(Long due) {
        if (due == null) return "Sem horário";
        LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(due), ZoneId.systemDefault());
        LocalDate today = LocalDate.now(), d = t.toLocalDate();
        String clock = t.format(DateTimeFormatter.ofPattern("HH:mm"));
        return d.equals(today) ? "Hoje, " + clock : d.equals(today.plusDays(1)) ? "Amanhã, " + clock : t.format(DateTimeFormatter.ofPattern(d.getYear() == today.getYear() ? "d 'de' MMM, HH:mm" : "dd/MM/yyyy, HH:mm", new Locale("pt", "BR")));
    }

    private static void tasks(MainActivity a, Core core, LinearLayout col) {
        List<Item> all = core.ai.reminders.pending(), today = new ArrayList<>(), later = new ArrayList<>(), open = new ArrayList<>();
        long end = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        boolean timed = false;
        for (Item i : all) { (i.due == null ? open : i.due < end ? today : later).add(i); timed |= i.due != null; }
        if (timed && !Reminders.canNotify(a))
            Ui.add(col, Ui.card(a, Ui.body(a, "Sem permissão de notificação, os lembretes vencem sem aviso."), Ui.actions(a, Ui.secondary(a, "Permitir notificações", v -> PermissionCenter.ask(a, core, Manifest.permission.POST_NOTIFICATIONS)))));
        group(a, core, col, "Hoje", today);
        group(a, core, col, "Próximas", later);
        group(a, core, col, "Sem horário", open);
        if (all.isEmpty()) Ui.add(col, Ui.empty(a, "Nenhuma tarefa pendente", "Crie aqui ou diga \"me lembra de ligar para a Ana amanhã às 9\".", null, null));
        List<Item> done = core.ai.reminders.done(10);
        if (done.isEmpty()) return;
        col.addView(Ui.section(a, "Concluídas"));
        for (Item i : done) {
            View check = Ui.glyph(a, R.drawable.ic_check, Ui.theme.success);
            check.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22)));
            LinearLayout r = Ui.listRow(a, R.drawable.ic_task, i.title, "Concluída", check, v -> Ui.dialog(a).setTitle(i.title)
                .setPositiveButton("Reabrir", (d, w) -> { core.ai.reminders.reopen(i.id); Reminders.schedule(a); a.refresh(); }).setNegativeButton("Fechar", null).show());
            col.addView(r);
        }
    }

    private static void group(MainActivity a, Core core, LinearLayout col, String name, List<Item> items) {
        if (items.isEmpty()) return;
        col.addView(Ui.section(a, name));
        for (Item i : items) col.addView(Ui.listRow(a, i.due == null ? R.drawable.ic_task : R.drawable.ic_bell, i.title, when(i.due), v -> Ui.dialog(a).setTitle(i.title).setItems(new String[] {"Concluir", "Editar", "Excluir"}, (d, w) -> {
            if (w == 1) { edit(a, core, i, null); return; }
            if (w == 0) { core.ai.reminders.complete(i.id); Reminders.schedule(a); a.refresh(); a.toast("Tarefa concluída."); return; }
            Ui.confirm(a, "Excluir a tarefa?", "\"" + i.title + "\" sai da lista e o aviso é cancelado.", "Excluir", () -> { core.ai.reminders.cancel(i.id); Reminders.schedule(a); a.refresh(); });
        }).show()));
    }

    /** Creates or changes a task. The time is optional; with it, Android warns at that moment. */
    static void edit(MainActivity a, Core core, Item old, LocalDate day) {
        LinearLayout box = Ui.column(a);
        box.setPadding(Ui.dp(a, 24), Ui.dp(a, 12), Ui.dp(a, 24), 0);
        EditText title = Ui.input(a, "O que você precisa lembrar?", false);
        title.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        if (old != null) title.setText(old.title);
        Ui.add(box, title);
        LocalDateTime[] at = {old != null && old.due != null ? LocalDateTime.ofInstant(Instant.ofEpochMilli(old.due), ZoneId.systemDefault()) : null};
        Button time = Ui.secondary(a, "", null), none = Ui.tertiary(a, "Sem horário", null);
        Runnable show = () -> {
            time.setText(at[0] == null ? "Escolher dia e hora" : when(millis(at[0])));
            none.setVisibility(at[0] == null ? View.GONE : View.VISIBLE);
        };
        none.setOnClickListener(v -> { at[0] = null; show.run(); });
        time.setOnClickListener(v -> {
            LocalDateTime s = at[0] != null ? at[0] : (day == null ? LocalDate.now() : day).atTime(LocalDateTime.now().plusHours(1).getHour(), 0);
            DatePickerDialog d = new DatePickerDialog(a, Ui.dialogTheme(), (p, y, m, dd) -> new TimePickerDialog(a, Ui.dialogTheme(), (tp, h, min) -> { at[0] = LocalDateTime.of(y, m + 1, dd, h, min); show.run(); }, s.getHour(), s.getMinute(), true).show(),
                s.getYear(), s.getMonthValue() - 1, s.getDayOfMonth());
            d.getDatePicker().setMinDate(System.currentTimeMillis() - 1000);
            d.show();
        });
        show.run();
        Ui.add(box, Ui.actions(a, time, none));
        android.app.AlertDialog dialog = Ui.dialog(a).setTitle(old == null ? "Nova tarefa" : "Editar tarefa").setView(box).setPositiveButton("Salvar", null).setNegativeButton("Cancelar", null).create();
        dialog.show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String t = Text.clip(title.getText().toString().trim(), 200);
            Long due = at[0] == null ? null : millis(at[0]);
            if (t.isEmpty()) { title.setError("Escreva a tarefa."); return; }
            if (due != null && due <= System.currentTimeMillis() && (old == null || !due.equals(old.due))) { a.toast("Esse horário já passou. Escolha outro."); return; }
            if (old == null) core.ai.reminders.create(t, due, "usuário:app"); else core.ai.reminders.edit(old.id, t, due);
            Reminders.schedule(a);
            dialog.dismiss();
            a.refresh();
            if (due != null && !Reminders.canNotify(a) && Build.VERSION.SDK_INT >= 33) PermissionCenter.ask(a, core, Manifest.permission.POST_NOTIFICATIONS);
        });
    }

    private static long millis(LocalDateTime t) { return t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(); }

    private static void notes(MainActivity a, Core core, LinearLayout col) {
        List<Note> all = core.ai.notes().all();
        if (all.isEmpty()) { Ui.add(col, Ui.empty(a, "Nenhuma nota ainda", "Escreva aqui ou diga \"anota que\" e o que quer guardar.", null, null)); return; }
        java.util.Map<String, List<Note>> by = new java.util.LinkedHashMap<>();
        for (Note n : all) by.computeIfAbsent(n.free() ? "Notas" : Text.capitalize(n.list), k -> new ArrayList<>()).add(n);
        for (java.util.Map.Entry<String, List<Note>> g : by.entrySet()) {
            col.addView(Ui.section(a, g.getKey()));
            for (Note n : g.getValue()) {
                String when = when(n.created);
                col.addView(Ui.listRow(a, n.free() ? R.drawable.ic_note : R.drawable.ic_check, Text.clip(n.text, 120), n.free() ? when.substring(0, when.lastIndexOf(',')) : null, v -> note(a, core, n)));
            }
        }
    }

    private static void note(MainActivity a, Core core, Note old) {
        LinearLayout box = Ui.column(a);
        box.setPadding(Ui.dp(a, 24), Ui.dp(a, 12), Ui.dp(a, 24), 0);
        EditText text = Ui.input(a, "Escreva sua nota", true);
        text.setMinLines(4); text.setGravity(android.view.Gravity.TOP);
        if (old != null) text.setText(old.text);
        Ui.add(box, text);
        android.app.AlertDialog.Builder b = Ui.dialog(a).setTitle(old == null ? "Nova nota" : "Editar nota").setView(box).setPositiveButton("Salvar", null).setNegativeButton("Cancelar", null);
        if (old != null) b.setNeutralButton("Excluir", (d, w) -> Ui.confirm(a, "Excluir a nota?", "Não dá para desfazer.", "Excluir", () -> { core.ai.notes().delete(old.id); a.refresh(); }));
        android.app.AlertDialog dialog = b.create();
        dialog.show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String t = text.getText().toString().trim();
            if (t.isEmpty()) { text.setError("Escreva a nota."); return; }
            String refused = old == null ? core.ai.notes().write(t) : core.ai.notes().edit(old.id, t);
            if (refused != null) { text.setError(refused); return; }
            dialog.dismiss();
            a.refresh();
        });
    }
}
