package tech.elonext.ai.app;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;

/** The message field: talk while it is empty, send when there is text, stop while an answer is coming. Always one action. */
final class Composer {
    final LinearLayout view;
    final EditText field;
    private final MainActivity a;
    private final ImageView action;
    private final java.util.function.Consumer<String> send;

    Composer(MainActivity a, String hint, boolean attach, java.util.function.Consumer<String> send) {
        this.a = a; this.send = send;
        view = Ui.row(a);
        view.setGravity(Gravity.BOTTOM);
        view.setBackground(Ui.round(a, Ui.FIELD, 19, Ui.FIELD_LINE));
        view.setPadding(Ui.dp(a, attach ? 2 : 14), Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4));
        if (attach) view.addView(Ui.plainIcon(a, R.drawable.ic_add, "Anexar imagem, vídeo ou documento", v -> a.attach()), new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48)));
        field = Ui.input(a, hint, true);
        field.setBackground(null);
        field.setMaxLines(5);
        field.setMinHeight(Ui.dp(a, 48));
        field.setPadding(Ui.dp(a, 4), Ui.dp(a, 12), Ui.dp(a, 4), Ui.dp(a, 12));
        view.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        action = Ui.iconButton(a, R.drawable.ic_mic, "Falar", true, v -> act());
        action.setBackground(new android.graphics.drawable.InsetDrawable(Ui.round(a, Ui.ACCENT, 21, 0), Ui.dp(a, 3)));
        view.addView(action, new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48)));
        field.addTextChangedListener(MainActivity.after(this::sync));
        field.setOnEditorActionListener((v, id, e) -> { if (id == EditorInfo.IME_ACTION_SEND) { act(); return true; } return false; });
        sync();
    }

    void sync() {
        boolean text = !text().isEmpty();
        action.setImageResource(a.busy() ? R.drawable.ic_stop : text ? R.drawable.ic_send : R.drawable.ic_mic);
        action.setContentDescription(a.busy() ? "Parar" : text ? "Enviar" : "Falar");
    }

    private String text() { return field.getText().toString().trim(); }

    private void act() {
        if (a.busy()) { a.stopAnswer(); return; }
        String t = text();
        if (t.isEmpty()) { a.talk(true); return; }
        field.setText("");
        send.accept(t);
    }
}
