package tech.elonext.ai.app;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import tech.elonext.ai.governor.GameDetector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/**
 * Game detection for the Automático profile through the official app-usage API. It works only after the
 * owner turns on "Acesso ao uso" for ELONEXT AI in Android's settings (the app opens that screen and
 * never grants it to itself). Only package names and their Android category are read, on demand when the
 * Resource Governor asks for a snapshot: no polling, no screen reading, nothing leaves the device.
 */
final class GameWatcher {
    private static final long FIRST_LOOK_MS = 6 * 3600_000L;
    private final Context context;
    private final SharedPreferences prefs;
    private final GameDetector detector;

    GameWatcher(Context c, SharedPreferences prefs) {
        context = c.getApplicationContext();
        this.prefs = prefs;
        PackageManager pm = context.getPackageManager();
        detector = new GameDetector(pkg -> {
            if (Build.VERSION.SDK_INT < 26) return false;
            try { return pm.getApplicationInfo(pkg, 0).category == ApplicationInfo.CATEGORY_GAME; }
            catch (PackageManager.NameNotFoundException e) { return false; }   // not visible to this app
        });
        loadLists();
    }

    /** Whether the owner granted usage access (AppOps; the permission itself is never auto-granted). */
    boolean allowed() {
        AppOpsManager ops = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        int mode = Build.VERSION.SDK_INT >= 29
            ? ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName())
            : ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    boolean enabled() { return prefs.getBoolean("game_detect", true); }

    void loadLists() {
        detector.setOwnerLists(split(prefs.getString("games_added", "")), split(prefs.getString("games_excluded", "")));
    }

    /** True when a game is in the foreground now; false when it cannot be known (no access, turned off). */
    synchronized boolean gameInForeground() {
        if (!enabled() || !allowed()) return false;
        refresh();
        return detector.gameInForeground();
    }

    /** The app in front now, for "quando eu abrir o …" routines; null without usage access or when Android does not say. */
    synchronized String currentApp() {
        if (!allowed()) return null;
        refresh();
        return detector.foreground();
    }

    private void refresh() {
        UsageStatsManager usm = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
        long now = System.currentTimeMillis();
        long since = detector.lastEventAt() > 0 ? detector.lastEventAt() : now - FIRST_LOOK_MS;
        UsageEvents events = usm.queryEvents(since, now);
        List<GameDetector.Event> list = new ArrayList<>();
        UsageEvents.Event e = new UsageEvents.Event();
        while (events != null && events.hasNextEvent()) {
            events.getNextEvent(e);
            int t = e.getEventType();
            if (t == UsageEvents.Event.MOVE_TO_FOREGROUND) list.add(new GameDetector.Event(e.getTimeStamp(), e.getPackageName(), true));
            else if (t == UsageEvents.Event.MOVE_TO_BACKGROUND) list.add(new GameDetector.Event(e.getTimeStamp(), e.getPackageName(), false));
        }
        detector.apply(list);
    }

    String foreground() { return detector.foreground(); }

    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        for (String p : new HashSet<>(Arrays.asList(s.split("[,\\s]+")))) if (!p.isEmpty()) out.add(p);
        return out;
    }
}
