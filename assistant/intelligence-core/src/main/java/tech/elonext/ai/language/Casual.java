package tech.elonext.ai.language;

import tech.elonext.ai.util.Text;
import java.util.regex.*;

/** The way people talk around a request: "que horas são aí mano", "baixa o volume aí fi", "faz isso rapidão pfv". */
public final class Casual {
    private Casual() {}

    private static final String WHO = "mano|mana|maninho|fi|fio|cara|bro|brother|vei|veio|velho|parca|parceiro|parceira|truta|chefe|zé|ze|moral|meu consagrado|irmao";
    /** Said around a request in one region or another: "oxe, abre o zap", "baixa o som, tchê". */
    private static final String REGION = "oxe|oxente|oxi|eita|vixe|uai|bah|tche|visse|rapaz|menino|menina|homi|home|arre|ave maria";
    private static final String HOW = "ai|ae|aew|aí|rapidao|rapidinho|na moral|pfv|pfvr|pf|por favor|fazendo favor|se puder|beleza|blz|ta|ne|vai";
    /** At least one word that is only talk: a lone "aí" stays, because other rules read it. */
    private static final Pattern TAIL = Pattern.compile("(?:[ ,]+(?:" + WHO + "|" + HOW + "))*[ ,]+(?:" + WHO + "|uai|tche|visse|oxe|rapidao|rapidinho|na moral|pfv|pfvr|fazendo favor|se puder|beleza|blz)(?:[ ,]+(?:" + WHO + "|" + HOW + "))*[ ?!.]*$");
    private static final Pattern HEAD = Pattern.compile("^(?:(?:ei|eai|e ai|opa|fala)[ ,]+)?(?:" + WHO + "|" + REGION + ")[ ,]+(?=\\S+ \\S)");
    /** "liga para o mano", "manda mensagem dizendo valeu mano", "fala com meu parceiro": there the word is content. */
    private static final Pattern CONTENT = Pattern.compile(".*(?:^|\\s)(?:o|a|os|as|um|uma|meu|minha|pro|pra|para|ao|do|da|de|com|esse|essa|que|e|no|na|wi)$");
    private static final Pattern DICTATED = Pattern.compile(".*\\b(?:dizendo|falando|escrito|mensagem|traduz\\w*|anot\\w*|lembr\\w*|nome|chama\\w*|significa|quer dizer|disser|falar|guard\\w*|escrev\\w*)\\b.*");

    /** The request without the talk around it, case and accents kept; the same text when there is nothing safe to leave out. */
    public static String core(String said) {
        String f = Text.foldSameLength(said);
        if (said.length() > 160 || f.indexOf('\n') >= 0) return said;
        String out = said;
        Matcher t = TAIL.matcher(f);
        if (!DICTATED.matcher(f).matches() && t.find()) {
            String before = f.substring(0, t.start()).trim();
            if (before.split(" ").length >= 3 && !CONTENT.matcher(before).matches()) out = said.substring(0, t.start()).trim() + (f.trim().endsWith("?") ? "?" : "");
        }
        Matcher h = HEAD.matcher(Text.foldSameLength(out));
        if (h.find()) out = out.substring(h.end());
        String t2 = Text.foldSameLength(out).replaceAll("[ ?!.]+$", "").trim();   // asked in one or two words
        return t2.equals("bateria") ? "quanto de bateria" : t2.matches("(?:a )?minha agenda(?: de hoje| hoje)?|(?:o )?que (?:eu )?tenho (?:para |pra )?hoje") ? "o que eu tenho na agenda hoje" : out;
    }
}
