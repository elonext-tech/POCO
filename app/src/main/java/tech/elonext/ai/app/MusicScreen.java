package tech.elonext.ai.app;

import android.animation.ObjectAnimator;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** Música: media keys for whatever player Android has active. Android tells only whether something plays, never what: no
 * track, time or progress is invented, and the record turns only while there is sound. */
final class MusicScreen {
    private MusicScreen() {}

    private static boolean playing(AudioManager am) { Core c = Core.existing(); return AudioPlayer.othersPlaying(am, c != null && c.voice().speaking()); }

    static View build(MainActivity a) {
        AudioManager am = a.getSystemService(AudioManager.class);
        boolean playing = am != null && playing(am);
        View[] root = new View[1];
        LinearLayout col = a.page(root);
        Ui.intro(col, null, "Controle o que está tocando no celular.");
        FrameLayout art = new FrameLayout(a);
        art.setBackground(Ui.round(a, Ui.SURFACE, 22, Ui.LINE));
        art.addView(new Record(a, am, playing), new FrameLayout.LayoutParams(Ui.dp(a, 152), Ui.dp(a, 152), Gravity.CENTER));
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
            catch (ActivityNotFoundException | SecurityException e) { a.toast("Nenhum tocador de música respondeu. Abra o seu em Capacidades › Aplicativos."); }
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
            if (!active && !playing(am)) a.toast("Nenhum tocador respondeu. Toque em Abrir tocador.");
            a.refresh();
        }, 900);
    }

    /** Turns while Android says that something plays; a player that starts or stops elsewhere draws the screen again. */
    private static final class Record extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final MainActivity a;
        private final AudioManager am;
        private final boolean playing;
        private ObjectAnimator turn;
        private final AudioManager.AudioPlaybackCallback changed = new AudioManager.AudioPlaybackCallback() {
            @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> now) {
                a.later(() -> { if (isAttachedToWindow() && playing(am) != playing) a.refresh(); }, 400);
            }
        };

        Record(MainActivity a, AudioManager am, boolean playing) {
            super(a);
            this.a = a; this.am = am; this.playing = playing;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (am != null) am.registerAudioPlaybackCallback(changed, null); }
        @Override protected void onDetachedFromWindow() { if (am != null) am.unregisterAudioPlaybackCallback(changed); super.onDetachedFromWindow(); }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            if (turn != null) { turn.cancel(); turn = null; }
            if (!visible || !playing || a.still()) return;
            turn = ObjectAnimator.ofFloat(this, ROTATION, 0, 360);
            turn.setDuration(15_000); turn.setInterpolator(new LinearInterpolator()); turn.setRepeatCount(ObjectAnimator.INFINITE);
            turn.start();
        }

        @Override protected void onDraw(Canvas c) {
            float r = getWidth() / 2f, k = r / 73;
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF15242B); c.drawCircle(r, r, r, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(k * 1.2f); p.setColor(0xFF253841);
            for (float x = 30; x < 73; x += 6) c.drawCircle(r, r, x * k, p);
            p.setColor(0xFF849FA7); p.setStrokeWidth(k); c.drawCircle(r, r, r - k / 2, p);
            p.setColor(0x33FFFFFF); p.setStrokeWidth(k * 30); c.drawArc(r - 50 * k, r - 50 * k, r + 50 * k, r + 50 * k, -60, 22, false, p);   // the light that shows it turning
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFC58B70); c.drawCircle(r, r, 24 * k, p);
            p.setColor(0xFFBB6740); c.drawCircle(r, r, 23 * k, p);
            p.setColor(0xFFFA995E); c.drawCircle(r, r, 15 * k, p);
            p.setColor(0xFF0C1415); c.drawCircle(r, r, 5 * k, p);
        }
    }
}
