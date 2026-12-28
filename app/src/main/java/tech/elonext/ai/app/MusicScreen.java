package tech.elonext.ai.app;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.AudioManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Música: media keys for whatever player Android has active. Android tells only whether something plays, never what. */
final class MusicScreen {
    private MusicScreen() {}

    static View build(MainActivity a) {
        AudioManager am = a.getSystemService(AudioManager.class);
        boolean playing = am != null && am.isMusicActive();
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        Ui.intro(col, "Seu áudio", "Controle o que o Android disponibilizar.");
        FrameLayout art = new FrameLayout(a);
        art.setBackground(Ui.round(a, Ui.SURFACE, 16, 0));
        art.addView(new Record(a), new FrameLayout.LayoutParams(Ui.dp(a, 160), Ui.dp(a, 160), Gravity.CENTER));
        ImageView note = Ui.glyph(a, R.drawable.ic_music, Ui.ACCENT);
        art.addView(note, new FrameLayout.LayoutParams(Ui.dp(a, 34), Ui.dp(a, 34), Gravity.CENTER));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 208));
        ap.topMargin = Ui.dp(a, 12);
        col.addView(art, ap);
        TextView t = Ui.title(a, "Tocador do dispositivo");
        t.setPadding(0, Ui.dp(a, 24), 0, Ui.dp(a, 4));
        col.addView(t);
        col.addView(Ui.text(a, playing ? "Tocando em outro aplicativo" : "Nenhuma faixa identificada", 15, Ui.MUTED, false));
        LinearLayout keys = Ui.row(a);
        keys.setGravity(Gravity.CENTER);
        keys.addView(side(a, am, R.drawable.ic_prev, "Faixa anterior", KeyEvent.KEYCODE_MEDIA_PREVIOUS, playing));
        ImageView main = Ui.iconButton(a, playing ? R.drawable.ic_pause : R.drawable.ic_play, playing ? "Pausar" : "Tocar", true, v -> key(a, am, playing ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY, playing));
        main.setBackground(Ui.round(a, Ui.ACCENT, 32, 0));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(Ui.dp(a, 64), Ui.dp(a, 64));
        mp.setMargins(Ui.dp(a, 28), 0, Ui.dp(a, 28), 0);
        keys.addView(main, mp);
        keys.addView(side(a, am, R.drawable.ic_next, "Próxima faixa", KeyEvent.KEYCODE_MEDIA_NEXT, playing));
        LinearLayout.LayoutParams kp = Ui.full();
        kp.topMargin = Ui.dp(a, 20); kp.bottomMargin = Ui.dp(a, 16);
        col.addView(keys, kp);
        Ui.add(col, Ui.wide(a, R.drawable.ic_music, "Abrir tocador", v -> {
            try { a.startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (ActivityNotFoundException | SecurityException e) { a.toast("Nenhum tocador de música respondeu. Abra o seu em Módulos › Aplicativos."); }
        }));
        col.addView(Ui.muted(a, "O nome da faixa e a duração não aparecem: o Android só os mostra a quem lê as notificações, e o ELONEXT não pede esse acesso."));
        return root[0];
    }

    private static View side(MainActivity a, AudioManager am, int icon, String name, int code, boolean on) {
        ImageView i = Ui.plainIcon(a, icon, on ? name : name + ", indisponível sem nada tocando", v -> key(a, am, code, true));
        i.setEnabled(on);
        i.setAlpha(on ? 1f : 0.4f);
        return i;
    }

    private static void key(MainActivity a, AudioManager am, int code, boolean active) {
        if (am == null) { a.toast("O serviço de áudio não respondeu."); return; }
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        a.later(() -> {
            if (!active && !am.isMusicActive()) a.toast("Nenhum tocador respondeu. Toque em Abrir tocador.");
            a.refresh();
        }, 900);
    }

    /** A record drawn with plain rings; it does not turn, because the app does not know what is playing. */
    private static final class Record extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Record(MainActivity a) { super(a); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas c) {
            float r = getWidth() / 2f;
            for (int i = 0; i < 9; i++) { p.setColor(i % 2 == 0 ? Ui.BG : Ui.SURFACE); c.drawCircle(r, r, r * (1 - i * 0.095f), p); }
        }
    }
}
