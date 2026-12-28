package tech.elonext.ai.governor;

import java.util.*;

/**
 * Decides whether a game is in the foreground from the app-usage events Android reports to an app the
 * owner granted "Acesso ao uso" (UsageStatsManager): the last app moved to the foreground and not moved
 * back is the current one. A package counts as a game when the owner listed it, when Android files it in
 * the game category (ApplicationInfo.CATEGORY_GAME), or when it is one of the known titles below; the
 * owner can also exclude any package. Without that access nothing is detected and the owner chooses the
 * Gamer profile by hand. The detector reads package names only, never screen content.
 */
public final class GameDetector {
    /** Garena Free Fire and Free Fire MAX, the titles the protocol names. */
    public static final Set<String> KNOWN = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("com.dts.freefireth", "com.dts.freefiremax")));

    /** One usage event: the package came to the foreground (true) or left it (false). */
    public static final class Event {
        public final long at; public final String pkg; public final boolean foreground;
        public Event(long at, String pkg, boolean foreground) { this.at = at; this.pkg = pkg; this.foreground = foreground; }
    }

    public interface Category { boolean isGame(String pkg); }

    private final Set<String> added = new HashSet<>(), excluded = new HashSet<>();
    private final Category category;
    private String foreground;
    private long lastEventAt;

    public GameDetector(Category category) { this.category = category == null ? p -> false : category; }

    public synchronized void setOwnerLists(Collection<String> games, Collection<String> notGames) {
        added.clear(); excluded.clear();
        if (games != null) added.addAll(games);
        if (notGames != null) excluded.addAll(notGames);
    }

    public synchronized boolean isGame(String pkg) {
        if (pkg == null || excluded.contains(pkg)) return false;
        return added.contains(pkg) || KNOWN.contains(pkg) || category.isGame(pkg);
    }

    /** Applies events in time order (older ones than the last applied are ignored). */
    public synchronized void apply(List<Event> events) {
        List<Event> sorted = new ArrayList<>(events);
        sorted.sort(Comparator.comparingLong(e -> e.at));
        for (Event e : sorted) {
            if (e.at < lastEventAt) continue;
            lastEventAt = e.at;
            if (e.foreground) foreground = e.pkg;
            else if (e.pkg.equals(foreground)) foreground = null;
        }
    }

    /** The current foreground package as far as the events tell, or null. */
    public synchronized String foreground() { return foreground; }

    /** Time of the newest event applied; the Android side queries from here on. */
    public synchronized long lastEventAt() { return lastEventAt; }

    public synchronized boolean gameInForeground() { return foreground != null && isGame(foreground); }
}
