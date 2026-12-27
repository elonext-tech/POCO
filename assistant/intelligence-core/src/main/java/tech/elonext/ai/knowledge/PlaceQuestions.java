package tech.elonext.ai.knowledge;

import tech.elonext.ai.knowledge.Places.Found;
import tech.elonext.ai.knowledge.Places.Place;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "qual a distância entre Campinas e Santos?", "que cidades ficam perto de Bauru?", "em que estado fica Sobral?", "Santos fica ao sul de Campinas?". */
public final class PlaceQuestions {
    private PlaceQuestions() {}

    /** {@code ask}: two places have that name; {@code question} with the state put after {@code place} is the complete question. */
    public static final class Answer {
        public final String text, question, place;
        Answer(String text, String question, String place) { this.text = text; this.question = question; this.place = place; }
        public boolean ask() { return question != null; }
    }

    private static final class Ambiguous extends Exception {
        private static final long serialVersionUID = 1L;
        final String said; final transient List<Place> choices;
        Ambiguous(String said, List<Place> c) { super(said, null, false, false); this.said = said; choices = c; }
    }

    /** "o Rio", "o Recife": the few cities said with an article. With any other name it is a common noun: "a praia", "a loja". */
    private static final Set<String> ARTICLE = new HashSet<>(Arrays.asList("rio", "rio de janeiro", "recife", "cairo", "haia", "guaruja", "havana", "meca", "crato", "porto"));

    private static final String LEAD = "^(?:(?:e|it|elonext|mas|entao|me (?:diz|diga|fala|fale|responde)|voce sabe|sabe|sabe me dizer|quero saber|queria saber|por favor|sera que) )+";
    private static final String TAIL = "(?: (?:por favor|em linha reta|mais ou menos|aproximadamente|em km|em quilometros|agora|mesmo))+$";
    private static final Pattern DISTANCE = Pattern.compile("^(?:(?:qual|quanto)(?: e| seria| da)? )?(?:a )?distancia(?: (?:em linha reta|em km|em quilometros|aproximada|total|aerea|de carro|de onibus))*(?: que (?:tem|existe))? ((?:(?:entre|de|da|do) |daqui ).+)$");
    private static final Pattern KMS = Pattern.compile("^(?:sao |tem |da )?quant[oa]s (?:km|kms|quilometros|kilometros)(?: (?:em linha reta|de distancia))?(?: (?:tem|sao|da|ha|existem|ficam?|separam))?(?: (?:em linha reta|de distancia))? ((?:(?:entre|de|da|do) |daqui ).+)$|^quantos (?:km|quilometros) separam (.+)$");
    private static final Pattern FAR = Pattern.compile("^(?:a (?:que|qual) distancia|quao longe|a quantos (?:km|quilometros)) (?:fica|esta|e) (.+)$|^(?:a (?:que|qual) distancia|a quantos (?:km|quilometros)) (.+ (?:fica|esta) d[aeo] .+)$|^(.+ (?:fica|esta) (?:a (?:que|qual) distancia|a quantos (?:km|quilometros)|(?:muito )?(?:longe|perto)) d[aeo] .+)$");
    private static final Pattern NEAR = Pattern.compile("^(?:quais|que|qual|tem|lista|liste|mostra)(?: sao)?(?: as| alguma| a)? (?:cidades?|municipios?) (?:que )?(?:(?:ficam?|estao|esta|sao|e) )?(?:mais |bem )?(?:perto|proxim[ao]s?|vizinh[ao]s?|pertinho|ao redor|em volta) (?:de|da|do|a|ao) (.+)$");
    private static final Pattern STATE = Pattern.compile("^(?:em|de|a) (?:que|qual) (?:estado|pais|uf)(?: do brasil)? (?:fica|e|esta|pertence|se localiza) (.+)$|^(.+?) (?:fica|e|esta|pertence) (?:em|de|a|ao) (?:que|qual) (?:estado|pais|uf)$|^(?:qual|que)(?: e)?(?: o)? (?:estado|uf)(?: d[aeo]| em que fica| onde fica) (?:cidade de |municipio de )?(.+)$|^onde (?:fica|e) (?:a cidade de |o municipio de )?(.+)$|^(?:a cidade de )?(.+?) fica onde$");
    private static final String WAY = "(norte|sul|leste|oeste|nordeste|noroeste|sudeste|sudoeste)";
    private static final Pattern SIDE = Pattern.compile("^(.+?) (?:fica|esta|e)(?: mais)? (?:ao|a|no|pro|para o|pra) " + WAY + "(?: ou (?:ao |a |no )?" + WAY + ")? (?:de|do que|da|do|que|em relacao a) (.+)$");
    private static final Pattern WHICH_WAY = Pattern.compile("^(?:para|pra|em|de)? ?(?:que|qual) (?:lado|direcao|rumo)(?: que)? (?:fica|e|esta) (.+)$|^qual (?:e )?a direcao de (.+)$");
    private static final Pattern MORE = Pattern.compile("^(?:qual|quem|o que) (?:cidade )?(?:fica|e|esta) mais (?:ao|a|no|pro) (norte|sul|leste|oeste) (.+)$");
    /** Said as a trip by road: the answer keeps the straight line and points to the map. */
    private static final Pattern ROAD = Pattern.compile("(?: indo)?(?: (?:de (?:carro|onibus|moto|bicicleta|bike|trem)|pela (?:estrada|rodovia)|por terra|a pe))+$");

    /** The answer, a question back, or null when this is not about places these tables have. */
    public static Answer answer(String original) {
        String t = Places.key(original == null ? "" : original);
        if (t.length() < 8 || t.length() > 160) return null;
        t = t.replaceFirst(LEAD, "").replaceFirst(TAIL, "");
        String road = ROAD.matcher(t).replaceFirst("");
        boolean byRoad = !road.equals(t) || t.contains(" de carro ") || t.contains(" de onibus ");
        try { return of(road.replaceFirst(TAIL, ""), byRoad, original.indexOf('?') >= 0); }
        catch (Ambiguous a) { return new Answer(which(a), t, a.said); }
    }

    /** The question again, now with the state the owner said. */
    public static Answer answer(Answer before, String region) {
        String r = Places.key(region).replaceFirst("^(?:(?:e|a|o|de|da|do|dos|em|na|no|nos) )+", "");
        return answer(Pattern.compile("(?<![a-z0-9])" + Pattern.quote(before.place) + "(?![a-z0-9])").matcher(before.question).replaceFirst(Matcher.quoteReplacement(before.place + " " + r)));
    }

    /** "entre X e Y", "de X a Y", "da praia ao centro" → what follows, with the article a contraction hides. */
    private static String first(String s) { return s.replaceFirst("^entre (?:as cidades (?:de|do|da) )?|^de ", "").replaceFirst("^da ", "a ").replaceFirst("^do ", "o "); }

    /** A place said here, or nothing when the article shows it is a thing. */
    private static Found find(String said) {
        String k = Places.key(said).replaceFirst("^(?:(?:a|o|na|no|da|do|de|em) )?(?:cidade|municipio) (?:de|do|da) ", "");
        Matcher m = Pattern.compile("^(?:a|o|as|os|na|no|da|do|um|uma|meu|minha) (.+)$").matcher(k);
        return m.matches() && !ARTICLE.contains(m.group(1)) ? new Found(null, Collections.<Place>emptyList()) : Places.find(k);
    }

    private static Answer say(String text) { return new Answer(text, null, null); }

    private static Answer of(String t, boolean byRoad, boolean question) throws Ambiguous {
        Matcher m;
        if ((m = DISTANCE.matcher(t)).matches()) return distance(first(m.group(1)), true, byRoad);
        if ((m = KMS.matcher(t)).matches()) return distance(first(m.group(1) != null ? m.group(1) : m.group(2)), true, byRoad);
        if ((m = FAR.matcher(t)).matches() && (question || m.group(3) == null)) {
            String body = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2).replaceFirst(" (?:fica|esta) (d[aeo]) ", " $1 ") : m.group(3).replaceFirst(" (?:fica|esta) (?:a (?:que|qual) distancia|a quantos (?:km|quilometros)|(?:muito )?(?:longe|perto)) (d[aeo]) ", " $1 ");
            return distance(body, false, byRoad);
        }
        if ((m = NEAR.matcher(t)).matches()) return near(m.group(1));
        if ((m = MORE.matcher(t)).matches()) return more(m.group(1), m.group(2));
        if ((m = SIDE.matcher(t)).matches() && (question || m.group(3) != null)) return side(m.group(1), m.group(2), m.group(3), m.group(4));
        if ((m = WHICH_WAY.matcher(t)).matches()) return direction(m.group(1) != null ? m.group(1) : m.group(2));
        if ((m = STATE.matcher(t)).matches()) { for (int i = 1; i <= m.groupCount(); i++) if (m.group(i) != null) return state(m.group(i)); }
        return null;
    }

    private static String which(Ambiguous a) {
        List<String> at = new ArrayList<>();
        boolean abroad = true;
        for (Place p : a.choices) { at.add(p.brazil() ? p.uf : "a que fica " + p.where()); abroad &= !p.brazil(); }
        String name = a.choices.get(0).name;
        return "Existe mais de uma cidade chamada " + name + ": " + Places.join(at, " e ") + ". " + (abroad ? "De qual país?" : "Qual você quer?");
    }

    private static Place one(String said) throws Ambiguous {
        Found f = find(said);
        if (f.place == null && !f.choices.isEmpty()) throw new Ambiguous(Places.key(said).replaceFirst("^(?:(?:a|o|de|da|do|em|na|no) )*(?:(?:cidade|municipio) (?:de|do|da) )?", ""), f.choices);
        return f.place;
    }

    /** "X e Y", "X a Y", "X até Y", "X e a cidade de Y": the cut where both sides are places; {first, second} or null. */
    private static String[] pair(String s, String[] unknown) {
        Matcher c = Pattern.compile(" (?:e|ate|a|ao|para|pra|pro|de|da|do|ou|saindo de|a partir de|em relacao a|vista de) ").matcher(s);
        String[] half = null;
        for (int from = 0; c.find(from); from = c.start() + 1) {
            String a = s.substring(0, c.start()), b = (c.group().matches(" (?:ao|pro|da|do) ") ? "o " : "") + s.substring(c.end());
            boolean x = find(a).any(), y = find(b).any();
            if (x && y) return new String[] {a, b};
            if (half == null && x != y && !c.group().trim().matches("d[aeo]")) half = new String[] {(x ? b : a).replaceFirst("^(?:o|a) ", "")};
        }
        if (half != null && unknown != null) unknown[0] = half[0];
        return null;
    }

    private static final Pattern HERE = Pattern.compile("^(?:daqui|aqui|onde (?:eu )?(?:estou|to|moro)|minha casa|casa|mim) (?:e|ate|a|ao|para|pra|pro) (.+)$|^(.+?) (?:e|ate|a|ao|para|pra|de|da) (?:daqui|aqui|onde (?:eu )?(?:estou|to|moro)|minha casa|mim)$");

    private static Answer distance(String body, boolean asked, boolean byRoad) throws Ambiguous {
        Matcher h = HERE.matcher(body);
        if (h.matches()) return find(h.group(1) != null ? h.group(1) : h.group(2)).any()
            ? say("Não sei em que cidade você está, porque não uso a sua localização. Diga as duas cidades, por exemplo \"distância entre Campinas e Santos\".") : null;
        String[] unknown = new String[1], two = pair(body, unknown);
        if (two == null) return asked && unknown[0] != null && unknown[0].split(" ").length <= 4 && !unknown[0].isEmpty() && !unknown[0].matches(".*\\b(?:terra|lua|sol|marte|planeta)\\b.*")
            ? say("Não encontrei \"" + unknown[0] + "\" entre as cidades que conheço: os municípios do Brasil e as cidades grandes do mundo.") : null;
        Place a = one(two[0]), b = one(two[1]);
        double km = Places.km(a, b);
        if (km < 0.05) return say("É a mesma cidade: " + a.label() + ".");
        return say("Entre " + a.label() + " e " + b.label() + " são cerca de " + round(km) + " km em linha reta." + (byRoad
            ? " Pela estrada é mais do que isso, e o caminho eu não calculo: diga \"me leva para " + b.name + "\" que eu abro a rota no mapa." : " Pela estrada é mais.") + also(a, b));
    }

    static String round(double km) {
        long v = km < 100 ? Math.max(1, Math.round(km)) : km < 1000 ? Math.round(km / 5) * 5 : Math.round(km / 10) * 10;
        return String.format(new Locale("pt", "BR"), "%,d", v);
    }

    private static String also(Place... all) {
        StringBuilder b = new StringBuilder();
        for (Place p : all) if (!p.also.isEmpty()) b.append(" Existe outra ").append(p.name).append(" em ").append(p.also).append("; se for essa, diga o estado.");
        return b.toString();
    }

    private static Answer near(String said) throws Ambiguous {
        Place p = one(said);
        if (p == null) return null;
        List<String> l = new ArrayList<>();
        for (Place x : Places.near(p, 5)) l.add((x.brazil() && x.uf.equals(p.uf) ? x.name : x.label()) + " (" + round(Places.km(p, x)) + " km)");
        return say("As " + (p.brazil() ? "cidades" : "cidades grandes") + " mais perto de " + p.label() + ", em linha reta: " + String.join(", ", l).replace(") (", ", ") + "." + also(p));
    }

    private static Answer state(String said) {
        Found f = said.equals("o porto") ? new Found(null, Collections.<Place>emptyList()) : find(said);   // the harbour, most of the time
        if (f.place != null) {
            Place p = f.place;
            return say(p.name + " fica " + p.where() + (p.brazil() && !p.uf.equals("DF") ? " (" + p.uf + ")" : "") + "." + (p.also.isEmpty() ? "" : " Também existe " + p.name + " em " + p.also + "."));
        }
        if (f.choices.isEmpty()) return null;
        List<String> at = new ArrayList<>();
        for (Place p : f.choices) at.add(p.where());
        return say("Existe " + f.choices.get(0).name + " em mais de um lugar: " + Places.join(at, " e ") + ".");
    }

    private static final String[] POINTS = {"ao norte", "a nordeste", "a leste", "a sudeste", "ao sul", "a sudoeste", "a oeste", "a noroeste"};
    private static String point(double bearing) { return POINTS[(int) Math.round(bearing / 45) % 8]; }

    private static Answer side(String x, String way, String other, String y) throws Ambiguous {
        Place a = one(x), b = a == null ? null : one(y);
        if (b == null) return null;
        String is = point(Places.bearing(b, a)), fact = a.label() + " fica " + is + " de " + b.label() + ".";
        if (other != null) return say(fact + also(a, b));
        // "ao norte" is also true of the northeast; "a nordeste" is only itself.
        String got = is.replaceFirst("^ao? ", "");
        boolean yes = got.equals(way) || way.matches("norte|sul") && got.startsWith(way.equals("norte") ? "no" : "su") || way.equals("leste") && got.matches("nordeste|sudeste") || way.equals("oeste") && got.matches("noroeste|sudoeste");
        return say((yes ? "Sim, " : "Não, ") + fact + also(a, b));
    }

    private static Answer direction(String body) throws Ambiguous {
        String[] two = pair(body, null);
        if (two == null) return null;
        Place a = one(two[0]), b = one(two[1]);
        return say(a.label() + " fica " + point(Places.bearing(b, a)) + " de " + b.label() + ", a cerca de " + round(Places.km(a, b)) + " km em linha reta." + also(a, b));
    }

    private static Answer more(String way, String body) throws Ambiguous {
        String[] two = pair(body, null);
        if (two == null) return null;
        Place a = one(two[0]), b = one(two[1]);
        double d = way.equals("norte") ? a.lat - b.lat : way.equals("sul") ? b.lat - a.lat : way.equals("leste") ? a.lon - b.lon : b.lon - a.lon;
        return say((d >= 0 ? a : b).label() + " fica mais a" + (way.matches("norte|sul") ? "o " : " ") + way + " do que " + (d >= 0 ? b : a).label() + "." + also(a, b));
    }
}
