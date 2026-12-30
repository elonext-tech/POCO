package tech.elonext.ai.agent;

import tech.elonext.ai.language.Entities;
import tech.elonext.ai.util.Text;

import java.time.LocalTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The words of a reminder around what is to be remembered: the day and the time, in digits or as they are spoken, and
 * whether it repeats. One that repeats becomes a routine that only shows a notice ({@link Routines}); kept as a single
 * reminder, it would be shown once and never again.
 */
public final class ReminderWords {
    private ReminderWords() {}

    private static final String DAY = "(?:segunda|terca|quarta|quinta|sexta|sabado|domingo)s?(?:[- ]?feiras?)?";
    private static final Pattern ASKS = Pattern.compile("^(?:me )?(?:lembr[ae]|avis[ae])(?! (?:me )?que\\b)\\b.*|.*\\b(?:me (?:lembr[ae]|lembrar|avis[ae]|avisar)|lembretes?)\\b.*");
    private static final Pattern DAYS = Pattern.compile("\\b(todo dia(?! \\d)|todos os dias|diariamente|de segunda a sexta|(?:nos |todos os |em )?dias (?:uteis|de semana)|(?:nos |todos os |todo )(?:fim|fins) de semana|(?:toda|todo|todas as|todos os) " + DAY + ")(?= |,|$)");
    /** Said to repeat in a way the routines do not have. */
    private static final Pattern OTHER = Pattern.compile("\\b(?:todo dia \\d|todos os dias \\d|todo mes|todos os meses|mensalmente|toda semana|todas as semanas|semanalmente|todo ano|todos os anos|(?:a )?cada (?:\\d+|uma?|duas|dois|tres|quatro|cinco|seis|sete|oito|dez|doze|quinze|vinte|trinta|meia)?\\s?(?:minutos?|horas?|dias?|semanas?|mes|meses)|de \\S+ em \\S+ (?:minutos|horas|dias|semanas|meses)|toda hora)\\b"
        + "|\\b(?:toda|todo|todas as|todos os) " + DAY + "(?:,| e) (?:toda |todo |de |na |no )?" + DAY + "(?= |,|$)");

    /** A reminder that repeats: the sentence that teaches the routine, with what it shows, or the question that is missing. */
    public static final class Repeat {
        public final String routine, title, question;
        Repeat(String routine, String title, String question) { this.routine = routine; this.title = title; this.question = question; }
    }

    /** Null when the request is not a reminder or does not repeat. */
    public static Repeat repeat(String norm, String original) {
        if (!ASKS.matcher(norm).matches()) return null;
        if (OTHER.matcher(norm).find())
            return new Repeat(null, null, "Essa repetição eu ainda não faço. Consigo lembrar todo dia, de segunda a sexta ou num dia da semana, por exemplo: \"me lembra todo dia às 8 de tomar água\".");
        Matcher d = DAYS.matcher(norm);
        if (!d.find()) return null;
        String days = d.group(1), title = title(original);
        LocalTime at = Entities.clock(norm);
        if (at == null || title.isEmpty())
            return new Repeat(null, null, (at == null ? "A que horas? " : "Do que devo lembrar você? ") + "Diga tudo junto, por exemplo: \"me lembra " + days.replace("sabado", "sábado").replace("terca", "terça").replace("uteis", "úteis") + " às 8 de " + (title.isEmpty() ? "tomar água" : title) + "\".");
        String when = days.matches("todo dia|todos os dias|diariamente") ? "todo dia" : days.contains("uteis") || days.contains("dias de semana") || days.startsWith("de segunda") ? "de segunda a sexta"
            : days.contains("semana") ? "no fim de semana" : "toda " + days.replaceFirst("^(?:toda|todo|todas as|todos os) ", "").replaceAll("[- ]?feiras?$", "").replaceAll("s$", "");
        return new Repeat(String.format(java.util.Locale.ROOT, "%s as %02d:%02d me avisa para %s", when, at.getHour(), at.getMinute(), Text.fold(title)), title, null);
    }

    // ---------------------------------------------------------------- what is to be remembered

    private static final String L = "(?<![\\p{L}\\d])", R = "(?![\\p{L}\\d])";
    private static final String HOURS = "(?:uma|duas|tr[eê]s|quatro|cinco|seis|sete|oito|nove|dez|onze|doze|treze|quatorze|catorze|quinze|dezesseis|dezessete|dezoito|dezenove|vinte(?:\\s+e\\s+(?:uma|duas|tr[eê]s))?)";
    private static final String MINUTES = "(?:meia|\\d{1,2}|cinco|dez|quinze|vinte(?:\\s+e\\s+cinco)?|trinta(?:\\s+e\\s+cinco)?|quarenta(?:\\s+e\\s+cinco)?|cinquenta(?:\\s+e\\s+cinco)?)";
    private static final String PERIOD = "(?:\\s+(?:em ponto|(?:da|de)\\s+(?:manh[ãa]|tarde|noite|madrugada)))*";
    private static final String MONTH = "(?:janeiro|fevereiro|mar[cç]o|abril|maio|junho|julho|agosto|setembro|outubro|novembro|dezembro)";
    private static final String NAME = "(?:segunda|ter[cç]a|quarta|quinta|sexta|s[aá]bado|domingo)s?(?:[- ]?feiras?)?";
    private static final Pattern[] TIMES = {
        Pattern.compile("(?iu)" + L + "(?:todos? os dias|todo dia|diariamente|de segunda a sexta|(?:(?:nos|todos os|em)\\s+)?dias\\s+(?:[uú]teis|de semana)|(?:nos|todos os|todo)\\s+(?:fim|fins) de semana|(?:toda|todo|todas as|todos os)\\s+" + NAME + ")" + R),
        Pattern.compile("(?iu)" + L + "(?:(?:para|pra)\\s+)?(?:depois de amanh[ãa]|amanh[ãa]|hoje)" + R),
        Pattern.compile("(?iu)" + L + "(?:(?:para|pra|no|em)\\s+)?(?:o\\s+)?dia\\s+\\d{1,2}(?:(?:\\s+de\\s+" + MONTH + ")(?:\\s+de\\s+\\d{4})?|/\\d{1,2}(?:/\\d{2,4})?)?" + R),
        Pattern.compile("(?iu)" + L + "(?:daqui\\s+a|daqui|dentro de|em)\\s+(?:\\d+|meia|um|uma|dois|" + HOURS + "|trinta|quarenta|cinquenta)\\s+(?:segundos?|minutos?|horas?|dias?|semanas?)" + R),
        Pattern.compile("(?iu)" + L + "(?:(?:para|pra)\\s+)?(?:[àa]s?)\\s+\\d{1,2}(?:\\s*:\\s*\\d{2}|\\s*h(?:oras?)?(?:\\s*\\d{2})?)?(?:\\s+e\\s+" + MINUTES + ")?" + PERIOD + R),
        // Without the accent and the word "horas", "as duas" may be two things ("lavar as duas camisas"): only when nothing it counts follows.
        Pattern.compile("(?iu)" + L + "(?:(?:para|pra)\\s+)?(?:[àa]s?)\\s+" + HOURS + "(?:\\s+horas?)?(?:\\s+e\\s+" + MINUTES + ")?" + PERIOD + "(?=\\s*(?:$|[.,!?;]|(?:de|do|da|para|pra|que|me)" + R + "))"),
        Pattern.compile("(?iu)" + L + "(?:ao\\s+)?meio[- ]dia" + R + "|" + L + "(?:à|a)\\s+meia[- ]noite" + R),
    };
    private static final Pattern ASK = Pattern.compile("(?iu)^\\s*(?:por favor[, ]*)?(?:me\\s+)?(?:lembr[ae]r?(?:-me)?|avis[ae]r?(?:-me)?|(?:(?:cri[ae]|bot[ae]|coloc[ae]|coloque|p[oõ]e|faz|fa[cç]a|marc[ae]|marque|quero|adicion[ae])\\s+(?:a[ií]\\s+)?(?:um\\s+)?)?lembrete)(?:\\s+(?:a[ií]|me|pra mim|para mim)" + R + ")*");
    private static final Pattern EDGE = Pattern.compile("(?iu)^(?:[\\p{Punct}\\s]+|(?:de|para|pra|que|e)" + R + "(?=\\s+\\S))+|[\\p{Punct}\\s]+$");
    private static final Pattern LOOSE = Pattern.compile("(?iu)" + L + "me\\s+(?:lembr[ae]|avis[ae])" + R);

    /** What is to be remembered, as the owner wrote it, without the asking, the day and the time; "" when nothing else was said. */
    public static String title(String original) {
        String t = ASK.matcher(original).replaceFirst("");
        for (Pattern p : TIMES) t = p.matcher(t).replaceAll(" ");
        t = LOOSE.matcher(t).replaceAll(" ");       // "todo dia às 8 me lembra de tomar água"
        return EDGE.matcher(t.replaceAll("\\s+([,.;])", "$1").replaceAll("\\s+", " ").trim()).replaceAll("").trim();
    }
}
