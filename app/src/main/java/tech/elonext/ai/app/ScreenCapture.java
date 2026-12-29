package tech.elonext.ai.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/**
 * T42: one picture of the screen, with the Android consent dialog every time (MediaProjection; the app never keeps the
 * permission). The service starts in the foreground as Android requires, waits briefly so the owner's chosen app is on
 * screen, takes one frame, stops the projection at once and hands the picture, in memory only, to the local vision
 * model. Nothing is written to disk or sent anywhere; the result goes to a notification and to the app's chat.
 */
public final class ScreenCapture extends Service {
    static final String CHANNEL = "screen";
    static final long DELAY_MS = 1500;
    /** Last result, in memory only, shown when the owner opens the app from the notification. */
    static volatile String lastResult;

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    /** Newest request: an older one that ends later does not stop it. */
    private volatile int last;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        last = startId;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Leitura da tela", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mark)
            .setContentTitle("Lendo a tela uma vez").setContentText("A captura para sozinha logo depois.").build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(9, n);
        int code = intent == null ? 0 : intent.getIntExtra("code", 0);
        Intent data = intent == null ? null : intent.getParcelableExtra("data");
        final String action = intent == null ? null : intent.getStringExtra("action");
        if (data == null) { finish(null, startId); return START_NOT_STICKY; }
        MediaProjectionManager pm = getSystemService(MediaProjectionManager.class);
        projection = pm.getMediaProjection(code, data);
        if (projection == null) { finish("O Android não liberou a captura.", startId); return START_NOT_STICKY; }
        Handler h = new Handler(Looper.getMainLooper());
        projection.registerCallback(new MediaProjection.Callback() { @Override public void onStop() { release(); } }, h);
        DisplayMetrics m = getResources().getDisplayMetrics();
        int w = m.widthPixels, ht = m.heightPixels;
        reader = ImageReader.newInstance(w, ht, PixelFormat.RGBA_8888, 2);
        display = projection.createVirtualDisplay("elonext-tela", w, ht, m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, h);
        h.postDelayed(() -> grab(w, ht, action, startId), DELAY_MS);
        return START_NOT_STICKY;
    }

    /** {@code action}: "look" or "read" when the owner asked in words (a short spoken answer); null from the Biblioteca button. */
    private void grab(int w, int h, String action, int id) {
        Bitmap bmp = null;
        try (Image img = reader == null ? null : reader.acquireLatestImage()) {
            if (img != null) {
                Image.Plane p = img.getPlanes()[0];
                ByteBuffer buf = p.getBuffer();
                int rowPx = p.getRowStride() / p.getPixelStride();
                Bitmap wide = Bitmap.createBitmap(rowPx, h, Bitmap.Config.ARGB_8888);
                wide.copyPixelsFromBuffer(buf);
                bmp = Bitmap.createBitmap(wide, 0, 0, w, h);
                if (bmp != wide) wide.recycle();
            }
        } catch (RuntimeException e) {
            bmp = null;
        }
        release();   // the projection ends before any analysis starts
        if (bmp == null) { finish("Não consegui ler a tela.", id); return; }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, png);
        bmp.recycle();
        byte[] bytes = png.toByteArray();
        Core core = Core.get(this);
        core.ioThread.execute(() -> {
            String text;
            try {
                if (action != null || !core.vision().understandingAvailable()) {
                    text = (action == null ? "Só leio o texto da tela; não descrevo o que aparece nela. " : "") + VisionAnswer.screen(core, bytes, action == null ? "read" : action);
                    core.ai.audit.record("vision", "app", "tela lida uma vez com consentimento do Android; imagem não guardada");
                    show(text);
                    if (action == null) finish(null, id); else speakAndFinish(core, text, id);
                    return;
                }
                tech.elonext.ai.vision.VisualAssistant.Result r = core.vision().understand(bytes, tech.elonext.ai.vision.VisualAssistant.Task.DOCUMENT, null, null);
                text = (r.text.isEmpty() ? "Sem resposta." : r.text) + (r.ocrText.isEmpty() ? "" : "\n\nTexto lido:\n" + r.ocrText);
                core.ai.audit.record("vision", "app", "tela lida uma vez com consentimento do Android; imagem não guardada");
            } catch (Exception e) {
                core.ai.audit.record("vision", "app", "tela não analisada: " + e.getMessage());
                text = action == null ? "Não analisei a tela: " + e.getMessage() : "Não consegui ler a tela agora. Tente de novo.";
                if (action != null) { show(text); speakAndFinish(core, text, id); return; }
            } finally {
                java.util.Arrays.fill(bytes, (byte) 0);
            }
            finish(text, id);
        });
    }

    private void release() {
        if (display != null) { display.release(); display = null; }
        if (reader != null) { reader.close(); reader = null; }
        if (projection != null) { MediaProjection p = projection; projection = null; p.stop(); }
    }

    /** Stays in the foreground while the answer is read aloud: Android may freeze an app in the background right after. */
    private void speakAndFinish(Core core, String text, int id) {
        VisionAnswer.speak(core, text);
        new Handler(Looper.getMainLooper()).postDelayed(() -> finish(null, id), Math.min(60_000, 4000 + 80L * VisionAnswer.spoken(text).length()));
    }

    private void finish(String text, int id) {
        show(text);
        if (id != last) return;
        release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf(id);
    }

    private void show(String text) {
        if (text != null) {
            lastResult = text;
            NotificationManager nm = getSystemService(NotificationManager.class);
            PendingIntent open = PendingIntent.getActivity(this, 3, new Intent(this, MainActivity.class).putExtra("screen_result", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            nm.notify(10, new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mark).setContentTitle("Tela lida")
                .setStyle(new Notification.BigTextStyle().bigText(tech.elonext.ai.util.Text.clip(text, 900))).setContentText(tech.elonext.ai.util.Text.clip(text, 80))
                .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_SECRET).build());   // what was on the screen stays off the lock screen
        }
    }

    @Override public void onDestroy() { release(); super.onDestroy(); }
}
