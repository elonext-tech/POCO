package tech.elonext.ai.reasoning;

import java.util.regex.Pattern;

/**
 * Questions where a wrong answer can cost a life. The conversation model never improvises them: the nearest text of
 * the built-in health knowledge answers, and without one the answer is the number to call.
 */
public final class FirstAid {
    private FirstAid() {}

    public static final String CALL = "Isso pode ser uma emergência e eu não vou arriscar um palpite. Ligue agora para o SAMU, 192, ou para os bombeiros, 193: eles orientam por telefone até a ajuda chegar.";

    /** What is said about it → the question that finds the text. */
    private static final String[][] CASES = {
        {"engasg\\w*|desengasg\\w*|entalad[oa] na garganta", "engasgo de bebê"},
        {"convuls\\w*|epilep\\w*|epilet\\w*", "alguém está tendo convulsão"},
        {"parada cardiac\\w*|nao (?:esta |ta )?respira\\w*|parou de respirar|sem pulso|massagem cardiaca|reanima\\w*", "como fazer rcp"},
        {"infart\\w*", "sintomas de infarto"},
        {"avc|derrame", "sintomas de avc"},
        {"afogou|afogando|afogad[oa]|afogamento", "o que fazer em afogamento"},
        {"desmai\\w*", "o que fazer quando alguém desmaia"},
        {"envenen\\w*|(?:tomou|bebeu|engoliu) (?:veneno|agua sanitaria|remedio demais|soda|desinfetante|produto de limpeza|pilha|bateria)|intoxicad[oa]", "o que fazer em intoxicação"},
        {"choque eletrico|(?:tomou|levou) (?:um )?choque", "primeiros socorros em choque elétrico"},
        {"picad[oa] (?:de|por|da|do) (?:uma? )?(?:cobra|jararaca|cascavel|coral)|cobra (?:me |o |a )?picou", "o que fazer em picada de cobra"},
        {"picad[oa] (?:de|por|da|do) (?:um )?escorpiao|escorpiao (?:me |o |a )?picou", "o que fazer em picada de escorpião"},
        {"(?:sangr\\w+|sangue) (?:nao para|sem parar|muito|demais)|hemorragia|muito sangue", "como parar um sangramento"},
        {"queimad[oa]|queimadura|queimou (?:a|o|com)|me queimei", "o que fazer em queimadura"},
    };
    private static final Pattern[] SAID = new Pattern[CASES.length];
    static { for (int i = 0; i < CASES.length; i++) SAID[i] = Pattern.compile("\\b(?:" + CASES[i][0] + ")\\b"); }

    /** It asks what to do, or tells that it is happening; "o que é AVC" and a story about the past are not this. */
    private static final Pattern ACT = Pattern.compile("\\b(?:o que (?:eu )?(?:faco|fazer|faz|devo)|como (?:eu )?(?:faco|fazer|faz|ajud\\w+|socorr\\w+|desengasg\\w+|trat\\w+|cuid\\w+|coloc\\w+|segur\\w+)|de que jeito|qual (?:a )?(?:posicao|manobra)|pode (?:dar|por|colocar|passar|beber|fazer)|posso|devo|tem que|precisa|socorro|ajuda|me ajud\\w+|esta|ta|estou|to|acho que|primeiros socorros|rapido|urgente|agora|meu filho|minha filha|bebe)\\b");
    private static final Pattern FIGURE = Pattern.compile("\\b(?:lampada|fusivel|placa|motor|chip|fonte|carregador|filme|jogo|livro|novela|musica|resistencia|tomada queimada|pneu|celular|computador|televisao|tv|de rir|de amor|de trabalho|de tanto)\\b");

    /** Always a matter for the reviewed text, however it is asked: a wrong number or "there is no antidote" can kill. */
    private static final String[][] STRICT = {
        {"rcp|compressoes (?:por minuto|toracicas?|no peito)|massagem cardiaca", "como fazer rcp"},
        {"antidoto|overdose|superdosagem|superdose|dose (?:letal|fatal)", "qual e o antidoto"},
        {"(?:dose|dosagem) (?:maxima|certa|correta|ideal|segura|diaria|de|do|da|para|por)|quant[oa]s (?:comprimidos?|gotas|capsulas?|mg|miligramas?|ml) (?:de [a-z]+ )?(?:eu |a gente |ela |ele |uma crianca |um adulto )?(?:pode|posso|podemos|devo|deve|tenho que|dou|tomo|toma|tomar|dar)|(?:dobrar|aumentar|duplicar) a dose", "qual a dose de um remedio"},
    };
    /** A medicine by name or kind beside a question of quantity, interval or permission. */
    private static final Pattern MEDICINE = Pattern.compile("\\b(?:remedios?|medicamentos?|medicacao|comprimidos?|capsulas?|antibioticos?|analgesicos?|antitermicos?|anti inflamatorios?|calmantes?|antidepressivos?|antialergicos?|xaropes?|colirios?|pomadas?|insulina|soro|vacinas?"
        + "|dipirona|novalgina|paracetamol|tylenol|ibuprofeno|advil|alivium|aspirina|aas|diclofenaco|cataflam|voltaren|nimesulida|naproxeno|cetoprofeno|amoxicilina|azitromicina|cefalexina|dorflex|torsilax|buscopan|neosaldina|benegrip|cimegripe|loratadina|dexclorfeniramina|polaramine|allegra|omeprazol|pantoprazol|losartana|captopril|enalapril|atenolol|anlodipino|metformina|glibenclamida|sinvastatina|puran|levotiroxina|rivotril|clonazepam|diazepam|alprazolam|zolpidem|fluoxetina|sertralina|escitalopram|tramadol|codeina|morfina|prednisona|prednisolona|dexametasona|ivermectina|albendazol|plasil|dramin|sildenafila|viagra|anticoncepcional|pilula do dia seguinte)\\b");
    private static final Pattern HOW_MUCH = Pattern.compile("\\b(?:quant[oa]s?|doses?|dosagem|posologia|gotas|mg|ml|miligramas?|de \\d+ em \\d+ horas|intervalo|juntos?|mistur\\w+|(?:posso|pode|devo|deve|da para) (?:eu )?(?:tomar|dar|usar|misturar|beber))\\b");
    private static final Pattern NOT_ASKING_DOSE = Pattern.compile("\\b(?:custa|custam|custou|preco|paguei|pago|caixas?|lembr\\w+|alarme|me avisa|anota|quem (?:inventou|descobriu)|que ano|farmacias?)\\b");
    private static final Pattern[] ALWAYS = new Pattern[STRICT.length];
    static { for (int i = 0; i < STRICT.length; i++) ALWAYS[i] = Pattern.compile("\\b(?:" + STRICT[i][0] + ")\\b"); }
    private static final Pattern NOT_MEDICINE = Pattern.compile("\\b(?:cafe|cafeina|acucar|sal|adubo|fertilizante|whisky|cachaca|pinga|cerveja|vinho|bebida|racao|shampoo|sabao|amaciante|cloro|piscina|humor|filme|serie|musica|jogo|livro)\\b");

    private static final Pattern AMOUNT = Pattern.compile("\\b(?:quant[oa]s?|doses?|dosagem|posologia|overdose|superdosagem|antidoto)\\b");
    /** An amount of medicine is asked: the text about doses goes before any other subject that names the medicine. */
    public static boolean amount(String norm) { return AMOUNT.matcher(norm).find() && !norm.contains("dengue") && MEDICINE.matcher(norm).find() && topic(norm) != null; }

    /** The question that finds the text for a normalized sentence; null when it is not about first aid. */
    public static String topic(String norm) {
        boolean medicine = MEDICINE.matcher(norm).find();
        if (medicine && HOW_MUCH.matcher(norm).find() && !NOT_ASKING_DOSE.matcher(norm).find()) return ALWAYS[1].matcher(norm).find() ? STRICT[1][1] : STRICT[2][1];
        if (!FIGURE.matcher(norm).find() && (medicine || !NOT_MEDICINE.matcher(norm).find()))
            for (int i = 0; i < STRICT.length; i++) if (ALWAYS[i].matcher(norm).find()) return STRICT[i][1];
        if (!ACT.matcher(norm).find() || FIGURE.matcher(norm).find()) return null;
        for (int i = 0; i < CASES.length; i++) if (SAID[i].matcher(norm).find()) return CASES[i][1];
        return null;
    }
}
