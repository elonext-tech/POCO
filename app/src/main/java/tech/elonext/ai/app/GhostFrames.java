package tech.elonext.ai.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import java.io.InputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import tech.elonext.ai.design.GhostClip;

/** The sheets of {@link GhostClip}: read off the main thread, and only the last few kept (2 to 3 MB each). */
final class GhostFrames {
    private GhostFrames() {}

    private static final int KEEP = 3;
    private static final Map<GhostClip, Bitmap> SHEETS = new LinkedHashMap<>(8, .75f, true);
    private static final Map<GhostClip, java.util.List<Runnable>> COMING = new java.util.EnumMap<>(GhostClip.class);   // who waits for each
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor READER = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> new Thread(r, "ghost-quadros"));
    static { READER.allowCoreThreadTimeOut(true); }

    /** Main thread. False while the sheet is still being read: {@code ready} runs when it can be drawn. */
    static boolean ready(Context c, GhostClip clip, Runnable ready) {
        if (SHEETS.get(clip) != null) return true;
        java.util.List<Runnable> waiting = COMING.get(clip);
        if (waiting != null) { waiting.add(ready); return false; }
        COMING.put(clip, new java.util.ArrayList<>(java.util.Collections.singletonList(ready)));
        android.content.res.AssetManager assets = c.getApplicationContext().getAssets();
        READER.execute(() -> {
            Bitmap b = null;
            try (InputStream in = assets.open(clip.file())) { b = BitmapFactory.decodeStream(in); }
            catch (java.io.IOException | OutOfMemoryError e) { android.util.Log.w("ELONEXT", "quadros do robô: " + e.getMessage()); }
            Bitmap read = b;
            MAIN.post(() -> {
                java.util.List<Runnable> all = COMING.remove(clip);
                if (read == null) return;   // the still picture of the state stays
                SHEETS.put(clip, read);
                for (Iterator<GhostClip> i = SHEETS.keySet().iterator(); SHEETS.size() > KEEP && i.hasNext(); ) { i.next(); i.remove(); }
                if (all != null) for (Runnable r : all) r.run();
            });
        });
        return false;
    }

    private static final Rect FROM = new Rect();

    static boolean draw(Canvas c, GhostClip clip, int frame, RectF at, Paint paint) {
        Bitmap b = SHEETS.get(clip);
        if (b == null) return false;
        int s = GhostClip.SIDE, x = frame % GhostClip.COLUMNS * s, y = frame / GhostClip.COLUMNS * s;
        FROM.set(x, y, x + s, y + s);
        c.drawBitmap(b, FROM, at, paint);
        return true;
    }

    /** Nothing shows the small character any more. */
    static void forget() { SHEETS.clear(); }
}
