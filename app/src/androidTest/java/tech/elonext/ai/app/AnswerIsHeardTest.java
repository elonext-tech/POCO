package tech.elonext.ai.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import tech.elonext.ai.core.Response;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** On a real Android: a request answered by voice comes out through the volume the owner controls. Needs an APK with the voices inside. */
@RunWith(AndroidJUnit4.class)
public class AnswerIsHeardTest {
    private static final String TAG = "ELX-VOZ";
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final AudioManager am = c.getSystemService(AudioManager.class);
    private int before;

    @Before public void volume() { before = am.getStreamVolume(AudioManager.STREAM_MUSIC); am.setStreamVolume(AudioManager.STREAM_MUSIC, 7, 0); }
    @After public void back() { am.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0); }

    @Test public void theAnswerFollowsTheVolumeKeys() {
        int assistant = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).build().getVolumeControlStream();
        Log.i(TAG, "api " + Build.VERSION.SDK_INT + " volume do assistente: canal " + assistant + "; da resposta: canal " + AudioPlayer.attrs().getVolumeControlStream());
        if (Build.VERSION.SDK_INT >= 37) Log.i(TAG, "nível do canal do assistente " + am.getStreamVolume(11) + ", da mídia " + am.getStreamVolume(3));
        assertEquals(AudioManager.STREAM_MUSIC, AudioPlayer.attrs().getVolumeControlStream());
        assertNull(AudioPlayer.unheard(am, true));
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
        assertEquals(AudioPlayer.SILENT, AudioPlayer.unheard(am, true));
    }

    @Test public void aSpokenRequestIsAnsweredAloud() throws Exception {
        Core core = Core.get(c);
        VoiceStack v = core.voice();
        assertTrue("a voz precisa vir no APK", v.speechInstalled());
        CountDownLatch spoke = new CountDownLatch(1), over = new CountDownLatch(1);
        AtomicReference<String> answer = new AtomicReference<>(), problem = new AtomicReference<>();
        AtomicReference<Float> loudest = new AtomicReference<>(0f);
        long t0 = System.nanoTime();
        VoiceStack.View w = new VoiceStack.View() {
            @Override public void onAnswer(Response r) { answer.set(r.text); }
            @Override public void onError(String m) { problem.set(m); }
            @Override public void onSpeakLevel(float rms) {
                if (rms > loudest.get()) loudest.set(rms);
                if (rms > 0.01f && spoke.getCount() > 0) {
                    for (AudioPlaybackConfiguration p : am.getActivePlaybackConfigurations()) Log.i(TAG, "tocando: uso " + p.getAudioAttributes().getUsage());
                    spoke.countDown();
                }
            }
            @Override public void onState(String s) { Log.i(TAG, (System.nanoTime() - t0) / 1_000_000 + " ms " + s); if (spoke.getCount() == 0 && (s.equals("pronto") || s.contains("escutando") || s.contains("conversa aberta"))) over.countDown(); }
        };
        v.addView(w);
        v.speak("Teste.");       // loads the voice first, so what is measured is the answer
        for (int i = 0; i < 1200 && (loudest.get() == 0f || v.speaking()); i++) Thread.sleep(100);
        Log.i(TAG, "voz aquecida em " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        loudest.set(0f);
        v.reply("que horas são");
        for (int i = 0; i < 1800 && (answer.get() == null || loudest.get() < 0.01f); i++) Thread.sleep(100);
        Log.i(TAG, "resposta: " + answer.get() + "; nível máximo " + loudest.get() + "; problema: " + problem.get());
        assertTrue("sem resposta", answer.get() != null && !answer.get().isEmpty());
        assertTrue("a resposta não teve som", loudest.get() > 0.01f);
        assertNull(problem.get());
        v.removeView(w);
    }
}
