package tech.elonext.ai.knowledge.packs;

import tech.elonext.ai.knowledge.KnowledgeBase.Evidence;
import tech.elonext.ai.util.Text;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How much an answer can be trusted for being current (§09): CONFIRMED when a source supports it and the question
 * does not depend on the present; OUTDATED when the source is a dated snapshot and the question asks about something
 * that changes (who holds an office now, prices, records, "atual", a year after the snapshot); UNKNOWN when no source
 * supports it. The note is fixed text added by the code, never written by the model.
 */
public final class KnowledgeStatus {
    public enum Level { CONFIRMED, OUTDATED, UNKNOWN }

    public final Level level;
    public final String note;
    private KnowledgeStatus(Level l, String n) { level = l; note = n; }

    private static final Pattern CHANGING = Pattern.compile(
        "\\b(atual|atuais|atualmente|hoje|agora|neste momento|este ano|esse ano|neste ano|recente|recentemente|ultim[oa]s?|mais nov[oa]|mais recente|"
        + "preco|precos|cotacao|valor do dolar|inflacao|taxa selic|salario minimo|presidente|governador|prefeito|ministro|papa|tecnico da selecao|"
        + "campeao|campea|lider do campeonato|ranking|recorde|populacao|quantos habitantes|em vigor|vigente|lancamento|versao)\\b");
    private static final Pattern YEAR = Pattern.compile("\\b(19\\d\\d|20\\d\\d)\\b");

    public static boolean changing(String question) { return CHANGING.matcher(" " + Text.fold(question) + " ").find(); }

    /** @param evidence passages actually used (own library and/or packs); today = current date. */
    public static KnowledgeStatus assess(String question, List<Evidence> evidence, LocalDate today) {
        if (evidence.isEmpty()) {
            return new KnowledgeStatus(Level.UNKNOWN, changing(question)
                ? "Não tenho fonte local atualizada sobre isso; uma resposta sem fonte pode estar desatualizada."
                : "Nenhuma fonte local sustenta esta resposta.");
        }
        LocalDate newest = null;
        String source = null;
        boolean own = false;
        for (Evidence e : evidence) {
            if (!e.fromPack()) { own = true; continue; }
            LocalDate d = date(e.asOf);
            if (d != null && (newest == null || d.isAfter(newest))) { newest = d; source = e.origin; }
        }
        if (own && newest == null) return new KnowledgeStatus(Level.CONFIRMED, null); // the user's own documents
        if (newest == null) return new KnowledgeStatus(Level.CONFIRMED, null);
        String when = String.format("%02d/%02d/%d", newest.getDayOfMonth(), newest.getMonthValue(), newest.getYear());
        Matcher y = YEAR.matcher(question);
        while (y.find()) if (Integer.parseInt(y.group(1)) > newest.getYear())
            return new KnowledgeStatus(Level.UNKNOWN, "A pergunta é sobre " + y.group(1) + ", depois da versão de " + when + " de " + source + "; não sei o que aconteceu depois disso.");
        if (changing(question))
            return new KnowledgeStatus(Level.OUTDATED, "Segundo " + source + " (versão de " + when + "); isso muda com o tempo e pode estar desatualizado.");
        return new KnowledgeStatus(Level.CONFIRMED, "Fonte: " + source + ", versão de " + when + ".");
    }

    private static LocalDate date(String s) {
        if (s == null) return null;
        try { return LocalDate.parse(s); } catch (DateTimeParseException e) { return null; }
    }
}
