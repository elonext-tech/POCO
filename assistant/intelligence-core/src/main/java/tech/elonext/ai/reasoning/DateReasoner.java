package tech.elonext.ai.reasoning;

import tech.elonext.ai.language.Entities;
import java.time.*;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/** Temporal reasoning with the device clock: current time and date, weekday of a date, days until a date. */
public final class DateReasoner {
    /** The clock itself; "que horas fecha o mercado" asks about something else. */
    private static final java.util.regex.Pattern NOW = java.util.regex.Pattern.compile("(?:.* )?(?:que horas?|quantas horas|horas?)(?: (?:sao|e|eh|sera|tem|temos|deu|marca|esta marcando))(?: (?:agora|ai|ja|mesmo|neste momento|aqui|no brasil|por favor|hein))*|(?:.* )?que horas?(?: por favor| agora)?|(?:me )?(?:diz|diga|fala|fale|ve|veja|mostra|mostre)(?: ai| para mim)? (?:as|a) horas?(?: ai| por favor| agora)?|(?:.* )?tem horas(?: ai)?");
    private static final Locale PT = new Locale("pt", "BR");

    /** Intervals, ages, moved dates and leap years only: forms no other part of the request can be confused with. */
    public static String exact(String normalized, ZonedDateTime now) {
        String a = DateMath.answer(normalized, now.toLocalDate());
        return a != null || !COUNTDOWN.matcher(normalized).matches() ? a : answer(normalized, now);
    }
    /** "falta quantos dias pro natal", with nothing else in the sentence. */
    private static final java.util.regex.Pattern COUNTDOWN = java.util.regex.Pattern.compile("(?:e |mas |entao )?(?:faltam?|quantos dias (?:ainda )?faltam?)(?: quantos dias)? (?:para|pra|pro|ate)(?: o| a)? (?:natal|ano novo)(?: (?:ainda|mesmo|agora))?\\W*");

    public static String answer(String normalized, ZonedDateTime now) {
        String t = normalized;
        if (NOW.matcher(t).matches())
            return String.format(PT, "Agora são %02d:%02d.", now.getHour(), now.getMinute());
        String exact = DateMath.answer(t, now.toLocalDate());
        if (exact != null) return exact;
        if (t.matches(".*\\bquantos dias (faltam|ate|falta)\\b.*") || t.matches(".*\\bfaltam? quantos dias\\b.*")) {
            LocalDate target = t.contains("natal") ? nextOccurrence(now.toLocalDate(), 12, 25)
                : t.contains("ano novo") ? nextOccurrence(now.toLocalDate(), 1, 1)
                : Entities.date(t, now.toLocalDate());
            if (target == null) return null;
            if (target.isBefore(now.toLocalDate()) && !Entities.digits(t).matches(".*\\b\\d{4}\\b.*")) target = target.plusYears(1);
            long d = ChronoUnit.DAYS.between(now.toLocalDate(), target);
            if (d < 0) return "Já passou: foi " + (d == -1 ? "ontem" : "há " + -d + " dias") + " (" + longDate(target) + ").";
            return d == 0 ? "É hoje." : d == 1 ? "Falta 1 dia (" + longDate(target) + ")." : "Faltam " + d + " dias (" + longDate(target) + ").";
        }
        if (t.matches(".*\\b(?:quantos dias tem|tem quantos dias)\\b.*")) {
            for (Month m : Month.values()) {
                String name = tech.elonext.ai.util.Text.fold(m.getDisplayName(TextStyle.FULL, PT));
                if (t.contains(name)) {
                    java.util.regex.Matcher ym = java.util.regex.Pattern.compile("\\b((?:1[5-9]|2\\d)\\d{2})\\b").matcher(Entities.digits(t));
                    int y = ym.find() ? Integer.parseInt(ym.group(1)) : now.getYear();
                    return tech.elonext.ai.util.Text.capitalize(m.getDisplayName(TextStyle.FULL, PT)) + " de " + y + " tem " + m.length(Year.isLeap(y)) + " dias.";
                }
            }
        }
        if (t.matches(".*\\b(que dia|qual (e )?a data|dia da semana|em que dia cai|data de hoje|cai em que dia)\\b.*")) {
            LocalDate d = Entities.date(t, now.toLocalDate());
            // "que dia da semana foi 7 de setembro": the last one, not the next.
            if (d != null && d.isAfter(now.toLocalDate()) && t.matches(".*\\b(?:foi|caiu)\\b.*") && !Entities.digits(t).matches(".*\\b\\d{4}\\b.*") && t.matches(".*\\d.*| de .*")) d = d.minusYears(1);
            // "que dia é o aniversário de casamento?" asks about something the calendar does not know; today is not the answer.
            if (d == null && t.matches(".*\\b(?:que dia|qual (?:e )?a data)(?: (?:e|foi|sera|cai|vai ser|do|da|de))?(?: (?:o|a|os|as|meu|minha|nosso|nossa|seu|sua))+ (?!semana|mes|dia|hoje|data|ano)[a-z]{3,}.*")) return null;
            if (d == null && t.matches(".*\\bate que dia\\b.*")) return null;   // a deadline of something, never today's date
            if (d == null) d = now.toLocalDate();
            return verb(d, now.toLocalDate()) + longDate(d) + ".";
        }
        return null;
    }

    static String verb(LocalDate d, LocalDate today) { return d.equals(today) ? "Hoje é " : d.isBefore(today) ? "Foi " : "Será "; }

    public static String longDate(LocalDate d) {
        return d.getDayOfWeek().getDisplayName(TextStyle.FULL, PT) + ", " + d.getDayOfMonth() + " de " + d.getMonth().getDisplayName(TextStyle.FULL, PT) + " de " + d.getYear();
    }

    private static LocalDate nextOccurrence(LocalDate today, int month, int day) {
        LocalDate d = LocalDate.of(today.getYear(), month, day);
        return d.isBefore(today) ? d.plusYears(1) : d;
    }
}
