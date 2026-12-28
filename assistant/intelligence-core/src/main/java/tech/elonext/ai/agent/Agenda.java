package tech.elonext.ai.agent;

import java.time.*;
import java.util.*;

/** The calendar events of a period, in words. */
public final class Agenda {
    private Agenda() {}

    public static final class Event {
        public final String title, place; public final long begin, end; public final boolean allDay;
        public Event(String title, String place, long begin, long end, boolean allDay) { this.title = title == null || title.trim().isEmpty() ? "sem título" : title.trim(); this.place = place == null ? "" : place.trim(); this.begin = begin; this.end = end; this.allDay = allDay; }
        /** All-day events are stored at midnight UTC, whatever the time zone of the phone. */
        LocalDate day(ZoneId z) { return Instant.ofEpochMilli(begin).atZone(allDay ? ZoneOffset.UTC : z).toLocalDate(); }
    }

    private static final String[] DAYS = {"segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo"};

    /** First day and number of days of "today", "tomorrow" or "week". */
    public static LocalDate first(String range, LocalDate today) { return "tomorrow".equals(range) ? today.plusDays(1) : today; }
    public static int days(String range) { return "week".equals(range) ? 7 : 1; }

    /** What happens on one day, all-day events first; an event that crosses midnight belongs to each day it touches. */
    public static List<Event> on(List<Event> events, LocalDate day, ZoneId zone) {
        List<Event> l = new ArrayList<>();
        for (Event e : events) {
            ZoneId z = e.allDay ? ZoneOffset.UTC : zone;
            long from = day.atStartOfDay(z).toInstant().toEpochMilli(), to = day.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli();
            if (e.begin < to && (e.begin >= from || e.end > from)) l.add(e);
        }
        l.sort(Comparator.comparing((Event e) -> !e.allDay).thenComparingLong(e -> e.begin));
        return l;
    }

    public static String describe(List<Event> events, String range, ZonedDateTime now) {
        LocalDate from = first(range, now.toLocalDate()), to = from.plusDays(days(range));
        String when = "today".equals(range) ? "hoje" : "tomorrow".equals(range) ? "amanhã" : "nos próximos sete dias";
        List<Event> l = new ArrayList<>();
        // An event that began earlier and is still on belongs to the first day of the period.
        for (Event e : events) {
            long start = from.atStartOfDay(e.allDay ? ZoneOffset.UTC : now.getZone()).toInstant().toEpochMilli();
            if (e.day(now.getZone()).isBefore(to) && (e.begin >= start || e.end > start)) l.add(e);
        }
        if (l.isEmpty()) return "Agenda: nada marcado " + when + ".";
        l.sort(Comparator.comparing((Event e) -> e.day(now.getZone())).thenComparing(e -> !e.allDay).thenComparingLong(e -> e.begin));
        StringBuilder b = new StringBuilder("Agenda, " + when + ":");
        for (Event e : l.subList(0, Math.min(15, l.size()))) {
            LocalDate d = e.day(now.getZone());
            LocalTime t = Instant.ofEpochMilli(e.begin).atZone(now.getZone()).toLocalTime();
            b.append("\n• ");
            if (days(range) > 1) b.append(DAYS[d.getDayOfWeek().getValue() - 1]).append(" ").append(d.getDayOfMonth()).append("/").append(d.getMonthValue()).append(", ");
            b.append(e.allDay ? "o dia todo" : d.isBefore(from) ? "desde " + d.getDayOfMonth() + "/" + d.getMonthValue() : String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute())).append(" ").append(e.title);
            if (!e.place.isEmpty()) b.append(" (").append(tech.elonext.ai.util.Text.clip(e.place, 60)).append(")");
        }
        if (l.size() > 15) b.append("\nE mais ").append(l.size() - 15).append(".");
        return b.toString();
    }
}
