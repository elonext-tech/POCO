package tech.elonext.ai.memory;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/**
 * Who is who in a conversation (homologação 2026-12-21): the owner (USER_PROFILE) and the assistant (ASSISTANT_PROFILE)
 * are two separate entities, and a question is resolved to one of them by its grammatical perspective before any
 * classifier or model sees it. "me chamo", "meu nome", "quem sou eu" are about the owner; "te chamo", "seu nome",
 * "quem é você" are about the assistant. Answers come from local memory and settings only, so these questions never
 * load the LLM. Memories are stored as the owner said them (first person: "Meu nome é …"); {@link #toSecondPerson}
 * turns them around when the assistant speaks ("Seu nome é …").
 */
public final class Identity {
    private Identity() {}

    public enum Target { USER, ASSISTANT }
    public enum Aspect { NAME, WHO, ABOUT }

    public static final class Query {
        public final Target target; public final Aspect aspect;
        Query(Target t, Aspect a) { target = t; aspect = a; }
        @Override public String toString() { return target + "_" + aspect; }
    }

    /** The owner as the assistant knows them: built from memories whose entity is the user, nothing invented. */
    public static final class UserProfile {
        public final String name;
        public final List<Memory> facts;
        public UserProfile(String name, List<Memory> facts) { this.name = name; this.facts = Collections.unmodifiableList(facts); }

        public static UserProfile from(MemoryStore store, int maxFacts) {
            Memory n = store.lookup("usuário", "nome");
            List<Memory> facts = new ArrayList<>();
            for (Memory m : store.list(null, maxFacts + 1)) if (n == null || m.id != n.id) facts.add(m);
            while (facts.size() > maxFacts) facts.remove(facts.size() - 1);
            return new UserProfile(n == null ? null : n.value, facts);
        }
    }

    /** The assistant's own identity, from its settings (Personality), never from the owner's memories. */
    public static final class AssistantProfile {
        public final String name, description;
        public AssistantProfile(String name, String description) { this.name = name; this.description = description; }
    }

    // ---- resolution ----

    /** Common abbreviations and typos of the words that decide the target, on folded text. */
    static final Map<String, String> REPAIR = new HashMap<>();
    static {
        String[][] p = {
            {"vc", "voce"}, {"vcs", "voce"}, {"c", "voce"}, {"ce", "voce"}, {"voc", "voce"}, {"vose", "voce"}, {"vose", "voce"}, {"vce", "voce"}, {"cc", "voce"},
            {"tu", "voce"}, {"teu", "seu"}, {"tua", "sua"}, {"ti", "voce"},
            {"mue", "meu"}, {"meo", "meu"}, {"mweu", "meu"}, {"mey", "meu"}, {"minah", "minha"}, {"mnha", "minha"}, {"mihna", "minha"},
            {"nm", "nome"}, {"nme", "nome"}, {"nomi", "nome"}, {"nomw", "nome"}, {"nomr", "nome"}, {"nomee", "nome"}, {"mone", "nome"}, {"onme", "nome"},
            {"qm", "quem"}, {"qem", "quem"}, {"quen", "quem"}, {"kem", "quem"}, {"qeum", "quem"}, {"queim", "quem"},
            {"qual", "qual"}, {"qal", "qual"}, {"qaul", "qual"}, {"kual", "qual"}, {"ql", "qual"},
            {"xamo", "chamo"}, {"chamu", "chamo"}, {"chmo", "chamo"}, {"cahmo", "chamo"}, {"xama", "chama"}, {"chma", "chama"}, {"cahma", "chama"},
            {"sb", "sabe"}, {"sbe", "sabe"}, {"sab", "sabe"}, {"saeb", "sabe"}, {"sobr", "sobre"}, {"sbre", "sobre"}, {"soubre", "sobre"},
            {"eh", "e"}, {"he", "e"}, {"sou", "sou"}, {"so", "sou"}, {"cmo", "como"}, {"cm", "como"}, {"komo", "como"}, {"coomo", "como"},
            {"oq", "o que"}, {"oque", "o que"}, {"oqe", "o que"}, {"q", "que"}, {"ki", "que"}, {"mi", "me"}, {"mim", "mim"},
            {"lembr", "lembra"}, {"lenbra", "lembra"}, {"conhesse", "conhece"}, {"conhee", "conhece"}, {"mee", "me"},
        };
        for (String[] e : p) REPAIR.put(e[0], e[1]);
    }

    public static String repair(String normalized) {
        StringBuilder b = new StringBuilder();
        for (String w : Text.fold(normalized == null ? "" : normalized).replaceAll("[^a-z0-9 ]", " ").trim().split("\\s+")) {
            if (w.isEmpty()) continue;
            String r = REPAIR.get(w);
            if (b.length() > 0) b.append(' ');
            b.append(r == null ? w : r);
        }
        return b.toString();
    }

    private static final Pattern ASK = Pattern.compile("^(?:(?:e |mas |ei |elonext |oi |entao |ok |agora |afinal |por favor |ainda )*)(?:qual|quais|como|quem|voce|sabe|lembra|lembrar|diz|diga|dize|fala|fale|me diz|me diga|me fala|me fale|me conta|me conte|conta|conte|o que|que|ja|tem|conhece|reconhece|cade|repete|repita|confirma|confirme|meus dados|meu perfil|me descrev[ae]|se apresent[ae]|tu)\\b.*");
    private static final Pattern STATEMENT = Pattern.compile("^(?:o )?(?:meu nome (?:e|eh) |eu me chamo |me chamo |eu sou |pode me chamar de |me chame de )[a-z].*");

    private static final Pattern USER_NAME = Pattern.compile(".*\\b(?:meu (?:primeiro |ultimo )?nome(?: completo)?|me cham(?:o|a|am|ar|ou)|eu cham(?:o|a)|como (?:eu )?sou chamad[oa]|nome do (?:usuario|dono|proprietario|seu dono)|como e que eu me chamo)\\b.*");
    private static final Pattern NAME_OF_OTHER = Pattern.compile(".*\\bnome d(?:o|a|os|as) (?:meu|minha|meus|minhas)\\b.*");
    private static final Pattern ASSISTANT_NAME = Pattern.compile(".*\\b(?:seu nome|nome seu|te cham(?:o|a|am|ar)|voce se chama|voce chama|se chama voce|como (?:e que )?(?:voce )?se chama|nome (?:da|do) (?:ia|assistente|elonext|robo))\\b.*");
    private static final Pattern USER_WHO = Pattern.compile(".*\\b(?:quem (?:e que )?(?:eu )?sou(?: eu)?|quem eu sou|me conhece|me reconhece|sabe quem (?:e )?(?:eu )?sou|quem (?:e )?(?:o |a )?(?:seu |sua )?(?:dono|dona|usuario|usuaria|proprietario|proprietaria)(?! (?:d[aeo]s?|dess[ae]) (?!(?:celular|telefone|aparelho|elonext|voce|aplicativo|app)\\b))|quem (?:esta )?falando (?:com voce|contigo))\\b.*");
    private static final Pattern USER_ABOUT = Pattern.compile(".*\\b(?:(?:sabe|lembra|guardou|conhece|tem|sabes|anotou)(?: de)? (?:algo |alguma coisa |tudo |o que )?(?:de|sobre|a respeito de|acerca de|da minha vida|a meu respeito) ?mim|sobre mim|a meu respeito|de mim voce|meu perfil|meus dados|minhas informacoes|me (?:descreva|descreve)|o que voce sabe de mim)\\b.*");
    private static final Pattern ASSISTANT_WHO = Pattern.compile(".*\\b(?:quem (?:e|es) (?:voce)|quem e (?:o |a )?elonext|o que (?:e|es) voce|o que voce e|voce e (?:uma |um )?(?:ia|robo|pessoa|humano|humana|maquina|inteligencia artificial|assistente)|(?:fala|fale|conta|conte) (?:de|sobre|um pouco sobre) voce|se apresenta|se apresente|quem (?:te|lhe) (?:criou|fez|desenvolveu))\\b.*");

    /** The identity question in this utterance, or null when it is not one (statements and other people's names included). */
    public static Query resolve(String normalized, boolean questionMark) {
        String t = repair(normalized);
        if (t.isEmpty() || t.split(" ").length > 14 || STATEMENT.matcher(t).matches()) return null;
        if (!questionMark && !ASK.matcher(t).matches()) return null;
        // Possessed third parties ("o nome da minha mãe") are memory recall about someone else, not the owner's name.
        boolean other = NAME_OF_OTHER.matcher(t).matches();
        boolean aboutYou = (" " + t + " ").matches(".* (?:te|seu|sua) cham.*|.* seu nome .*");
        if (!other && !aboutYou && USER_NAME.matcher(t).matches()) return new Query(Target.USER, Aspect.NAME);
        if (ASSISTANT_NAME.matcher(t).matches() && !t.matches(".*\\bme cham.*")
                && !t.matches(".*\\bse chama (?!voce\\b|como\\b)[a-z].*") && !t.matches(".*\\b(?:meu|minha|meus|minhas)\\b.*")) return new Query(Target.ASSISTANT, Aspect.NAME);
        if (USER_WHO.matcher(t).matches()) return new Query(Target.USER, Aspect.WHO);
        if (USER_ABOUT.matcher(t).matches()) return new Query(Target.USER, Aspect.ABOUT);
        if (ASSISTANT_WHO.matcher(t).matches()) return new Query(Target.ASSISTANT, Aspect.WHO);
        return null;
    }

    // ---- perspective ----

    private static final Map<String, String> PRONOUN = new HashMap<>();
    private static final Map<String, String> VERB = new HashMap<>();
    static {
        String[][] p = {{"meu", "seu"}, {"minha", "sua"}, {"meus", "seus"}, {"minhas", "suas"}, {"mim", "você"}, {"comigo", "com você"}, {"me", "te"}};
        for (String[] e : p) PRONOUN.put(e[0], e[1]);
        String[][] v = {
            {"sou", "é"}, {"estou", "está"}, {"tenho", "tem"}, {"moro", "mora"}, {"trabalho", "trabalha"}, {"estudo", "estuda"}, {"nasci", "nasceu"},
            {"gosto", "gosta"}, {"adoro", "adora"}, {"amo", "ama"}, {"curto", "curte"}, {"prefiro", "prefere"}, {"detesto", "detesta"}, {"odeio", "odeia"},
            {"chamo", "chama"}, {"faço", "faz"}, {"vou", "vai"}, {"posso", "pode"}, {"quero", "quer"}, {"sei", "sabe"}, {"fui", "foi"}, {"tive", "teve"},
            {"fiz", "fez"}, {"durmo", "dorme"}, {"acordo", "acorda"}, {"uso", "usa"}, {"bebo", "bebe"}, {"jogo", "joga"}, {"torço", "torce"},
            {"preciso", "precisa"}, {"falo", "fala"}, {"tomo", "toma"}, {"vivo", "vive"}, {"sinto", "sente"}, {"fiquei", "ficou"}, {"comprei", "comprou"},
            {"estava", "estava"}, {"era", "era"}, {"morei", "morou"}, {"trabalhei", "trabalhou"}, {"estudei", "estudou"}, {"casei", "casou"},
        };
        for (String[] e : v) VERB.put(e[0], e[1]);
    }

    private static final Pattern WORD = Pattern.compile("\\p{L}+");

    /**
     * Turns the owner's first-person memory into the assistant's second person: "Meu nome é Ana." → "Seu nome é Ana.",
     * "Eu moro em Salvador." → "Você mora em Salvador.", "Gosto de pizza." → "Você gosta de pizza.". A verb changes only
     * after "eu", after "não" or at the start of a sentence, so nouns such as "o trabalho" stay as they are.
     */
    public static String toSecondPerson(String text) {
        if (text == null || text.isEmpty()) return text;
        StringBuilder out = new StringBuilder();
        Matcher m = WORD.matcher(text);
        int last = 0;
        boolean sentenceStart = true;
        String prev = null;        // previous word, lower case, within the sentence
        boolean subjectSaid = false;
        while (m.find()) {
            String gap = text.substring(last, m.start());
            if (gap.matches(".*[.!?;\\n].*")) { sentenceStart = true; prev = null; subjectSaid = false; }
            out.append(gap);
            String w = m.group(), lw = w.toLowerCase(Locale.ROOT);
            boolean cap = Character.isUpperCase(w.charAt(0));
            String rep = null;
            if (lw.equals("eu")) { rep = "você"; subjectSaid = true; }
            else if (PRONOUN.containsKey(lw)) rep = PRONOUN.get(lw);
            else if (VERB.containsKey(lw) && (sentenceStart || "eu".equals(prev) || ("não".equals(prev) || "nao".equals(prev)) && (subjectSaid || startNegation(out)))) {
                rep = VERB.get(lw);
                if (sentenceStart && !"eu".equals(prev)) rep = "você " + rep;
            } else if ((lw.equals("não") || lw.equals("nao")) && sentenceStart) {
                rep = "você " + lw;
                subjectSaid = true;
            }
            if (rep == null) out.append(w);
            else out.append(cap ? Character.toUpperCase(rep.charAt(0)) + rep.substring(1) : rep);
            sentenceStart = false;
            prev = lw;
            last = m.end();
        }
        out.append(text.substring(last));
        return out.toString();
    }

    private static boolean startNegation(StringBuilder out) {
        String s = out.toString();
        int i = Math.max(s.lastIndexOf('.'), Math.max(s.lastIndexOf('!'), s.lastIndexOf('?')));
        return s.substring(i + 1).trim().toLowerCase(Locale.ROOT).matches("você n(ã|a)o");
    }
}
