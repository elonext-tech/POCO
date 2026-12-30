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
import tech.elonext.ai.voice.VoiceManner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The phone's own voice (TextToSpeech), used when the neural voice is not installed: the best Portuguese one on the
 * device, with the pitch and pace of the chosen profile. A voice that fails gives its place to the next, of the same
 * engine and then of the other engines of the phone, and the same sentence is said again: an answer is never lost while
 * something can say it. If Portuguese exists only through the network, it is used only with the owner's permission.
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
    private final Map<String, Said> asked = new LinkedHashMap<>();
    private TextToSpeech tts;
    private boolean ready, closed;
    private int silentChecks;
    private volatile UtteranceOutput output;
    private volatile SpeechOutput.Listener listener;

    /** Told once per answer when Android is going to swallow it, as in {@link AudioPlayer}. */
    private final java.util.function.Consumer<String> onUnheard;
    private boolean checked;
    private final java.util.function.Supplier<VoiceManner> manner;
    private final java.util.function.BooleanSupplier network;
    /** Voices, as "engine/voice", and engines that failed since this was opened. */
    private final Set<String> failed = new LinkedHashSet<>();
    /** Engine and voice in use, in the way Android names them; null engine is the owner's default. */
    private String engine, voice = "";
    /** Sentences given to a voice that failed are told apart from the same ones given to the next. */
    private int round;

    private SystemVoice(Context c, Runnable onFocusLost, java.util.function.Consumer<String> onUnheard, java.util.function.Supplier<VoiceManner> manner, java.util.function.BooleanSupplier network, Levels levels) {
        this.levels = levels;
        context = c; this.onUnheard = onUnheard; this.manner = manner; this.network = network;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(AudioPlayer.attrs())
            .setOnAudioFocusChangeListener(change -> { if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onFocusLost.run(); }).build();
    }

    static UtteranceOutput create(Context c, SpeechOutput.Listener l, Runnable onFocusLost, java.util.function.Consumer<String> onUnheard,
            java.util.function.Supplier<VoiceManner> manner, java.util.function.BooleanSupplier network, Levels levels) {
        SystemVoice v = new SystemVoice(c, onFocusLost, onUnheard, manner, network, levels);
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
        if (!say(id, s)) { asked.put(id, s); next(); }
        return true;
    }

    /**
     * The voice in use failed: another one says what was not said, from the sentence that failed on. The voices of this
     * engine first, then the other engines; with none left, the owner is told and the answer stays on the screen.
     */
    private void next() {
        failed.add(engine + "/" + voice);
        Map<String, Said> again = new LinkedHashMap<>(asked);
        again.putAll(waiting);
        round++;
        if (tts != null && ready) { tts.stop(); if (choose(tts)) { if (sayAll(again)) return; next(); return; } }
        for (String e : engines) if (!failed.contains(e)) {
            drop(); engine = e; waiting.putAll(again); open();
            silentChecks = 0; main.removeCallbacks(check); main.postDelayed(check, CHECK_MS);
            return;
        }
        if (!anyPortuguese && !foreign.isEmpty()) {     // no engine speaks as in Brazil
            anyPortuguese = true;
            for (String e : foreign) { failed.remove(e); failed.remove(e + "/"); if (!engines.contains(e)) engines.add(e); }
            drop(); engine = foreign.get(0); waiting.putAll(again); open();
            silentChecks = 0; main.removeCallbacks(check); main.postDelayed(check, CHECK_MS);
            return;
        }
        List<String> lost = new ArrayList<>(again.keySet());
        String why = problem;
        drop(); engine = null; engines.clear(); failed.clear(); problem = null; foreign.clear(); anyPortuguese = false;       // the next answer tries everything again
        main.post(() -> { listener.onError(why == null ? "A voz do celular parou. A resposta está escrita na tela." : why); for (String o : lost) output.finished(o); });
    }

    /** False when one of them was refused; nothing of what was asked is forgotten. */
    private boolean sayAll(Map<String, Said> all) {
        asked.clear(); waiting.clear(); asked.putAll(all);
        silentChecks = 0; main.removeCallbacks(check); if (!all.isEmpty()) main.postDelayed(check, CHECK_MS);
        for (Map.Entry<String, Said> e : all.entrySet()) if (!say(e.getKey(), e.getValue())) return false;
        return true;
    }

    // ---------------------------------------------------------------- the sound as it is

    /** Loudness (RMS, 0 to 1) of what this engine is playing now. */
    interface Levels { void onLevel(float rms); }
    private final Levels levels;
    private static final int BLOCK_MS = 50;

    /** Measures the sound the engine hands over, one number for each 50 ms. A format it does not know gives nothing. */
    private static final class Meter {
        private final int format, block; private final List<Float> rms = new ArrayList<>();
        private double sum; private int n, held = -1;
        Meter(int rate, int format, int channels) { this.format = format; block = Math.max(1, rate * Math.max(1, channels) * BLOCK_MS / 1000); }
        void add(byte[] b) {
            if (format == android.media.AudioFormat.ENCODING_PCM_16BIT) for (byte x : b) {     // a sample may be cut between two deliveries
                if (held < 0) held = x & 255; else { one((short) (held | x << 8) / 32768f); held = -1; }
            } else if (format == android.media.AudioFormat.ENCODING_PCM_8BIT) for (byte x : b) one(((x & 255) - 128) / 128f);
        }
        private void one(float v) { sum += v * v; if (++n == block) { rms.add((float) Math.sqrt(sum / n)); sum = 0; n = 0; } }
    }
    private final Map<String, Meter> meters = new LinkedHashMap<>();
    private String playing; private long since; private boolean moved;

    private void sounds(String id) {
        synchronized (meters) { playing = id; since = android.os.SystemClock.elapsedRealtime(); }
        main.removeCallbacks(follow); main.post(follow);
    }

    /** Follows the sentence being played. Past what was measured there is no level to tell: nothing is made up. */
    private final Runnable follow = new Runnable() {
        @Override public void run() {
            float now;
            synchronized (meters) {
                if (playing == null) return;
                Meter m = meters.get(playing);
                int at = (int) ((android.os.SystemClock.elapsedRealtime() - since) / BLOCK_MS);
                if (m == null || at >= m.rms.size()) now = 0; else now = m.rms.get(at);
                if (now == 0 && !moved) now = -1; else moved = now > 0;
            }
            if (now >= 0) levels.onLevel(now);
            main.postDelayed(this, BLOCK_MS);
        }
    };

    /** This sentence, or all of them when null, is not being played any more. */
    private void quiet(String id) {
        boolean tell;
        synchronized (meters) {
            if (id == null) meters.clear(); else meters.remove(id);
            if (id != null && !id.equals(playing)) return;
            playing = null; tell = moved; moved = false;
        }
        main.removeCallbacks(follow);
        if (tell) levels.onLevel(0);
    }

    /** Engines of this phone, the default first. Filled when the first one opens. */
    private final List<String> engines = new ArrayList<>();
    private String problem;
    /** Brazilian Portuguese is looked for in every engine first; the engines that only have another Portuguese wait here. */
    private final List<String> foreign = new ArrayList<>();
    private boolean anyPortuguese;

    private boolean say(String id, Said s) {
        Bundle p = new Bundle();
        p.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, s.volume);
        VoiceManner m = manner.get();
        tts.setSpeechRate(s.speed * m.pace);
        tts.setPitch(m.pitch);
        if (tts.speak(s.text, TextToSpeech.QUEUE_ADD, p, round + ":" + id) != TextToSpeech.SUCCESS) return false;
        asked.put(id, s);
        if (s.pause > 0) tts.playSilentUtterance(s.pause, TextToSpeech.QUEUE_ADD, "pausa");
        return true;
    }

    private void open() {
        final TextToSpeech[] mine = new TextToSpeech[1];
        mine[0] = new TextToSpeech(context, status -> main.post(() -> opened(mine[0], status == TextToSpeech.SUCCESS)), engine == null || engine.isEmpty() ? null : engine);
        mine[0].setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { String now = mine(id); if (now != null) { output.started(now); sounds(id); } }
            @Override public void onBeginSynthesis(String id, int rate, int format, int channels) { if (mine(id) != null) synchronized (meters) { meters.put(id, new Meter(rate, format, channels)); } }
            @Override public void onAudioAvailable(String id, byte[] audio) { synchronized (meters) { Meter m = meters.get(id); if (m != null) m.add(audio); } }
            @Override public void onDone(String id) { ended(id); }
            @Override @Deprecated public void onError(String id) { broke(id); }
            @Override public void onError(String id, int code) { broke(id); }
            @Override public void onStop(String id, boolean interrupted) { ended(id); }
        });
        tts = mine[0];
    }

    private synchronized void opened(TextToSpeech t, boolean ok) {
        if (closed || t != tts) return;
        if (engine == null) {
            String usual = null;
            try { usual = t.getDefaultEngine(); for (TextToSpeech.EngineInfo e : t.getEngines()) if (!e.name.equals(usual)) engines.add(e.name); } catch (RuntimeException e) { /* only the default */ }
            engine = usual == null ? "" : usual;
        }
        if (ok && choose(t)) {
            t.setAudioAttributes(AudioPlayer.attrs());
            ready = true; problem = null;
            if (!sayAll(new LinkedHashMap<>(waiting))) next();
            return;
        }
        if (problem == null && !foreign.contains(engine)) problem = ok ? "Falta a voz em português neste celular. Baixe em Configurações, Texto para voz." : "A voz do celular não abriu. Confira em Configurações, Texto para voz.";
        failed.add(engine);
        voice = "";
        next();
    }

    /** The best voice of this engine that did not fail yet. */
    private boolean choose(TextToSpeech t) {
        Set<Voice> all = null;
        try { all = t.getVoices(); } catch (RuntimeException ignored) { }   // some engines fail here
        List<VoiceChoice.Voice> options = new ArrayList<>();
        if (all != null) for (Voice v : all) {
            Set<String> f = v.getFeatures();
            options.add(new VoiceChoice.Voice(v.getName(), v.getLocale().getLanguage(), v.getLocale().getCountry(), v.getQuality(), v.isNetworkConnectionRequired(),
                f == null || !f.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)));
        }
        String mine = null;
        try { Voice v = t.getDefaultVoice(); if (v != null) mine = v.getName(); } catch (RuntimeException ignored) { }
        for (VoiceChoice.Voice best : VoiceChoice.ranked(options, network.getAsBoolean(), mine, Locale.getDefault().getCountry())) {
            if (!anyPortuguese && !VoiceChoice.brazilian(best) && !(best.name.equals(mine) && VoiceChoice.mine(best, Locale.getDefault().getCountry()))) { if (!failed.contains(engine + "/" + best.name) && !foreign.contains(engine)) foreign.add(engine); continue; }
            if (failed.contains(engine + "/" + best.name)) continue;
            for (Voice v : all) if (v.getName().equals(best.name) && t.setVoice(v) == TextToSpeech.SUCCESS) { voice = best.name; return true; }
            failed.add(engine + "/" + best.name);
        }
        if (VoiceChoice.onlyNetwork(options) && !network.getAsBoolean()) { problem = "A voz em português deste celular usa a internet. Libere em Ajustes › Voz e personalidade › Voz e fala ou baixe uma voz."; return false; }
        if (failed.contains(engine + "/") || !options.isEmpty()) return false;     // no list of voices: only the language can be asked
        voice = "";
        int has = t.setLanguage(new Locale("pt", "BR"));
        if (has < TextToSpeech.LANG_AVAILABLE) return false;
        if (has < TextToSpeech.LANG_COUNTRY_AVAILABLE && !anyPortuguese) { if (!foreign.contains(engine)) foreign.add(engine); return false; }
        Voice v = null;
        try { v = t.getVoice(); } catch (RuntimeException ignored) { }
        return v == null || network.getAsBoolean() || !v.isNetworkConnectionRequired();
    }

    private void ended(String tagged) {
        quiet(tagged);
        String id = mine(tagged);
        synchronized (this) { if (id == null || asked.remove(id) == null) return; }
        output.finished(id);
    }

    private void broke(String tagged) { quiet(tagged); main.post(() -> { synchronized (this) { String id = mine(tagged); if (!closed && id != null && asked.containsKey(id)) next(); } }); }

    /** The sentence, when it was given to the voice in use now; null for a pause or an older one. */
    private synchronized String mine(String tagged) { String now = round + ":"; return tagged != null && tagged.startsWith(now) ? tagged.substring(now.length()) : null; }

    /** What is speaking: engine and voice, for the diagnostics. */
    synchronized String using() { return ready ? engine + "/" + voice : ""; }

    /** Something was asked and the engine is silent: twice in a row (or an engine that never opened) means it is gone. */
    private final Runnable check = new Runnable() {
        @Override public void run() {
            String heard = null;
            synchronized (SystemVoice.this) {
                if (closed || asked.isEmpty() && waiting.isEmpty()) return;
                boolean silent = !ready || !tts.isSpeaking();
                if (!silent) heard = asked.isEmpty() ? null : asked.keySet().iterator().next();     // an engine that does not report its starts
                silentChecks = silent ? silentChecks + 1 : 0;
                if (silentChecks < (ready ? 2 : OPEN_CHECKS)) main.postDelayed(this, CHECK_MS);
                else {
                    if (!ready) { failed.add(engine == null ? "" : engine); if (problem == null) problem = "A voz do celular não abriu."; }
                    next();
                }
            }
            if (heard != null) output.started(heard);
        }
    };

    /** Lets this engine go; the next answer opens another. */
    private void drop() {
        quiet(null);
        if (tts != null) { tts.shutdown(); tts = null; }
        ready = false; asked.clear(); waiting.clear();
    }

    @Override public synchronized void stop() {
        quiet(null);
        waiting.clear(); asked.clear(); checked = false;
        if (tts != null && ready) tts.stop();
        am.abandonAudioFocusRequest(focus);
    }

    @Override public boolean tellsStart() { return true; }

    @Override public synchronized void idle() { checked = false; am.abandonAudioFocusRequest(focus); }

    @Override public synchronized void close() { closed = true; main.removeCallbacks(check); drop(); }
}
