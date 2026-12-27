package tech.elonext.ai.vision.scene;

import java.util.HashMap;
import java.util.Map;
import tech.elonext.ai.util.Text;

/** The 80 COCO classes in Portuguese: singular, plural, gender and the other words people use for them. */
public final class ObjectNames {
    private ObjectNames() {}

    public static final int PERSON = 0;

    /** singular|plural|gender|other singular words (their regular plurals are derived). COCO order. */
    private static final String[] T = {
        "pessoa|pessoas|f|homem,mulher,crianca,menino,menina,gente,alguem", "bicicleta|bicicletas|f|bike", "carro|carros|m|automovel", "moto|motos|f|motocicleta",
        "avião|aviões|m|", "ônibus|ônibus|m|busao", "trem|trens|m|", "caminhão|caminhões|m|", "barco|barcos|m|navio,lancha", "semáforo|semáforos|m|sinaleira,farol",
        "hidrante|hidrantes|m|", "placa de pare|placas de pare|f|", "parquímetro|parquímetros|m|", "banco de sentar|bancos de sentar|m|banco",
        "pássaro|pássaros|m|passarinho,ave", "gato|gatos|m|gata,gatinho", "cachorro|cachorros|m|cachorra,cao,cadela,cachorrinho", "cavalo|cavalos|m|egua", "ovelha|ovelhas|f|",
        "vaca|vacas|f|boi", "elefante|elefantes|m|", "urso|ursos|m|", "zebra|zebras|f|", "girafa|girafas|f|", "mochila|mochilas|f|", "guarda-chuva|guarda-chuvas|m|sombrinha",
        "bolsa|bolsas|f|", "gravata|gravatas|f|", "mala|malas|f|", "frisbee|frisbees|m|", "esqui|esquis|m|", "prancha de snowboard|pranchas de snowboard|f|snowboard",
        "bola|bolas|f|", "pipa|pipas|f|papagaio de papel", "taco de beisebol|tacos de beisebol|m|", "luva de beisebol|luvas de beisebol|f|", "skate|skates|m|",
        "prancha de surfe|pranchas de surfe|f|prancha", "raquete|raquetes|f|", "garrafa|garrafas|f|", "taça|taças|f|", "copo|copos|m|xicara,caneca", "garfo|garfos|m|",
        "faca|facas|f|", "colher|colheres|f|", "tigela|tigelas|f|bacia,pote", "banana|bananas|f|", "maçã|maçãs|f|", "sanduíche|sanduíches|m|lanche", "laranja|laranjas|f|",
        "brócolis|brócolis|m|", "cenoura|cenouras|f|", "cachorro-quente|cachorros-quentes|m|", "pizza|pizzas|f|", "rosquinha|rosquinhas|f|donut", "bolo|bolos|m|",
        "cadeira|cadeiras|f|", "sofá|sofás|m|", "vaso de planta|vasos de planta|m|planta", "cama|camas|f|", "mesa|mesas|f|", "vaso sanitário|vasos sanitários|m|privada",
        "televisão|televisões|f|tv,tela,monitor,televisor", "notebook|notebooks|m|laptop,computador", "mouse|mouses|m|", "controle remoto|controles remotos|m|controle", "teclado|teclados|m|",
        "celular|celulares|m|telefone,smartphone", "micro-ondas|micro-ondas|m|microondas", "forno|fornos|m|fogao", "torradeira|torradeiras|f|", "pia|pias|f|",
        "geladeira|geladeiras|f|refrigerador", "livro|livros|m|", "relógio|relógios|m|", "vaso|vasos|m|", "tesoura|tesouras|f|", "ursinho de pelúcia|ursinhos de pelúcia|m|pelucia,ursinho",
        "secador de cabelo|secadores de cabelo|m|secador", "escova de dentes|escovas de dentes|f|escova"};
    private static final String[][] NAMES = new String[T.length][];
    private static final Map<String, Integer> INDEX = new HashMap<>();

    static {
        for (int i = 0; i < T.length; i++) {
            NAMES[i] = T[i].split("\\|", -1);
            INDEX.put(key(NAMES[i][0]), i);
            INDEX.put(key(NAMES[i][1]), i);
            for (String s : NAMES[i][3].split(",")) if (!s.isEmpty()) { INDEX.put(key(s), i); INDEX.put(key(plural(s)), i); }
        }
    }

    private static String plural(String s) {
        if (s.endsWith("em")) return s.substring(0, s.length() - 1) + "ns";
        if (s.endsWith("cao")) return s.substring(0, s.length() - 2) + "aes";
        if (s.endsWith("ao")) return s.substring(0, s.length() - 2) + "oes";
        if (s.endsWith("l")) return s.substring(0, s.length() - 1) + "is";
        return s.endsWith("r") ? s + "es" : s + "s";
    }

    static String key(String s) { return Text.fold(s).replace('-', ' ').replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim(); }

    public static int count() { return T.length; }

    public static String singular(int cls) { return NAMES[cls][0]; }

    public static String plural(int cls) { return NAMES[cls][1]; }

    public static boolean feminine(int cls) { return "f".equals(NAMES[cls][2]); }

    /** Class of a word or short expression ("cachorros", "um celular"), or -1 when the detector does not know it. */
    public static int find(String words) {
        Integer i = INDEX.get(key(words));
        if (i == null) i = INDEX.get(key(words).replaceFirst("^(?:o|a|os|as|um|uma|uns|umas|algum|alguma|algumas|alguns|meu|minha|meus|minhas|esse|essa|este|esta|outro|outra) ", ""));
        return i == null ? -1 : i;
    }

    /** "um cachorro", "o cachorro". */
    static String one(int cls) { return (feminine(cls) ? "uma " : "um ") + singular(cls); }

    static String the(int cls) { return (feminine(cls) ? "a " : "o ") + singular(cls); }

    static String the(int cls, boolean many) { return !many ? the(cls) : (feminine(cls) ? "as " : "os ") + plural(cls); }

    /** "duas pessoas", "12 carros". */
    static String many(int cls, int n) {
        if (n == 1) return one(cls);
        String[] w = {"zero", "um", feminine(cls) ? "duas" : "dois", "três", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez"};
        return (n < w.length ? w[n] : String.valueOf(n)) + " " + plural(cls);
    }
}
