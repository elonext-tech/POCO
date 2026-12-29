package tech.elonext.ai.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import tech.elonext.ai.voice.SpeechOutput;

/**
 * Plays synthesized speech through a streaming AudioTrack (float PCM), with transient audio focus so
 * music ducks while the assistant talks. stop() takes effect within one 50 ms block (barge-in).
 */
final class AudioPlayer implements SpeechOutput.Player {
    private final AudioManager am;
    private final AudioFocusRequest focus;
    private AudioTrack track;
    private int trackRate;
    private volatile boolean stopped;
    private volatile float volume = 1f;
    /** Held while a block sequence plays, so the track is never released under a write in progress. */
    private final java.util.concurrent.locks.ReentrantLock playing = new java.util.concurrent.locks.ReentrantLock();
    private boolean released;
    /** A call or another app took the sound: the owner of this player stops the answer. */
    private volatile Runnable onFocusLost;

    AudioPlayer(Context c) {
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs())
                .setOnAudioFocusChangeListener(change -> { Runnable r = onFocusLost; if (r != null && (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)) r.run(); }).build();
    }

    void setOnFocusLost(Runnable r) { onFocusLost = r; }

    /**
     * The media volume, the one the volume keys and "aumenta o volume" change. Android 17 gave USAGE_ASSISTANT a volume of its
     * own that those keys do not reach: with it at zero every answer was written to the speaker and none was heard.
     */
    static AudioAttributes attrs() {
        AudioAttributes.Builder b = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
        // Media can be recorded by other apps, and an answer may carry what is in the memory. Android's own captions still work.
        if (android.os.Build.VERSION.SDK_INT >= 29) b.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_SYSTEM);
        return b.build();
    }

    /** Whether something else is playing: the assistant's own answer is media too and does not count while it speaks. */
    static boolean othersPlaying(AudioManager am, boolean speaking) {
        if (!am.isMusicActive()) return false;
        if (!speaking) return true;
        int voices = 0;
        for (android.media.AudioPlaybackConfiguration c : am.getActivePlaybackConfigurations()) {
            AudioAttributes a = c.getAudioAttributes();
            if (a.getUsage() != AudioAttributes.USAGE_MEDIA && a.getUsage() != AudioAttributes.USAGE_GAME && a.getUsage() != AudioAttributes.USAGE_UNKNOWN) continue;
            if (a.getContentType() != AudioAttributes.CONTENT_TYPE_SPEECH || ++voices > 1) return true;
        }
        return false;
    }

    /** A track that failed does not come back: the next sentence gets a new one. */
    private synchronized void drop(AudioTrack t) { if (track == t) { track = null; t.release(); } }

    private synchronized AudioTrack track(int rate) {
        if (released) return null;
        if (track != null && trackRate == rate) return track;
        if (track != null) track.release();
        int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
        track = new AudioTrack.Builder().setAudioAttributes(attrs())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(Math.max(min, rate / 5 * 4)).setTransferMode(AudioTrack.MODE_STREAM).build();
        trackRate = rate;
        return track;
    }

    void setVolume(float v) { volume = Math.max(0f, Math.min(1f, v)); }

    interface Levels { void onLevel(float rms); }
    private volatile Levels levels;
    /** Told once per answer when Android is going to swallow it: {@link #SILENT} or {@link #REFUSED}. */
    static final String SILENT = "volume no zero", REFUSED = "som recusado pelo Android";
    private volatile java.util.function.Consumer<String> onUnheard;
    private volatile boolean checked;
    void setOnUnheard(java.util.function.Consumer<String> c) { onUnheard = c; }

    /** Null when it will be heard. {@code granted} is Android's answer to the request for the sound. */
    static String unheard(AudioManager am, boolean granted) {
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 || am.isStreamMute(AudioManager.STREAM_MUSIC)) return SILENT;
        return granted ? null : REFUSED;
    }

    /** Receives the RMS of each block as it is written (the character shows the voice actually played). */
    void setLevels(Levels l) { levels = l; }

    @Override public void arm() { stopped = false; }

    @Override public void idle() {
        checked = false;
        synchronized (this) { if (track != null) try { track.pause(); } catch (IllegalStateException ignored) { } }    // left playing, it would count as music
        am.abandonAudioFocusRequest(focus);
    }

    @Override public void play(float[] pcm, int rate) {
        playing.lock();
        try { playLocked(pcm, rate); }
        finally {
            playing.unlock();
            Levels l = levels;
            if (l != null) l.onLevel(0f);
        }
    }

    private void playLocked(float[] pcm, int rate) {
        AudioTrack t = track(rate);
        if (t == null || stopped) return;
        boolean granted = am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        if (!checked) {
            checked = true;
            String why = unheard(am, granted);
            java.util.function.Consumer<String> c = onUnheard;
            if (why != null && c != null) c.accept(why);
        }
        t.setVolume(volume);
        try { t.play(); } catch (IllegalStateException e) { drop(t); throw e; }
        long start = t.getPlaybackHeadPosition() & 0xffffffffL;
        int block = rate / 20;
        // The level follows the playback head, not the writer (which runs up to one buffer ahead of the sound).
        tech.elonext.ai.design.SpeechEnvelope env = new tech.elonext.ai.design.SpeechEnvelope(pcm, block, volume);
        for (int off = 0; off < pcm.length && !stopped; off += block) {
            int n = Math.min(block, pcm.length - off);
            if (t.write(pcm, off, n, AudioTrack.WRITE_BLOCKING) < 0 && !stopped) { drop(t); throw new IllegalStateException("o alto-falante parou"); }
            report(env, (t.getPlaybackHeadPosition() & 0xffffffffL) - start);
        }
        if (stopped) { t.pause(); t.flush(); }
        else {
            // Let the tail drain before returning (head position reaches the written frames), still following the head.
            long deadline = System.currentTimeMillis() + 1000;
            long played;
            while (!stopped && (played = (t.getPlaybackHeadPosition() & 0xffffffffL) - start) < pcm.length && System.currentTimeMillis() < deadline) {
                report(env, played);
                sleep(10);
            }
        }
    }

    private void report(tech.elonext.ai.design.SpeechEnvelope env, long played) {
        Levels l = levels;
        if (l != null) l.onLevel(env.at(played));
    }

    @Override public void pause(int ms) { long end = System.currentTimeMillis() + ms; while (!stopped && System.currentTimeMillis() < end) sleep(10); }

    @Override public void stop() {
        stopped = true; checked = false;
        synchronized (this) { if (track != null) { try { track.pause(); track.flush(); } catch (IllegalStateException ignored) { } } }
        am.abandonAudioFocusRequest(focus);
    }

    /** Waits for the block being written (stopped just now, so at most a moment) before letting the track go. */
    void release() {
        stop();
        playing.lock();
        try { synchronized (this) { released = true; if (track != null) { track.release(); track = null; } } }
        finally { playing.unlock(); }
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
}
