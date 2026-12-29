package tech.elonext.ai.app;

import android.content.Context;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import tech.elonext.ai.voice.SpeechOutput;
import tech.elonext.ai.voice.UtteranceOutput;
import tech.elonext.ai.voice.VoiceChoice;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The phone's own voice (TextToSpeech), used when the neural voice is not installed. Only a voice that works on the
 * device: if Portuguese exists only through the network, the answer is not sent out to be read and the owner is told.
 * Opening takes a moment, so what is asked meanwhile waits here. An engine that never opens or dies in the middle is
 * noticed by a check every few seconds; the assistant must not look like it is talking forever.
 */
final class SystemVoice implements UtteranceOutput.Engine {
    private static final int CHECK_MS = 3000, OPEN_CHECKS = 4;

    private static final class Said {
        final String text; final int pause; final float speed, volume;
        Said(String text, int pause, float speed, float volume) { this.text = text; this.pause = pause; this.speed = speed; this.volume = volume; }
    }

    private final Context context;
    private final AudioManager am;
    private final AudioFocusRequest focus;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Said> waiting = new LinkedHashMap<>();
    private final Set<String> asked = new LinkedHashSet<>();
    private TextToSpeech tts;
    private boolean ready, closed;
    private int silentChecks;
    private volatile UtteranceOutput output;
    private volatile SpeechOutput.Listener listener;

    /** Told once per answer when Android is going to swallow it, as in {@link AudioPlayer}. */
    private final java.util.function.Consumer<String> onUnheard;
    private boolean checked;

    private SystemVoice(Context c, Runnable onFocusLost, java.util.function.Consumer<String> onUnheard) {
        context = c; this.onUnheard = onUnheard;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(AudioPlayer.attrs())
            .setOnAudioFocusChangeListener(change -> { if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onFocusLost.run(); }).build();
    }

    static UtteranceOutput create(Context c, SpeechOutput.Listener l, Runnable onFocusLost, java.util.function.Consumer<String> onUnheard) {
        SystemVoice v = new SystemVoice(c, onFocusLost, onUnheard);
        UtteranceOutput o = new UtteranceOutput(v, l);
        v.listener = l; v.output = o;
        return o;
    }

    @Override public synchronized boolean speak(String id, String text, int pauseAfterMs, float speed, float volume) {
        if (closed) return false;
        if (tts == null) open();
        Said s = new Said(text, pauseAfterMs, speed, volume);
        String why = AudioPlayer.unheard(am, am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_FAILED);
        if (why != null && !checked) main.post(() -> onUnheard.accept(why));
        checked = true;
        silentChecks = 0;
        main.removeCallbacks(check); main.postDelayed(check, CHECK_MS);
        if (!ready) { waiting.put(id, s); return true; }
        if (say(id, s)) return true;
        List<String> others = new ArrayList<>(asked);
        drop();
        main.post(() -> { for (String o : others) output.finished(o); });
        return false;
    }

    private boolean say(String id, Said s) {
        Bundle p = new Bundle();
        p.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, s.volume);
        tts.setSpeechRate(s.speed);
        if (tts.speak(s.text, TextToSpeech.QUEUE_ADD, p, id) != TextToSpeech.SUCCESS) return false;
        asked.add(id);
        if (s.pause > 0) tts.playSilentUtterance(s.pause, TextToSpeech.QUEUE_ADD, id + "p");
        return true;
    }

    private void open() {
        final TextToSpeech[] mine = new TextToSpeech[1];
        mine[0] = new TextToSpeech(context, status -> main.post(() -> opened(mine[0], status == TextToSpeech.SUCCESS)));
        mine[0].setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { output.started(id); }
            @Override public void onDone(String id) { ended(id); }
            @Override @Deprecated public void onError(String id) { ended(id); }
            @Override public void onError(String id, int code) { ended(id); }
            @Override public void onStop(String id, boolean interrupted) { ended(id); }
        });
        tts = mine[0];
    }

    private void opened(TextToSpeech t, boolean ok) {
        List<String> lost = new ArrayList<>();
        String problem = null;
        synchronized (this) {
            if (closed || t != tts) return;
            if (!ok) problem = "A voz do aparelho não abriu. Confira em Configurações, Texto para voz.";
            else if (!portuguese(t)) problem = "Falta a voz em português neste aparelho. Baixe em Configurações, Texto para voz.";
            if (problem == null) {
                t.setAudioAttributes(AudioPlayer.attrs());
                ready = true;
                for (Map.Entry<String, Said> e : waiting.entrySet()) if (!lost.isEmpty() || !say(e.getKey(), e.getValue())) lost.add(e.getKey());
            } else { lost.addAll(waiting.keySet()); drop(); }
            waiting.clear();
        }
        if (problem != null) listener.onError(problem);
        for (String id : lost) output.finished(id);
    }

    private static boolean portuguese(TextToSpeech t) {
        Set<Voice> all = null;
        try { all = t.getVoices(); } catch (RuntimeException ignored) { }   // some engines fail here
        List<VoiceChoice.Voice> options = new ArrayList<>();
        if (all != null) for (Voice v : all) {
            Set<String> f = v.getFeatures();
            options.add(new VoiceChoice.Voice(v.getName(), v.getLocale().getLanguage(), v.getLocale().getCountry(), v.getQuality(), v.isNetworkConnectionRequired(),
                f == null || !f.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)));
        }
        VoiceChoice.Voice best = VoiceChoice.pick(options);
        if (best != null) for (Voice v : all) if (v.getName().equals(best.name)) return t.setVoice(v) == TextToSpeech.SUCCESS;
        if (t.setLanguage(new Locale("pt", "BR")) < TextToSpeech.LANG_AVAILABLE) return false;
        Voice v = null;
        try { v = t.getVoice(); } catch (RuntimeException ignored) { }
        return options.isEmpty() && (v == null || !v.isNetworkConnectionRequired());
    }

    private void ended(String id) {
        synchronized (this) { if (!asked.remove(id)) return; }
        output.finished(id);
    }

    /** Something was asked and the engine is silent: twice in a row (or an engine that never opened) means it is gone. */
    private final Runnable check = new Runnable() {
        @Override public void run() {
            List<String> lost = new ArrayList<>();
            boolean neverOpened;
            String heard = null;
            synchronized (SystemVoice.this) {
                if (closed || asked.isEmpty() && waiting.isEmpty()) return;
                boolean silent = !ready || !tts.isSpeaking();
                if (!silent) heard = asked.iterator().hasNext() ? asked.iterator().next() : null;     // an engine that does not report its starts
                silentChecks = silent ? silentChecks + 1 : 0;
                neverOpened = !ready;
                if (silentChecks < (ready ? 2 : OPEN_CHECKS)) main.postDelayed(this, CHECK_MS);
                else {
                    lost.addAll(asked); lost.addAll(waiting.keySet());
                    drop();
                }
            }
            if (heard != null) output.started(heard);
            if (lost.isEmpty()) return;
            listener.onError(neverOpened ? "A voz do aparelho não abriu." : "A voz do aparelho parou.");
            for (String id : lost) output.finished(id);
        }
    };

    /** Lets this engine go; the next answer opens another. */
    private void drop() {
        if (tts != null) { tts.shutdown(); tts = null; }
        ready = false; asked.clear(); waiting.clear();
    }

    @Override public synchronized void stop() {
        waiting.clear(); asked.clear(); checked = false;
        if (tts != null && ready) tts.stop();
        am.abandonAudioFocusRequest(focus);
    }

    @Override public boolean tellsStart() { return true; }

    @Override public synchronized void idle() { checked = false; am.abandonAudioFocusRequest(focus); }

    @Override public synchronized void close() { closed = true; main.removeCallbacks(check); drop(); }
}
