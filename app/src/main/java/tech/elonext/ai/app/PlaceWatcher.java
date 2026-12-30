package tech.elonext.ai.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import tech.elonext.ai.agent.PlaceTrigger;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Place routines on the device (objective 47, T64). Location is read with {@link LocationManager} only:
 *
 * <ul>
 *   <li>to save a place the owner names ("aqui é minha casa"): one current fix;</li>
 *   <li>to evaluate place routines: low-frequency updates from the network provider (passive when it is off), and only
 *       while the app's foreground service ({@link VoiceService}) runs, the Central switch is on, the precise
 *       permission is granted and an active place routine exists.</li>
 * </ul>
 *
 * <p>Limitation, not worked around: {@code VoiceService} is a {@code microphone} foreground service. Since Android 10
 * a service needs {@code foregroundServiceType="location"} to receive location while the app is in the background,
 * and this app asks for no {@code ACCESS_BACKGROUND_LOCATION}. So the updates registered here reach the app while one
 * of its screens is visible; with the screen off or another app in front, Android withholds them and a place routine
 * does not fire. Coordinates go only to the local database (the place) and to memory (the last state); nothing leaves
 * the device, nothing is logged.
 */
final class PlaceWatcher implements LocationListener {
    static final String PREF = "place_routines";
    static final long MIN_TIME_MS = 3 * 60_000L;
    static final float MIN_DISTANCE_M = 50f;

    /** Shows Android's permission dialog; set by the visible MainActivity, null otherwise. */
    static volatile Runnable asker;
    /** True while VoiceService holds its foreground notification. */
    static volatile boolean serviceForeground;

    private static PlaceWatcher running;
    private final Core core;
    private final LocationManager lm;

    private PlaceWatcher(Context c, Core core) { this.core = core; this.lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE); }

    static boolean granted(Context c) { return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED; }

    /** Only the approximate one was given: not enough for a place of 150 m. */
    static boolean approximate(Context c) { return !granted(c) && c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED; }

    static boolean enabled(Core core) { return core.prefs.getBoolean(PREF, true); }

    /** The core's view of location: permission, the request, and one fix for saving a place. */
    static PlaceTrigger.Access access(Context c, Core core) {
        Context app = c.getApplicationContext();
        return new PlaceTrigger.Access() {
            @Override public boolean granted() { return PlaceWatcher.granted(app); }
            @Override public void request() {
                Runnable a = asker;
                if (a != null) a.run();
                else core.ai.audit.record("routine", "app", "permissão de localização necessária: abra o ELONEXT para liberar");
            }
            @Override public double[] fix() { return currentFix(app); }
        };
    }

    /** Starts or stops the updates so they run exactly when allowed and needed; safe from any thread. */
    static synchronized void sync(Context c, Core core) {
        Context app = c.getApplicationContext();
        boolean want = serviceForeground && enabled(core) && granted(app) && core.ai.routines.hasActivePlaceRoutine();
        if (want && running == null) {
            PlaceWatcher w = new PlaceWatcher(app, core);
            if (w.start(app)) running = w;
        } else if (!want && running != null) {
            running.lm.removeUpdates(running);
            running = null;
        }
    }

    static synchronized boolean watching() { return running != null; }

    private boolean start(Context c) {
        if (lm == null || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false;
        String provider = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER : LocationManager.PASSIVE_PROVIDER;
        try {
            lm.requestLocationUpdates(provider, MIN_TIME_MS, MIN_DISTANCE_M, this, Looper.getMainLooper());
            core.ai.audit.record("routine", "app", "rotinas por lugar: ouvindo a localização (" + provider + ", a cada " + MIN_TIME_MS / 60_000 + " min)");
            return true;
        } catch (SecurityException | IllegalArgumentException e) {
            core.ai.audit.record("routine", "app", "rotinas por lugar: o Android recusou a localização (" + e.getClass().getSimpleName() + ")");
            return false;
        }
    }

    @Override public void onLocationChanged(Location l) {
        double lat = l.getLatitude(), lon = l.getLongitude(), acc = l.hasAccuracy() ? l.getAccuracy() : Double.MAX_VALUE;
        core.ioThread.execute(() -> core.ai.onLocation(lat, lon, acc));
    }

    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }
    @Override @SuppressWarnings("deprecation") public void onStatusChanged(String provider, int status, Bundle extras) { }

    /** A fix no older than two minutes, or one asked for now (up to 15 s); null without permission or position. */
    static double[] currentFix(Context c) {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null;
        try {
            Location best = null;
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && System.currentTimeMillis() - l.getTime() < 120_000L && (best == null || l.getAccuracy() < best.getAccuracy())) best = l;
            }
            if (best == null) {
                String p = lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER
                    : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER : null;
                if (p == null) return null;
                CountDownLatch done = new CountDownLatch(1);
                Location[] got = new Location[1];
                LocationListener once = new LocationListener() {
                    @Override public void onLocationChanged(Location l) { got[0] = l; done.countDown(); }
                    @Override public void onProviderEnabled(String provider) { }
                    @Override public void onProviderDisabled(String provider) { }
                    @Override @SuppressWarnings("deprecation") public void onStatusChanged(String provider, int status, Bundle extras) { }
                };
                lm.requestLocationUpdates(p, 0L, 0f, once, Looper.getMainLooper());
                try { done.await(15, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                finally { lm.removeUpdates(once); }
                best = got[0];
            }
            return best == null ? null : new double[]{best.getLatitude(), best.getLongitude(), best.hasAccuracy() ? best.getAccuracy() : Double.MAX_VALUE};
        } catch (SecurityException | IllegalArgumentException e) {
            return null;
        }
    }
}
