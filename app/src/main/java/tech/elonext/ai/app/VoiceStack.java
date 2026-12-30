package tech.elonext.ai.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.governor.BackgroundEngine;
import tech.elonext.ai.governor.BackgroundEngine.PauseReason;
import tech.elonext.ai.governor.BackgroundEngine.State;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.voice.*;
import tech.elonext.ai.voice.sherpa.SherpaVoice;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The own offline voice: microphone → front end → Silero VAD → endpointer → Parakeet/Whisper → the
 * orchestrator → sentence-by-sentence neural speech (Kokoro/Piper), with wake word, authorized session,
 * barge-in and per-stage diagnostics. Models come only from the Model Manager; when they are not
 * installed the answers are spoken by the phone's own voice ({@link SystemVoice}), and speech is recognized by the next step
 * of {@link EarLadder}: the recognizer of Android ({@link PhoneEars}) and then the central, each with its own permission.
 *
 * <p>One microphone and one state ({@link #state()}) for the screen, the notification, the tile and the assistant
 * session, which all watch it through {@link View}. What loads models or changes the microphone runs on the control
 * thread, so nothing waits on the main thread.
 *
 * <p>Memory: the recognizer stays loaded between sentences (loading takes about 4 s on the POCO). It leaves while an
 * answer is prepared only when a language model has to be loaded and both do not fit (Engines.makeRoom), and it comes
 * back as soon as the answer is written.
 */
final class VoiceStack {
    interface View {
        default void onState(String state) {}
        default void onLevel(double db, boolean speech) {}
        /** RMS (0..1) of each block of the own voice as it is written to the speaker (about 50 ms each). */
        default void onSpeakLevel(float rms) {}
        default void onUser(String text) {}
        /** What the owner is saying, while speaking (T36): {@code stable} no longer changes, {@code tentative} may. */
        default void onHearing(String stable, String tentative) {}
        default void onPartialAnswer(String text) {}
        default void onAnswer(Response r) {}
        default void onError(String message) {}
        /** A yes was heard and whose voice it is was not checked: it takes a touch. {@code waiting} is the question, still open for {@code leftMs}. */
        default void onTouchNeeded(String why, tech.elonext.ai.core.Asked waiting, long leftMs) { onError(why); }
        /** The answer is ready and was not heard (sound off or refused, taken by another app, no voice): it has to be read. */
        default void onUnheard(Response r) {}
        /** What the assistant is doing while it thinks, as {@link Intelligence.Sink#stage} reports it; "" when done. */
        default void onStage(String stage) {}
    }

    /** One spoken text for whoever asked (keyboard or another app): no assistant, no answer. */
    interface Dictation {
        void ready();
        void speech();
        void recognizing();
        void text(String text);
        void failed(boolean nothingHeard);
        /** An everyday request read for the voice test: heard with the same care as a request to the assistant. */
        default boolean order() { return false; }
        /** Levels and times of that text, before {@link #text}. */
        default void measured(VoiceDiagnostics.Turn d) {}
    }

    static final String VAD = "silero-vad-v5", ESPEAK = "espeak-ng-data-pt";
    /** Lets the recognizer that came in the app be told names; it is read the same way as the model, from inside the app. */
    private static final String PIECES = "elonext/voz/parakeet.vocab";
    /** Every recognizer the app offers; which one comes first is up to what this phone holds ({@link #recognizers}). */
    static final List<String> ASR_ORDER = Arrays.asList("parakeet-v3-compacto", "parakeet-tdt-0.6b-v3-int8", "whisper-base-int8");
    /** The optional pack first; the older ones serve whoever still has them. */
    List<String> recognizers() {
        List<String> r = new ArrayList<>(core.tier().recognizers(ASR_ORDER.get(1), ASR_ORDER.get(2)));
        r.add(0, ASR_ORDER.get(0));
        return r;
    }
    /** Speaker model and the values measured for it (SpeakerIT, FLEURS pt_br dev, host x86_64; not the phone). */
    static final String SPEAKER = "campplus-sv-en-16k";
    static final double SPEAKER_THRESHOLD = 0.50;   // 5th percentile of the owner's 1.5 s scores: owner refused 2.2 %
    static final int SPEAKER_MIN_MS = 1500;          // at 1.0 s the owner was refused 15.6 %: shorter turns are not judged
    /**
     * Speech enhancement before the recognizer (T64): measured and NOT used. GTCRN before Parakeet raised the WER on
     * FLEURS from 11.8 % to 54.4 % in white noise at 0 dB and from 18.0 % to 26.2 % with another voice at 10 dB
     * (NoiseStreamingIT); Parakeet is more robust on the raw audio. Kept only so the measurement can be repeated.
     */
    static final String DENOISER = "gtcrn-simple";
    static final boolean USE_DENOISER = false;
    /**
     * The voices, the one used without a choice first. Measured on the POCO (T67): Cadu starts a sentence in 0.2 to 0.7 s;
     * Kokoro takes longer to make a sentence than to say it (5.1 s for 3.5 s of speech), so it is a choice of the owner.
     */
    static final List<String> TTS_ORDER = Arrays.asList("supertonic-3-compacto", "supertonic-3-int8", "piper-pt-br-cadu-medium", "piper-pt-br-faber-medium", "kokoro-82m-int8-v1.0");

    private final Core core;
    private final SharedPreferences prefs;
    final VoiceDiagnostics diagnostics = new VoiceDiagnostics();
    private static final String TURNS = "voice_turns";
    private void keepTurns() { prefs.edit().putString(TURNS, diagnostics.kept()).apply(); }
    /** The owner erased the conversation or everything: the words heard go too. */
    void forgetTurns() { diagnostics.clear(); prefs.edit().remove(TURNS).apply(); }
    final Pronunciation pronunciation = new Pronunciation();
    private volatile View screen = new View() {};
    private final java.util.concurrent.CopyOnWriteArrayList<View> others = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Everything that watches the voice, as one. */
    private final View view = new View() {
        private void all(java.util.function.Consumer<View> c) { c.accept(screen); for (View v : others) c.accept(v); }
        @Override public void onState(String state) { all(v -> v.onState(state)); }
        @Override public void onLevel(double db, boolean speech) { screen.onLevel(db, speech); for (View v : others) v.onLevel(db, speech); }
        @Override public void onSpeakLevel(float rms) { all(v -> v.onSpeakLevel(rms)); }
        @Override public void onUser(String text) { all(v -> v.onUser(text)); }
        @Override public void onHearing(String stable, String tentative) { all(v -> v.onHearing(stable, tentative)); }
        @Override public void onPartialAnswer(String text) { all(v -> v.onPartialAnswer(text)); }
        @Override public void onAnswer(Response r) { all(v -> v.onAnswer(r)); }
        @Override public void onError(String message) { all(v -> v.onError(message)); }
        @Override public void onTouchNeeded(String why, tech.elonext.ai.core.Asked r, long left) { all(v -> v.onTouchNeeded(why, r, left)); }
        @Override public void onUnheard(Response r) { all(v -> v.onUnheard(r)); }
        @Override public void onStage(String stage) { all(v -> v.onStage(stage)); }
    };

    private tech.elonext.ai.voice.GuardedVad vad;
    private final LazyRecognizer asr = new LazyRecognizer();
    final PhoneEars phoneEars;
    private final PackEar pack = new PackEar();
    /** Whoever recognizes: one at a time, the next when one fails. */
    final EarLadder ears;
    /** Opens the native engines. The unit tests, which have none, put their own. */
    interface Opener {
        default SpeechEngines.Vad vad(File model) { return SherpaVoice.silero(model, 1); }
        default SpeechEngines.Recognizer recognizer(String id, File model, String pieces, int threads) { return id.startsWith("whisper") ? SherpaVoice.whisper(model, threads) : SherpaVoice.parakeet(model, pieces, threads); }
    }
    static volatile Opener opener = new Opener() {};
    /** The light detector of names, Elonext, IT, Jarvis, Assistente and the ones the owner recorded, without the recognizer; null when none of the names is known. The unit tests put their own. */
    static volatile java.util.function.Function<Core, WakeSpotter> spotters = LightNames::open;
    private WakeSpotter spotter;
    /** A turn heard by the phone's recognizer with its own microphone, and whether the conversation goes on after it. */
    private volatile PhoneEars.Turn live;
    private volatile boolean liveSession;
    private SpeechEngines.Synthesizer tts;
    private SpeechEngines.SpeakerEmbedder speakerEmbedder;
    private String ttsId = "", asrId = "";
    private volatile AudioCapture capture;
    private AudioPlayer player;
    private volatile BackedOutput output;     // own neural voice
    private volatile SpokenOutput phone;      // the phone's voice, opened only if needed
    private volatile Listener listener;
    private volatile Dictation dictation;
    /** What is heard now, by which voice. Not the same as {@link #speaking()}: a sentence takes seconds to be made, and meanwhile the microphone hears. */
    private final Object soundLock = new Object();
    private boolean ownSounds, phoneSounds;
    /** The last sound of the assistant came from the phone's voice, also when TITAN is installed and failed. */
    private volatile boolean byPhone;
    private String speakingState() { return byPhone ? "falando com a " + PHONE_VOICE : "falando"; }
    private volatile boolean sounding;
    private volatile long soundEnded = -60_000;
    private volatile boolean busy;
    private final java.util.concurrent.atomic.AtomicLong turns = new java.util.concurrent.atomic.AtomicLong();
    private volatile String stage = "";
    private final Backchannel backchannel = new Backchannel();
    private final Object speechLock = new Object();
    private final tech.elonext.ai.voice.WakeReply replies = new tech.elonext.ai.voice.WakeReply();
    private volatile boolean greeting;   // the reply to the name is being said: the owner's next word ends it
    private volatile long spokeUp;       // when the owner last started to speak
    /** The last answer and whether any of it was lost to the ear; the owner ended it if its turn is {@link #ended}. */
    private volatile Response told;
    private volatile boolean lost;
    private volatile long ended = -1;
    /** Answers the call by name: on the control thread it waited for the voice being loaded there, and came too late or never. */
    private final java.util.concurrent.ExecutorService greeter = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "elx-greet"); t.setDaemon(true); return t; });
    /** Held as a field: SharedPreferences keeps only a weak reference to its listeners. */
    private final SharedPreferences.OnSharedPreferenceChangeListener renamed;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final BackgroundEngine states;
    private volatile boolean handsFree;
    /** A tap to talk during a pause: one turn, and the pause comes back. */
    private boolean pauseAfterTurn;
    private boolean watching;
    /** Loads, opens, pauses and resumes, one thing at a time and never on the main thread. */
    private final java.util.concurrent.ScheduledExecutorService control = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "elx-voice"); t.setDaemon(true); return t; });

    /** Runs on the control thread: opening, pausing and ending keep the order in which they were asked. */
    void control(Runnable r) {
        control.execute(() -> {
            // An exception must not end the app, nor disappear.
            try { r.run(); } catch (RuntimeException | UnsatisfiedLinkError e) { core.ai.audit.record("voice", "app", "falha no controle da voz: " + e.getMessage()); }
        });
    }

    // Phone calls and critical heat pause the microphone (MASTER §39); events, not polling, where Android
    // offers them (mode listener from API 31, thermal listener from API 29). Older versions recheck the
    // call state every 10 s only while paused for a call.
    private final Runnable callRecheck = new Runnable() {
        @Override public void run() {
            if (!inCall()) control(() -> resumeFrom(PauseReason.CALL));
            else if (states.paused(PauseReason.CALL)) timer.postDelayed(this, 10_000);
        }
    };

    VoiceStack(Core core) {
        this.core = core;
        prefs = core.prefs;
        states = core.background;
        phoneEars = new PhoneEars(core.context, prefs);
        ears = new EarLadder(this::toUs, android.os.SystemClock::elapsedRealtime, pack, phoneEars.ear(true), phoneEars.ear(false),
            new tech.elonext.ai.nexus.NexusEar(() -> core.nexus.client, () -> Nexus.voiceAllowed(prefs)));
        phoneEars.changed = ears::refresh;
        phoneEars.names = this::spokenNames;
        core.ioThread.execute(this::checkPhone);
        diagnostics.restore(prefs.getString(TURNS, null));     // Android may have ended the app: what failed before is still explained
        String p = prefs.getString("voice_pron", "");
        if (!p.isEmpty()) try { pronunciation.load(p); } catch (IllegalArgumentException ignored) { }
        // Older versions stored "Elonext" whenever any voice setting was saved: that was the default, not a choice.
        if (!prefs.getBoolean("voice_wake_list", false)) {
            SharedPreferences.Editor e = prefs.edit().putBoolean("voice_wake_list", true);
            if ("elonext".equalsIgnoreCase(prefs.getString("voice_wake", "").trim())) e.remove("voice_wake");
            e.apply();
        }
        // Until 0.18.2 the answers came silent and the first setup saved that "off" by itself: called from another
        // application, the assistant listened and said nothing. Whoever had chosen the sound keeps the echo removal too.
        if (!prefs.getBoolean("voice_speak_default", false)) {
            SharedPreferences.Editor e = prefs.edit().putBoolean("voice_speak_default", true);
            if (!prefs.getBoolean("voice_speak", false)) e.remove("voice_speak");
            else if (!prefs.contains("voice_aec")) e.putBoolean("voice_aec", true);
            e.apply();
        }
        String voice = prefs.getString(PROFILE, null);
        if (voice != null && !Titan.NAME.equals(voice)) prefs.edit().putString(PROFILE, Titan.NAME).apply();
        renamed = (p2, key) -> { if (key == null || "voice_wake".equals(key) || key.startsWith(LightNames.NUMBERS)) renamed(); };
        prefs.registerOnSharedPreferenceChangeListener(renamed);
    }

    /** New names count at once, also with the app closed and the service listening. */
    private void renamed() {
        Listener l = listener;
        if (l != null) l.setWake(WakeWord.fromList(prefs.getString("voice_wake", null)));
        trial = null;
        LightNames.prune(core);
        control(this::respot);
        ElxApp.changed();     // the notification says which names to call
    }

    /** The light detector is made for the names of now. Whoever listens goes on; if no name can be heard any more, that is said. */
    private synchronized void respot() {
        WakeSpotter old;
        synchronized (speechLock) { old = spotter; spotter = null; }
        Listener l = listener;
        if (l != null) watchNames(l);
        if (old != null) old.close();
        if (handsFree() && states.state() != State.PAUSED && !canBeCalled()) { stop(); view.onError(CALL_NEEDS_PACK); }
    }

    /**
     * One detector of names at a time. The light one, which costs much less, when it knows all of them; otherwise the
     * pack looks for all the names in what it writes down; without the pack, the light one hears the names it knows.
     */
    private void watchNames(Listener l) {
        java.util.List<String> names = WakeWord.names(prefs.getString("voice_wake", null));
        WakeSpotter s = spotter();
        if (s != null && ears.first(false) != null && !s.names().containsAll(names)) s = null;
        l.setWakeSpotter(s, names);
    }

    /** How this name wakes it today: "" when it does not. */
    String howCalled(String name) {
        if (LightNames.recorded(core, name)) return "Gravado por você.";
        if (LightNames.isReady(core, name)) return LightNames.small(name) ? "Pronto. Nome curto acerta menos: gravar a sua voz ajuda." : "Pronto.";
        return ears.first(false) != null ? "Ouço com o pacote Voz sem internet." : "";
    }

    interface NameStep {
        /** The next take is about to start; {@code now} when it is time to speak. */
        void onStep(String instruction, boolean now);
        /** False when the owner left the screen: nothing more is recorded. */
        boolean goesOn();
        void onDone(String problem);
    }
    private static final int TAKE_S = 2;

    /** Three takes of a name. Only a list of numbers is kept, never the sound. Blocks: run off the UI thread. */
    void recordName(String name, int prepareMs, NameStep ui) throws InterruptedException {
        if (recording) return;
        boolean wasListening = listening() && handsFree;   // paused by the owner is not listening: it stays closed
        java.util.List<float[]> takes = new java.util.ArrayList<>();
        String problem = null;
        recording = true;
        try {
            makeRoom();
            for (int i = 1; i <= tech.elonext.ai.voice.WakeExamples.FEWEST; i++) {
                ui.onStep("Gravação " + i + " de " + tech.elonext.ai.voice.WakeExamples.FEWEST + ". Quando o celular vibrar, diga “" + name + "”.", false);
                Thread.sleep(prepareMs);
                if (!ui.goesOn()) return;
                takes.add(record(TAKE_S, "", s -> ui.onStep("Diga agora: " + name, true)));
                if (!ui.goesOn()) return;
            }
            ui.onStep("Conferindo…", false);
            LightNames.keep(core, LightNames.learner.learn(core, name, takes));
        } catch (IllegalArgumentException e) { problem = e.getMessage(); }
        catch (java.io.IOException | RuntimeException | UnsatisfiedLinkError e) { problem = "Não consegui gravar agora. Feche outro aplicativo que use o microfone e tente de novo."; core.ai.audit.record("voice", "app", "nome não gravado: " + e.getClass().getSimpleName()); }
        finally {
            for (float[] t : takes) Arrays.fill(t, 0);
            if (wasListening && canBeCalled()) { recording = false; try { start(true); } catch (RuntimeException e) { view.onError(e.getMessage()); } } else recorded();
        }
        ui.onDone(problem);
    }

    /** The screen in front. The notification, the tile and the assistant session watch with {@link #addView}. */
    void setView(View v) { screen = v == null ? new View() {} : v; }
    void addView(View v) { others.addIfAbsent(v); }
    void removeView(View v) { others.remove(v); }

    // ---------------------------------------------------------------- the one state

    State state() { return states.state(); }
    /** A conversation is open: the owner does not need to say the name. */
    boolean sessionOpen() { if (live != null || liveSession) return true; Listener l = listener; return l != null && listening() && l.mode() == Listener.Mode.SESSION; }
    /** What it is doing while it thinks ("lembrando", "pesquisando"...), or "". */
    String stage() { return stage; }

    /** What the screens and the capsule show. An answer is shown while it is made and spoken also when the microphone has not opened yet or gives no sound. */
    tech.elonext.ai.design.AssistantState shows(boolean session) {
        State s = states.state();
        if (s == State.STARTING || s == State.RECOVERING || muted()) {
            if (sounding) return tech.elonext.ai.design.AssistantState.RESPONDENDO;
            if (busy) return tech.elonext.ai.design.AssistantState.ofStage(stage);
        }
        if (muted()) return tech.elonext.ai.design.AssistantState.PAUSADO;
        tech.elonext.ai.design.AssistantState a = tech.elonext.ai.design.AssistantState.of(s.name(), session, stage);
        return a == tech.elonext.ai.design.AssistantState.ESCUTANDO && !listening() ? tech.elonext.ai.design.AssistantState.INICIALIZANDO : a;
    }

    /** Asked for the microphone and no sound arrived yet: not hearing, and it must not be said. */
    boolean opening() { State s = states.state(); return s == State.STARTING || s == State.RECOVERING; }
    /** Listening for the name continues (or will, after a pause) until the owner turns it off. */
    boolean handsFree() { return handsFree && states.state() != State.STOPPED; }
    boolean pausedByOwner() { return states.paused(PauseReason.OWNER); }
    /** From the measurement with the real recognizer (reports/app). */
    static final String NAMES_HINT = "Nomes longos funcionam melhor: um nome muito curto, como “IT”, acerta menos: gravar a sua voz ajuda.";
    /** The names that wake it, as the owner reads them ("Elonext, IT, Jarvis, Javis"). */
    String wakeNames() { return String.join(", ", WakeWord.names(prefs.getString("voice_wake", null))); }
    /** Who speaks is answered by voice, until the owner turns on the silent mode. */
    boolean spokenAnswers() { return prefs.getBoolean("voice_speak", true); }
    /** Ends what is being said; the work behind it goes on. */
    void hush() { silence(); }

    /** The owner closes the microphone without turning the listening off. */
    void pause() { control(() -> pauseFor(PauseReason.OWNER)); }
    void resume() { OtherEdition.hush(core.context); control(() -> resumeFrom(PauseReason.OWNER)); }
    /** Ends the open conversation: back to waiting for the name, or microphone closed. */
    void endSession() {
        Listener l = listener;
        if (l != null) l.endSession();
        liveSession = false;
        control(() -> {
            if (live != null) { endLive(); afterLive("conversa encerrada"); }
            Listener now = listener;     // opened meanwhile: loading takes seconds and the owner may close it before
            if (now != null) now.endSession();
            closeAfterTurn();
            settle("conversa encerrada");
        });
    }

    // ---------------------------------------------------------------- what is installed

    private String installed(String id) {
        if (core.installer.state(id) != ModelInstaller.State.INSTALLED) return null;
        // Size check without hashing; a damaged model is repaired (previous copy) or left out (ModelInstaller.repair).
        for (tech.elonext.ai.models.ModelSpec s : core.catalog) {
            if (!s.id.equals(id) || core.installer.quickCheck(s)) continue;
            try { core.installer.repair(s); } catch (java.io.IOException e) { return null; }
        }
        return core.installer.installedPath(id);
    }

    private String firstInstalled(List<String> ids, String preferred) {
        if (preferred != null && ids.contains(preferred) && installed(preferred) != null) return preferred;
        for (String id : ids) if (installed(id) != null) return id;
        return null;
    }

    // ---------------------------------------------------------------- who can hear

    /** What is being heard was said to the assistant: only then may a recognizer outside the phone receive it. */
    private boolean toUs() { Listener l = listener; Dictation d = dictation; return d != null ? d.order() : l != null && l.forUs(); }

    /** A pack, a permission or an account changed: what had given up may try again, and the detector of names is chosen again. */
    void earsChanged() { pack.checkedAt = 0; ears.refresh(); core.ioThread.execute(this::checkPhone); }
    private void checkPhone() { try { phoneEars.check(4_000); } catch (RuntimeException e) { core.ai.audit.record("voice", "app", "reconhecimento do Android não respondeu: " + e.getClass().getSimpleName()); } }

    /** The recognizer of the phone takes the turn with its own microphone: nobody better can hear, and this one can. */
    private Boolean liveBy() {
        if (installed(VAD) != null) { EarLadder.Ear e = ears.first(true); if (e != null && !"nexus".equals(e.id())) return null; }
        return phoneEars.turnBy();
    }

    /** A tap to talk will be heard by someone. */
    boolean canHear() { return installed(VAD) != null && ears.first(true) != null || phoneEars.turnBy() != null; }

    /** Called by name with nothing touched: the sound of the room never leaves the phone. Hearing the name does not need a recognizer; who writes down the request is another matter. */
    boolean canBeCalled() { return installed(VAD) != null && (ears.first(false) != null || spotter() != null); }

    /** The owner's yes, or no, to the phone's usual recognizer. A no counts at once, also for what is being heard. */
    void allowPhone(boolean on) {
        phoneEars.allow(on);
        core.ai.audit.record("voice", "app", "reconhecimento do celular: " + (on ? "permitido" : "não permitido"));
        if (!on) { ears.cancel(); control(() -> { synchronized (VoiceStack.this) { if (live != null && !liveOnDevice) stop(); } }); }
        earsChanged();
    }

    /** The phone has a recognizer waiting only for the owner's yes. */
    boolean phoneCanHelp() { return !phoneEars.allowed() && phoneEars.usual() != null; }

    /** Why nobody can hear, in the owner's words. */
    String whyDeaf() {
        for (String w : ears.state().values()) if (!w.isEmpty() && !w.equals(pack.missing())) return w;
        return pack.missing() == null ? "o microfone não está pronto" : pack.missing();
    }

    static final String CALL_NEEDS_PACK = "Este nome precisa da sua gravação: grave 3 vezes em Ajustes › Voz e personalidade › Voz e fala, ou instale o pacote Voz sem internet em Ajustes › Dispositivos e atualizações › Armazenamento. Sem isso, use a bolha, o atalho ou me escolha como assistente do celular.";

    private WakeSpotter spotter() {
        synchronized (speechLock) {
            if (spotter == null) try { WakeSpotter s = spotters.apply(core); if (s != null) spotter = new Shared(s); } catch (RuntimeException | UnsatisfiedLinkError e) { core.ai.audit.record("voice", "app", "detector de nomes não abriu: " + e.getClass().getSimpleName()); }
            return spotter;
        }
    }

    /** The detector as two threads see it: the one of the sound, which may still be feeding it, and the one that changes it for another. */
    private static final class Shared implements WakeSpotter {
        private final WakeSpotter in; private boolean closed;
        Shared(WakeSpotter in) { this.in = in; }
        @Override public java.util.List<String> names() { return in.names(); }
        @Override public synchronized Hit feed(float[] pcm, int n) { return closed ? null : in.feed(pcm, n); }
        @Override public synchronized void reset() { if (!closed) in.reset(); }
        @Override public synchronized void close() { if (!closed) { closed = true; in.close(); } }
    }

    /** The owner's pack, or an older recognizer still on this phone. */
    private final class PackEar implements EarLadder.Ear {
        static final String MISSING = "o pacote Voz sem internet não está instalado";
        volatile long checkedAt; private volatile String lacks;
        @Override public String id() { return asr.id().isEmpty() ? "pacote" : asr.id(); }
        @Override public boolean local() { return true; }
        @Override public boolean ready() { return asr.loaded(); }
        @Override public boolean cheap() { return true; }
        @Override public boolean usesNames() { return asr.usesNames(); }
        /** Looked at on the disk at most every two seconds: it is asked at every block of sound. */
        @Override public String missing() {
            long now = android.os.SystemClock.elapsedRealtime();
            if (checkedAt == 0 || now - checkedAt > 2_000) {
                lacks = firstInstalled(recognizers(), null) == null ? MISSING : core.ai.guardian.allow("asr") ? null : "o reconhecimento sem internet falhou e está descansando";
                checkedAt = now;
            }
            return lacks;
        }
        @Override public String hear(float[] pcm, int rate, String names) {
            if (asrId.isEmpty()) loadRecognizer();
            return names == null || names.isEmpty() ? asr.transcribe(pcm, rate) : asr.transcribe(pcm, rate, names);
        }
    }

    /** Own recognition, without internet: the detector and one recognizer on the disk. */
    boolean recognitionInstalled() { return installed(VAD) != null && firstInstalled(recognizers(), null) != null && core.ai.guardian.allow("asr"); }
    boolean speechInstalled() { return voiceInUse() != null ; }

    /** The older voices need the phoneme data; TITAN does not. */
    private boolean speaks(String id) { return installed(id) != null && (id.startsWith("supertonic") || installed(ESPEAK) != null); }

    /** TITAN when it is on this phone; otherwise the older voice the owner had chosen, or the best one left; null when there is none. */
    String voiceInUse() {
        String chosen = prefs.getString("voice_tts", null), first = null;
        for (String id : TTS_ORDER) if (speaks(id)) { first = id; break; }
        return chosen != null && !Titan.in(first) && TTS_ORDER.contains(chosen) && speaks(chosen) ? chosen : first;
    }

    /** The choice of older versions, which offered other voices. Only TITAN is left; nothing else of the owner changes. */
    static final String PROFILE = "voice_profile";
    static final String PHONE_VOICE = "voz do celular";

    /** Whose voice is heard, as it may be told to the owner: TITAN only when it is TITAN. */
    String voiceName() {
        String v = voiceInUse();
        return v == null || byPhone ? PHONE_VOICE : Titan.in(v) ? Titan.NAME : "voz adicional";
    }

    /** Says the sample with whoever will really answer: TITAN, or the phone's voice while that is not here or does not open. */
    void preview(float speed, String owner) {
        if (speechInstalled()) loadVoice();
        SpokenOutput o = mouth();
        o.setSpeed(speed);      // the saved choice comes back with the next answer
        long gen = begin(o);
        for (SpeechPlanner.Chunk c : planner().plan(Titan.sample(owner))) o.enqueue(gen, c);
    }

    String status() {
        StringBuilder b = new StringBuilder();
        b.append("reconhecimento: ").append(recognitionInstalled() ? firstInstalled(recognizers(), prefs.getString("voice_asr", null)) : "pacote Voz sem internet não instalado");
        for (java.util.Map.Entry<String, String> e : ears.state().entrySet()) b.append("\n  ").append(e.getKey()).append(": ").append(e.getValue().isEmpty() ? "pronto" : e.getValue());
        for (EarLadder.Try t : ears.tries()) b.append("\n  última fala, ").append(t);
        b.append("");
        AudioCapture capture = this.capture; Listener listener = this.listener;
        b.append("\nvoz: ").append(speechInstalled() ? voiceName() + " em " + voiceInUse() : "voz neural não instalada (usa a do sistema)").append(made.isEmpty() ? "" : " · " + made);
        if (capture != null) b.append("\nmicrofone: ").append(String.join(", ", capture.effects()));
        if (listener != null) b.append("\nmodo: ").append(listener.mode()).append(" · ganho ")
                .append(Math.round(listener.frontEnd().gainDb())).append(" dB · ruído ").append(Math.round(listener.frontEnd().noiseDb()))
                .append(" dBFS · espera de fim de fala ").append(listener.endpointer().silenceToEndMs()).append(" ms");
        return b.toString();
    }

    // ---------------------------------------------------------------- engines

    private int threads() { return Math.max(2, Math.min(4, core.ai.budget().threads)); }

    private synchronized void loadRecognizer() {
        lastUse = android.os.SystemClock.elapsedRealtime();
        if (vad == null) {
            String v = installed(VAD);
            if (v == null) throw new IllegalStateException("falta o detector de voz");
            vad = new tech.elonext.ai.voice.GuardedVad(opener.vad(new File(v)));
        }
        String a = firstInstalled(recognizers(), prefs.getString("voice_asr", null));
        if (a == null) { asr.release(); asr.setLoader(null, ""); asrId = ""; return; }       // the next steps of the ladder hear
        final String den = USE_DENOISER ? installed(DENOISER) : null;
        String key = den == null ? a : a + "+" + DENOISER;
        if (!key.equals(asrId)) {
            asr.release();
            final String path = installed(a), id = a;
            asr.setLoader(() -> {
                // Guardian (§14): a recognizer that fails to load backs off; meanwhile the system recognizer is used.
                try {
                    SpeechEngines.Recognizer r = opener.recognizer(id, new File(path), path.startsWith("apk:") ? PIECES : id.equals(ASR_ORDER.get(0)) ? pieces() : null, threads());
                    if (den != null) {
                        // The denoiser is optional: if it fails to load, recognition goes on without it.
                        try { r = SpeechEngines.denoised(r, SherpaVoice.gtcrn(new File(den), 1)); }
                        catch (RuntimeException | UnsatisfiedLinkError e) { core.ai.guardian.failure("denoise", e.getClass().getSimpleName() + ": " + e.getMessage()); }
                    }
                    core.ai.guardian.success("asr");
                    return r;
                } catch (RuntimeException | UnsatisfiedLinkError e) {
                    core.ai.guardian.failure("asr", e.getClass().getSimpleName() + ": " + e.getMessage());
                    throw e;
                }
            }, id);
            asrId = key;
        }
    }

    /** The word pieces of the pack in a file, where the engine can open them; null leaves it without names, never without hearing. */
    private String pieces() {
        File f = new File(core.context.getNoBackupFilesDir(), "parakeet.vocab");
        try (java.io.InputStream in = core.context.getAssets().open(PIECES)) {
            byte[] b = Core.readAll(in, 1 << 20);
            if (f.length() != b.length) try (java.io.OutputStream o = new java.io.FileOutputStream(f)) { o.write(b); }
            return f.getPath();
        } catch (java.io.IOException e) { return null; }
    }

    private synchronized void loadVoice() {
        lastUse = android.os.SystemClock.elapsedRealtime();
        String t = voiceInUse();
        if (t != null && !t.equals(ttsId) && core.ai.guardian.allow("tts")) {
            if (output != null) { output.close(); output = null; }
            if (tts != null) { tts.close(); tts = null; ttsId = ""; }
            File dir = new File(installed(t)), esp = t.startsWith("supertonic") ? null : new File(installed(ESPEAK));
            try {
                tts = esp == null ? SherpaVoice.supertonic(dir, 2) : t.startsWith("kokoro") ? SherpaVoice.kokoro(dir, esp, 2) : SherpaVoice.piper(dir, esp, 2);
                core.ai.guardian.success("tts");
            } catch (RuntimeException | UnsatisfiedLinkError e) {
                // The own voice failed: report and back off; answers are spoken by the system voice meanwhile.
                core.ai.guardian.failure("tts", e.getClass().getSimpleName() + ": " + e.getMessage());
                tts = null; output = null; ttsId = "";
                return;
            }
            ttsId = t;
            if (player == null) { player = new AudioPlayer(core.context); player.setLevels(rms -> view.onSpeakLevel(rms)); player.setOnFocusLost(this::cut); player.setOnUnheard(this::unheard); }
            output = new BackedOutput(tts, player, voiceListener, this::phoneVoice, this::handedOver);
        }
        if (output != null) {
            output.setSpeed(prefs.getFloat("voice_speed", 1.0f));
            output.setSpeaker(Titan.speaker(ttsId));
            player.setVolume(prefs.getFloat("voice_volume", 1.0f));
        }
    }

    /** The phone's voice. When it fails, nobody else says the answer. */
    private final SpeechOutput.Listener phoneListener = new SpeechOutput.Listener() {
        @Override public void onSpeaking(boolean on) { sounds(true, on); }
        @Override public void onError(String m) { core.ai.audit.record("voice", "app", "voz do aparelho: " + m); view.onError(m); unread(); }
    };

    private final SpeechOutput.Listener voiceListener = new SpeechOutput.Listener() {
        @Override public void onSpeaking(boolean on) { sounds(false, on); }
        @Override public void onError(String m) { view.onError(m); unread(); }
        @Override public void onMade(int waitedMs, int soundMs) {
            core.ai.guardian.success("tts");
            made = String.format(java.util.Locale.ROOT, "%.1f s de fala após %.1f s de espera", soundMs / 1000f, waitedMs / 1000f);
        }
    };
    /** How long the last sentence of the own voice took; only in the status text. */
    private volatile String made = "";

    /** The own voice could not make a sentence: the phone's says it and the rest of the answer. */
    private void handedOver(String why) {
        core.ai.audit.record("voice", "app", "voz própria não falou, usei a do aparelho: " + why);
        if (!BackedOutput.LATE.equals(why)) core.ai.guardian.failure("tts", why);
    }

    /** Starts an answer in that voice; the phone's, still finishing the one before, stops. */
    private long begin(SpokenOutput out) {
        SpokenOutput p = phone;
        if (p != null && p != out) p.cancel();
        told = null; lost = false;
        return out.begin();
    }

    /** Part of the answer was not heard. Said now if it is complete, or as soon as it is. */
    private void unread() {
        lost = true;
        Response r = told;
        if (r != null) view.onUnheard(r);
    }

    /** Another app took the sound: the answer stops, and what it cut is not lost. */
    private void cut() {
        boolean was = speaking();
        silence();
        if (was) { core.ai.audit.record("voice", "app", "resposta cortada: outro aplicativo ficou com o som"); unread(); }
    }

    /** The answer was made and nobody will hear it: said on the screen instead of looking like nothing happened. */
    private void unheard(String why) {
        core.ai.audit.record("voice", "app", "resposta sem som: " + why);
        view.onError(AudioPlayer.SILENT.equals(why) ? "Respondi, mas o volume de mídia está no zero. Aumente o volume para me ouvir."
            : "O Android pode ter segurado o som da resposta. Se você não ouviu, abra o ELONEXT e peça de novo.");
        unread();     // after the reason, so that what stays to be read is the answer
    }

    /** The voice that answers now: the own one when installed, the phone's otherwise. Never null, never slow. */
    private SpokenOutput mouth() {
        SpokenOutput o = output;
        return o != null ? o : phoneVoice();
    }

    /** The owner accepts a voice of the phone that sends the text of the answer to its maker, when there is no other. */
    static final String NETWORK_VOICE = "voice_phone_network";

    private SpokenOutput phoneVoice() {
        synchronized (speechLock) {
            if (phone == null) phone = SystemVoice.create(core.context, phoneListener, this::cut, this::unheard,
                () -> VoiceManner.of(core.ai.personality().profile), () -> prefs.getBoolean(NETWORK_VOICE, false), rms -> view.onSpeakLevel(rms));
            phone.setSpeed(prefs.getFloat("voice_speed", 1.0f));
            phone.setVolume(prefs.getFloat("voice_volume", 1.0f));
            return phone;
        }
    }

    private void silence() {
        SpokenOutput o = output, p = phone;
        if (o != null) o.cancel();
        if (p != null) p.cancel();
    }

    /** Part of the last answer was made and not heard. */
    boolean lost() { return lost; }

    boolean speaking() { SpokenOutput o = output, p = phone; return o != null && o.speaking() || p != null && p.speaking(); }

    /**
     * Transcribes an audio file the owner chose (T41) with the installed detector and recognizer. The file gets its own
     * detector (the live one keeps its state); the recognizer is the same, loaded on demand.
     */
    java.util.List<tech.elonext.ai.voice.FileTranscriber.Segment> transcribeFile(tech.elonext.ai.voice.FileTranscriber.PcmSource src,
            tech.elonext.ai.voice.FileTranscriber.Progress progress, java.util.function.BooleanSupplier cancelled) throws java.io.IOException {
        if (!recognitionInstalled()) throw new java.io.IOException("instale o pacote Voz sem internet em Ajustes › Dispositivos e atualizações › Armazenamento");
        recording = transcribing = true;
        try { return transcribeLoaded(src, progress, cancelled); } finally { transcribing = false; recorded(); }
    }

    private java.util.List<tech.elonext.ai.voice.FileTranscriber.Segment> transcribeLoaded(tech.elonext.ai.voice.FileTranscriber.PcmSource src,
            tech.elonext.ai.voice.FileTranscriber.Progress progress, java.util.function.BooleanSupplier cancelled) throws java.io.IOException {
        loadRecognizer();
        SpeechEngines.Vad fileVad = SherpaVoice.silero(new File(installed(VAD)), 1);
        try { return new tech.elonext.ai.voice.FileTranscriber(fileVad, asr).transcribe(src, progress, cancelled); }
        finally { fileVad.close(); }
    }

    /** Releases the voice models only if nothing uses them (memory pressure, screen closed for a while). */
    synchronized boolean unloadIfIdle() {
        if (inUse() || (vad == null && tts == null && phone == null && !asr.loaded())) return false;
        releaseModels();     // a paused listening stays paused and loads again when it resumes
        return true;
    }

    /** Releases every voice model (onTrimMemory, stop, model removal). */
    synchronized void unload() { stop(); releaseModels(); }

    private void releaseModels() {
        // The listener holds this detector: a new one must be built with the next detector (POCO crash, 2026-12-21).
        dropListener();
        asr.release(); asrId = "";
        if (output != null) { output.close(); output = null; }
        if (tts != null) { tts.close(); tts = null; ttsId = ""; }
        if (vad != null) { vad.close(); vad = null; }
        synchronized (speechLock) { if (spotter != null) { spotter.close(); spotter = null; } }
        if (speakerEmbedder != null) { speakerEmbedder.close(); speakerEmbedder = null; }
        if (player != null) { player.release(); player = null; }
        synchronized (speechLock) { if (phone != null) { phone.close(); phone = null; } }
    }

    // ---------------------------------------------------------------- listening

    /** Wanted by the owner and offered by this phone. Many models do not offer it: there the microphone waits for the answer to end. */
    boolean echoCancel() { return prefs.getBoolean("voice_aec", false) && android.media.audiofx.AcousticEchoCanceler.isAvailable(); }

    /**
     * Whether the microphone has to remove the assistant's own voice now. The source that does it (VOICE_COMMUNICATION) is
     * tuned for a mouth next to the phone and makes who speaks from a distance quieter, so it is used only when the owner
     * asked to interrupt by speaking; by default the microphone is the one made for recognizing speech, and a tap interrupts.
     */
    private boolean removesOwnVoice() { return echoCancel() && spokenAnswers(); }

    /** The sound of the answers was turned on or off: the open microphone changes to the source that fits. */
    void soundChanged() {
        control(() -> {
            synchronized (this) {
                AudioCapture c = capture;
                if (c == null || !c.running() || c.echoCancel == removesOwnVoice() || busy || speaking() || dictation != null || states.state() == State.PAUSED) return;
                Listener.Mode m = sessionOpen() ? Listener.Mode.SESSION : null;
                if (m == null && !handsFree) return;
                closeMicrophone();
                try { openMicrophone(m); } catch (RuntimeException e) { capture = new AudioCapture(false, false, false); microphoneLost(capture, String.valueOf(e.getMessage())); }
            }
        });
    }

    /** What was learned about how loud this owner arrives, kept between uses: the first word is already heard well. */
    private String gainKey() { return CapturePlan.gainKey(removesOwnVoice(), microphone); }
    /** Microphone in use, as {@link AudioCapture} names it. */
    private volatile String microphone = "";
    static final String NOISE_SUPPRESSION = "voice_ns";
    private AudioCapture newCapture() { return new AudioCapture(removesOwnVoice(), prefs.getBoolean("voice_platform_agc", false), prefs.getBoolean(NOISE_SUPPRESSION, true)); }

    /** Android moved to another microphone (headset in or out): each one has its own learned gain. On the thread that feeds. */
    private void routed(AudioCapture mic, Listener l, String now) {
        String before = microphone;
        boolean changed = !now.equals(before.isEmpty() ? "celular" : before);
        if (changed) { keepGain(l); microphone = now; l.frontEnd().restart(prefs.getFloat(gainKey(), 0)); }
        else microphone = now;
        l.setCapture("microfone: " + now + ", " + String.join(", ", mic.effects()));
        if (changed && !before.isEmpty()) { core.ai.audit.record("voice", "app", "microfone em uso: " + now); if (!busy && !speaking()) view.onState("ouvindo pelo microfone: " + now); }
    }

    /** The microphone is open and Android delivers silence: nothing may say that it is hearing. */
    private volatile boolean silencedNow;
    boolean muted() { return silencedNow; }

    private void silencedByAndroid(Listener l, boolean on) {
        l.setMuted(on); silencedNow = on;
        core.ai.audit.record("voice", "app", on ? "microfone mudo pelo Android" : "microfone voltou a ter som");
        view.onState(on ? OtherEdition.installed(core.context) ? "microfone mudo: o " + OtherEdition.label() + " pode estar ouvindo ao mesmo tempo. Desligue a escuta dele" : "microfone mudo: outro aplicativo está gravando ou o acesso está desligado" : handsFree && !sessionOpen() ? "escutando a palavra de ativação" : "ouvindo");
    }
    private void keepGain(Listener l) {
        if (!Double.isNaN(l.frontEnd().speechDb())) prefs.edit().putFloat(gainKey(), (float) l.frontEnd().gainDb()).apply();
    }

    /** A game is in front (known only with the usage access the owner gave): lighter listening, or none if the owner chose so. */
    static final String GAME_PAUSE = "voice_game_pause";
    private volatile boolean game;
    void gameInFront(boolean on) {
        if (on != game) {
            game = on;
            Listener l = listener;
            if (l != null) l.setLight(on);
            if (vad != null && on && !inUse()) unloadIfIdle();
        }
        boolean stop = on && prefs.getBoolean(GAME_PAUSE, false);
        if (stop && handsFree && !busy && !states.paused(PauseReason.GAME)) control(() -> { if (!sessionOpen()) pauseFor(PauseReason.GAME); });
        else if (!stop && states.paused(PauseReason.GAME)) control(() -> resumeFrom(PauseReason.GAME));
    }

    /** The phone is short of memory and nobody is talking: the recognizer (the largest part) leaves and loads again on the next voice. */
    void lighten() { if (states.state() == State.IDLE && !busy && !recording && !speaking()) asr.release(); }

    /** Starts the microphone: hands-free (wake word) or a single push-to-talk turn. A tap never ends hands-free listening. */
    synchronized void start(boolean handsFree) { yieldDictation(); open(handsFree, handsFree ? null : Listener.Mode.PUSH_TO_TALK); }

    /** Opens a conversation right away (assistant gesture): several turns without the name, then it closes by itself. */
    synchronized void openSession() { yieldDictation(); open(false, Listener.Mode.SESSION); }

    /** What the owner says to the assistant never goes to the app that had asked for dictation, nor the other way round. */
    private void yieldDictation() {
        if (dictation == null) return;
        dictationFailed(false);
        closeMicrophone();
    }

    private void open(boolean hands, Listener.Mode first) {
        if (recording && !transcribing) throw new IllegalStateException("Estou gravando a sua voz agora. Espere terminar.");     // one owner of the microphone at a time
        // Asking to talk lifts the owner's own pause; a call or heat does not give way.
        if (states.paused(PauseReason.OWNER)) {
            pauseAfterTurn = !hands && handsFree;
            handsFree = false;
            states.resume(PauseReason.OWNER, State.RECOVERING);
        }
        if (states.state() == State.PAUSED) { view.onState("pausado: " + pauseText(states.pausedBy())); if (dictation != null) dictationFailed(false); return; }
        if (first != null && (busy || speaking())) interrupt();
        if (!(listening() && handsFree)) handsFree = hands;
        if (hands) pauseAfterTurn = false;
        fell = false;
        if (states.state() == State.STOPPED) states.to(State.STARTING, handsFree ? "escuta contínua" : "aperte para falar");
        try {
            if (first == null && !canBeCalled()) { handsFree = false; throw new IllegalStateException(CALL_NEEDS_PACK); }
            if (first != null && dictation == null) { Boolean by = liveBy(); if (by != null) { watchInterruptions(); if (inCall()) pauseFor(PauseReason.CALL); else startLive(by, first == Listener.Mode.SESSION, false); return; } }
            // The microphone opens first: the recognizer and the voice load while the owner is already speaking (T67).
            loadRecognizer();
            watchInterruptions();
            if (inCall()) {
                if (dictation != null) dictationFailed(false);
                pauseFor(PauseReason.CALL);
                return;
            }
            openMicrophone(first);
            if (dictation == null) {
                prefs.edit().putLong("voice_last", System.currentTimeMillis()).apply();
                if (spokenAnswers()) loadVoiceSoon();
                core.warm(false);
            }
        } catch (RuntimeException | UnsatisfiedLinkError e) { stop(); throw e; }
    }

    /** Present while the own voice is being loaded; an answer that is ready first waits for it a little. */
    private volatile java.util.concurrent.CountDownLatch voiceLoading;

    private void loadVoiceSoon() {
        if (output != null) { loadVoice(); return; }
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        voiceLoading = done;
        control(() -> {
            try { if (states.state() != State.STOPPED) loadVoice(); }
            finally { done.countDown(); if (voiceLoading == done) voiceLoading = null; }
        });
    }

    /** The own voice, waiting up to 1.5 s when it is still loading; the phone's voice after that. */
    private SpokenOutput mouthSoon() {
        java.util.concurrent.CountDownLatch l = voiceLoading;
        if (l != null && output == null) try { l.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return mouth();
    }

    /** Loads what listening needs before the owner asks to talk; the microphone stays closed. */
    void prepare() {
        control(() -> {
            if (listening() || inUse() || states.state() != State.STOPPED || !recognitionInstalled() || ears.first(true) != pack) return;
            loadRecognizer();
            asr.preload();
            if (spokenAnswers() && speechInstalled()) loadVoice();
        });
    }

    /**
     * What the recognizer gives back if a language model needs its place while an answer is prepared. Half of what was
     * measured on the POCO (about 600 MB): it must fit again beside that model right after.
     */
    static final int RECOGNIZER_ROOM_MB = 350;
    int reclaimableMb() { return busy && !recording && asr.loaded() ? RECOGNIZER_ROOM_MB : 0; }
    int reclaimableWhenThinking() { return listening() && asr.loaded() ? RECOGNIZER_ROOM_MB : 0; }
    void releaseWhileThinking() { if (busy && !recording) asr.release(); }

    /** One spoken text for another app or the keyboard; false when the voice is already in use. */
    synchronized boolean dictate(Dictation d) {
        if (dictation != null || busy || recording || speaking() || listening()) return false;
        dictation = d;
        try { open(false, Listener.Mode.PUSH_TO_TALK); } catch (RuntimeException | UnsatisfiedLinkError e) { dictation = null; throw e; }
        return true;
    }
    void endDictation(Dictation d) { Listener l = listener; if (dictation == d && l != null) l.endTurn(); }
    void cancelDictation(Dictation d) { control(() -> { synchronized (this) { if (dictation != d) return; dictation = null; if (!handsFree) stop(); } }); }

    private void dictationFailed(boolean nothingHeard) {
        Dictation d = dictation;
        dictation = null;
        if (d != null) d.failed(nothingHeard);
    }

    /** Names for a sentence that was not understood. Built then, so a new app counts at once; the phone's contacts are never read. */
    private String spokenNames() {
        return tech.elonext.ai.voice.SpokenNames.list(WakeWord.names(prefs.getString("voice_wake", null)), core.executor.launchableApps().keySet(), core.ai.taughtNames());
    }

    private void openMicrophone(Listener.Mode first) {
        if (listener == null) {
            Endpointer.Config cfg = new Endpointer.Config();
            Calibration cal = calibration();
            if (cal != null) cfg.startThreshold = cal.startThreshold;
            Endpointer ep = new Endpointer(cfg, 512, 16000);
            ep.restoreAdaptiveSilenceMs(prefs.getInt("voice_silence_ms", cfg.baseSilenceMs));
            FrontEnd fe = new FrontEnd(prefs.getFloat(gainKey(), cal == null ? 0 : (float) cal.initialGainDb));
            listener = new Listener(vad, ears, fe, ep, WakeWord.fromList(prefs.getString("voice_wake", null)), diagnostics, sink, System::currentTimeMillis, cfg);
            listener.setSessionMs(prefs.getInt("voice_session_s", 25) * 1000L);
            listener.setWholeOrder(core.ai::wholeOrder);
            listener.setNames(this::spokenNames);
        }
        Dictation asked = dictation;
        listener.setSettled(asked == null || asked.order() ? core.ai::understood : null);   // dictated text is not an order
        listener.setLight(game);
        watchNames(listener);
        if (!asr.loaded()) asr.preload();
        listener.setPartialEveryMs(partialsOn() ? PARTIAL_MS : 0);
        SpeakerGate gate = speakerFilterOn() ? speakerGate() : null;
        listener.setSpeakerCheck(gate == null ? null : embedder(), gate, SPEAKER_MIN_MS);
        listener.setAdaptOwner(speakerAdaptOn());
        listener.setIdleMode(handsFree ? Listener.Mode.WAKE : Listener.Mode.PAUSED);
        if (first != null && capture != null && listener.mode() == Listener.Mode.WAKE) capture.fromNow();     // what waits was said before the tap
        if (first == Listener.Mode.PUSH_TO_TALK) listener.pushToTalk();
        else if (first == Listener.Mode.SESSION) listener.startSession();
        waitingForName = handsFree && first == null;
        if (capture == null || !capture.running()) {
            silencedNow = false;
            // "Ouvindo" is only said when real sound arrives (onAlive), never because the microphone was asked for.
            State now = states.state();
            states.to(now == State.STOPPED || now == State.STARTING ? State.STARTING : State.RECOVERING, "abrindo o microfone");
            view.onState("abrindo o microfone");
            final AudioCapture mic = newCapture();
            final Listener feeding = listener;   // never the field: it changes on other threads
            capture = mic;
            mic.start(new AudioCapture.Sink() {
                @Override public void onAudio(float[] f, int n) { feeding.feed(f, 0, n); }
                @Override public boolean deaf() {
                    boolean now = sounding;
                    return (now || android.os.SystemClock.elapsedRealtime() - soundEnded < 300) && !mic.cancelsEcho();
                }
                @Override public void onDropped(int samples) { feeding.dropped(samples); }
                @Override public void onLost(String why) { control(() -> microphoneLost(mic, why)); }
                @Override public void onAlive() { if (capture == mic) hearing(); }
                @Override public void onBroken(String why) { boolean asked = feeding.addressed(); control(() -> recognizerFailed(mic, why, asked)); }
                @Override public void onRoute(String now) { routed(mic, feeding, now); }
                @Override public void onMuted(boolean on) { if (capture == mic) silencedByAndroid(feeding, on); }
            });
            control.schedule(() -> { if (mic.running()) micRetries = 0; }, 30, java.util.concurrent.TimeUnit.SECONDS);
            control.schedule(() -> { State s = states.state(); if (capture == mic && !silencedNow && (s == State.STARTING || s == State.RECOVERING)) control(() -> microphoneLost(mic, "o microfone abriu e não entregou som")); }, SOUND_WAIT_S, java.util.concurrent.TimeUnit.SECONDS);
        } else if (capture.alive()) hearing();
    }

    /** A microphone that was opened and gives nothing for this long is treated as lost. */
    private static final int SOUND_WAIT_S = 5;
    private volatile boolean waitingForName;

    /** The microphone is alive: from here on, and only from here, the screens say that it hears. */
    private void hearing() {
        boolean waiting = waitingForName;
        states.to(waiting ? State.IDLE : State.LISTENING, waiting ? "esperando a palavra de ativação" : "ouvindo");
        view.onState(waiting ? "escutando a palavra de ativação" : "ouvindo");
        Dictation d = dictation;
        if (d != null) d.ready();
    }

    // ---------------------------------------------------------------- a turn heard by the phone's own recognizer

    private volatile boolean liveOnDevice;
    /** This request already moved between the phone's microphone and the ladder: it does not go back, so it always ends. */
    private volatile boolean fell;
    /** How long a question on the screen lasts when the assistant did not say. */
    static final long WAITS_MS = 120_000;

    private static final String TOUCH = "Para confirmar, toque em Confirmar na tela do ELONEXT. Você ligou \"Ignorar outras vozes\" e não deu para conferir se a voz é a sua.";

    /** The one that was hearing failed: the next hears the same request, now. False when there is no other. */
    private boolean nextEar(boolean onDevice, boolean session, boolean follow) {
        if (onDevice && Boolean.FALSE.equals(phoneEars.turnBy())) { startLive(false, session, follow); return true; }
        if (fell || installed(VAD) == null || ears.first(true) == null) return false;
        fell = true;
        try { loadRecognizer(); openMicrophone(session ? Listener.Mode.SESSION : Listener.Mode.PUSH_TO_TALK); return true; }
        catch (RuntimeException | UnsatisfiedLinkError e) { core.ai.audit.record("voice", "app", "o microfone não abriu para o próximo reconhecimento: " + e.getMessage()); return false; }
    }

    /** ELONEXT lets the microphone go, the phone's recognizer hears one turn and the microphone comes back to whoever had it. */
    private synchronized void startLive(boolean onDevice, boolean session, boolean follow) {
        boolean keep = handsFree;
        closeMicrophone();
        handsFree = keep;
        State s = states.state();
        states.to(s == State.STOPPED || s == State.STARTING ? State.STARTING : State.RECOVERING, "abrindo o reconhecimento do celular");
        view.onState("abrindo o microfone");
        liveSession = session;
        liveOnDevice = onDevice;
        boolean[] spoke = new boolean[1];
        PhoneEars.Turn[] mine = new PhoneEars.Turn[1];
        mine[0] = live = phoneEars.listen(onDevice, new PhoneEars.Live() {
            private void now(Runnable r) { control(() -> { synchronized (VoiceStack.this) { if (live != null && live == mine[0]) r.run(); } }); }
            @Override public void ready() { now(() -> { states.to(State.LISTENING, "ouvindo"); view.onState("ouvindo"); }); }
            @Override public void level(float rms) { view.onLevel(rms * 3 - 45, rms > 2); }       // Android documents roughly -2 to 10
            @Override public void partial(String text) { view.onHearing("", text); }
            @Override public void recognizing() { now(() -> { spoke[0] = true; states.to(State.RECOGNIZING, "reconhecendo"); }); }
            @Override public void text(String text) { now(() -> liveHeard(text, onDevice, null, follow, spoke[0])); }
            @Override public void failed(String why) { now(() -> liveHeard("", onDevice, why, follow, spoke[0])); }
        });
    }

    /** @param follow it opened by itself after an answer: silence there only ends the conversation */
    private void liveHeard(String text, boolean onDevice, String trouble, boolean follow, boolean spoke) {
        live = null;
        VoiceDiagnostics.Turn d = new VoiceDiagnostics.Turn();
        d.at = System.currentTimeMillis(); d.text = text; d.addressed = true; d.recognizer = onDevice ? "android-no-aparelho" : "android"; d.capture = "microfone: reconhecimento do celular";
        if (!text.isEmpty()) { diagnostics.add(d); keepTurns(); states.to(State.LISTENING, "ouvindo"); answer(text, d); return; }
        boolean session = liveSession;
        liveSession = false;
        d.failedAt = trouble == null ? VoiceDiagnostics.Stage.DETECTION : VoiceDiagnostics.Stage.RECOGNITION;
        d.reason = trouble == null ? "não ouvi nada" : "sem reconhecimento: " + trouble;
        diagnostics.add(d); keepTurns();
        if (trouble != null && nextEar(onDevice, session, follow)) return;
        view.onState("não respondi: " + d.reason);
        if (trouble != null) unheardBy(trouble);
        else if (spoke) view.onError("Não entendi. Toque e fale de novo.");
        else if (!follow) view.onError("Não ouvi nada. Toque e fale de novo.");
        afterLive("nada ouvido");
    }

    private synchronized void endLive() { PhoneEars.Turn t = live; live = null; if (t != null) t.cancel(); }

    /** Back to waiting for the name, to the next turn of the conversation, or closed. */
    private synchronized void afterLive(String why) {
        if (live != null || busy || speaking()) return;
        State s = states.state();
        if (s == State.STOPPED || s == State.PAUSED) return;
        Boolean by = liveSession ? liveBy() : null;
        if (by != null) { startLive(by, true, true); return; }
        liveSession = false;
        if (handsFree) try { loadRecognizer(); openMicrophone(null); return; } catch (RuntimeException | UnsatisfiedLinkError e) { core.ai.audit.record("voice", "app", "o microfone não voltou: " + e.getMessage()); }
        stopped("pronto");
    }

    /** Nobody could recognize what was said: the reason, once per request, and the way out that always works. */
    private void unheardBy(String why) {
        core.ai.audit.record("voice", "app", "fala sem reconhecimento: " + why);
        view.onError("Não consegui entender: " + why + ". Você pode escrever o pedido.");
    }

    void failed(String why) { view.onError(why); }

    synchronized void stop() {
        pauseAfterTurn = false;
        liveSession = false;
        closeMicrophone();
        if (busy) interrupt(); else silence();
        dictationFailed(false);
        stopped("microfone desligado");
    }

    /** The voice test: phrases read by the owner, compared by meaning. Nothing is executed, no audio is kept. */
    private volatile VoiceTrial trial;
    synchronized VoiceTrial trial() {
        VoiceTrial t = trial;
        if (t == null) trial = t = new VoiceTrial(core.ai::meaning, WakeWord.fromList(prefs.getString("voice_wake", null)));
        return t;
    }

    private void stopped(String text) {
        unwatchInterruptions();
        if (states.state() == State.STOPPED) return;
        states.to(State.STOPPING, text);
        states.to(State.STOPPED, "parado");
        view.onState(text);
    }

    /** A push-to-talk turn ended or a conversation expired without hands-free listening: the microphone does not stay open. */
    private synchronized void closeAfterTurn() {
        Listener l = listener;
        if (l != null && !handsFree && l.mode() == Listener.Mode.PAUSED) closeMicrophone();
    }

    /** Nothing more to answer or say: tells every screen where it stands, and turns off if nobody is listening. */
    private void settle(String why) { control(() -> settleNow(why)); }

    private synchronized void settleNow(String why) {
        State now = states.state();
        // No sound from the microphone yet: the state stays, and the capsule still has to know that the answer is over.
        if (!busy && !speaking() && (now == State.STARTING || now == State.RECOVERING)) view.onStage(stage);
        if (busy || speaking() || live != null || now == State.STOPPED || now == State.PAUSED || now == State.RECOVERING || now == State.STARTING) return;
        if (liveSession || handsFree && !capturing() && !pauseAfterTurn) { afterLive(why); return; }
        if (capturing()) {
            states.to(restingState(), why);
            view.onState(sessionOpen() ? "conversa aberta" : handsFree ? "escutando a palavra de ativação" : "ouvindo");
            if (!asr.loaded()) asr.preload();
        } else if (pauseAfterTurn) {
            pauseAfterTurn = false;
            handsFree = true;
            states.to(State.IDLE, why);
            pauseFor(PauseReason.OWNER);
        } else stopped("pronto");
    }

    private boolean capturing() { AudioCapture c = capture; return c != null && c.running(); }

    private int micRetries;

    /** The microphone went away while listening: three attempts, then the owner is told. Never a silent stop. */
    private synchronized void microphoneLost(AudioCapture mic, String why) {
        if (capture != mic || states.state() == State.STOPPED || states.state() == State.PAUSED) return;
        core.ai.audit.record("voice", "app", "microfone perdido: " + why);
        mic.stop(); capture = null; dropListener();
        if (dictation != null) { dictationFailed(false); stop(); return; }
        if (!VoiceService.mayListen(core.context)) {      // taken back in the settings: trying again would only fail again
            micRetries = 0;
            view.onError("O acesso ao microfone foi retirado. Libere em Central de permissões › Microfone para eu voltar a ouvir.");     // before the end, which takes away who would say it
            stop();
            view.onState("sem acesso ao microfone");
            return;
        }
        if (++micRetries > 3) {
            micRetries = 0;
            view.onError("O microfone parou e não voltou. Feche outros apps que gravam e toque em ouvir de novo.");
            stop();
            view.onState("o microfone parou");
            return;
        }
        states.to(State.RECOVERING, "microfone perdido");
        view.onState("reconectando o microfone (" + micRetries + "/3)");
        control.schedule(() -> control(this::reopenMicrophone), micRetries, java.util.concurrent.TimeUnit.SECONDS);
    }

    /**
     * The microphone is fine; what understands the speech failed. The words are gone, so who was being heard is told at once,
     * and after three failures in a row the listening ends saying why, instead of hearing every call and answering none.
     */
    private synchronized void recognizerFailed(AudioCapture mic, String why, boolean asked) {
        if (capture != mic || states.state() == State.STOPPED || states.state() == State.PAUSED) return;
        core.ai.audit.record("voice", "app", "reconhecimento falhou: " + why);
        boolean over = asr.failures >= 3;
        if (dictation == null && over) {
            asr.failures = 0;
            view.onError("Ouvi, mas a parte que entende a fala não está funcionando agora. Abra Ajustes › Voz e personalidade › Voz e fala, ou escreva o pedido.");
            stop();
            view.onState("o reconhecimento parou");
            return;
        }
        if (dictation == null && asked) view.onError("Ouvi, mas não consegui entender agora. Fale de novo.");
        micRetries = 0;     // not the microphone's fault
        microphoneLost(mic, "reconhecimento: " + why);
    }

    private synchronized void reopenMicrophone() {
        if (capture != null || states.state() != State.RECOVERING) return;
        try { loadRecognizer(); openMicrophone(handsFree ? null : Listener.Mode.PUSH_TO_TALK); }
        catch (RuntimeException | UnsatisfiedLinkError e) {
            if (capture == null) capture = new AudioCapture(false, false, false);
            microphoneLost(capture, String.valueOf(e.getMessage()));
        }
    }

    private void closeMicrophone() {
        endLive();
        if (capture != null) { capture.stop(); capture = null; }
        dropListener();
        silencedNow = false;   // closed is not silenced
    }

    /** The feeding thread may still be recognizing with it: closed, it hears and answers nothing more; the next one is new. */
    private void dropListener() {
        Listener l = listener;
        if (l == null) return;
        l.close();
        listener = null;
        keepGain(l);
        prefs.edit().putInt("voice_silence_ms", l.endpointer().adaptiveSilenceMs()).apply();
    }

    // ---------------------------------------------------------------- pauses (call, heat)

    private boolean inCall() {
        AudioManager am = (AudioManager) core.context.getSystemService(Context.AUDIO_SERVICE);
        int m = am.getMode();
        return m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE
            || (Build.VERSION.SDK_INT >= 30 && m == AudioManager.MODE_CALL_SCREENING);
    }

    private static String pauseText(java.util.Set<PauseReason> why) {
        return why.contains(PauseReason.CALL) ? "chamada em andamento" : why.contains(PauseReason.THERMAL) ? "aparelho muito quente" : why.contains(PauseReason.GAME) ? "jogo aberto" : "você pausou";
    }

    /** Closes the microphone and stops speaking; the state machine remembers how to come back. */
    synchronized void pauseFor(PauseReason reason) {
        if (!states.pause(reason)) return;
        core.ai.events.publish(tech.elonext.ai.core.EventBus.VOICE_PAUSED, "voz", "reason", reason.name().toLowerCase(java.util.Locale.ROOT));
        closeMicrophone();
        if (busy) interrupt(); else silence();
        dictationFailed(false);
        view.onState("pausado" + (reason == PauseReason.OWNER ? "" : ": " + pauseText(java.util.EnumSet.of(reason))));
        if (reason == PauseReason.CALL && Build.VERSION.SDK_INT < 31) timer.postDelayed(callRecheck, 10_000);
    }

    synchronized void resumeFrom(PauseReason reason) {
        if (states.state() != State.PAUSED || !states.paused(reason)) return;
        if (states.resume(reason, State.RECOVERING) == State.PAUSED) return;
        core.ai.events.publish(tech.elonext.ai.core.EventBus.VOICE_RESUMED, "voz", "reason", reason.name().toLowerCase(java.util.Locale.ROOT));
        if (!handsFree) { stopped("pronto"); return; }     // a tap to talk that was interrupted does not reopen the microphone
        try { loadRecognizer(); watchInterruptions(); openMicrophone(null); if (spokenAnswers()) loadVoiceSoon(); }
        catch (RuntimeException | UnsatisfiedLinkError e) { stop(); view.onError("Não consegui voltar a ouvir. Toque em ouvir de novo."); }
    }

    private Object modeListener;
    private Object thermalListener;

    private void watchInterruptions() {
        if (watching) return;
        watching = true;
        if (Build.VERSION.SDK_INT >= 31) {
            AudioManager am = (AudioManager) core.context.getSystemService(Context.AUDIO_SERVICE);
            AudioManager.OnModeChangedListener l = mode -> control(() -> { if (inCall()) pauseFor(PauseReason.CALL); else resumeFrom(PauseReason.CALL); });
            am.addOnModeChangedListener(core.context.getMainExecutor(), l);
            modeListener = l;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            PowerManager pm = (PowerManager) core.context.getSystemService(Context.POWER_SERVICE);
            PowerManager.OnThermalStatusChangedListener l = st -> {
                if (st >= PowerManager.THERMAL_STATUS_EMERGENCY) control(() -> pauseFor(PauseReason.THERMAL));
                else if (st <= PowerManager.THERMAL_STATUS_SEVERE) control(() -> resumeFrom(PauseReason.THERMAL));
            };
            try { pm.addThermalStatusListener(core.context.getMainExecutor(), l); thermalListener = l; }
            catch (RuntimeException e) { thermalListener = null; }   // no thermal service: listening goes on without this pause
        }
    }

    private void unwatchInterruptions() {
        if (!watching) return;
        watching = false;
        timer.removeCallbacks(callRecheck);
        if (Build.VERSION.SDK_INT >= 31 && modeListener != null) {
            ((AudioManager) core.context.getSystemService(Context.AUDIO_SERVICE)).removeOnModeChangedListener((AudioManager.OnModeChangedListener) modeListener);
        }
        if (Build.VERSION.SDK_INT >= 29 && thermalListener != null) {
            ((PowerManager) core.context.getSystemService(Context.POWER_SERVICE)).removeThermalStatusListener((PowerManager.OnThermalStatusChangedListener) thermalListener);
        }
        modeListener = null; thermalListener = null;
    }

    private State restingState() { return handsFree && !sessionOpen() ? State.IDLE : State.LISTENING; }

    /** Listening, answering or speaking right now: its models must stay. */
    boolean inUse() { return listening() || busy || speaking() || recording; }
    private volatile boolean recording;
    /** Recording without the microphone: the sound comes from a file. */
    private volatile boolean transcribing;

    /** Before a recording of its own. A pause of the owner already has the microphone closed and stays a pause: turned into "stopped", coming back to the app would open it. */
    private void makeRoom() { if (pausedByOwner() && !listening()) silence(); else stop(); }
    /** A recording of its own ended. If the voice was turned off meanwhile, its notification must not say it still listens. */
    private void recorded() {
        recording = false;
        if (states.state() == State.STOPPED) for (View v : others) v.onState("microfone desligado");
    }
    private volatile long lastUse = android.os.SystemClock.elapsedRealtime();
    /** Time since the recognizer last heard something. */
    long quietMs() { return android.os.SystemClock.elapsedRealtime() - asr.used; }
    long idleMs() { return android.os.SystemClock.elapsedRealtime() - lastUse; }

    boolean listening() { return live != null || capturing(); }

    /** Stops the answer being spoken and the generation behind it. */
    void interrupt() {
        ended = turns.get();
        silence();
        core.ai.cancel();
    }

    /** One of the two answers to a question that waits, given by touch in the capsule: the same way as if it had been said. False while another request is being answered: the question stays. */
    boolean reply(String word) {
        if (busy) return false;
        control(() -> answer(word, new VoiceDiagnostics.Turn(), true));
        return true;
    }

    /** One of the two voices started or stopped being heard. The state follows what is heard now, whichever report comes last. */
    private void sounds(boolean phones, boolean on) {
        boolean before, now;
        Listener l = listener;
        AudioCapture mic = capture;
        synchronized (soundLock) {
            if (phones) phoneSounds = on; else ownSounds = on;
            if (on) byPhone = phones;
            before = sounding; now = ownSounds || phoneSounds;
            if (before && !now) soundEnded = android.os.SystemClock.elapsedRealtime();
            sounding = now;
            if (l != null) l.setSpeaking(now && mic != null && mic.cancelsEcho());
        }
        if (now) { if (!before) { states.to(State.SPEAKING, "falando"); view.onState(speakingState()); } return; }
        lastUse = android.os.SystemClock.elapsedRealtime();
        if (l != null) l.touch();
        if (busy || speaking()) { if (states.state() == State.SPEAKING) working("preparando o resto"); return; }     // the next sentence is still being made
        greeting = false;
        if (states.state() == State.STOPPED) view.onState("pronto");   // a text read aloud from the conversation
        else settle("fim da fala");
    }

    /** Back to the work that goes on, after a sound that led to nothing or between two sentences. */
    private void working(String why) {
        if (sounding) { states.to(State.SPEAKING, why); view.onState(speakingState()); return; }
        states.to(State.THINKING, why);
        if ("executando".equals(stage)) states.to(State.EXECUTING, why);
        view.onState("pensando");
    }

    private final Listener.Sink sink = new Listener.Sink() {
        @Override public void onLevel(double db, boolean speech) {
            // A long answer being prepared is part of the conversation: it does not expire meanwhile.
            if (busy) { Listener l = listener; if (l != null) l.touch(); }
            if (!sounding) view.onLevel(db, speech);     // while it speaks, the bars are its own voice
        }
        private Listener.Mode last;
        @Override public void onModeChanged(Listener.Mode m) {
            boolean expired = last == Listener.Mode.SESSION && m != Listener.Mode.SESSION;
            last = m;
            if (expired) control(() -> { closeAfterTurn(); settleNow("fim da conversa"); });
        }
        @Override public void onRecognizing() { if (addressed()) states.to(State.RECOGNIZING, "reconhecendo"); Dictation t = dictation; if (t != null) t.recognizing(); }
        @Override public void onSpeechStart() { spokeUp = android.os.SystemClock.elapsedRealtime(); if (greeting) { greeting = false; silence(); } Dictation t = dictation; if (t != null) t.speech(); if (!asr.loaded()) asr.preload(); if (addressed()) { states.to(State.LISTENING, "voz detectada"); view.onState("ouvindo"); } }
        /** Waiting for the name, "ouvindo" at every voice in the room looked like a request that got no answer. */
        private boolean addressed() { Listener l = listener; return l != null && l.addressed(); }
        @Override public void onWake() { askedAgain = false; states.to(State.LISTENING, "palavra de ativação"); view.onState("conversa aberta"); }
        @Override public void onCalled() {
            if (spotter != null && !canHear()) { control(VoiceStack.this::calledAndDeaf); return; }
            // The phone's recognizer has its own microphone: it opens now, or the request said next would be lost.
            if (spotter != null && !busy && !speaking() && liveBy() != null) { control(() -> { synchronized (VoiceStack.this) { Boolean by = live != null || busy || !handsFree ? null : liveBy(); if (by != null) startLive(by, true, false); } }); return; }
            final long at = android.os.SystemClock.elapsedRealtime(); greeter.execute(() -> { try { greet(at); } catch (RuntimeException | UnsatisfiedLinkError e) { core.ai.audit.record("voice", "app", "não respondi ao chamado: " + e.getMessage()); } });
            if (busy || speaking()) working("chamado durante a resposta");     // the answer in progress goes on, and so does its face
            else { states.to(State.LISTENING, "chamado"); view.onState("conversa aberta"); }     // the name inside a conversation left "entendendo" for good
        }
        @Override public void onBargeIn() { interrupt(); states.to(State.LISTENING, "interrompido"); view.onState("interrompido: ouvindo"); }
        @Override public void onIgnored(VoiceDiagnostics.Turn d) {
            // Homologação 0.3.0: ignored speech left no trace on screen. Say why, and what was heard.
            Dictation asked = dictation;
            if (asked != null) { asked.measured(d); dictationFailed(true); }
            keepTurns();
            boolean working = busy || speaking();
            if (!working) states.to(restingState(), "fala ignorada");
            boolean nothing = asked == null && d.addressed && d.speechMs == 0 && d.trouble.isEmpty();
            if (asked == null && d.addressed && !d.trouble.isEmpty()) unrecognized(d.trouble);
            else if (asked == null && d.addressed && d.voicedMs >= SPOKE_MS && d.text != null && d.text.isEmpty()) control(VoiceStack.this::askAgain);
            if (!d.addressed && !d.trouble.isEmpty() && handsFree) control(() -> { if (handsFree() && !canBeCalled()) { stop(); view.onError("Parei de esperar o meu nome: " + d.trouble + ". " + CALL_NEEDS_PACK); } });
            if (nothing) view.onError(d.muted ? "O microfone está mudo: outro aplicativo está gravando ou o acesso está desligado." : "Não ouvi nada. Toque e fale de novo.");
            String heard = d.text == null || d.text.isEmpty() ? "" : " (ouvi: \u201c" + (d.text.length() > 40 ? d.text.substring(0, 40) + "…" : d.text) + "\u201d)";
            if (working) working("fala ignorada"); else view.onState("não respondi: " + d.reason + heard);
            if (!handsFree) control(() -> { closeAfterTurn(); if (!listening()) settleNow("fala ignorada"); });
        }
        @Override public void onTurn(String text, VoiceDiagnostics.Turn d) {
            Dictation t = dictation;
            Listener l = listener;
            if (l != null) keepGain(l);     // Android may end the app without telling it
            if (t != null) { dictation = null; d.reason = "ditado"; t.measured(d); t.text(text); }
            else { keepTurns(); answer(text, d); }
            control(() -> { closeAfterTurn(); settleNow("turno entregue"); });
        }
        @Override public void onPartial(String stable, String tentative) { view.onHearing(stable, tentative); }
        @Override public void onSpeakerAdapted(SpeakerGate g) { saveGate(g); }
    };

    // ---------------------------------------------------------------- answering

    /** After this long the owner is already speaking, or gave up: a late "fala, senhor" would only get in the way. */
    private static final long GREET_MS = 2500;

    /** "IT." → "Fala, senhor.", in the owner's voice of choice. The conversation is already open and goes on listening. */
    private void greet(long at) {
        if (!spokenAnswers() || busy || speaking() || dictation != null || !sessionOpen()) return;
        SpokenOutput out = mouthSoon();
        synchronized (speechLock) {     // with answer(): a reply to the name never silences the answer that began meanwhile
            if (spokeUp > at || busy || !sessionOpen() || android.os.SystemClock.elapsedRealtime() - at > GREET_MS) return;
            long gen = begin(out);
            greeting = true;
            for (SpeechPlanner.Chunk c : planner().plan(replies.called(core.ai.personality()))) out.enqueue(gen, c);
        }
    }

    /** The ladder ended without anybody. The phone's recognizer with its own microphone may still hear, one turn; otherwise the reason is said. */
    private void unrecognized(String why) {
        control(() -> {
            synchronized (VoiceStack.this) {
                Boolean by = busy || speaking() || dictation != null || live != null || states.state() == State.PAUSED || states.state() == State.STOPPED || fell ? null : liveBy();
                if (by != null) { fell = true; startLive(by, false, false); }
                else if (spotter != null && !canHear()) calledAndDeaf();
                else unheardBy(why);
            }
        });
    }

    /** The name was heard and nobody here can write down the request: what is missing is said, instead of "pois não" and silence. */
    private void calledAndDeaf() {
        Listener l = listener;
        if (l != null) l.endSession();
        String why = "Ouvi você me chamar, mas ainda não entendo o pedido. " + (phoneCanHelp() ? "Permita o reconhecimento do celular em Ajustes › Voz e personalidade › Voz e fala" : "Instale o pacote Voz sem internet em Ajustes › Dispositivos e atualizações › Armazenamento") + ", ou escreva para mim.";
        view.onError(why);
        if (!spokenAnswers() || busy || speaking()) return;
        SpokenOutput out = mouthSoon();
        synchronized (speechLock) { if (busy) return; long gen = begin(out); for (SpeechPlanner.Chunk c : planner().plan(why.replace(" ›", ","))) out.enqueue(gen, c); }
    }

    /** Voice long enough to have been a request, not a cough. */
    private static final int SPOKE_MS = 400;
    private volatile boolean askedAgain;

    /** Called by name or by a tap, and nothing was understood: silence would look broken. By voice once in each conversation; after that, or without sound, on the screen. */
    private void askAgain() {
        if (busy || speaking() || dictation != null) return;
        if (askedAgain || !spokenAnswers()) { view.onError(again()); return; }
        final long at = android.os.SystemClock.elapsedRealtime();
        SpokenOutput out = mouthSoon();
        State now = states.state();
        synchronized (speechLock) {
            if (spokeUp > at || busy || now == State.PAUSED || now == State.STOPPED) return;
            askedAgain = true;
            long gen = begin(out);
            for (SpeechPlanner.Chunk c : planner().plan(again())) out.enqueue(gen, c);
        }
    }
    private String again() { return sessionOpen() ? "Não entendi. Pode repetir?" : "Não entendi. Toque e fale de novo."; }

    private void answer(String text, VoiceDiagnostics.Turn d) { answer(text, d, false); }

    /** @param touched the words came from a button: whose voice it is does not matter */
    private void answer(String text, VoiceDiagnostics.Turn d, boolean touched) {
        askedAgain = fell = false;
        final long turn;
        synchronized (speechLock) {
            turn = turns.incrementAndGet();
            if (busy) core.ai.cancel();
            busy = true;
            greeting = false;
            told = null; lost = false;
        }
        stage = "";
        view.onUser(text);
        states.to(State.THINKING, "turno reconhecido");
        view.onState("pensando");
        SpokenOutput voice = null; long begun = 0;
        // Without a voice the request is still answered, on the screen: an exception here left "pensando" for good.
        if (spokenAnswers()) try { voice = mouthSoon(); begun = begin(voice); }
        catch (RuntimeException | UnsatisfiedLinkError e) { voice = null; core.ai.audit.record("voice", "app", "sem voz para responder: " + e.getMessage()); }
        final SpokenOutput out = voice;
        final long gen = begun;
        final SpeechPlanner planner = planner();
        backchannel.setEnabled(prefs.getBoolean("voice_backchannel", true));
        backchannel.turnStarted(System.currentTimeMillis());
        // Moderate backchannel: one short acknowledgement if nothing is ready to be spoken after a while.
        Runnable ack = () -> {
            synchronized (speechLock) {
                String p = over(turn) ? null : backchannel.due(System.currentTimeMillis());
                if (p == null) return;
                d.backchannel = true;
                for (SpeechPlanner.Chunk c : planner.plan(p)) out.enqueue(gen, c);
            }
        };
        Runnable still = () -> {
            synchronized (speechLock) {
                String p = !over(turn) ? backchannel.late(System.currentTimeMillis()) : null;
                if (p != null) for (SpeechPlanner.Chunk c : planner.plan(p)) out.enqueue(gen, c);
            }
        };
        if (out != null) { timer.postDelayed(ack, backchannel.delayMs()); timer.postDelayed(still, backchannel.lateMs()); }
        core.aiThread.execute(() -> {
            if (turns.get() != turn) { endOfAnswer(ack, still); return; }     // the owner already asked something else
            Response r;
            SpokenAnswer spoken = new SpokenAnswer();
            try {
                StringBuilder streamed = new StringBuilder();
                final long began = android.os.SystemClock.elapsedRealtime();
                // With "only my voice" on, the core is told of a voice that was not compared: its yes does not act, erase or send.
                Request heard = Request.spoken(text);
                r = over(turn) ? enough("") : core.ai.handle(!touched && !d.ownerChecked && speakerFilterOn() ? heard.withVoiceUnchecked() : heard, new Intelligence.Sink() {
                    private boolean accepted;
                    @Override public boolean cancelled() { return over(turn); }
                    @Override public void stage(String s) {
                        boolean acting = "executando".equals(s);
                        // Only that it was heard and started; what happened is said at the end, by whoever did it.
                        if (acting && !accepted && turns.get() == turn) { accepted = true; String ok = replies.accepted(core.ai.personality()); if (!ok.isEmpty()) say(turn, out, gen, planner.plan(ok)); }
                        spoken.acting(acting);
                        if (acting) states.to(State.EXECUTING, "executando um comando");
                        else if (states.state() == State.EXECUTING) states.to(State.THINKING, s);
                        stage = s;
                        view.onStage(s);
                    }
                    @Override public void piece(String t) {
                        streamed.append(t);
                        view.onPartialAnswer(streamed.toString());
                        for (String sentence : spoken.piece(t)) say(turn, out, gen, planner.plan(sentence));
                    }
                });
                if (r.text == null || r.text.trim().isEmpty()) throw new IllegalStateException("resposta vazia");
                if (ended == turn && r.route == Response.Route.ERROR) r = enough(r.requestId);     // ended by the owner is not a failure
                d.answerMs = android.os.SystemClock.elapsedRealtime() - began;
                d.intent = r.intent == null ? "" : r.intent;
                d.intentConfidence = r.confidence;
                d.result = r.route.name();
                if (r.understood != null) d.understood = r.understood;
                if (r.text.startsWith("Não ouvi bem")) { d.failedAt = VoiceDiagnostics.Stage.RECOGNITION; d.reason = "transcrição duvidosa: pediu confirmação"; }
                else if (r.route == Response.Route.CLARIFY) { d.failedAt = VoiceDiagnostics.Stage.INTERPRETATION; d.reason = "intenção incerta: pediu esclarecimento"; }
                else if (r.route == Response.Route.ERROR) { d.failedAt = VoiceDiagnostics.Stage.EXECUTION; d.reason = r.text; }
                // T35: the grounding note (or correction) came after the streamed sentences; it is said too.
                boolean grounded = false;
                for (String t : r.tools) grounded |= t.startsWith("grounding:");
                if (!r.needsTouch()) for (String t : spoken.finish(r.text, grounded)) say(turn, out, gen, planner.plan(t));
            } catch (RuntimeException | UnsatisfiedLinkError e) {
                d.failedAt = VoiceDiagnostics.Stage.EXECUTION; d.reason = "erro: " + e.getMessage();
                if (ended == turn) r = enough("");
                else { say(turn, out, gen, planner.plan(FAILED)); r = null; }
            }
            if (r != null && r.needsTouch()) { d.failedAt = VoiceDiagnostics.Stage.SPEAKER; d.reason = "confirmação pede toque"; }
            keepTurns();
            endOfAnswer(ack, still);
            if (r != null && r.needsTouch()) {     // the question stays, with its buttons
                synchronized (speechLock) { if (turns.get() != turn) return; busy = false; }
                stage = ""; liveSession = false;
                view.onStage("");
                view.onTouchNeeded(TOUCH, r.asked, core.ai.left(r.asked));
                settle("confirmação pede toque");
                return;
            }
            if (listening() && !asr.loaded()) asr.preload();   // it gave its place to the model: back before the next sentence
            if (turns.get() != turn) return;      // the newer turn owns the state and the screens
            stage = "";
            try {
                view.onStage("");
                if (r == null) view.onError(FAILED);
                else {
                    view.onAnswer(r);
                    synchronized (speechLock) { if (turns.get() == turn) told = r; }
                    if (lost || out == null) view.onUnheard(r);
                }
            } finally { synchronized (speechLock) { if (turns.get() == turn) busy = false; } }     // a newer request keeps it; after it was handed over: before, the service could end with the answer still on its way
            core.warm(false);                     // this turn is read now, while the answer is spoken
            if (!speaking()) settle(r != null ? "resposta entregue" : "falha ao responder");
            Reminders.after(core.context);
        });
    }

    /** Stopped by the owner, or another request took its place: from here on it says nothing and does nothing. */
    private boolean over(long turn) { return ended == turn || turns.get() != turn; }

    /** Queues answer chunks; the backchannel is closed first, under the same lock, so it can never follow them. */
    private void say(long turn, SpokenOutput out, long gen, List<SpeechPlanner.Chunk> chunks) {
        synchronized (speechLock) {
            backchannel.answerStarted();
            if (out != null && !over(turn)) for (SpeechPlanner.Chunk c : chunks) out.enqueue(gen, c);
        }
    }

    private static final String FAILED = "Não consegui responder agora. Tente de novo.";
    private static Response enough(String id) { return new Response(id, Response.Route.RULE, "Tudo bem, parei.", tech.elonext.ai.language.Intents.CANCEL, 1, null, null, null, null, 0, null); }

    private void endOfAnswer(Runnable ack, Runnable still) {
        synchronized (speechLock) { backchannel.answerStarted(); }
        timer.removeCallbacks(ack); timer.removeCallbacks(still);
    }

    /**
     * One planner per answer. Expressive speech (cap. 64) is on unless the owner turned it off; an alternative Kokoro
     * voice per style ("voice_style_ALERT" etc.) is used only when the owner chose one and the own voice is Kokoro.
     */
    private SpeechPlanner planner() {
        if (!prefs.getBoolean("voice_expressive", true)) return new SpeechPlanner(pronunciation);
        ExpressiveSpeech e = new ExpressiveSpeech();
        String t = ttsId;
        if (output != null && t != null && t.startsWith("kokoro"))
            for (ExpressiveSpeech.Style st : ExpressiveSpeech.Style.values()) e.voiceFor(st, prefs.getInt("voice_style_" + st.name(), -1));
        return new SpeechPlanner(pronunciation, e);
    }

    /** Reads a text aloud with the own voice, or the phone's when that is not installed or did not load. */
    boolean speak(String text) {
        if (speechInstalled()) try { loadVoice(); } catch (RuntimeException | UnsatisfiedLinkError e) { core.ai.audit.record("voice", "app", "voz própria não abriu: " + e.getMessage()); }
        SpokenOutput out = mouth();
        long gen = begin(out);
        for (SpeechPlanner.Chunk c : planner().plan(text)) out.enqueue(gen, c);
        return true;
    }

    void teachPronunciation(String word, String spoken) {
        pronunciation.teach(word, spoken);
        prefs.edit().putString("voice_pron", pronunciation.toJson()).apply();
    }

    // ---------------------------------------------------------------- speaker check (optional)

    boolean speakerInstalled() { return installed(SPEAKER) != null; }

    /**
     * The owner's enrollment, or null when absent, unreadable or made with another speaker model. Since 0.7.0 the
     * profile is sealed with a key of the Android Keystore (AES-GCM, not exportable); a plain profile of an older
     * version is sealed on first read and the plain copy removed.
     */
    SpeakerGate speakerGate() {
        String j = null;
        String sealed = prefs.getString("voice_speaker_gate_sealed", "");
        if (!sealed.isEmpty()) {
            try { j = new String(new KeystoreSealer().open(android.util.Base64.decode(sealed, android.util.Base64.NO_WRAP)), java.nio.charset.StandardCharsets.UTF_8); }
            catch (Exception e) { return null; }
        } else {
            j = prefs.getString("voice_speaker_gate", "");
            if (j.isEmpty()) return null;
        }
        try {
            SpeakerGate g = SpeakerGate.fromJson(j);
            if (sealed.isEmpty()) saveGate(g);
            return SPEAKER.equals(g.model()) && g.enrolled() ? g : null;
        } catch (IllegalArgumentException e) { return null; }
    }

    /** Stores the profile sealed; never in the clear, never in a backup (allowBackup=false). */
    void saveGate(SpeakerGate g) {
        try {
            byte[] box = new KeystoreSealer().seal(g.toJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            prefs.edit().putString("voice_speaker_gate_sealed", android.util.Base64.encodeToString(box, android.util.Base64.NO_WRAP)).remove("voice_speaker_gate").apply();
        } catch (Exception e) {
            throw new IllegalStateException("não consegui guardar o perfil de voz com segurança neste celular", e);
        }
    }

    /** Lets push-to-talk turns that clearly match the owner improve the profile (owner's choice, off by default). */
    boolean speakerAdaptOn() { return prefs.getBoolean("voice_speaker_adapt", false); }
    synchronized void setSpeakerAdapt(boolean on) {
        prefs.edit().putBoolean("voice_speaker_adapt", on).apply();
        if (listener != null) listener.setAdaptOwner(on);
    }

    /** Partial results period (T36): each one recognizes only the audio since the last pause inside the turn. */
    static final int PARTIAL_MS = 700;
    boolean partialsOn() { return prefs.getBoolean("voice_partials", false); }
    synchronized void setPartials(boolean on) {
        prefs.edit().putBoolean("voice_partials", on).apply();
        if (listener != null) listener.setPartialEveryMs(on ? PARTIAL_MS : 0);
    }

    /** Hands-free listening ignores voices that are not the enrolled owner's; push-to-talk never does. */
    boolean speakerFilterOn() { return prefs.getBoolean("voice_speaker_filter", false) && speakerInstalled(); }

    synchronized void setSpeakerFilter(boolean on) {
        prefs.edit().putBoolean("voice_speaker_filter", on).apply();
        SpeakerGate g = on ? speakerGate() : null;
        if (listener != null) listener.setSpeakerCheck(g == null ? null : embedder(), g, SPEAKER_MIN_MS);
    }

    private synchronized SpeechEngines.SpeakerEmbedder embedder() {
        if (speakerEmbedder == null) speakerEmbedder = SherpaVoice.speaker(new File(installed(SPEAKER)), 2);
        return speakerEmbedder;
    }

    interface EnrollStep {
        void onStep(String instruction);
        void onDone(SpeakerGate.Enrollment e, VoiceEnrollment.Quality q);
        void onProblem(String problem, VoiceEnrollment.Quality q);
    }

    /**
     * One continuous take (etapa 51): 0.7 s of quiet for the room, then the owner speaks naturally until the countdown
     * ends. The take is checked (noise, saturation, level, amount of speech), cut into overlapping windows and
     * enrolled; a bad take says exactly why and nothing is saved. Blocks: run off the UI thread. Only the voice vector
     * is kept (sealed in the Keystore), never the audio.
     */
    void enrollSpeaker(EnrollStep ui) throws InterruptedException {
        if (!speakerInstalled()) { ui.onProblem("Falta a parte que reconhece vozes. Baixe em Ajustes › Dispositivos e atualizações › Armazenamento e volte aqui.", null); return; }
        boolean wasListening = listening() && handsFree;
        recording = true;
        try {
            makeRoom();
            float[] take = recordTake(ui);
            VoiceEnrollment.Result r = VoiceEnrollment.enroll(take, embedder(), SPEAKER_THRESHOLD, SPEAKER);
            if (!r.ok()) { ui.onProblem(r.problem, r.quality); return; }
            saveGate(r.enrollment.gate);
            if (listener != null && speakerFilterOn()) listener.setSpeakerCheck(embedder(), r.enrollment.gate, SPEAKER_MIN_MS);
            ui.onDone(r.enrollment, r.quality);
        } finally {
            if (wasListening) { recording = false; start(true); } else recorded();
        }
    }

    private float[] recordTake(EnrollStep ui) throws InterruptedException {
        int seconds = VoiceEnrollment.RECORD_SECONDS;
        float[] buf = new float[VoiceEnrollment.RATE * seconds];
        int[] pos = {0};
        ui.onStep("Fique em silêncio um instante…");
        // Echo cancellation and platform AGC stay off (no playback during the take, and the gain must not pump);
        // the platform noise suppressor, where it exists, stays on exactly as in listening, so both hear the same.
        AudioCapture cap = new AudioCapture(false, false, false);
        cap.start((f, n) -> { synchronized (pos) { int k = Math.min(n, buf.length - pos[0]); System.arraycopy(f, 0, buf, pos[0], k); pos[0] += k; } });
        try {
            Thread.sleep(VoiceEnrollment.LEAD_MS);
            for (int left = seconds - 1; left > 0; left--) {
                ui.onStep("Fale naturalmente, sobre qualquer assunto (por exemplo, como foi seu dia)… " + left + " s");
                Thread.sleep(1000);
            }
            Thread.sleep(300);
        } finally { cap.stop(); }
        ui.onStep("Conferindo a gravação…");
        synchronized (pos) { return Arrays.copyOf(buf, pos[0]); }
    }

    synchronized void clearSpeaker() {
        prefs.edit().remove("voice_speaker_gate").remove("voice_speaker_gate_sealed").putBoolean("voice_speaker_filter", false).apply();
        if (listener != null) listener.setSpeakerCheck(null, null, SPEAKER_MIN_MS);
    }

    // ---------------------------------------------------------------- calibration

    Calibration calibration() {
        String j = prefs.getString("voice_calibration", "");
        if (j.isEmpty()) return null;
        try { return Calibration.fromJson(j); } catch (IllegalArgumentException e) { return null; }
    }

    interface CalibrationStep { void onStep(String instruction); void onDone(Calibration c); }

    /** 3 s of room noise, then 5 s of the owner's normal speech at the usual distance. Blocks: run off the UI thread. */
    void calibrate(CalibrationStep ui) throws InterruptedException {
        boolean wasListening = listening() && handsFree;
        Calibration c = null;
        recording = true;
        try {
            makeRoom();
            float[] noise = record(3, "Fique em silêncio por 3 segundos…", ui::onStep);
            float[] speech = record(5, "Agora fale normalmente, da distância de costume: \"Elonext, qual é a previsão para amanhã?\"", ui::onStep);
            c = Calibration.measure(noise, speech);
        } finally { if (wasListening && c != null) recording = false; else recorded(); }
        prefs.edit().putString("voice_calibration", c.toJson()).apply();
        android.content.SharedPreferences.Editor e = prefs.edit();     // the next listener starts from the new gain and threshold, on any microphone
        for (String k : prefs.getAll().keySet()) if (k.startsWith("voice_gain")) e.remove(k);
        e.apply();
        ui.onDone(c);
        if (wasListening) start(true);
    }

    static final String SOUNDS = "sounds-ced-tiny-int8";
    boolean soundsInstalled() { return installed(SOUNDS) != null; }

    /** "que barulho é esse?": waits for the assistant to stop talking, records, names the sound and drops the audio. */
    void hearAround(String about) {
        String dir = installed(SOUNDS);
        if (dir == null || recording) return;
        boolean wasListening = listening() && handsFree;
        String said;
        recording = true;
        try {
            for (int i = 0; i < 80 && speaking(); i++) Thread.sleep(100);
            makeRoom();
            float[] pcm = record(tech.elonext.ai.voice.AmbientSounds.RECORD_SECONDS, "", s -> { });
            try (SpeechEngines.SoundTagger tagger = SherpaVoice.sounds(new File(dir), 2)) {
                said = tech.elonext.ai.voice.AmbientSounds.answer(tagger.tag(pcm, 16000), Levels.rmsDb(pcm), about);
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); said = null; }
        catch (RuntimeException | UnsatisfiedLinkError e) {
            core.ai.audit.record("voice", "app", "sons do ambiente: " + e.getClass().getSimpleName());
            said = "Não consegui escutar o ambiente agora.";
        } finally { if (wasListening) { recording = false; start(true); } else recorded(); }
        if (said != null) VisionAnswer.speak(core, said);
    }

    interface Prompt { void show(String instruction); }

    private float[] record(int seconds, String instruction, Prompt ui) throws InterruptedException {
        ui.show(instruction);
        float[] buf = new float[16000 * seconds];
        int[] pos = {0};
        AudioCapture cap = newCapture();
        cap.start((f, n) -> { synchronized (pos) { int k = Math.min(n, buf.length - pos[0]); System.arraycopy(f, 0, buf, pos[0], k); pos[0] += k; } });
        try { Thread.sleep(seconds * 1000L + 300); } finally { cap.stop(); }
        synchronized (pos) { return buf; }
    }

    /** Recognizer loaded on first use and releasable at any time (the Governor may need its memory). */
    static final class LazyRecognizer implements SpeechEngines.Recognizer {
        interface Loader { SpeechEngines.Recognizer load(); }
        private Loader loader; private String id = "";
        private volatile SpeechEngines.Recognizer r;
        /** Times in a row that a sentence could not be recognized because this failed or did not open. */
        volatile int failures;
        volatile long used = android.os.SystemClock.elapsedRealtime();

        @Override public boolean ready() { return r != null; }
        synchronized void setLoader(Loader l, String id) { loader = l; this.id = id; }
        @Override public String id() { return id; }
        @Override public synchronized String transcribe(float[] pcm, int sampleRate) {
            used = android.os.SystemClock.elapsedRealtime();
            try {
                if (r == null) { if (loader == null) return ""; r = loader.load(); }
                String text = r.transcribe(pcm, sampleRate);
                failures = 0;
                return text;
            } catch (RuntimeException | UnsatisfiedLinkError e) { failures++; throw e; }
        }
        @Override public synchronized String transcribe(float[] pcm, int sampleRate, String names) {
            used = android.os.SystemClock.elapsedRealtime();
            return r == null ? transcribe(pcm, sampleRate) : r.transcribe(pcm, sampleRate, names);
        }
        @Override public boolean usesNames() { SpeechEngines.Recognizer now = r; return now != null && now.usesNames(); }
        boolean loaded() { return r != null; }
        synchronized void release() { if (r != null) { r.close(); r = null; } }
        void preload() {
            synchronized (this) { if (loader == null) return; }
            Thread t = new Thread(() -> {
                // A failed preload is already reported to the Guardian by the loader; it must not end the app.
                try { synchronized (this) { used = android.os.SystemClock.elapsedRealtime(); if (r == null && loader != null) r = loader.load(); } } catch (RuntimeException | UnsatisfiedLinkError ignored) { }
            }, "elx-asr-load");
            t.setDaemon(true);
            t.start();
        }
        @Override public void close() { release(); }
    }
}
