package tech.elonext.ai.app;

import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.ModelDownloadListener;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import tech.elonext.ai.voice.EarLadder;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The speech recognizers that Android offers, for whoever did not install the voice pack. Two of them, in this order: the
 * one that Android guarantees to keep the sound on the device, and the phone's usual one, which may send it to its maker
 * and so needs the owner's yes. From Android 13 on they receive the sound ELONEXT already captured ({@link #ear}); before
 * that, or when the recognizer does not take it, ELONEXT closes its microphone and lets it hear one turn ({@link #listen}).
 *
 * <p>ELONEXT is itself a recognizer for Android ({@link Dictate}). The one used here is always chosen by name among the
 * others, never "the default of the phone": that could be this same app calling itself without end.
 */
final class PhoneEars {
    enum Support { UNKNOWN, READY, DOWNLOADABLE, DOWNLOADING, NONE }

    /**
     * The owner said yes to the phone's usual recognizer for taps, conversations and the bubble. The yes of older versions
     * ("phone_ears_allowed") was only for the button of the voice screen, so it does not count here.
     */
    static final String ALLOWED = "phone_ears_turns_allowed";
    /** The on-device one cannot hear Portuguese, whatever Android says of it: until when it is left out, and why. */
    private static final String FAILED = "phone_ears_device_failed", FAILED_WHY = "phone_ears_device_why";
    private static final long FAILED_MS = 24 * 3_600_000L, DEVICE_REST_MS = 600_000, ASK_AGAIN_MS = 30_000, NO_ANSWER_MS = 10_000;
    private static final String LANGUAGE = "pt-BR";
    private static final int RATE = 16000;
    /** More than Android's pipe holds: only whoever really reads the sound lets the writer finish. */
    private static final int TAIL_BYTES = 80 * 1024;

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Support onDevice = Support.UNKNOWN;
    /** That recognizer opened the microphone by itself instead of reading the sound: it only serves turn by turn. */
    private volatile boolean deviceNeedsMic, usualNeedsMic;
    /** After a failure that may pass, the usual one goes first for a while. */
    private volatile long deviceRestUntil;
    private volatile long askedAt = -ASK_AGAIN_MS;
    /** The on-device recognizer became ready: what had given up on it may try again. */
    volatile Runnable changed = () -> {};

    PhoneEars(Context c, SharedPreferences prefs) { context = c; this.prefs = prefs; }

    // ---------------------------------------------------------------- what this phone has

    boolean hasOnDevice() { return Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context); }
    boolean allowed() { return prefs.getBoolean(ALLOWED, false); }
    void allow(boolean on) { prefs.edit().putBoolean(ALLOWED, on).apply(); }

    /** The recognizer of the phone: the owner's choice in Android when it is not ELONEXT, then one that came with the system. Null when there is no other. */
    ComponentName usual() {
        List<ComponentName> all = new ArrayList<>();
        ComponentName system = null;
        for (ResolveInfo r : context.getPackageManager().queryIntentServices(new Intent(RecognitionService.SERVICE_INTERFACE), 0)) {
            if (r.serviceInfo == null || ours(r.serviceInfo.packageName) || !r.serviceInfo.exported) continue;
            ComponentName n = new ComponentName(r.serviceInfo.packageName, r.serviceInfo.name);
            all.add(n);
            if (system == null && r.serviceInfo.applicationInfo != null && (r.serviceInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) system = n;
        }
        String chosen = null;
        try { chosen = android.provider.Settings.Secure.getString(context.getContentResolver(), "voice_recognition_service"); } catch (SecurityException e) { /* this Android does not tell */ }
        ComponentName c = chosen == null ? null : ComponentName.unflattenFromString(chosen);
        return c != null && all.contains(c) ? c : system != null ? system : all.isEmpty() ? null : all.get(0);
    }

    /** This app and its other edition. */
    static boolean ours(String pkg) { return pkg != null && (pkg.equals(AppEdition.OFFICIAL) || pkg.startsWith(AppEdition.OFFICIAL + ".")); }

    Support support() { return Build.VERSION.SDK_INT >= 33 && failed() != null && failed().startsWith("falta") ? Support.DOWNLOADABLE : onDevice; }

    private String failed() {
        long left = prefs.getLong(FAILED, 0) - System.currentTimeMillis();
        return left > 0 && left <= FAILED_MS ? prefs.getString(FAILED_WHY, "o reconhecimento sem internet deste celular não tem português") : null;
    }
    private void deviceFailed(int code, EarLadder.Unheard why) {
        deviceRestUntil = android.os.SystemClock.elapsedRealtime() + DEVICE_REST_MS;
        if (code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
            prefs.edit().putLong(FAILED, System.currentTimeMillis() + FAILED_MS).putString(FAILED_WHY, why.getMessage()).apply();
    }
    private void deviceReady() {
        onDevice = Support.READY; deviceRestUntil = 0;
        prefs.edit().remove(FAILED).remove(FAILED_WHY).apply();
        changed.run();
    }

    /** Asks Android which languages the on-device recognizer has. Blocks up to {@code ms}; never on the main thread. */
    Support check(long ms) {
        if (!hasOnDevice()) return onDevice = Support.NONE;
        if (Build.VERSION.SDK_INT < 33) return onDevice = Support.READY;     // Android 12 does not answer: trying is the only way to know
        CountDownLatch done = new CountDownLatch(1);
        main.post(() -> ask(done));
        try { done.await(ms, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return onDevice;
    }

    @TargetApi(33) private void ask(CountDownLatch done) {
        SpeechRecognizer r;
        askedAt = android.os.SystemClock.elapsedRealtime();
        try { r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context); }
        catch (RuntimeException e) { onDevice = Support.NONE; done.countDown(); return; }
        boolean[] over = new boolean[1];
        Runnable close = () -> { if (over[0]) return; over[0] = true; r.destroy(); done.countDown(); };
        main.postDelayed(close, NO_ANSWER_MS);     // some never answer: it does not stay open
        try {
            r.checkRecognitionSupport(intent(false), context.getMainExecutor(), new RecognitionSupportCallback() {
                @Override public void onSupportResult(RecognitionSupport s) {
                    Support was = onDevice;
                    onDevice = portuguese(s.getInstalledOnDeviceLanguages()) ? Support.READY : portuguese(s.getPendingOnDeviceLanguages()) ? Support.DOWNLOADING
                        : portuguese(s.getSupportedOnDeviceLanguages()) ? Support.DOWNLOADABLE : Support.NONE;
                    if (onDevice == Support.READY && (was == Support.DOWNLOADING || was == Support.DOWNLOADABLE)) deviceReady();
                    close.run();
                }
                @Override public void onError(int code) {       // some do not answer this question and hear all the same
                    onDevice = code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ? Support.NONE : code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ? Support.DOWNLOADABLE : Support.READY;
                    close.run();
                }
            });
        } catch (RuntimeException e) { onDevice = Support.READY; close.run(); }
    }

    static boolean portuguese(List<String> languages) {
        for (String l : languages) if (l != null && l.toLowerCase(Locale.ROOT).startsWith("pt")) return true;
        return false;
    }

    /** Android brings the Portuguese of its own recognizer, with its own screen; {@code then} on the main thread, true when it is here. */
    void bring(java.util.function.Consumer<Boolean> then) {
        if (Build.VERSION.SDK_INT < 33 || !hasOnDevice()) { then.accept(false); return; }
        main.post(() -> download(then));
    }

    @TargetApi(33) private void download(java.util.function.Consumer<Boolean> then) {
        SpeechRecognizer r;
        try { r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context); } catch (RuntimeException e) { then.accept(false); return; }
        onDevice = Support.DOWNLOADING; askedAt = android.os.SystemClock.elapsedRealtime();
        prefs.edit().remove(FAILED).remove(FAILED_WHY).apply();
        try {
            if (Build.VERSION.SDK_INT >= 34) watch(r, then);
            else { r.triggerModelDownload(intent(false)); then.accept(false); r.destroy(); }
        } catch (RuntimeException e) { onDevice = Support.DOWNLOADABLE; r.destroy(); then.accept(false); }
    }

    @TargetApi(34) private void watch(SpeechRecognizer r, java.util.function.Consumer<Boolean> then) {
        r.triggerModelDownload(intent(false), context.getMainExecutor(), new ModelDownloadListener() {
            @Override public void onProgress(int percent) { }
            @Override public void onSuccess() { deviceReady(); r.destroy(); then.accept(true); }
            @Override public void onScheduled() { r.destroy(); then.accept(false); }
            @Override public void onError(int error) { onDevice = Support.DOWNLOADABLE; r.destroy(); then.accept(false); }
        });
    }

    // ---------------------------------------------------------------- one recognizer, chosen

    private Intent intent(boolean partials) {
        return new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName())
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, partials)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
    }

    /** On the main thread. Null when it is not there any more. */
    private SpeechRecognizer create(boolean device) {
        if (device) return Build.VERSION.SDK_INT >= 31 ? SpeechRecognizer.createOnDeviceSpeechRecognizer(context) : null;
        ComponentName n = usual();
        return n == null ? null : SpeechRecognizer.createSpeechRecognizer(context, n);
    }

    /** Android does not tell when a download ends later: asked again now and then, without waiting for the answer. */
    private void askAgain() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (Build.VERSION.SDK_INT < 33 || now - askedAt < ASK_AGAIN_MS) return;
        askedAt = now;
        main.post(() -> ask(new CountDownLatch(1)));
    }

    private String lacks(boolean device) {
        if (device) {
            if (!hasOnDevice()) return "este celular não tem reconhecimento de voz próprio sem internet";
            if (onDevice == Support.DOWNLOADING || onDevice == Support.DOWNLOADABLE) askAgain();
            if (failed() != null) return failed();
            switch (onDevice) {
                case NONE: return "o reconhecimento sem internet deste celular não tem português";
                case DOWNLOADABLE: return "falta baixar o português no reconhecimento do Android";
                case DOWNLOADING: return "o Android ainda está baixando o português";
                default: return null;
            }
        }
        if (usual() == null) return "este celular não tem outro reconhecimento de voz";
        return allowed() ? null : "o reconhecimento do celular espera a sua autorização";
    }

    /** The error in the owner's words; null when it only heard nothing. */
    static EarLadder.Unheard trouble(int code) {
        switch (code) {
            case SpeechRecognizer.ERROR_NO_MATCH: case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return null;
            case SpeechRecognizer.ERROR_NETWORK: case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return new EarLadder.Unheard("o reconhecimento do celular precisa de internet", false);
            case SpeechRecognizer.ERROR_SERVER: return new EarLadder.Unheard("o reconhecimento do celular não respondeu", false);
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return new EarLadder.Unheard("o reconhecimento do celular está sem acesso ao microfone", true);
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: case SpeechRecognizer.ERROR_TOO_MANY_REQUESTS: return new EarLadder.Unheard("o reconhecimento do celular está ocupado", false);
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED: return new EarLadder.Unheard("o reconhecimento do celular não tem português", true);
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE: return new EarLadder.Unheard("falta baixar o português no reconhecimento do Android", true);
            case SpeechRecognizer.ERROR_AUDIO: return new EarLadder.Unheard("o reconhecimento do celular não conseguiu usar o som", false);
            default: return new EarLadder.Unheard("o reconhecimento do celular falhou", false);
        }
    }

    private static String text(Bundle b) {
        List<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() || r.get(0) == null ? "" : r.get(0).trim();
    }

    private static class Quiet implements RecognitionListener {
        @Override public void onReadyForSpeech(Bundle b) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float db) { }
        @Override public void onBufferReceived(byte[] b) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onError(int code) { }
        @Override public void onResults(Bundle b) { }
        @Override public void onPartialResults(Bundle b) { }
        @Override public void onEvent(int type, Bundle b) { }
    }

    // ---------------------------------------------------------------- with the sound ELONEXT captured (Android 13+)

    /** A step of the ladder. {@code device}: the one that never leaves the phone. */
    EarLadder.Ear ear(boolean device) { return new Piped(device); }

    /** That one took the microphone for itself, once: from then on it only serves turn by turn. */
    boolean needsMic(boolean device) { return Build.VERSION.SDK_INT < 33 || (device ? deviceNeedsMic : usualNeedsMic); }

    private final class Piped implements EarLadder.Ear {
        private final boolean device;
        private volatile Hearing now;
        Piped(boolean device) { this.device = device; }

        @Override public String id() { return device ? "android-no-aparelho" : "android"; }
        @Override public boolean local() { return device; }
        /** The names are the apps and people of this phone: they never go to a recognizer that may leave it. */
        @Override public boolean usesNames() { return device; }
        @Override public long patienceMs(int audioMs) { return 6_000 + audioMs; }
        @Override public String missing() {
            String l = lacks(device);
            return l != null ? l : needsMic(device) ? "este Android só reconhece pelo próprio microfone" : null;
        }

        @Override public String hear(float[] pcm, int rate, String names) throws EarLadder.Unheard {
            if (rate != RATE || Build.VERSION.SDK_INT < 33) throw new EarLadder.Unheard("formato de som não aceito", true);
            Hearing h = now = new Hearing(pcm, names);
            try { return h.text(); }
            catch (EarLadder.Unheard e) {
                if (h.tookTheMicrophone) { if (device) deviceNeedsMic = true; else usualNeedsMic = true; }
                throw e;
            } finally { now = null; }
        }
        @Override public void cancel() { Hearing h = now; if (h != null) h.end("interrompido"); }

        private final class Hearing extends Quiet {
            private final CountDownLatch done = new CountDownLatch(1);
            private final byte[] sound;
            private final String names;
            private SpeechRecognizer recognizer;
            private ParcelFileDescriptor read, write;
            private volatile boolean fed;
            private volatile int given;
            volatile boolean tookTheMicrophone;
            private String text = ""; private EarLadder.Unheard why;

            Hearing(float[] pcm, String names) {
                sound = new byte[Math.max(pcm.length * 2 + RATE, TAIL_BYTES)];      // the voice and at least half a second of silence
                for (int i = 0; i < pcm.length; i++) {
                    int v = Math.round(Math.max(-1, Math.min(1, pcm[i])) * 32767);
                    sound[2 * i] = (byte) v; sound[2 * i + 1] = (byte) (v >> 8);
                }
                this.names = names;
            }

            String text() throws EarLadder.Unheard {
                try { ParcelFileDescriptor[] p = ParcelFileDescriptor.createPipe(); read = p[0]; write = p[1]; }
                catch (IOException e) { throw new EarLadder.Unheard("o celular não abriu o som para reconhecer", false); }
                main.post(this::start);
                Thread feeder = new Thread(() -> {
                    try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(write)) { for (int n; given < sound.length; given += n) { n = Math.min(4096, sound.length - given); o.write(sound, given, n); } fed = true; } catch (IOException e) { /* closed by whoever was reading */ }
                }, "elx-ear-feed");
                feeder.setDaemon(true);
                feeder.start();
                try { done.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); end("interrompido"); }
                boolean ignored = why == null && !read(fed, given);
                shut(read);        // frees a writer that nobody was reading
                if (ignored) { tookTheMicrophone = true; throw new EarLadder.Unheard("este Android só reconhece pelo próprio microfone", true); }
                if (why != null) throw why;
                return text;
            }

            @TargetApi(33) private void start() {
                if (done.getCount() == 0) return;
                try {
                    recognizer = create(device);
                    if (recognizer == null) { fail(new EarLadder.Unheard("este celular não tem outro reconhecimento de voz", true)); return; }
                    recognizer.setRecognitionListener(this);
                    Intent i = intent(false)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE);
                    if (names != null && !names.isEmpty()) i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, split(names));
                    recognizer.startListening(i);
                } catch (RuntimeException e) { fail(new EarLadder.Unheard("o reconhecimento do celular não abriu", false)); }
            }

            @Override public void onResults(Bundle b) { text = PhoneEars.text(b); finish(); }
            @Override public void onError(int code) { why = trouble(code); if (device && why != null) deviceFailed(code, why); finish(); }
            private void fail(EarLadder.Unheard e) { why = e; finish(); }
            void end(String because) { main.post(() -> { if (done.getCount() > 0) fail(new EarLadder.Unheard(because, false)); }); }

            /** On the main thread, once: the recognizer lets go before the answer is given. */
            private void finish() {
                if (done.getCount() == 0) return;
                if (recognizer != null) { recognizer.destroy(); recognizer = null; }
                done.countDown();
            }
        }
    }

    /** The recognizer took sound from us: all of it, or more than waits in Android's pipe without a reader. An answer may come before the end. */
    static boolean read(boolean all, int given) { return all || given > 64 * 1024; }

    private static void shut(ParcelFileDescriptor p) { try { p.close(); } catch (IOException e) { /* already closed */ } }

    /** As {@link tech.elonext.ai.voice.SpokenNames} writes them. */
    static ArrayList<String> split(String names) {
        ArrayList<String> l = new ArrayList<>();
        for (String n : names.split("[/\\n,]")) if (!n.trim().isEmpty() && l.size() < 100) l.add(n.trim());
        return l;
    }

    // ---------------------------------------------------------------- one turn with its own microphone

    /** One turn heard by the phone. Every call on the main thread; exactly one of {@link #text} and {@link #failed} ends it. */
    interface Live {
        void ready();
        default void level(float rms) {}
        default void partial(String text) {}
        default void recognizing() {}
        void text(String text);
        void failed(String why);
    }

    /** The recognizer that can hear a turn with its own microphone: true the one that stays on the phone, false the usual one, null none. */
    Boolean turnBy() {
        boolean device = hasOnDevice() && lacks(true) == null;
        if (device && android.os.SystemClock.elapsedRealtime() >= deviceRestUntil) return true;
        return lacks(false) == null ? (Boolean) false : device ? (Boolean) true : null;
    }

    /** What is said when nobody can. */
    String whyNot() { return hasOnDevice() ? lacks(true) : lacks(false); }

    static final long OPEN_MS = 6_000, SPEAK_MS = 60_000, ANSWER_MS = 12_000;

    final class Turn extends Quiet {
        private final Live to; private final boolean device;
        private SpeechRecognizer r; private boolean over;
        private String names;
        /** Android may never answer: without an end, the owner would wait in silence. */
        private final Runnable late = () -> { if (!isOver()) { end(); tell(); } };
        private boolean isOver() { return over; }
        private void tell() { if (device) deviceFailed(0, null); to.failed("o reconhecimento do celular não respondeu"); }
        private void within(long ms) { main.removeCallbacks(late); main.postDelayed(late, ms); }
        private Turn(boolean device, Live to) { this.device = device; this.to = to; }
        private void start() {
            if (over) return;
            try {
                r = create(device);
                if (r == null) { end(); to.failed("este celular não tem outro reconhecimento de voz"); return; }
                r.setRecognitionListener(this);
                Intent i = intent(true);
                if (names != null && !names.isEmpty()) i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, split(names));
                r.startListening(i);
                within(OPEN_MS);
            } catch (RuntimeException e) { end(); if (device) deviceFailed(0, null); to.failed("o reconhecimento do celular não abriu"); }
        }
        private void end() { over = true; main.removeCallbacks(late); if (r != null) { r.destroy(); r = null; } }
        /** Closes its microphone now; nothing more is told. */
        void cancel() { main.post(this::end); }
        @Override public void onReadyForSpeech(Bundle b) { if (over) return; within(SPEAK_MS); to.ready(); }
        @Override public void onRmsChanged(float db) { if (!over) to.level(db); }
        @Override public void onEndOfSpeech() { if (over) return; within(ANSWER_MS); to.recognizing(); }
        @Override public void onPartialResults(Bundle b) { String t = PhoneEars.text(b); if (!over && !t.isEmpty()) to.partial(t); }
        @Override public void onResults(Bundle b) { if (over) return; end(); to.text(PhoneEars.text(b)); }
        @Override public void onError(int code) {
            if (over) return;
            end();
            EarLadder.Unheard e = trouble(code);
            if (e != null && device) deviceFailed(code, e);
            if (e == null) to.text(""); else to.failed(e.getMessage());
        }
    }

    /** Names of the owner, for the recognizer inside the phone only. */
    volatile java.util.function.Supplier<String> names;

    Turn listen(boolean device, Live to) {
        Turn t = new Turn(device, to);
        java.util.function.Supplier<String> n = names;
        if (device && Build.VERSION.SDK_INT >= 33 && n != null) t.names = n.get();     // here, not on the screen's thread: it reads the list of apps
        main.post(t::start);
        return t;
    }
}
