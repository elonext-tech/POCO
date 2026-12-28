package tech.elonext.ai.app;

import android.annotation.SuppressLint;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;

import tech.elonext.ai.voice.CapturePlan;
import tech.elonext.ai.voice.Resampler;

import java.util.ArrayList;
import java.util.List;

/**
 * Microphone capture delivered at 16 kHz mono through AudioRecord, read on its own thread in 100 ms blocks. A phone that
 * refuses that rate or that source is opened in the next way of {@link CapturePlan} and converted here.
 * With echo cancellation requested (the assistant may talk over the owner: barge-in) the source is
 * VOICE_COMMUNICATION, which routes through the device's echo canceller; otherwise VOICE_RECOGNITION,
 * the source meant for recognizers. Platform noise suppression is attached when the device has it;
 * the platform AGC is left off by default because the own front end controls gain (both together pump).
 * The 4 s internal buffer absorbs recognition time on the reading thread without losing audio.
 *
 * <p>One owner at a time: starting a capture stops the one that was open. Stopping silences the microphone at once and
 * does not wait; the reading thread, which may still be recognizing the last turn, releases the recorder when it ends,
 * so it is released once and never under a read in progress.
 */
final class AudioCapture {
    interface Sink {
        void onAudio(float[] samples, int n);
        /** The microphone stopped by itself (taken by a call or another app, or an error while listening). Capture thread. */
        default void onLost(String why) {}
        /** The microphone in use, at the start and whenever Android moves to another one. Capture thread. */
        default void onRoute(String microphone) {}
        /** Android started or stopped delivering silence instead of the sound (another app, or the access is off). Capture thread. */
        default void onMuted(boolean muted) {}
    }

    /** The capture that holds the microphone. */
    private static final java.util.concurrent.atomic.AtomicReference<AudioCapture> OWNER = new java.util.concurrent.atomic.AtomicReference<>();

    final boolean echoCancel;
    private final boolean platformAgc, suppressNoise;
    private CapturePlan.Source source;
    private int rate;
    private AudioRecord rec;
    private volatile boolean running;
    private final List<String> effects = new ArrayList<>();
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private AutomaticGainControl agc;

    AudioCapture(boolean echoCancel, boolean platformAgc, boolean suppressNoise) { this.echoCancel = echoCancel; this.platformAgc = platformAgc; this.suppressNoise = suppressNoise; }

    /** Null when this phone does not record that way. */
    @SuppressLint("MissingPermission")
    private static AudioRecord open(CapturePlan.Attempt t) {
        int min = AudioRecord.getMinBufferSize(t.rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) return null;
        int source = t.source == CapturePlan.Source.CALL ? MediaRecorder.AudioSource.VOICE_COMMUNICATION : t.source == CapturePlan.Source.PLAIN ? MediaRecorder.AudioSource.MIC : MediaRecorder.AudioSource.VOICE_RECOGNITION;
        AudioRecord r = new AudioRecord(source, t.rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, t.rate * 2 * 4));
        if (r.getState() == AudioRecord.STATE_INITIALIZED) return r;
        r.release();
        return null;
    }

    /** The input Android chose, in words; "" while it does not say. */
    private static String microphone(AudioRecord r) {
        AudioDeviceInfo d = r.getRoutedDevice();
        if (d == null) return "";
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_BUILTIN_MIC: case AudioDeviceInfo.TYPE_TELEPHONY: return "celular";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: case AudioDeviceInfo.TYPE_LINE_ANALOG: return "fone com fio";
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case AudioDeviceInfo.TYPE_BLE_HEADSET: return "Bluetooth";
            case AudioDeviceInfo.TYPE_USB_DEVICE: case AudioDeviceInfo.TYPE_USB_HEADSET: case AudioDeviceInfo.TYPE_USB_ACCESSORY: return "USB";
            default: return "outro";
        }
    }

    /**
     * Android's own word where there is one (10+); before that, a microphone that never gave a single sample other than
     * zero since it opened. A quiet room is not that: every working microphone has some noise of its own.
     */
    private static boolean silenced(AudioRecord r, boolean anySound, long samples) {
        if (Build.VERSION.SDK_INT >= 29) {
            AudioRecordingConfiguration c = r.getActiveRecordingConfiguration();
            if (c != null && c.isClientSilenced()) return true;
        }
        return !anySound && samples > r.getSampleRate() * 3L;
    }

    /** RECORD_AUDIO must be granted by the caller (checked in the UI before starting). */
    @SuppressLint("MissingPermission")
    synchronized void start(Sink sink) {
        if (running) return;
        if (rec != null) throw new IllegalStateException("esta captura já foi usada");
        AudioCapture before = OWNER.getAndSet(this);
        if (before != null && before != this) before.stop();
        String refused = null;
        for (CapturePlan.Attempt t : CapturePlan.attempts(echoCancel)) {
            try { rec = open(t); } catch (IllegalArgumentException | UnsupportedOperationException e) { refused = e.getMessage(); continue; }
            if (rec == null) continue;
            source = t.source; rate = t.rate;
            break;
        }
        if (rec == null) { release(); throw new IllegalStateException("microfone indisponível" + (refused == null ? "" : ": " + refused)); }
        effects.clear();
        effects.add(source == CapturePlan.Source.CALL ? "fonte VOICE_COMMUNICATION" : source == CapturePlan.Source.PLAIN ? "fonte MIC" : "fonte VOICE_RECOGNITION");
        effects.add(rate == 16000 ? "16 kHz" : rate / 1000.0 + " kHz convertidos para 16");
        int session = rec.getAudioSessionId();
        if (echoCancel && AcousticEchoCanceler.isAvailable()) { aec = AcousticEchoCanceler.create(session); if (aec != null) { aec.setEnabled(true); effects.add("cancelamento de eco do aparelho"); } }
        // Never two suppressors at once: the phone's is the only one, and it can be turned off to compare.
        if (NoiseSuppressor.isAvailable()) { ns = NoiseSuppressor.create(session); if (ns != null) { ns.setEnabled(suppressNoise); effects.add(suppressNoise ? "supressão de ruído do aparelho" : "supressão de ruído do aparelho desligada"); } }
        if (AutomaticGainControl.isAvailable()) {
            agc = AutomaticGainControl.create(session);
            if (agc != null) { agc.setEnabled(platformAgc); effects.add(platformAgc ? "AGC do aparelho" : "AGC do aparelho desligado (AGC próprio)"); }
        }
        try { rec.startRecording(); } catch (IllegalStateException e) { release(); throw new IllegalStateException("microfone indisponível", e); }
        if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { release(); throw new IllegalStateException("outro app está usando o microfone"); }
        running = true;
        final AudioRecord r = rec;
        Thread thread = new Thread(() -> {
            final int block = rate / 10;
            final Resampler to16 = rate == 16000 ? null : new Resampler(rate, 16000);
            short[] s = new short[block];
            float[] f = new float[block];
            String mic = null;
            boolean muted = false, anySound = false;
            long samples = 0;
            int reads = 0;
            String lost = null;
            // An exception here used to end the whole app; now it ends this capture and is reported.
            try {
                while (running) {
                    int n = r.read(s, 0, s.length);
                    if (!running) break;
                    if (n < 0) { lost = "leitura do microfone falhou (" + n + ")"; break; }
                    if (n == 0) { Thread.sleep(20); continue; }
                    for (int i = 0; i < n; i++) { f[i] = s[i] / 32768f; anySound |= s[i] != 0; }
                    samples += n;
                    if (reads++ % 10 == 0) {      // once a second, on the thread that already reads
                        String now = microphone(r);
                        if (!now.isEmpty() && !now.equals(mic)) { mic = now; sink.onRoute(mic); }
                        boolean quiet = silenced(r, anySound, samples);
                        if (quiet != muted) { muted = quiet; sink.onMuted(muted); }
                    }
                    if (to16 == null) sink.onAudio(f, n);
                    else { float[] y = to16.process(f, n); sink.onAudio(y, y.length); }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException | UnsatisfiedLinkError e) {
                lost = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            }
            boolean gone = lost != null && running;
            release();
            if (gone) sink.onLost(lost);
        }, "elx-mic");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    /** Silences the microphone now; safe from any thread, the reading one included, and more than once. */
    synchronized void stop() {
        running = false;
        if (rec != null) try { rec.stop(); } catch (IllegalStateException ignored) { }
    }

    private synchronized void release() {
        running = false;
        if (rec != null) { try { rec.stop(); } catch (IllegalStateException ignored) { } rec.release(); rec = null; }
        if (aec != null) { aec.release(); aec = null; }
        if (ns != null) { ns.release(); ns = null; }
        if (agc != null) { agc.release(); agc = null; }
        OWNER.compareAndSet(this, null);
    }

    boolean running() { return running; }

    /** Whether this phone is really removing its own voice from the microphone; without it nobody can talk over the answer. */
    synchronized boolean cancelsEcho() {
        try { return aec != null && aec.getEnabled(); } catch (IllegalStateException e) { return false; }
    }

    synchronized List<String> effects() { return new ArrayList<>(effects); }
}
