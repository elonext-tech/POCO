package tech.elonext.ai.app;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.models.ModelSpec;
import tech.elonext.ai.onnx.OnnxSession;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.scene.GestureControl;
import tech.elonext.ai.vision.scene.Hand;
import tech.elonext.ai.vision.scene.HandFinder;
import tech.elonext.ai.vision.scene.HandSign;
import tech.elonext.ai.vision.scene.LivePace;

/**
 * Hand signs while the owner keeps the camera open: a small picture now and then ({@link LivePace}), never every frame,
 * analysed on its own low-priority thread and wiped. The two hand models stay open only between {@link #start} and
 * {@link #stop}. It stops by itself when the phone is hot, a game is in front or memory or battery runs out.
 */
final class LiveVision {
    /** Called on the live thread. */
    interface Listener {
        void onGesture(GestureControl.Command c);
        /** It stopped by itself; {@code why} is ready to be shown. Not called after {@link LiveVision#stop}. */
        void onStopped(String why);
    }

    /** A picture that never arrived does not stop the loop. */
    private static final long LATE_MS = 3000;

    private final Core core;
    private final BooleanSupplier busy;
    private final Listener listener;
    private final GestureControl control = new GestureControl();
    private final LivePace pace = new LivePace();
    private HandlerThread thread;
    private Handler h;
    private CameraSession camera;
    private OnnxSession palm, hand;
    private volatile boolean on;
    private int asked;   // the picture being waited for; an older one is dropped

    /** @param busy true while a longer answer is being made: looks get rarer */
    LiveVision(Core core, BooleanSupplier busy, Listener listener) { this.core = core; this.busy = busy; this.listener = listener; }

    /** What is missing for gestures to work now, in words; null when nothing is. */
    static String missing(Core core) {
        if (SceneEyes.installed(core, "hands") == null) return "Para usar gestos, baixe \"Gestos da mão\" em Ajustes › Dispositivos e atualizações › Armazenamento.";
        return LivePace.blocked(core.device.snapshot());
    }

    /** Starts looking through this camera, which must have been opened with live pictures. */
    synchronized void start(CameraSession c) {
        if (on) return;
        on = true;
        camera = c;
        thread = new HandlerThread("elx-live", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        h = new Handler(thread.getLooper());
        h.post(() -> {
            try {
                ModelSpec s = SceneEyes.installed(core, "hands");
                if (s == null) throw new IOException("modelo de gestos não instalado");
                palm = SceneEyes.open(core, s, "palm.onnx");
                hand = SceneEyes.open(core, s, "hand.onnx");
                control.start();
                look();
            } catch (IOException | RuntimeException e) { broken(e); }
        });
    }

    /** Ends the session and frees the models. Any thread, any number of times. */
    synchronized void stop() {
        if (thread == null) return;
        on = false;
        control.stop();
        HandlerThread t = thread;
        thread = null;
        h.removeCallbacksAndMessages(null);
        h.post(() -> {
            if (palm != null) palm.close();
            if (hand != null) hand.close();
            palm = hand = null;
        });
        t.quitSafely();
    }

    private void end(String why) { boolean was = on; stop(); if (was) listener.onStopped(why); }

    private void broken(Exception e) {
        core.ai.audit.record("vision", "app", "gestos pararam: " + e.getClass().getSimpleName());
        end("Os gestos pararam de funcionar agora. A câmera continua aberta.");
    }

    private void look() {
        if (!on) return;
        String why = LivePace.blocked(core.device.snapshot());
        if (why != null) { end(why); return; }
        int mine = ++asked;
        camera.peek(img -> post(() -> seen(img, mine), 0));
        post(() -> { if (mine == asked) look(); }, LATE_MS);
    }

    private synchronized void post(Runnable r, long delay) { if (on) h.postDelayed(r, delay); }

    private void seen(RgbImage img, int mine) {
        if (!on || mine != asked) { wipe(img); return; }
        asked++;
        long t0 = SystemClock.elapsedRealtime();
        boolean something = false;
        try {
            HandSign sign = HandSign.NONE;
            if (img != null) {
                List<Hand> hands = new HandFinder(palm, hand).find(img, 1);
                something = !hands.isEmpty();
                if (something) sign = HandSign.of(hands.get(0));
            }
            GestureControl.Command c = control.see(sign, t0);
            if (c != null && on) listener.onGesture(c);
        } catch (IOException | RuntimeException e) { broken(e); return; }
        finally { wipe(img); }
        DeviceSnapshot d = core.device.snapshot();
        post(this::look, pace.next(SystemClock.elapsedRealtime() - t0, something, control.pending(), busy.getAsBoolean(), d));
    }

    private static void wipe(RgbImage img) { if (img != null) java.util.Arrays.fill(img.argb, 0); }
}
