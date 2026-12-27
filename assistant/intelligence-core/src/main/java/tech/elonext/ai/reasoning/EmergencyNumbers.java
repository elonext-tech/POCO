package tech.elonext.ai.reasoning;

import tech.elonext.ai.util.Text;

import java.util.regex.Pattern;

/**
 * Brazilian emergency and help numbers, answered from a fixed table and never by the language model: in 0.10.0 the 2B
 * model read the right text and still said 190 for the SAMU. Each number is a public service of national scope.
 */
public final class EmergencyNumbers {
    private EmergencyNumbers() {}

    public static final class Service {
        public final String name, number, about;
        private final Pattern said;
        Service(String name, String number, String about, String said) { this.name = name; this.number = number; this.about = about; this.said = Pattern.compile("(?<![a-z0-9])(?:" + said + ")(?![a-z0-9])"); }
    }

    /** Most specific first: "polícia rodoviária" before "polícia". */
    static final Service[] ALL = {
        new Service("O SAMU, a ambulância pública", "192", "emergência médica", "samu|ambulancias?|emergencia medica|socorro medico"),
        new Service("Os Bombeiros", "193", "incêndio, resgate, afogamento e acidente com vítima presa", "bombeiros?|corpo de bombeiros"),
        new Service("A Polícia Rodoviária Federal", "191", "acidentes e crimes nas rodovias federais", "policia rodoviaria(?: federal)?|prf"),
        new Service("A Polícia Civil", "197", "informações e denúncias de investigação", "policia civil"),
        new Service("A Polícia Militar", "190", "crime acontecendo agora ou perigo imediato", "policia(?: militar)?|pm|viatura"),
        new Service("A Defesa Civil", "199", "alagamento, deslizamento e risco de desabamento", "defesa civil"),
        new Service("A Central de Atendimento à Mulher", "180", "violência contra a mulher", "violencia contra (?:a )?mulher(?:es)?|violencia domestica|central (?:de atendimento )?(?:a|da) mulher|delegacia da mulher|maria da penha"),
        new Service("O Disque Direitos Humanos", "100", "abuso de crianças, idosos e outras violações", "disque direitos humanos|direitos humanos|abuso (?:infantil|de crianca|sexual)|conselho tutelar|maus tratos"),
        new Service("O CVV, apoio emocional", "188", "conversa sigilosa, 24 horas", "cvv|centro de valorizacao da vida|apoio emocional"),
        new Service("O Disque Intoxicação da Anvisa", "0800 722 6001", "envenenamento e intoxicação", "disque intoxicacao|centro de (?:intoxicacao|envenenamento)|intoxicacao|envenenamento"),
        new Service("O Disque Saúde do SUS", "136", "dúvidas e reclamações sobre o SUS", "disque saude|ouvidoria do sus"),
        new Service("O Disque Denúncia", "181", "denúncia anônima de crimes", "disque denuncia"),
    };

    private static final Pattern NUMBER_Q = Pattern.compile("(?:.* )?(?:(?:numero|telefone|fone|contato)s?|(?:pra|para) (?:que|qual) (?:numero )?(?:eu )?(?:lig|disc|telefon)\\w*|(?:qual|que|quanto) (?:e )?(?:o )?(?:numero |telefone )?(?:eu |a gente |se |que eu |que a gente )?(?:lig|disc|cham)\\w*|como (?:eu |a gente |se |que eu |faco (?:pra|para) )?(?:lig|cham|acion|disc|falo|falar|pec|pedir)\\w*)(?: .*)?");
    private static final Pattern CALL = Pattern.compile("(?:por favor )?(?:liga|ligue|ligar|chama|chame|chamar|aciona|acione|disca|disque)(?: logo| ai| agora)? (?:para |pra |pro |pros |pras )?(?:o |a |os |as |uma )?(.+)");
    private static final Pattern NOT_THIS = Pattern.compile(".*(?<![a-z])(?:quando (?:foi|surgiu|nasceu)|historia|filme|serie|musica|dados?|estatistica|salario|concurso|meu|minha|quantos?|quantas?|porque|por que)(?![a-z]).*");

    /** The one service this asks the number of, or null. {@code call}: an order to call, not a question. */
    public static Service asked(String said, boolean call) {
        String t = Text.fold(said == null ? "" : said).replaceAll("[^a-z0-9 ]", " ").trim().replaceAll("\\s+", " ");
        if (t.isEmpty() || t.length() > 120 || NOT_THIS.matcher(t).matches()) return null;
        if (call) { java.util.regex.Matcher m = CALL.matcher(t); if (!m.matches() || m.group(1).split(" ").length > 6) return null; }
        else if (!NUMBER_Q.matcher(t).matches()) return null;
        Service found = null;
        String rest = t;
        for (Service s : ALL) {
            if (!s.said.matcher(rest).find()) continue;
            if (found != null) return null;   // "o número da polícia e dos bombeiros": the full list answers it
            found = s;
            rest = s.said.matcher(rest).replaceAll(" ");
        }
        return found;
    }

    public static String answer(Service s) {
        return s.name + ": " + s.number + ". " + "A ligação é gratuita." + ("192 193 190".contains(s.number) ? " Diga primeiro o endereço e um ponto de referência." : " Serve para " + s.about + ".");
    }
}
