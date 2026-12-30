package tech.elonext.ai.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;
import java.util.LinkedHashMap;
import java.util.Map;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.util.Json;

/**
 * Só no APK de teste: "fala" entra no ponto em que a transcrição entrega o texto, sem abrir tela nenhuma, então o que o Android
 * permite ou recusa é o mesmo de um pedido falado. "estado" conta o que o aplicativo afirma de si, para o teste comparar com o
 * que o Android diz. Protegida por DUMP no manifesto: só o sistema e o ADB alcançam. Os tempos saem no registro ELX-PROVA.
 */
public final class TestProbe extends BroadcastReceiver {
    static final String TAG = "ELX-PROVA";
    private static VoiceStack watched;
    /** Só o que o próprio teste pediu vai para o registro; nunca uma conversa de quem usa o aplicativo. */
    private static volatile String asked;
    private static volatile long since;
    private static volatile boolean heard;

    @Override public void onReceive(Context c, Intent i) {
        Core core = Core.get(c);
        VoiceStack v = core.voice();
        String said = i.getStringExtra("fala");
        if (said != null && !said.trim().isEmpty()) {
            watch(v);
            asked = i.getStringExtra("id") == null ? "0" : i.getStringExtra("id");
            since = SystemClock.elapsedRealtime(); heard = false;
            note("pedido", null);
            v.reply(said.trim());
        }
        if (isOrderedBroadcast()) setResultData(Json.write(state(c, core, v)));
    }

    private static Map<String, Object> state(Context c, Core core, VoiceStack v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("versao", (long) BuildConfig.VERSION_CODE);
        m.put("estado", v.state().name());
        m.put("etapa", v.stage());
        m.put("continua", v.handsFree());
        m.put("conversa", v.sessionOpen());
        m.put("microfone", v.listening());
        m.put("mudo", v.muted());
        m.put("falando", v.speaking());
        m.put("ouve", v.canHear());
        m.put("ouve_o_nome", v.canBeCalled());
        m.put("voz_propria", v.speechInstalled());
        m.put("visivel", ElxApp.visible);
        m.put("assistente", AssistantService.active());
        m.put("sobrepor", GhostOverlay.allowed(c));
        m.put("pode_abrir", Launcher.allowed(c));
        m.put("configurado", core.prefs.getBoolean("setup_done", false));
        m.put("preparando", core.factory.busy());
        m.put("memorias", core.ai.memory.size());
        m.put("lembretes", (long) core.ai.reminders.pending().size());
        m.put("nome", core.ai.personality().ownerTreatment);
        m.put("modo_seguro", core.safeMode);
        m.put("quedas", (long) core.crashes.recent().size());
        return m;
    }

    private static synchronized void watch(VoiceStack v) {
        if (watched == v) return;
        watched = v;
        v.addView(new VoiceStack.View() {
            @Override public void onStage(String s) { if ("executando".equals(s)) note("acao", null); }
            @Override public void onAnswer(Response r) { note("resposta", r.route.name() + "|" + r.intent + "|" + r.text.replace('\n', ' ')); }
            @Override public void onSpeakLevel(float rms) { if (!heard && rms > 0.01f) { heard = true; note("som", null); } }
            @Override public void onError(String m) { note("erro", m); }
        });
    }

    private static void note(String what, String text) {
        if (asked == null) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", asked); m.put("evento", what); m.put("ms", SystemClock.elapsedRealtime() - since);
        if (text != null) m.put("texto", text.length() > 600 ? text.substring(0, 600) : text);
        Log.i(TAG, Json.write(m));
    }
}
