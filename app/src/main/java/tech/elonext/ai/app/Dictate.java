package tech.elonext.ai.app;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import tech.elonext.ai.governor.BackgroundEngine.State;

import java.util.ArrayList;
import java.util.Collections;

/**
 * Android asks an assistant to also be a speech recognizer, and uses it for keyboards and other apps. This one is the
 * own offline recognizer: it hears one utterance for whoever asked (Android checks that the caller may use the
 * microphone) and gives the text back; nothing goes to the assistant and nothing is kept. When it cannot, it says why
 * with the proper error instead of an empty result.
 */
public final class Dictate extends RecognitionService {
    private Job job;

    @Override protected synchronized void onStartListening(Intent intent, Callback cb) {
        VoiceStack v = Core.get(this).voice();
        String lang = intent == null ? null : intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE);
        if (!VoiceService.mayListen(this)) { error(cb, SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS); return; }
        if (!v.recognitionInstalled() || lang != null && !lang.isEmpty() && !lang.toLowerCase(java.util.Locale.ROOT).startsWith("pt")) {
            error(cb, Build.VERSION.SDK_INT >= 31 ? SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE : SpeechRecognizer.ERROR_CLIENT);
            return;
        }
        if (v.listening() || v.inUse() || v.state() == State.PAUSED) { error(cb, SpeechRecognizer.ERROR_RECOGNIZER_BUSY); return; }
        Job j = job = new Job(cb);
        v.control(() -> {
            try { if (!v.dictate(j)) j.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY); }
            catch (RuntimeException | UnsatisfiedLinkError e) { j.error(SpeechRecognizer.ERROR_AUDIO); }
        });
    }

    @Override protected synchronized void onStopListening(Callback cb) { if (job != null) Core.get(this).voice().endDictation(job); }

    @Override protected synchronized void onCancel(Callback cb) {
        if (job == null) return;
        job.done = true;
        Core.get(this).voice().cancelDictation(job);
        job = null;
    }

    @Override public void onDestroy() { onCancel(null); super.onDestroy(); }

    private static void error(Callback cb, int code) { try { cb.error(code); } catch (RemoteException ignored) { } }

    /** One request: one result or one error, never both. */
    private static final class Job implements VoiceStack.Dictation {
        private final Callback cb;
        private volatile boolean done;
        Job(Callback cb) { this.cb = cb; }

        private synchronized void error(int code) { if (!done) { done = true; Dictate.error(cb, code); } }

        @Override public void ready() { if (!done) try { cb.readyForSpeech(new Bundle()); } catch (RemoteException ignored) { } }
        @Override public void speech() { if (!done) try { cb.beginningOfSpeech(); } catch (RemoteException ignored) { } }
        @Override public void recognizing() { if (!done) try { cb.endOfSpeech(); } catch (RemoteException ignored) { } }
        @Override public void failed(boolean nothingHeard) { error(nothingHeard ? SpeechRecognizer.ERROR_NO_MATCH : SpeechRecognizer.ERROR_AUDIO); }
        @Override public synchronized void text(String text) {
            if (done) return;
            done = true;
            Bundle b = new Bundle();
            b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList(text)));
            try { cb.results(b); } catch (RemoteException ignored) { }
        }
    }
}
