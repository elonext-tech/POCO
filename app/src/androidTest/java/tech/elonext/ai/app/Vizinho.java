package tech.elonext.ai.app;

import android.app.Activity;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/** Outro aplicativo, para os testes: "cheia" esconde as barras como um vídeo; "grava" mede o som do microfone; "musica" toca um tom baixo até sair da tela. */
public final class Vizinho extends Activity {
    private TextView text;
    private AudioTrack tone;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        text = new TextView(this);
        text.setGravity(Gravity.CENTER); text.setTextSize(28); text.setBackgroundColor(0xFF9FC5E8);
        setContentView(text);
        use(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); use(i); }

    @SuppressWarnings("deprecation")
    private void use(Intent i) {
        boolean full = i.getBooleanExtra("cheia", false);
        text.setText(full ? "Vídeo em tela cheia" : "Outro aplicativo");
        text.setSystemUiVisibility(full ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE : 0);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams p = getWindow().getAttributes();
            p.layoutInDisplayCutoutMode = full ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            getWindow().setAttributes(p);
        }
        quiet();
        if (i.getBooleanExtra("musica", false)) play();
        if (i.getBooleanExtra("grava", false)) new Thread(this::room).start();
    }

    /** The loudest sample of three seconds, or -1: whether this machine gives any sound, measured without the ELONEXT. */
    @android.annotation.SuppressLint("MissingPermission")
    private void room() {
        int most = -1;
        android.media.AudioRecord r = null;
        try {
            r = new android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 32000);
            r.startRecording();
            short[] s = new short[1600];
            for (int n = 0; n < 30; n++) { int got = r.read(s, 0, s.length); if (got > 0) most = Math.max(most, 0); for (int k = 0; k < got; k++) most = Math.max(most, Math.abs(s[k])); }
        } catch (IllegalStateException | IllegalArgumentException | SecurityException e) { most = -1; }
        finally { if (r != null) r.release(); }
        android.util.Log.i("ELX-SALA", "pico=" + most);
    }

    private void play() {
        int rate = 16000;
        short[] wave = new short[rate];
        for (int n = 0; n < wave.length; n++) wave[n] = (short) (1500 * Math.sin(2 * Math.PI * 220 * n / rate));
        tone = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(wave.length * 2).build();
        tone.write(wave, 0, wave.length);
        tone.setLoopPoints(0, wave.length, -1);
        tone.play();
    }

    private void quiet() { if (tone != null) { tone.release(); tone = null; } }

    @Override protected void onDestroy() { quiet(); super.onDestroy(); }
}
