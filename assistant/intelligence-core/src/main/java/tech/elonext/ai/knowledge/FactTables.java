package tech.elonext.ai.knowledge;

import tech.elonext.ai.util.Text;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/**
 * Exact facts kept in tables (IA PRO): countries (capital, continent, currency, language), Brazilian states, chemical
 * elements and common Brazilian acronyms. Only whole questions about an entry that exists are answered; anything else
 * ("capital inicial da empresa", "moeda de troca", "minha capital preferida") returns null and follows the normal path.
 */
public final class FactTables {
    private FactTables() {}

    private static final class Place {
        final String name, art, capital, where, currency, language, note, uf;
        Place(String name, String art, String capital, String where, String currency, String language, String note, String uf) {
            this.name = name; this.art = art; this.capital = capital; this.where = where; this.currency = currency; this.language = language; this.note = note; this.uf = uf;
        }
        String of() { return (art.isEmpty() ? "de" : "d" + art) + " " + name; }
        String subject() { return art.isEmpty() ? name : Text.capitalize(art) + " " + name; }
    }

    private static final class Tables {
        final Map<String, Place> places = new LinkedHashMap<>(), capitals = new LinkedHashMap<>(), ufs = new HashMap<>();
        final Map<String, String[]> elements = new HashMap<>(), symbols = new HashMap<>(), numbers = new HashMap<>(), acronyms = new HashMap<>();
    }
    /** Small and quick to read again, so memory pressure may drop it. */
    private static java.lang.ref.SoftReference<Tables> cache = new java.lang.ref.SoftReference<>(null);

    private static String key(String s) { return String.join(" ", Text.words(s)); }

    private static List<String[]> rows(String name) {
        List<String[]> out = new ArrayList<>();
        try (InputStream in = FactTables.class.getResourceAsStream("/tech/elonext/ai/knowledge/essencial/" + name)) {
            if (in == null) return out;
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String l; (l = r.readLine()) != null; ) if (!l.startsWith("#") && !l.trim().isEmpty()) out.add(l.split("\t", -1));
        } catch (IOException e) { throw new UncheckedIOException(e); }
        return out;
    }

    private static synchronized Tables tables() {
        Tables t = cache.get();
        if (t != null) return t;
        t = new Tables();
        for (String[] c : rows("paises.tsv")) {
            Place p = new Place(c[0], c[2], c[3], c[4], c[5], c[6], c[7], null);
            t.places.put(key(c[0]), p);
            for (String a : c[1].split(";")) if (!a.isEmpty()) t.places.put(key(a), p);
            // "Pretória (governo), Cidade do Cabo (Parlamento) e …": every city named before a comment is known.
            for (String city : c[3].replaceAll("\\([^)]*\\)", "").split(", | e |, com | pela | com o governo em ")) if (Character.isUpperCase(city.trim().isEmpty() ? 'a' : city.trim().charAt(0))) t.capitals.putIfAbsent(key(city), p);
        }
        for (String[] c : rows("estados.tsv")) {
            Place p = new Place(c[0], c[2], c[3], c[4], null, null, "", c[1]);
            t.places.put(key(c[0]), p);
            t.ufs.put(key(c[1]), p);
            if (!c[1].equals("DF")) t.capitals.put(key(c[3]), p);
        }
        for (String[] e : rows("elementos.tsv")) { t.elements.put(key(e[2]), e); t.symbols.put(key(e[1]), e); t.numbers.put(e[0], e); }
        for (String[] s : rows("siglas.tsv")) t.acronyms.put(key(s[0]), s);
        cache = new java.lang.ref.SoftReference<>(t);
        return t;
    }

    /** "no Paraná", "em Portugal", "nos Estados Unidos" for a state (name or code) or a country these tables have; else "em " + name. */
    static String in(String place) {
        Place p = tables().ufs.get(key(place));
        if (p == null) p = tables().places.get(key(place));
        return p == null ? "em " + place : (p.art.isEmpty() ? "em " : "n" + p.art + " ") + p.name;
    }
    /** The code of a Brazilian state said by its name or its code, or null. */
    static String uf(String state) {
        Place p = tables().ufs.get(key(state));
        if (p == null) p = tables().places.get(key(state));
        return p == null ? null : p.uf;
    }

    private static final String ATTR = "(capital|moeda|dinheiro|idiomas?|linguas?|continente|regiao|sigla)";
    private static final String KIND = "(?: (?:oficial|oficiais|atual|nacional|local|principal))?";
    private static final Pattern HEAD = Pattern.compile("^(?:oi|ola|e|it|elonext|jarvis|mas|entao|ai|me|diz|diga|fala|fale|dizer|voce|sabe|quero|queria|gostaria de|saber|por favor|pode|responde|estudando|estou com uma duvida) ");
    private static final Pattern TAIL = Pattern.compile(" (?:por favor|mesmo|hein|ai|hoje|atualmente|obrigado|obrigada|qual e|e qual|qual|voce sabe|sabe|agora|afinal|rapidinho)$");
    private static final Pattern MINE = Pattern.compile(".*\\b(?:meu|minha|meus|minhas|nosso|nossa|nossos|nossas)\\b.*");
    private static final Pattern PREP = Pattern.compile("^(?:(?:do|da|de|dos|das|no|na|nos|nas|em|o|a|os|as|pais|estado) )+");

    private static final Pattern OF = Pattern.compile("^(?:(?:qual|quais|que|como)(?: e| sao| seria)? (?:mesmo )?)?(?:(?:o|a|os|as) )?(?:nome (?:da|do) )?" + ATTR + KIND + "(?: e (?:o |a )?" + ATTR + KIND + ")?(?: (?:usad|falad|utilizad)[oa]s?)? ((?:do|da|de|dos|das|no|na|nos|nas|em) .+)$");
    private static final Pattern USED = Pattern.compile("^(?:em |com )?(?:que|qual|quais)(?: e)?(?: a| o)? (moeda|dinheiro|idiomas?|linguas?)" + KIND + "(?: que)?(?: se| eles| o povo| a gente)?(?: e| sao)? (?:usa|usam|usad[oa]|fala|falam|falad[oa]|circula|utiliza|utilizam|utilizad[oa])(?: se)? ((?:no|na|nos|nas|em) .+)$");
    private static final Pattern USES = Pattern.compile("^(?:que|qual) (moeda|dinheiro|idioma|lingua)" + KIND + " (.+?) (?:usa|usam|fala|falam|tem|utiliza)$|^(.+?) (?:usa|usam|fala|falam|tem) (?:que|qual) (moeda|dinheiro|idioma|lingua)$");
    private static final Pattern IN = Pattern.compile("^(?:(?:em|de|a) )?(?:que|qual)(?: e o| e a)? (continente|regiao|parte do mundo|parte do brasil)(?: do brasil| do mundo)? (?:e|fica|ficam|esta|pertence|faz parte|se localiza)(?: localizad[oa]| situad[oa])? (.+)$|^(.+?) (?:fica|ficam|e|esta|pertence|faz parte)(?: localizad[oa])? (?:(?:em|de|a|ao|do) )?(?:que|qual) (continente|regiao)$|^onde (?:fica|ficam|e) (.+)$");
    private static final Pattern EITHER = Pattern.compile("^(.+?) (?:fica|ficam|e|pertence) (?:na|da|a) (europa|asia|africa|oceania|america)(?: do sul| do norte| central)?(?: ou .+)?$");
    private static final Pattern CAPITAL_OF_WHAT = Pattern.compile("^(.+?) e (?:a )?capital (?:de|do|da)(?: que| qual| onde)(?: pais| estado| lugar| nacao)?$|^(?:de )?(?:que|qual)(?: e o)? (?:pais|estado) (.+?) e (?:a )?capital$|^(?:que|qual)(?: e o)? (?:pais|estado) (?:tem|com|que tem|cuja)(?: a| como| por)* capital(?: e| em)? (.+)$");
    private static final Pattern IS_CAPITAL = Pattern.compile("^(.+?) e (?:a )?capital ((?:do|da|de|dos|das) .+)$");
    private static final Pattern UF = Pattern.compile("^(?:que|qual)(?: e)?(?: o)? estado(?: e| tem| com| da| de)*(?: a)?(?: sigla)? ([a-z]{2})$|^([a-z]{2}) e (?:a )?(?:sigla de )?(?:que|qual)(?: estado)?$");
    private static final Pattern SYMBOL = Pattern.compile("^(?:(?:qual|que)(?: e)? )?(?:o )?(simbolo(?: quimico)?|numero atomico) (?:do|da|de) (?:elemento )?(?:quimico )?(.+)$");
    private static final Pattern ELEMENT = Pattern.compile("^(?:(?:que|qual)(?: e)?(?: o)? )?elemento(?: quimico)?(?: que)?(?: tem| e| com| de| do| representado por)*(?: o| a)?( simbolo| numero atomico| sigla)? ([a-z]{1,2}|\\d{1,3})$|^([a-z]{1,2}) e (?:o )?simbolo de (?:que|qual)(?: elemento)?(?: quimico)?$");
    private static final Pattern ACRONYM = Pattern.compile("^(?:(?:o )?que )?(?:significa|significam|quer dizer|e|o significado d[aeo]|qual o significado d[aeo]|qual e o significado d[aeo])? ?(?:(?:a|da|de) )?sigla (?:d[aeo] )?([a-z]+(?: m)?)(?: (?:significa|quer dizer|e|vem de|de|a|o|que|na|pratica|taxa|serve|para)){0,7}$");
    private static final Pattern MEANS = Pattern.compile("^(?:o )?que (?:significa|quer dizer) (?:(?:o|a|os|as) )?([a-z]+(?: m)?)(?: na pratica)?$|^(?:qual (?:e )?)?(?:o )?significado (?:de|do|da) ([a-z]+(?: m)?)$|^(?:(?:o|a) )?([a-z]+(?: m)?) (?:significa|quer dizer|e (?:a )?sigla de)(?: o)? que$");
    private static final Pattern WHAT_IS = Pattern.compile("^(?:o )?que (?:e|sao)(?: mesmo)? (?:(?:o|a|os|as|um|uma) )?([a-z]+(?: m)?)$|^(?:(?:o|a) )?([a-z]+(?: m)?) (?:o que e|e o que)$|^para que serve(?:m)? (?:(?:o|a|os|as|um|uma) )?([a-z]+(?: m)?)$");

    private static String clean(String question) {
        String q = key(question);
        for (String before = ""; !before.equals(q); ) { before = q; q = HEAD.matcher(q).replaceFirst(""); q = TAIL.matcher(q).replaceFirst("").trim(); }
        return q;
    }

    /** The fact a normalized question asks for, or null when it is not entirely about an entry of the tables. */
    public static String answer(String question) {
        String q = clean(question);
        if (q.length() < 4 || q.length() > 120 || MINE.matcher(q).matches()) return null;
        Tables t = tables();
        Matcher m = OF.matcher(q);
        if (m.matches()) {
            Place p = place(t, m.group(3));
            String first = p == null ? null : attribute(p, m.group(1));
            if (first == null || m.group(2) == null) return first;
            String second = attribute(p, m.group(2));
            return second == null ? null : first + " " + second;
        }
        if ((m = USED.matcher(q)).matches()) { Place p = place(t, m.group(2)); return p == null ? null : attribute(p, m.group(1)); }
        if ((m = USES.matcher(q)).matches()) { Place p = place(t, m.group(2) != null ? m.group(2) : m.group(3)); return p == null ? null : attribute(p, m.group(1) != null ? m.group(1) : m.group(4)); }
        if ((m = CAPITAL_OF_WHAT.matcher(q)).matches()) {
            String city = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
            Place p = t.capitals.get(PREP.matcher(city + " ").replaceFirst("").trim());
            if (p == null) p = t.capitals.get(city);
            return p == null ? null : attribute(p, "capital");
        }
        if ((m = IS_CAPITAL.matcher(q)).matches() && !m.group(1).matches("(?:.* )?(?:qual|que|quem|onde|como|quando|o que|por que).*")) {
            Place p = place(t, m.group(2));
            if (p == null) return null;
            Place of = t.capitals.get(m.group(1));
            return (p == of ? "Sim. " : "Não. ") + attribute(p, "capital");
        }
        if ((m = IN.matcher(q)).matches()) {
            Place p = place(t, m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : m.group(5));
            if (p == null || m.group(1) != null && m.group(1).startsWith("regiao") && p.uf == null) return null;
            return attribute(p, "continente");
        }
        if ((m = EITHER.matcher(q)).matches()) { Place p = place(t, m.group(1)); return p == null || p.uf != null ? null : attribute(p, "continente"); }
        if ((m = SYMBOL.matcher(q)).matches()) {
            String[] e = t.elements.get(m.group(2));
            return e == null ? null : m.group(1).startsWith("numero") ? "O número atômico do elemento " + e[2].toLowerCase(Locale.ROOT) + " é " + e[0] + "; o símbolo é " + e[1] + "." : "O símbolo do elemento " + e[2].toLowerCase(Locale.ROOT) + " é " + e[1] + ", e o número atômico é " + e[0] + ".";
        }
        if ((m = UF.matcher(q)).matches()) {
            Place p = t.ufs.get(m.group(1) != null ? m.group(1) : m.group(2));
            if (p != null) return p.uf + " é a sigla " + p.of() + ", na região " + p.where + ".";
        }
        if ((m = ELEMENT.matcher(q)).matches()) {
            String k = m.group(2) != null ? m.group(2) : m.group(3);
            String[] e = k.matches("\\d+") ? t.numbers.get(k) : t.symbols.get(k);
            return e == null ? null : "É o elemento " + e[2].toLowerCase(Locale.ROOT) + ": símbolo " + e[1] + ", número atômico " + e[0] + ".";
        }
        if ((m = ACRONYM.matcher(q)).matches()) {
            Place p = t.ufs.get(m.group(1));
            String s = acronym(t, m.group(1));
            return s != null ? s : p == null ? null : p.uf + " é a sigla " + p.of() + ", na região " + p.where + ".";
        }
        if ((m = MEANS.matcher(q)).matches()) return acronym(t, first(m));
        return null;
    }

    /** "o que é CDB?": the acronym spelt out with a line about it, for when no topic explains it better. */
    public static String explain(String question) {
        String q = clean(question);
        Matcher m = WHAT_IS.matcher(q);
        return m.matches() ? acronym(tables(), first(m)) : null;
    }

    private static String first(Matcher m) { for (int i = 1; i <= m.groupCount(); i++) if (m.group(i) != null) return m.group(i); return null; }

    private static String acronym(Tables t, String word) {
        String[] s = t.acronyms.get(word);
        return s == null ? null : s[0] + " significa " + s[1] + ". " + s[2];
    }

    private static Place place(Tables t, String said) {
        String k = said, bare = PREP.matcher(said).replaceFirst("");
        Place p = t.places.get(bare);
        if (p == null) p = t.places.get(k);
        if (p != null || bare.length() < 7) return p;
        for (Map.Entry<String, Place> e : t.places.entrySet()) if (e.getKey().length() >= 7 && Text.distance(bare, e.getKey(), 1) <= 1) {   // "austrlia"
            if (p != null && p != e.getValue()) return null;
            p = e.getValue();
        }
        return p;
    }

    /** True when the folded word is a country, a state or a continent: a question that names one asks about that place. */
    public static boolean isPlace(String word) { return CONTINENTS.contains(word) || tables().places.containsKey(word); }
    private static final Set<String> CONTINENTS = new HashSet<>(Arrays.asList("europa", "asia", "africa", "oceania", "america", "antartida", "caribe"));

    private static final Pattern FEMININE = Pattern.compile("^(?:libra|rupia|coroa|lira|hryvnia|naira|lempira|pula|dobra|rufia)\\b.*");

    private static String attribute(Place p, String asked) {
        String note = p.note.isEmpty() ? "" : " " + p.note;
        if (asked.equals("capital")) return (p.capital.startsWith("nenhuma") ? p.subject() + " não tem capital oficial" + p.capital.substring("nenhuma oficial".length()) : "A capital " + p.of() + " é " + p.capital) + "." + note;
        if (asked.equals("sigla")) return p.uf == null ? null : "A sigla " + p.of() + " é " + p.uf + ".";
        if (asked.equals("regiao") && p.uf == null) return null;
        if (asked.equals("continente") || asked.equals("regiao")) {
            if (p.uf != null) return p.subject() + " fica na região " + p.where + " do Brasil. A capital é " + p.capital + ".";
            return p.subject() + (p.art.endsWith("s") ? " ficam" : " fica") + " na " + p.where.replace("Europa e Ásia", "Europa e na Ásia").replace("Ásia e Europa", "Ásia e na Europa").replace(" (Caribe)", ", no Caribe") + "." + (p.capital.startsWith("nenhuma") || p.capital.indexOf(',') >= 0 ? "" : " A capital é " + p.capital + ".") + note;
        }
        if (p.currency == null) return null;   // a state has no currency or language of its own
        if (asked.equals("moeda") || asked.equals("dinheiro")) return "A moeda " + p.of() + " é " + (FEMININE.matcher(p.currency).matches() ? "a " : "o ") + p.currency + ".";
        String l = p.language;
        if (l.startsWith("nenhuma")) return p.subject() + " não tem idioma oficial definido por lei; " + l.substring(l.indexOf(';') + 2) + ".";
        String bare = l.replaceAll(" \\(.*|, (?:com|além) .*", "");
        boolean many = bare.indexOf(',') >= 0 || bare.contains(" e ") || bare.contains("línguas");
        return (many ? "Os idiomas oficiais " + p.of() + " são " : "O idioma oficial " + p.of() + " é o ") + l.replace(" (de fato)", ", usado de fato, sem uma lei que o declare oficial") + ".";
    }
}
