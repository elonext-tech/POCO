package tech.elonext.ai.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.voice.VoiceInteractionSession;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.util.Text;

/**
 * The assistant gesture: a small bar at the bottom that listens at once, over whatever the owner was doing (which keeps
 * receiving touches). What is on the screen is not requested from Android: looking at it is another command, with its
 * own permission. The answer appears here and is spoken; the bar leaves when the conversation ends.
 */
final class AssistantSession extends VoiceInteractionSession {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Core core;
    private TextView state, said;
    private View card;
    private boolean showing;
    private String lastState = "";
    private final Runnable leave = this::hide;

    AssistantSession(Context c) { super(c); core = Core.get(c); }

    @Override public void onCreate() { super.onCreate(); setDisabledShowContext(SHOW_WITH_ASSIST | SHOW_WITH_SCREENSHOT); }

    @Override public View onCreateContentView() {
        Context c = getContext();
        Ui.apply(Ui.choose(c, core.prefs.getString("theme", "escuro")));
        state = Ui.label(c, "Ouvindo…");
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        said = Ui.text(c, "", 15, Ui.TEXT, false);
        said.setMaxLines(6);
        said.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout col = Ui.column(c);
        int p = Ui.dp(c, 16);
        col.setPadding(p, p, p, p);
        col.setBackground(Ui.round(c, Ui.SURFACE, 14, Ui.LINE));
        col.addView(state);
        col.addView(said);
        Ui.add(col, Ui.actions(c, Ui.button(c, "Abrir", false, v -> openApp()), Ui.button(c, "Fechar", false, v -> { core.voice().interrupt(); hide(); })));
        FrameLayout root = new FrameLayout(c);
        root.setFitsSystemWindows(true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lp.setMargins(p, p, p, p);
        root.addView(col, lp);
        card = col;
        return root;
    }

    private void big(boolean yes) { if (card != null) card.setVisibility(yes ? View.VISIBLE : View.GONE); }

    /** Only the bar takes touches; the app behind goes on. */
    @Override public void onComputeInsets(Insets out) {
        super.onComputeInsets(out);
        if (card == null) return;
        int[] at = new int[2];
        card.getLocationInWindow(at);
        out.contentInsets.top = at[1];
        out.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
        if (card.getVisibility() != View.VISIBLE) out.touchableRegion.setEmpty();
        else out.touchableRegion.set(new Rect(at[0], at[1], at[0] + card.getWidth(), at[1] + card.getHeight()));
    }

    @Override public void onShow(Bundle args, int flags) {
        super.onShow(args, flags);
        showing = true; lastState = "";
        big(true);
        main.removeCallbacks(leave);
        said.setText("");
        VoiceStack voice = core.voice();
        if (!VoiceService.mayListen(getContext())) { state.setText("Preciso do microfone. Toque em Abrir para permitir."); return; }
        if (!voice.canHear()) { state.setText("Ainda não consigo ouvir. Toque em Abrir para resolver ou escrever."); return; }
        state.setText("Um instante…");
        big(!GhostOverlay.on(getContext()));   // the capsule says the state: nothing big opens by itself
        voice.addView(view);
        // With the service the conversation has its notification, and goes on if this bar leaves to open an app.
        try { VoiceService.start(getContext(), true); }
        catch (IllegalStateException | SecurityException e) {
            voice.control(() -> { try { voice.openSession(); } catch (RuntimeException | UnsatisfiedLinkError x) { voice.failed("Não consegui ouvir agora."); } });
        }
    }

   

    private void openApp() {
        startAssistantActivity(new Intent(getContext(), MainActivity.class).putExtra("screen", VoiceService.mayListen(getContext()) ? "conversa" : "voz"));
        hide();
    }

    @Override public void onHide() {
        super.onHide();
        showing = false;
        main.removeCallbacks(leave);
        VoiceStack v = core.voice();
        v.removeView(view);
        v.endSession();     // an answer being spoken finishes; the microphone does not stay open behind a closed bar
    }

    private final VoiceStack.View view = new VoiceStack.View() {
        private void ui(Runnable r) { main.post(() -> { if (showing) r.run(); }); }
        @Override public void onState(String st) {
            ui(() -> {
                String s = brief(st);
                main.removeCallbacks(leave);
                if (s == null) { if (!lastState.isEmpty()) main.postDelayed(leave, 4000); return; }   // over: time to read, then it leaves
                lastState = s;
                state.setText(s);
            });
        }
        @Override public void onUser(String t) { ui(() -> said.setText(Text.clip(t, 200))); }
        @Override public void onAnswer(Response r) { ui(() -> { said.setText(Text.clip(r.text, 400)); if (!core.voice().spokenAnswers() && !MainActivity.waits(r)) big(true); }); }   // an answer in text only has to be read
        @Override public void onError(String m) { ui(() -> { said.setText(m); big(true); }); }
    };

    /** The state in two words, or null when the voice is at rest. */
    static String brief(String st) {
        if (st.startsWith("microfone mudo")) return "Não estou ouvindo";
        if (st.startsWith("abrindo") || st.startsWith("reconectando")) return "Um instante…";
        if (st.startsWith("pensando")) return "Pensando…";
        if (st.startsWith("falando")) return st.endsWith(VoiceStack.PHONE_VOICE) ? "Falando com a voz do celular…" : "Falando…";
        if (st.startsWith("não respondi")) return "Não entendi. Pode repetir?";
        if (st.contains("ouvindo") || st.contains("conversa aberta")) return "Ouvindo…";
        return null;
    }
}
