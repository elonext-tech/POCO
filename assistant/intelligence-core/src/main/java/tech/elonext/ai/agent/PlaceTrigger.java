package tech.elonext.ai.agent;

import java.util.*;

/**
 * Arrival and departure at places the owner named (objective 47, T64): a pure evaluator, no Android, no I/O.
 *
 * <p>A place is inside at {@code distance <= radius} and outside only past {@code radius + HYSTERESIS_M}; between the
 * two the last state holds, so a fix jittering on the border does not fire. The first fix for a place only sets its
 * state (being home when the app starts is not "arriving home"). Fixes less precise than {@link #MAX_ACCURACY_M} are
 * ignored. A place fires at most once every {@link #MIN_INTERVAL_MS}; a crossing inside that window still moves the
 * state, so it does not fire late. Coordinates live only here, in memory, and in the local database row of the place.
 */
public final class PlaceTrigger {
    public static final double RADIUS_M = 150;
    public static final double HYSTERESIS_M = 50;
    public static final double MAX_ACCURACY_M = 200;
    public static final long MIN_INTERVAL_MS = 15 * 60_000L;
    private static final double EARTH_M = 6_371_008.8;

    /** How the app gives the core a position; implemented on the device with LocationManager. */
    public interface Access {
        /** Whether the owner granted precise location to the app now. */
        boolean granted();
        /** Asks Android for the permission (the app shows the dialog when its screen is visible). */
        void request();
        /** A current fix {latitude, longitude, accuracy in metres}, or null when there is none. */
        double[] fix();
    }

    /** A place the owner named; {@code name} is normalized ("casa", "trabalho"). */
    public static final class Place {
        public final String name; public final double lat, lon, radius;
        public Place(String name, double lat, double lon, double radius) { this.name = name; this.lat = lat; this.lon = lon; this.radius = radius; }
    }

    /** One crossing: {@code arrived} true on the way in, false on the way out. */
    public static final class Change {
        public final String place; public final boolean arrived;
        Change(String place, boolean arrived) { this.place = place; this.arrived = arrived; }
        @Override public String toString() { return (arrived ? "chegou: " : "saiu: ") + place; }
    }

    private final Map<String, Boolean> inside = new HashMap<>();
    private final Map<String, Long> lastFired = new HashMap<>();

    /** Great-circle distance in metres (haversine). */
    public static double distance(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_M * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    public static boolean valid(double lat, double lon) {
        return !Double.isNaN(lat) && !Double.isNaN(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
    }

    /** The crossings this fix causes; empty for an imprecise or invalid fix. */
    public synchronized List<Change> update(Collection<Place> places, double lat, double lon, double accuracy, long now) {
        List<Change> out = new ArrayList<>();
        if (!valid(lat, lon) || Double.isNaN(accuracy) || accuracy > MAX_ACCURACY_M) return out;
        Set<String> seen = new HashSet<>();
        for (Place p : places) {
            seen.add(p.name);
            double d = distance(lat, lon, p.lat, p.lon);
            Boolean now_ = d <= p.radius ? Boolean.TRUE : d > p.radius + HYSTERESIS_M ? Boolean.FALSE : null;
            Boolean before = inside.get(p.name);
            if (now_ == null || now_.equals(before)) continue;   // inside the band, or no change
            inside.put(p.name, now_);
            if (before == null) continue;                        // first reading only sets the state
            Long last = lastFired.get(p.name);
            if (last != null && now - last < MIN_INTERVAL_MS) continue;
            lastFired.put(p.name, now);
            out.add(new Change(p.name, now_));
        }
        inside.keySet().retainAll(seen);                         // a forgotten place starts over
        return out;
    }

    /** Forgets every state (after "apagar todos os meus dados" or a permission change). */
    public synchronized void reset() { inside.clear(); lastFired.clear(); }
}
