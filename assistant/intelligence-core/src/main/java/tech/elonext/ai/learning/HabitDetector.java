package tech.elonext.ai.learning;

import java.time.*;
import java.util.*;

/**
 * Habits from use (objectives 13 and 14, T52): commands the owner repeats at the same hour on several days, and pairs
 * of commands said one after the other on several days. It only suggests; nothing runs or is created until the owner
 * confirms, and a dismissed suggestion does not come back.
 *
 * <p>Thresholds were fixed before any measurement and are not tuned on blind data (there is none for habits): a habit
 * needs {@link #MIN_DAYS} distinct days in the last {@link #WINDOW_DAYS}; an hour habit needs at least half of the days
 * the command was used to fall in that hour; a sequence needs the second command within {@link #GAP_MS} after the first
 * in at least {@link #MIN_FOLLOW} of the times the first one was said.
 */
public final class HabitDetector {
    public static final int MIN_DAYS = 4, WINDOW_DAYS = 28, MAX = 5;
    public static final long GAP_MS = 10 * 60_000L;
    public static final double MIN_SHARE = 0.5, MIN_FOLLOW = 0.6;

    public enum Kind { HOUR, SEQUENCE }

    /** One command the owner ran: when, a stable key (the normalized command) and how to say it. */
    public static final class Event {
        public final long at; public final String key, label;
        public Event(long at, String key, String label) { this.at = at; this.key = key; this.label = label; }
    }

    public static final class Habit {
        public final Kind kind;
        /** Stable identity, kept when the owner dismisses it ("hora:abre o spotify@8", "sequencia:a→b"). */
        public final String id;
        /** The commands, as the owner said them (normalized), in order. */
        public final List<String> steps;
        public final String text;
        public final int days;
        public final Integer hour;
        Habit(Kind kind, String id, List<String> steps, String text, int days, Integer hour) {
            this.kind = kind; this.id = id; this.steps = Collections.unmodifiableList(steps); this.text = text; this.days = days; this.hour = hour;
        }
        @Override public String toString() { return id + " (" + days + " dias)"; }
    }

    private HabitDetector() {}

    public static List<Habit> detect(List<Event> events, ZoneId zone, long now) {
        long from = now - WINDOW_DAYS * 86_400_000L;
        List<Event> ev = new ArrayList<>();
        for (Event e : events) if (e.at >= from && e.at <= now && e.key != null && !e.key.isEmpty()) ev.add(e);
        ev.sort(Comparator.comparingLong(e -> e.at));
        Map<String, String> label = new HashMap<>();
        Map<String, Set<LocalDate>> daysOf = new HashMap<>();
        Map<String, Set<LocalDate>> daysAtHour = new HashMap<>();
        for (Event e : ev) {
            ZonedDateTime z = Instant.ofEpochMilli(e.at).atZone(zone);
            label.putIfAbsent(e.key, e.label);
            daysOf.computeIfAbsent(e.key, k -> new HashSet<>()).add(z.toLocalDate());
            daysAtHour.computeIfAbsent(e.key + "@" + z.getHour(), k -> new HashSet<>()).add(z.toLocalDate());
        }
        List<Habit> out = new ArrayList<>();
        for (Map.Entry<String, Set<LocalDate>> h : daysAtHour.entrySet()) {
            int at = h.getKey().lastIndexOf('@');
            String key = h.getKey().substring(0, at);
            int hour = Integer.parseInt(h.getKey().substring(at + 1));
            int days = h.getValue().size();
            if (days >= MIN_DAYS && days >= MIN_SHARE * daysOf.get(key).size())
                out.add(new Habit(Kind.HOUR, "hora:" + key + "@" + hour, Collections.singletonList(key),
                    "Você costuma " + label.get(key) + " por volta das " + hour + "h (" + days + " dias).", days, hour));
        }
        // Sequences: for each use of A, the first different command within the gap (if any) counts as "A then B".
        Map<String, Integer> uses = new HashMap<>();
        Map<String, Set<LocalDate>> pairDays = new HashMap<>();
        Map<String, Integer> pairCount = new HashMap<>();
        for (int i = 0; i < ev.size(); i++) {
            Event a = ev.get(i);
            uses.merge(a.key, 1, Integer::sum);
            for (int j = i + 1; j < ev.size() && ev.get(j).at - a.at <= GAP_MS; j++) {
                Event b = ev.get(j);
                if (b.key.equals(a.key)) break;
                String pair = a.key + "\u2192" + b.key;
                pairCount.merge(pair, 1, Integer::sum);
                pairDays.computeIfAbsent(pair, k -> new HashSet<>()).add(Instant.ofEpochMilli(a.at).atZone(zone).toLocalDate());
                break;
            }
        }
        for (Map.Entry<String, Set<LocalDate>> p : pairDays.entrySet()) {
            String[] ab = p.getKey().split("\u2192");
            int days = p.getValue().size();
            if (days >= MIN_DAYS && pairCount.get(p.getKey()) >= MIN_FOLLOW * uses.get(ab[0]))
                out.add(new Habit(Kind.SEQUENCE, "sequencia:" + p.getKey(), Arrays.asList(ab),
                    "Depois de " + label.get(ab[0]) + ", você costuma " + label.get(ab[1]) + " (" + days + " dias).", days, null));
        }
        out.sort((x, y) -> y.days != x.days ? Integer.compare(y.days, x.days) : x.id.compareTo(y.id));
        return out.size() > MAX ? new ArrayList<>(out.subList(0, MAX)) : out;
    }
}
