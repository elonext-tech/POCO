package tech.elonext.ai.reasoning;

import tech.elonext.ai.language.Entities;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.*;

/** Arithmetic with dates: interval between two dates, age, a date some days away, leap years. Exact forms only. */
final class DateMath {
    private DateMath() {}

    private static String monthName(int m) { return Month.of(m).getDisplayName(java.time.format.TextStyle.FULL, new Locale("pt", "BR")); }
    private static final String MONTHS = "janeiro|fevereiro|marco|abril|maio|junho|julho|agosto|setembro|outubro|novembro|dezembro";
    private static final Pattern DATE = Pattern.compile("\\b(?:(\\d{1,2})(?:o)? (?:de )?(" + MONTHS + ")(?: (?:de |do ano de |em )?(\\d{4}))?|(\\d{1,2})[/.-](\\d{1,2})(?:[/.-](\\d{4}|\\d{2}))?|(hoje|agora)|(?:o )?(natal)|(?:o )?(ano novo))\\b");
    private static final Pattern MANY = Pattern.compile("\\bquant[oa]s (dias|semanas|meses|anos)\\b|\\bquanto tempo\\b");

    static final class Found { final LocalDate date; final boolean year; final int start, end; Found(LocalDate d, boolean y, int s, int e) { date = d; year = y; start = s; end = e; } }

    /** Dates in the text, in order; an impossible one ("31 de fevereiro") gives null. */
    static List<Found> dates(String t, LocalDate today) {
        List<Found> out = new ArrayList<>();
        Matcher m = DATE.matcher(t);
        while (m.find()) {
            try {
                if (m.group(7) != null) { out.add(new Found(today, true, m.start(), m.end())); continue; }
                if (m.group(8) != null || m.group(9) != null) {
                    LocalDate d = m.group(8) != null ? LocalDate.of(today.getYear(), 12, 25) : LocalDate.of(today.getYear(), 1, 1);
                    out.add(new Found(d.isBefore(today) ? d.plusYears(1) : d, false, m.start(), m.end()));
                    continue;
                }
                boolean words = m.group(2) != null;
                int day = Integer.parseInt(m.group(words ? 1 : 4)), month = words ? Arrays.asList(MONTHS.split("\\|")).indexOf(m.group(2)) + 1 : Integer.parseInt(m.group(5));
                String y = m.group(words ? 3 : 6);
                int year = y == null ? today.getYear() : Integer.parseInt(y);
                if (y != null && y.length() == 2) year += 2000 + year <= today.getYear() + 20 ? 2000 : 1900;
                out.add(new Found(LocalDate.of(year, month, day), y != null, m.start(), m.end()));
            } catch (DateTimeException e) { return null; }
        }
        return out;
    }

    static String answer(String normalized, LocalDate today) {
        String t = Entities.digits(normalized).replaceAll("\\b(?:primeiro|1o) de\\b", "1 de").replaceAll("[?!,]", " ").replaceAll("\\s+", " ").trim();
        // "se hoje é 22/12/2026": the date said takes the place of the clock's.
        t = t.replaceAll("\\b(?:se |sendo que |considerando que )?hoje (?:e|for|fosse|sendo)(?: dia| o dia)? (?=\\d{1,2}(?:/| de ))", "de ");
        Matcher m;
        if ((m = Pattern.compile(".*\\b(\\d{3,4})\\b.*").matcher(t)).matches() && t.contains("bissexto")) {
            int y = Integer.parseInt(m.group(1));
            boolean leap = Year.isLeap(y);
            return (leap ? "Sim, " : "Não, ") + y + (leap ? " é" : " não é") + " bissexto: fevereiro " + (y < today.getYear() ? "teve " : "tem ") + (leap ? 29 : 28) + " dias.";
        }
        List<Found> d = dates(t, today);
        if (d == null) return t.matches(".*\\b(?:dias?|semana|idade|anos)\\b.*") ? "Essa data não existe no calendário. Pode conferir o dia e o mês?" : null;
        boolean birth = t.matches(".*\\b(?:nasci|nasceu|nascido|nascida|nascimento|idade)\\b.*");
        if (birth && t.matches(".*\\b(?:quantos anos|idade|que idade)\\b.*")) {
            LocalDate at = today;
            LocalDate born = null;
            for (Found f : d) if (f.year && !f.date.equals(today)) { if (born == null) born = f.date; else at = f.date; }
            if (born != null) {
                if (born.isAfter(at)) return null;
                Period p = Period.between(born, at);
                return p.getYears() + (p.getYears() == 1 ? " ano" : " anos") + (p.getMonths() == 0 ? "" : " e " + p.getMonths() + (p.getMonths() == 1 ? " mês" : " meses")) + ".\nContei de " + DateReasoner.longDate(born) + " até " + (at.equals(today) ? "hoje" : DateReasoner.longDate(at)) + ".";
            }
            // Month and year ("nasci em março de 1959"): exact, except during that very month.
            if (d.stream().allMatch(f -> f.date.equals(today)) && (m = Pattern.compile(".*\\b(" + MONTHS + ") (?:de |do ano de )?((?:19|20)\\d{2})\\b.*").matcher(t)).matches()) {
                int month = Arrays.asList(MONTHS.split("\\|")).indexOf(m.group(1)) + 1, years = today.getYear() - Integer.parseInt(m.group(2));
                if (month >= 1 && month <= 12 && years >= 1 && years <= 130)
                    return month < today.getMonthValue() ? years + " anos, completados em " + monthName(month) + " deste ano." : month > today.getMonthValue() ? (years - 1) + " anos; faz " + years + " em " + monthName(month) + "."
                        : years + " anos se o aniversário deste mês já passou; se ainda não, " + (years - 1) + ".";
            }
            if (d.isEmpty() && (m = Pattern.compile(".*\\b(?:em|de) ((?:19|20)\\d{2})\\b.*").matcher(t)).matches()) {
                int y = Integer.parseInt(m.group(1)), n = today.getYear() - y;
                if (n >= 1 && n <= 130) return n + " anos depois do aniversário deste ano; antes dele, " + (n - 1) + ".";
            }
            return null;
        }
        Matcher q = MANY.matcher(t);
        if (q.find() && d.size() == 2 && t.matches(".*\\b(?:entre|de|desde|do dia|para|passaram|passou|ate|a)\\b.*")) {
            LocalDate a = d.get(0).date, b = d.get(1).date;
            if (b.isBefore(a) && !d.get(1).year) b = b.plusYears(1);
            if (b.isBefore(a)) { LocalDate x = a; a = b; b = x; }
            return between(a, b, q.group(1) == null ? "dias" : q.group(1));
        }
        q = MANY.matcher(t);
        if (q.find() && d.size() == 1 && d.get(0).year && !d.get(0).date.equals(today) && t.matches(".*\\b(?:passaram|passou|faz|desde|se passaram)\\b.*") && !d.get(0).date.isAfter(today))
            return between(d.get(0).date, today, q.group(1) == null ? "dias" : q.group(1));
        // "que dia vai ser daqui a 45 dias", "90 dias depois de 10/01/2026", "2 semanas antes do natal"
        if (t.matches(".*\\b(?:que dia|qual dia|qual (?:e |sera )?a data|que data|em que data|cai|quando)\\b.*|^\\d+ (?:dias|semanas|meses|anos) (?:depois|antes|apos|a partir)\\b.*")) {
            if ((m = Pattern.compile(".*\\b(?:daqui a|daqui|em|dentro de) (\\d{1,5}) (dias?|semanas?|mes|meses|anos?)\\b.*").matcher(t)).matches() && d.isEmpty()) return moved(today, Integer.parseInt(m.group(1)), m.group(2), today);
            if ((m = Pattern.compile(".*\\b(?:ha|faz) (\\d{1,5}) (dias?|semanas?|mes|meses|anos?)\\b.*|.*\\b(\\d{1,5}) (dias?|semanas?|mes|meses|anos?) atras\\b.*").matcher(t)).matches() && d.isEmpty())
                return moved(today, -Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(3)), m.group(1) != null ? m.group(2) : m.group(4), today);
            if (d.size() == 1 && (m = Pattern.compile(".*?\\b(\\d{1,5}) (dias?|semanas?|mes|meses|anos?) (depois|antes|apos|a partir)\\b.*").matcher(t)).matches())
                return moved(d.get(0).date, Integer.parseInt(m.group(1)) * (m.group(3).equals("antes") ? -1 : 1), m.group(2), today);
        }
        return null;
    }

    private static String between(LocalDate a, LocalDate b, String unit) {
        long days = ChronoUnit.DAYS.between(a, b);
        String span = "\nContei de " + DateReasoner.longDate(a) + " até " + DateReasoner.longDate(b) + ", sem incluir o primeiro dia.";
        String all = days + (days == 1 ? " dia" : " dias");
        if (unit.equals("semanas")) return days / 7 + (days / 7 == 1 ? " semana" : " semanas") + (days % 7 == 0 ? "" : " e " + days % 7 + (days % 7 == 1 ? " dia" : " dias")) + " (" + all + ")." + span;
        if (unit.equals("meses") || unit.equals("anos")) {
            Period p = Period.between(a, b);
            long n = unit.equals("anos") ? p.getYears() : p.toTotalMonths();
            return n + (n == 1 ? unit.equals("anos") ? " ano" : " mês" : " " + unit) + (unit.equals("anos") && p.getMonths() > 0 ? ", " + p.getMonths() + (p.getMonths() == 1 ? " mês" : " meses") : "")
                + (p.getDays() == 0 ? "" : " e " + p.getDays() + (p.getDays() == 1 ? " dia" : " dias")) + " (" + all + ")." + span;
        }
        return all + "." + span;
    }

    private static String moved(LocalDate from, int n, String unit, LocalDate today) {
        LocalDate d = unit.startsWith("dia") ? from.plusDays(n) : unit.startsWith("sem") ? from.plusWeeks(n) : unit.startsWith("mes") ? from.plusMonths(n) : from.plusYears(n);
        return DateReasoner.verb(d, today) + DateReasoner.longDate(d) + ".";
    }
}
