package tech.elonext.ai.context;

import tech.elonext.ai.util.Text;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Indirect requests made direct (pragmatics, pt-BR). "Você pode me lembrar de ligar pro João amanhã às 10?"
 * is a request, not a question about ability, so it becomes "me lembre de ligar pro João amanhã às 10"
 * before the orchestrator decides the route. Likewise "dá pra você me dizer quanto é 15% de 300?" becomes
 * the embedded question "quanto é 15% de 300?", and "eu gostaria que você lembrasse que…" becomes
 * "lembre que…".
 *
 * <p>Conservative on purpose: only the verbs of requests the assistant executes are rewritten (remind,
 * warn, forget, note, cancel, convert, calculate, create) and "tell me" only when a question follows.
 * Anything else stays as said: "você sabe cozinhar?" and "você consegue falar inglês?" are real
 * questions about ability, and "você consegue lembrar do meu aniversário?" asks about memory, not for
 * a reminder. "Sabe/saberia" only wraps "tell me" ("você sabe me dizer…").
 */
public final class SpeechActs {
    private SpeechActs() {}

    /** The direct form of the request. */
    public static final class Direct {
        public final String text;
        Direct(String text) { this.text = text; }
    }

    private static final String POLITE = "(?:(?:por favor|por gentileza|ei)[, ]+)?";
    private static final String YOU = "(?:(?:voce|vc|tu)\\s+)?";
    /** Wrappers of a request; group "know" marks "sabe/saberia", which only wraps "tell me". */
    private static final Pattern ABILITY = Pattern.compile("^\\s*" + POLITE + "(?:sera que\\s+)?" + YOU
            + "(?:(?<know>sabe|saberia|sabes)|pode|poderia|podia|podes|consegue|conseguiria|consegues|seria capaz de|teria como)\\s+(?:por favor\\s+)?");
    private static final Pattern IMPERSONAL = Pattern.compile("^\\s*" + POLITE + "(?:sera que\\s+)?(?:da|daria|tem|teria)\\s+(?:pra|para|como)\\s+" + YOU);
    private static final Pattern WISH_THAT = Pattern.compile("^\\s*" + POLITE + "(?:eu\\s+)?(?:queria|quero|gostaria|preciso|precisava)\\s+que\\s+" + YOU);
    private static final Pattern WISH_TO_KNOW = Pattern.compile("^\\s*" + POLITE + "(?:eu\\s+)?(?:queria|quero|gostaria|preciso|precisava)\\s+(?:de\\s+)?saber\\s+");
    private static final Pattern CLITIC = Pattern.compile("^(me|pra mim|para mim)\\s+");
    private static final Pattern VERB = Pattern.compile("^(\\p{L}+)\\b");
    private static final Pattern QUESTION = Pattern.compile("^(?:o que|que|quanto|quantos|quantas|quanta|qual|quais|quando|onde|como|quem|por que|porque|se)\\b");
    private static final Pattern TRAILING = Pattern.compile("(?i)[\\s,]*(?:por favor|por gentileza)?[\\s?!.]*$");

    /** Imperative of each request verb, keyed by its folded infinitive, past and present subjunctive. */
    private static final Map<String, String> INFINITIVE = new HashMap<>(), SUBJUNCTIVE = new HashMap<>();
    private static final Set<String> TELL_INF = new HashSet<>(), TELL_SUBJ = new HashSet<>();
    /** Verbs that ask something for the owner only with "me" ("me lembrar", "me avisar"); "lembrar que" is a note. */
    private static final Set<String> NEEDS_ME = new HashSet<>(Arrays.asList("lembre", "avise"));
    static {
        String[][] c = {   // infinitive, past subjunctive, present subjunctive (folded), imperative
                {"lembrar", "lembrasse", "lembre", "lembre"}, {"avisar", "avisasse", "avise", "avise"},
                {"esquecer", "esquecesse", "esqueca", "esqueça"}, {"anotar", "anotasse", "anote", "anote"},
                {"guardar", "guardasse", "guarde", "guarde"}, {"salvar", "salvasse", "salve", "salve"},
                {"registrar", "registrasse", "registre", "registre"}, {"memorizar", "memorizasse", "memorize", "memorize"},
                {"", "soubesse", "saiba", "saiba"}, {"cancelar", "cancelasse", "cancele", "cancele"},
                {"apagar", "apagasse", "apague", "apague"}, {"remover", "removesse", "remova", "remova"},
                {"converter", "convertesse", "converta", "converta"}, {"calcular", "calculasse", "calcule", "calcule"},
                {"criar", "criasse", "crie", "crie"}};
        for (String[] p : c) { if (!p[0].isEmpty()) INFINITIVE.put(p[0], p[3]); SUBJUNCTIVE.put(p[1], p[3]); SUBJUNCTIVE.put(p[2], p[3]); }
        TELL_INF.addAll(Arrays.asList("dizer", "falar", "informar", "contar", "responder"));
        TELL_SUBJ.addAll(Arrays.asList("dissesse", "falasse", "informasse", "contasse", "respondesse", "diga", "fale", "informe", "conte", "responda"));
    }

    private static final String VERY = "(?: (?:muito|bem|tao|meio|super|demais))?", OFF = "(?: (?:demais|pra mim|para mim|aqui|agora))*";
    /**
     * A complaint about the phone itself is a request to fix it ("a tela tá muito clara" → "diminui o brilho"). Only whole
     * sentences about the phone's own screen, sound or battery, and only actions that a second sentence undoes; a party
     * that is too loud or a dark film has words left over and stays a remark.
     */
    private static final String[][] STATES = {
        {"(?:a|essa|minha) (?:tela|imagem)(?: do celular)? (?:esta|ta)" + VERY + " (?:clara|brilhante|forte)" + OFF, "diminui o brilho"},
        {"(?:a|essa|minha) (?:tela|imagem)(?: do celular)? (?:esta|ta)" + VERY + " (?:escura|apagada|fraca)" + OFF, "aumenta o brilho"},
        {"nao (?:estou|to|tou) (?:enxergando|vendo)(?: nada| direito)?(?: n?a)? tela(?: direito)?" + OFF, "aumenta o brilho"},
        {"(?:o|esse) (?:som|volume)(?: do celular)? (?:esta|ta)" + VERY + " (?:alto|forte)" + OFF, "abaixa o volume"},
        {"(?:o|esse) (?:som|volume)(?: do celular)? (?:esta|ta)" + VERY + " (?:baixo|fraco)" + OFF, "aumenta o volume"},
        {"mal (?:estou|to|tou) ouvindo(?: (?:o som|voce))?|nao (?:estou|to|tou) (?:ouvindo|escutando) (?:direito|nada|o som|quase nada)" + OFF, "aumenta o volume"},
    };
    private static final Pattern[] STATE = new Pattern[STATES.length];
    static { for (int i = 0; i < STATES.length; i++) STATE[i] = Pattern.compile("(?:" + POLITE + "|(?:nossa|caramba|puts|ai|poxa|olha|gente),? )?(?:" + STATES[i][0] + ")[\\s!.]*"); }

    /** The direct request, or null when the text is not an indirect request this class knows. */
    public static Direct direct(String said) {
        String text = said.trim();
        String f = Text.foldSameLength(text);
        for (int i = 0; i < STATE.length; i++) if (STATE[i].matcher(f).matches()) return new Direct(STATES[i][1]);
        Matcher m;
        int at;
        boolean onlyTell = false, subjunctive = false;
        if ((m = WISH_TO_KNOW.matcher(f)).find()) return question(text, m.end());
        if ((m = WISH_THAT.matcher(f)).find()) { at = m.end(); subjunctive = true; }
        else if ((m = ABILITY.matcher(f)).find()) {
            at = m.end();
            onlyTell = m.group("know") != null;
            // "você sabe quanto é 15% de 300?" asks the embedded question itself.
            if (onlyTell && QUESTION.matcher(f.substring(at)).find()) return question(text, at);
        }
        else if ((m = IMPERSONAL.matcher(f)).find()) at = m.end();
        else return null;

        boolean me = false;
        Matcher cl = CLITIC.matcher(f.substring(at));
        if (cl.find()) { me = true; at += cl.end(); }
        Matcher v = VERB.matcher(f.substring(at));
        if (!v.find()) return null;
        String verb = v.group(1);
        int after = at + v.end();
        if (subjunctive ? TELL_SUBJ.contains(verb) : TELL_INF.contains(verb)) {
            int q = skipSpaces(f, after);
            Matcher c2 = CLITIC.matcher(f.substring(q));
            if (c2.find()) q += c2.end();
            return question(text, q);
        }
        if (onlyTell) return null;
        String imperative = subjunctive ? SUBJUNCTIVE.get(verb) : INFINITIVE.get(verb);
        if (imperative == null) return null;
        String rest = text.substring(after).trim();
        // "você consegue lembrar do meu aniversário?" asks about memory, and "avisar a Ana" is not for the owner.
        if (NEEDS_ME.contains(imperative) && !me && !(imperative.equals("lembre") && Text.foldSameLength(rest).startsWith("que "))) return null;
        String head = (me ? "me " : "") + imperative;
        String body = TRAILING.matcher(rest).replaceFirst("");
        return new Direct(body.isEmpty() ? head : head + " " + body);
    }

    private static int skipSpaces(String s, int i) { while (i < s.length() && s.charAt(i) == ' ') i++; return i; }

    /** The embedded question after "dizer"/"saber": "que horas são", "quanto é 15% de 300", "se vai chover". */
    private static Direct question(String text, int at) {
        String rest = text.substring(skipSpaces(text, at)).trim();
        String f = Text.foldSameLength(rest);
        Matcher q = QUESTION.matcher(f);
        if (!q.find()) return null;
        if (f.startsWith("se ")) rest = rest.substring(3).trim();
        String body = TRAILING.matcher(rest).replaceFirst("");
        if (body.isEmpty()) return null;
        return new Direct(body + "?");
    }
}
