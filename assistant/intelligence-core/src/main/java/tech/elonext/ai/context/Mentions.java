package tech.elonext.ai.context;

import tech.elonext.ai.util.Text;

import java.util.*;
import java.util.regex.*;

/**
 * Things and people named in a pt-BR utterance, for reference resolution ("ela", "dele", "e a Maria?").
 * Grammatical gender comes only from the speaker's own words: the article ("a Ana", "do Pedro"), the
 * possessive of a kin term ("minha chefe", "meu irmão Pedro") or "o nome dela é". It is never guessed
 * from the name itself; without such a cue it stays unknown. Matching runs on a same-length folded view,
 * so every mention keeps its original spelling and its position in the text.
 */
public final class Mentions {
    private Mentions() {}

    public enum Gender { FEMALE, MALE, UNKNOWN }

    public static final class Mention {
        /** As written ("Ana", "minha mãe", "Santos Dumont"). */
        public final String name;
        public final Gender gender;
        /** The speaker put an article before the name ("a Ana"). */
        public final boolean article;
        /** A possessive kin phrase with no name ("minha mãe"). */
        public final boolean kin;
        /** Folded kin phrase this name was introduced with ("minha irma" for "minha irmã, a Ana"), or "". */
        public final String alias;
        /** Span in the text, including the fused preposition and article ("da Ana"). */
        public final int start, end;
        /** Preposition fused before the mention in the text: "de", "em", "por", "para", "com", "sobre" or "". */
        public final String prep;

        Mention(String name, Gender gender, boolean article, boolean kin, String alias, int start, int end, String prep) {
            this.name = name; this.gender = gender; this.article = article; this.kin = kin; this.alias = alias;
            this.start = start; this.end = end; this.prep = prep;
        }

        public String key() { return Text.fold(name); }

        /** The mention as it reads after a preposition ("" for none): de → "da Ana", "de Ana", "da minha mãe". */
        public String after(String p) {
            boolean gendered = (article || kin) && gender != Gender.UNKNOWN;
            boolean f = gender == Gender.FEMALE;
            if (!gendered) return p.isEmpty() ? name : p + " " + name;
            switch (p) {
                case "": return kin ? name : (f ? "a " : "o ") + name;
                case "de": return (f ? "da " : "do ") + name;
                case "em": return (f ? "na " : "no ") + name;
                case "por": return (f ? "pela " : "pelo ") + name;
                default: return kin ? p + " " + name : p + (f ? " a " : " o ") + name;
            }
        }

        @Override public String toString() { return name + "/" + gender + (prep.isEmpty() ? "" : "@" + prep) + "[" + start + "," + end + ")"; }
    }

    private static final String KIN = "mae|pai|irma|irmao|esposa|esposo|marido|mulher|namorada|namorado|noiva|noivo|filha|filho|tia|tio|prima|primo"
        + "|sogra|sogro|cunhada|cunhado|neta|neto|sobrinha|sobrinho|madrinha|padrinho|madrasta|padrasto|enteada|enteado|amiga|amigo|vizinha|vizinho"
        + "|professora|professor|medica|medico|socia|socio|chefe|colega|patroa|patrao|afilhada|afilhado|nora|genro|avo|bisavo|terapeuta|dentista";
    /** Fused or plain preposition, optional article, possessive and kin term (on the folded view). */
    private static final Pattern KIN_PHRASE = Pattern.compile("\\b(?:(da|do|na|no|pela|pelo|de|em|para|pra|pro|com|sobre)\\s+)?(?:(a|o)\\s+)?(minha|meu)\\s+(" + KIN + ")\\b");
    /** "é minha irmã" after a name (on the folded view; the name itself is checked on the original). */
    private static final Pattern IS_MY = Pattern.compile("\\s+(?:e|eh)\\s+(?:a\\s+|o\\s+)?(minha|meu)\\s+(?:" + KIN + ")\\b");
    /** Article or preposition fused right before a capitalized name (folded view, anchored at the name). */
    private static final Pattern BEFORE_NAME = Pattern.compile("\\b(para a|para o|com a|com o|sobre a|sobre o|da|do|na|no|pela|pelo|pra|pro|com|para|de|em|a|o)\\s+$");
    private static final Pattern CALLED = Pattern.compile("\\b(?:se chama|chamad[ao]|nome (dela|dele) e)\\s+");
    private static final String NAME_TOKEN = "\\p{Lu}[\\p{L}'’-]*\\p{L}";
    private static final String NAME_SEQ = NAME_TOKEN + "(?:\\s+(?:(?:de|da|do|dos|das)\\s+)?" + NAME_TOKEN + "){0,3}";
    private static final Pattern NAME = Pattern.compile(NAME_SEQ);
    private static final Pattern NAME_AT_END = Pattern.compile("(" + NAME_SEQ + ")$");
    private static final Set<String> NOT_NAMES = new HashSet<>(Arrays.asList(
        "elonext", "eu", "voce", "ele", "ela", "deus", "senhor", "senhora", "ok", "oi", "ola",
        "segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo",
        "janeiro", "fevereiro", "marco", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"));
    /** Words that commonly open a sentence and are not names, so a capital letter there means nothing. */
    private static final Set<String> COMMON_OPENERS = new HashSet<>(Arrays.asList(
        "quem", "qual", "quais", "quando", "onde", "como", "quanto", "quanta", "quantos", "quantas", "que", "por", "porque",
        "isso", "isto", "aquilo", "hoje", "amanha", "ontem", "agora", "tudo", "nada", "ninguem", "alguem", "aqui", "ali", "la",
        "sim", "nao", "entao", "mas", "depois", "antes", "sempre", "nunca", "talvez", "ainda", "ja", "tambem", "so", "muito",
        "este", "esta", "esse", "essa", "aquele", "aquela", "meu", "minha", "seu", "sua", "nosso", "nossa", "um", "uma", "os", "as",
        "voces", "nos", "eles", "elas", "bom", "boa", "obrigado", "obrigada", "lembre", "lembra", "anote", "guarde", "crie",
        "converta", "calcule", "diga", "fale", "conte", "mostre", "abra", "ligue", "liga", "toque", "pare", "cancele", "apague",
        "esqueca", "pesquise", "procure", "busque", "traduza", "resuma", "explique", "escreva", "faca", "quero", "preciso",
        "pode", "poderia", "gostaria", "vamos", "olha", "veja", "escuta", "bem", "certo", "beleza", "perfeito", "legal", "tem",
        "foi", "era", "vai", "teve", "mesmo", "outra", "outro", "cada", "todo", "toda", "todos", "todas", "seria", "sera"));
    /** Verbs that, right after a capitalized first word, show it is a name ("Ana mora em Recife"). */
    private static final Pattern PERSON_VERB = Pattern.compile("^\\s+(?:e|foi|era|mora|morou|nasceu|morreu|disse|falou|ligou|mandou|vai|vem|veio|esta|estava|tem|teve|faz|fez"
        + "|trabalha|estuda|gosta|chegou|chega|viajou|viaja|pediu|quer|precisa|sabe|casou|escreveu|inventou|descobriu|criou|ganhou|jogou|canta|cantou|se chama)\\b");

    /** A mention built from a name the speaker gave with an explicit cue (used for follow-up fragments). */
    public static Mention named(String name, Gender gender, boolean article) {
        return new Mention(name, gender, article, false, "", 0, name.length(), "");
    }

    /** True when the whole text is one capitalized name that is not a common word ("Maria", "Santos Dumont"). */
    public static boolean isName(String text) {
        String t = text.trim();
        return Pattern.compile("^" + NAME_SEQ + "$").matcher(t).matches() && !NOT_NAMES.contains(Text.fold(t)) && !COMMON_OPENERS.contains(Text.fold(t.split("\\s+")[0]));
    }

    /** Every mention in the text, in order of appearance. */
    public static List<Mention> extract(String text) {
        List<Mention> out = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return out;
        String f = Text.foldSameLength(text);
        boolean[] used = new boolean[text.length()];

        // 1. Kin phrases, possibly with the person's name: "minha irmã Ana", "meu chefe, que se chama Paulo", "minha mãe é a Maria".
        Matcher k = KIN_PHRASE.matcher(f);
        while (k.find()) {
            Gender g = k.group(3).equals("minha") ? Gender.FEMALE : Gender.MALE;
            String prep = prep(k.group(1));
            String kinPhrase = text.substring(k.start(3), k.end(4));
            int[] named = nameAfterKin(text, f, k.end());
            if (named != null) {
                String name = cleanName(text.substring(named[0], named[1]));
                if (!NOT_NAMES.contains(Text.fold(name))) {
                    out.add(new Mention(name, g, false, false, Text.fold(kinPhrase), k.start(), named[1], prep));
                    mark(used, k.start(), named[1]);
                    continue;
                }
            }
            out.add(new Mention(kinPhrase, g, k.group(2) != null, true, "", k.start(), k.end(), prep));
            mark(used, k.start(), k.end());
        }

        // 2. "Ana é minha irmã": the capitalized name before a possessive kin predicate.
        Matcher isMy = IS_MY.matcher(f);
        while (isMy.find()) {
            Matcher n = NAME_AT_END.matcher(text.substring(0, isMy.start()));
            if (!n.find()) continue;
            int s = n.start(1), e = n.end(1);
            String name = text.substring(s, e);
            if (overlaps(used, s, e) || NOT_NAMES.contains(Text.fold(name))) continue;
            Gender g = isMy.group(1).equals("minha") ? Gender.FEMALE : Gender.MALE;
            String alias = Text.fold(text.substring(isMy.start(1), isMy.end()));
            out.add(new Mention(name, g, false, false, alias, s, e, ""));
            mark(used, s, e);
        }

        // 3. "se chama Júlia" (any case after the verb); gender from the nearest article or possessive before it.
        Matcher c = CALLED.matcher(f);
        while (c.find()) {
            int[] span = wordsAfter(text, c.end());
            if (span == null || overlaps(used, span[0], span[1])) continue;
            String name = cleanName(text.substring(span[0], span[1]));
            if (NOT_NAMES.contains(Text.fold(name))) continue;
            Gender g = c.group(1) != null ? (c.group(1).equals("dela") ? Gender.FEMALE : Gender.MALE) : genderBefore(f, c.start());
            out.add(new Mention(name, g, false, false, "", span[0], span[1], ""));
            mark(used, span[0], span[1]);
        }

        // 4. Capitalized names, with the article or preposition fused before them ("da Ana", "com o Pedro", "Santos Dumont").
        Matcher n = NAME.matcher(text);
        while (n.find()) {
            int s = n.start(), e = n.end();
            // "Quando Santos Dumont nasceu": a capitalized opener is not part of the name that follows it.
            while (sentenceInitial(text, s) && COMMON_OPENERS.contains(Text.fold(text.substring(s, e).split("\\s+")[0])) && text.substring(s, e).indexOf(' ') > 0) {
                int next = text.indexOf(' ', s);
                while (next < e && text.charAt(next) == ' ') next++;
                s = next;
            }
            String name = text.substring(s, e);
            if (overlaps(used, s, e) || NOT_NAMES.contains(Text.fold(name))) continue;
            Matcher a = BEFORE_NAME.matcher(f.substring(Math.max(0, s - 12), s));
            String art = a.find() ? a.group(1) : null;
            int start = art == null ? s : s - (a.end() - a.start());
            if (sentenceInitial(text, start)) {
                String first = Text.fold(name.split("\\s+")[0]);
                boolean multiWord = name.indexOf(' ') > 0;
                if (art == null && (COMMON_OPENERS.contains(first) || !multiWord && !PERSON_VERB.matcher(f.substring(e)).find())) continue;
            }
            Gender g = Gender.UNKNOWN;
            boolean hasArticle = false;
            if (art != null) {
                switch (art) {
                    case "a": case "da": case "na": case "pela": case "para a": case "com a": case "sobre a": g = Gender.FEMALE; hasArticle = true; break;
                    case "o": case "do": case "no": case "pelo": case "para o": case "pro": case "com o": case "sobre o": g = Gender.MALE; hasArticle = true; break;
                    default: break;
                }
            }
            String prep = art == null ? "" : prep(art.contains(" ") ? art.substring(0, art.indexOf(' ')) : art);
            out.add(new Mention(name, g, hasArticle, false, "", start, e, prep));
            mark(used, start, e);
        }
        Collections.sort(out, new Comparator<Mention>() {
            @Override public int compare(Mention x, Mention y) { return Integer.compare(x.start, y.start); }
        });
        return out;
    }

    /** Base form of a fused or plain preposition ("da" → "de"); a bare article maps to "". */
    static String prep(String word) {
        if (word == null) return "";
        switch (word) {
            case "da": case "do": case "de": return "de";
            case "na": case "no": case "em": return "em";
            case "pela": case "pelo": return "por";
            case "para": case "pra": case "pro": return "para";
            case "com": return "com";
            case "sobre": return "sobre";
            default: return "";
        }
    }

    /** The name that follows a kin phrase: "se chama Ana", "chamada ana", "é a Ana" (capitalized only) or an appositive "Ana". */
    private static int[] nameAfterKin(String text, String f, int from) {
        String rest = f.substring(from);
        Matcher called = Pattern.compile("^\\s*,?\\s*(?:que\\s+)?(?:se chama|chamad[ao])\\s+").matcher(rest);
        if (called.find()) return wordsAfter(text, from + called.end());
        Matcher is = Pattern.compile("^\\s+(?:e|eh)\\s+(?:a\\s+|o\\s+)?").matcher(rest);
        if (is.find()) {
            Matcher cap = Pattern.compile("^" + NAME_SEQ).matcher(text.substring(from + is.end()));
            return cap.find() ? new int[] {from + is.end(), from + is.end() + cap.end()} : null;
        }
        Matcher appositive = Pattern.compile("^\\s*,?\\s*(?:a\\s+|o\\s+)?(" + NAME_SEQ + ")").matcher(text.substring(from));
        if (appositive.find()) return new int[] {from + appositive.start(1), from + appositive.end(1)};
        return null;
    }

    /**
     * The name after a naming verb: a capitalized sequence of up to four words, or a single word when the
     * speaker typed it in lowercase ("se chama ana"), since later lowercase words cannot be told apart.
     */
    private static int[] wordsAfter(String text, int from) {
        String rest = text.substring(from);
        Matcher cap = Pattern.compile("^\\s*(" + NAME_SEQ + ")").matcher(rest);
        if (cap.find()) return new int[] {from + cap.start(1), from + cap.end(1)};
        Matcher one = Pattern.compile("^\\s*([\\p{L}'’-]{2,})").matcher(rest);
        if (!one.find() || COMMON_OPENERS.contains(Text.fold(one.group(1)))) return null;
        return new int[] {from + one.start(1), from + one.end(1)};
    }

    private static String cleanName(String raw) {
        StringBuilder b = new StringBuilder();
        for (String w : raw.trim().split("\\s+")) {
            if (b.length() > 0) b.append(' ');
            b.append(w.matches("de|da|do|dos|das") ? w : Text.capitalize(w));
        }
        return b.toString();
    }

    private static Gender genderBefore(String f, int at) {
        Matcher m = Pattern.compile("\\b(minha|meu|a|o|uma|um|esta|este|essa|esse|nova|novo)\\b").matcher(f.substring(Math.max(0, at - 40), at));
        String last = null;
        while (m.find()) last = m.group(1);
        if (last == null) return Gender.UNKNOWN;
        return last.matches("minha|a|uma|esta|essa|nova") ? Gender.FEMALE : Gender.MALE;
    }

    private static boolean sentenceInitial(String text, int at) {
        int i = at - 1;
        while (i >= 0 && " \"“'¿¡".indexOf(text.charAt(i)) >= 0) i--;
        return i < 0 || ".!?:;\n".indexOf(text.charAt(i)) >= 0;
    }

    private static boolean overlaps(boolean[] used, int s, int e) {
        for (int i = Math.max(0, s); i < Math.min(used.length, e); i++) if (used[i]) return true;
        return false;
    }

    private static void mark(boolean[] used, int s, int e) {
        for (int i = Math.max(0, s); i < Math.min(used.length, e); i++) used[i] = true;
    }
}
