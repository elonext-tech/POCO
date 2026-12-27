package tech.elonext.ai.memory;

import tech.elonext.ai.util.Text;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A past period named in pt-BR, for temporal recall ("o que eu disse ontem?", "na semana passada", "em março",
 * "há 3 dias", "nos últimos 2 meses", "hoje de manhã"). Returns [from, to) in epoch milliseconds, or null when the
 * text names no period. Weekdays and months mean the most recent past one, since recall looks back.
 */
public final class TimeWindow {
    public final long from, to;
    public final String label;

    TimeWindow(ZonedDateTime from, ZonedDateTime to, String label) {
        this.from = from.toInstant().toEpochMilli();
        this.to = to.toInstant().toEpochMilli();
        this.label = label;
    }

    public boolean contains(long t) { return t >= from && t < to; }

    static final String[] MONTHS = {"janeiro", "fevereiro", "marco", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"};
    static final String[] WEEKDAYS = {"segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo"};
    static final Pattern AGO = Pattern.compile("\\bha (\\d+|um|uma|dois|duas|tres) (dias?|semanas?|mes|meses|anos?)\\b");
    static final Pattern LAST = Pattern.compile("\\b(?:nos|nas) ultim[oa]s (\\d+|dois|duas|tres) (dias|semanas|meses)\\b");
    static final Pattern MONTH = Pattern.compile("\\b(?:em|no mes de|durante|de) (" + String.join("|", MONTHS) + ")(?: de (\\d{4}))?\\b");
    static final Pattern WEEKDAY = Pattern.compile("\\b(?:na|no|nessa|neste|nesta|nesse) (" + String.join("|", WEEKDAYS) + ")(?:-feira)?(?: passad[oa])?\\b");

    static int number(String s) {
        switch (s) {
            case "um": case "uma": return 1;
            case "dois": case "duas": return 2;
            case "tres": return 3;
            default: return Integer.parseInt(s);
        }
    }

    public static TimeWindow parse(String text, ZonedDateTime now) {
        String t = " " + Text.fold(text).replace('-', ' ') + " ";
        LocalDate today = now.toLocalDate();
        ZonedDateTime day = today.atStartOfDay(now.getZone());
        TimeWindow w = null;
        Matcher m;
        if (t.contains(" anteontem ")) w = days(day.minusDays(2), 1, "anteontem");
        else if (t.contains(" ontem ")) w = days(day.minusDays(1), 1, "ontem");
        else if (t.matches(".* (hoje|agora ha pouco|mais cedo) .*")) w = new TimeWindow(day, now.plusSeconds(1), "hoje");
        else if (t.contains(" semana passada ")) {
            ZonedDateTime monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);
            w = new TimeWindow(monday, monday.plusWeeks(1), "na semana passada");
        } else if (t.matches(".* (esta|essa|nesta|nessa) semana .*")) {
            w = new TimeWindow(day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), now.plusSeconds(1), "nesta semana");
        } else if (t.contains(" mes passado ")) {
            ZonedDateTime first = day.withDayOfMonth(1).minusMonths(1);
            w = new TimeWindow(first, first.plusMonths(1), "no mês passado");
        } else if (t.matches(".* (este|esse|neste|nesse) mes .*")) {
            w = new TimeWindow(day.withDayOfMonth(1), now.plusSeconds(1), "neste mês");
        } else if (t.contains(" ano passado ")) {
            ZonedDateTime first = day.withDayOfYear(1).minusYears(1);
            w = new TimeWindow(first, first.plusYears(1), "no ano passado");
        } else if ((m = LAST.matcher(t)).find()) {
            int n = number(m.group(1));
            ZonedDateTime start = m.group(2).startsWith("dia") ? day.minusDays(n - 1L) : m.group(2).startsWith("semana") ? now.minusWeeks(n) : now.minusMonths(n);
            w = new TimeWindow(start, now.plusSeconds(1), "nos últimos " + n + " " + m.group(2));
        } else if ((m = AGO.matcher(t)).find()) {
            int n = number(m.group(1));
            String u = m.group(2);
            if (u.startsWith("dia")) w = days(day.minusDays(n), 1, "há " + n + (n == 1 ? " dia" : " dias"));
            else if (u.startsWith("semana")) {
                ZonedDateTime monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(n);
                w = new TimeWindow(monday, monday.plusWeeks(1), "há " + n + (n == 1 ? " semana" : " semanas"));
            } else if (u.startsWith("mes")) {
                ZonedDateTime first = day.withDayOfMonth(1).minusMonths(n);
                w = new TimeWindow(first, first.plusMonths(1), "há " + n + (n == 1 ? " mês" : " meses"));
            } else {
                ZonedDateTime first = day.withDayOfYear(1).minusYears(n);
                w = new TimeWindow(first, first.plusYears(1), "há " + n + (n == 1 ? " ano" : " anos"));
            }
        } else if ((m = MONTH.matcher(t)).find()) {
            int month = java.util.Arrays.asList(MONTHS).indexOf(m.group(1)) + 1;
            int year = m.group(2) != null ? Integer.parseInt(m.group(2)) : (month <= today.getMonthValue() ? today.getYear() : today.getYear() - 1);
            ZonedDateTime first = LocalDate.of(year, month, 1).atStartOfDay(now.getZone());
            w = new TimeWindow(first, first.plusMonths(1), "em " + m.group(1).replace("marco", "março") + (m.group(2) != null ? " de " + year : ""));
        } else if ((m = WEEKDAY.matcher(t)).find()) {
            DayOfWeek dow = DayOfWeek.of(java.util.Arrays.asList(WEEKDAYS).indexOf(m.group(1)) + 1);
            ZonedDateTime d = day.with(TemporalAdjusters.previous(dow));
            w = days(d, 1, "na " + m.group(1));
        }
        if (w == null) return null;
        return partOfDay(w, t);
    }

    static TimeWindow days(ZonedDateTime start, int n, String label) { return new TimeWindow(start, start.plusDays(n), label); }

    /** "de manhã" (6–12h), "à tarde" (12–18h), "à noite" (18–24h) narrow a one-day window. */
    static TimeWindow partOfDay(TimeWindow w, String t) {
        if (w.to - w.from > 86_400_000L + 3_600_000L) return w;
        int a, b;
        String name;
        if (t.matches(".* (de manha|pela manha) .*")) { a = 6; b = 12; name = " de manhã"; }
        else if (t.matches(".* (a tarde|de tarde|pela tarde) .*")) { a = 12; b = 18; name = " à tarde"; }
        else if (t.matches(".* (a noite|de noite|pela noite) .*")) { a = 18; b = 24; name = " à noite"; }
        else return w;
        long start = w.from + a * 3_600_000L, end = Math.min(w.to, w.from + b * 3_600_000L);
        TimeWindow out = new TimeWindow(java.time.Instant.ofEpochMilli(start).atZone(java.time.ZoneOffset.UTC), java.time.Instant.ofEpochMilli(Math.max(start, end)).atZone(java.time.ZoneOffset.UTC), w.label + name);
        return out;
    }
}
