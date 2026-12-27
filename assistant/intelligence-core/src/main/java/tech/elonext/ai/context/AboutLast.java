package tech.elonext.ai.context;

import java.util.regex.Pattern;

/**
 * Short requests that only make sense because of the answer just given: "resume", "me explica melhor", "explica como se
 * eu tivesse 10 anos", "dá um exemplo", "continua", "não ouvi". Exact forms over normalized text; anything with a subject
 * of its own ("me explica a gravidade") is a new question and is not matched.
 */
public enum AboutLast {
    SHORTER, MORE, SIMPLER, EXAMPLE, CONTINUE, REPEAT, MISUNDERSTOOD;

    private static final String HEAD = "^(?:(?:entao|agora|mas|e|esta|ok|por favor|voce|pode|consegue|poderia|elonext|it) )*(?:me )?", TAIL = "(?: (?:isso|isso ai|ai|tudo|tudo isso|a resposta|essa resposta|esse assunto|sobre isso|para mim|por favor|entao))*$";
    private static final Pattern P_SHORT = Pattern.compile(HEAD + "(?:(?:resume|resuma|resumir|resumindo|encurta|encurte)(?: isso| ai)?(?: em (?:uma frase|poucas palavras|poucas linhas|\\d+ (?:linhas|frases)))?|(?:faz|faca|fazer|quero|da|de) (?:um |o )?resumo|em resumo|mais curto|versao curta|muito longo|ficou (?:muito )?(?:longo|grande))" + TAIL);
    private static final Pattern P_SIMPLE = Pattern.compile(HEAD + "(?:(?:explica|explique|explicar|fala|fale|conta)?(?: isso)? ?como se eu (?:tivesse|tenho|fosse) (?:\\d+ anos|(?:uma )?crianca|(?:um )?leigo|(?:um )?iniciante)|(?:explica|explique|explicar|fala|fale)(?: isso)? (?:de (?:um jeito|uma forma|forma|modo) |em palavras |com palavras |mais )?(?:mais )?(?:simples|facil|faceis|simplificado)|mais simples|simplifica|simplifique)" + TAIL);
    private static final Pattern P_MORE = Pattern.compile(HEAD + "(?:(?:explica|explique|explicar|detalha|detalhe|fala|fale|conta|conte|diz)(?: isso)? (?:melhor|mais|direito|de novo|outra vez|de outro jeito|de outra forma|com (?:mais )?detalhes|mais detalhes|mais um pouco|um pouco mais)|mais detalhes|aprofunda|aprofunde|detalha|detalhe|nao entendi(?: nada| direito| bem)?|continuo sem entender|quero saber mais|o que (?:mais )?(?:voce )?(?:sabe|conhece)(?: (?:disso|a respeito disso|a respeito|mais))?|(?:e )?o que mais(?: (?:voce )?(?:sabe|tem))?)" + TAIL);
    private static final Pattern P_EXAMPLE = Pattern.compile(HEAD + "(?:(?:da|de|dar|mostra|mostre|cita|cite)(?: um| outro| mais um)? exemplos?|por exemplo|tem (?:um )?exemplo|um exemplo)" + TAIL);
    private static final Pattern P_CONTINUE = Pattern.compile(HEAD + "(?:continua|continue|continuar|retoma|retome|prossiga|volta|volte)(?: a| para| com)?(?: fazer)?(?: o que (?:voce |a gente )?(?:estava|estavas|tava|ia)(?: (?:fazendo|falando|dizendo|explicando|fazer|falar|dizer))?| de onde (?:parou|paramos|a gente parou|eu parei|parei)| explicando| falando| a tarefa| o que (?:parou|ficou pela metade))?" + TAIL);
    private static final Pattern P_REPEAT = Pattern.compile(HEAD + "(?:(?:nao (?:ouvi|escutei|entendi)(?: direito)? )?o que (?:foi que )?(?:voce )?(?:disse|falou)|que que voce (?:disse|falou)|nao (?:ouvi|escutei)(?: direito| nada)?|(?:repete|repita|repetir|fala de novo|fale de novo|diz de novo) (?:o que (?:voce )?(?:disse|falou)|a (?:ultima )?resposta|a ultima parte|essa resposta)|como e que e|repete|repita|fala de novo|diz de novo|pode repetir)" + TAIL);
    private static final Pattern P_WRONG = Pattern.compile("^(?:nao[ ,]*)?(?:eu )?(?:quis dizer|queria dizer|estava falando de|falei de) outra coisa$|^(?:nao[ ,]*)?(?:nao )?foi isso que eu (?:disse|falei|perguntei|pedi)$|^(?:voce )?(?:entendeu|entendeste) (?:tudo )?errado$|^(?:voce )?nao (?:me )?entendeu(?: nada| direito)?$");

    public static AboutLast parse(String norm) {
        if (norm.length() > 90) return null;
        return P_WRONG.matcher(norm).matches() ? MISUNDERSTOOD : P_REPEAT.matcher(norm).matches() ? REPEAT : P_SHORT.matcher(norm).matches() ? SHORTER : P_SIMPLE.matcher(norm).matches() ? SIMPLER
            : P_MORE.matcher(norm).matches() ? MORE : P_EXAMPLE.matcher(norm).matches() ? EXAMPLE : P_CONTINUE.matcher(norm).matches() ? CONTINUE : null;
    }

    /** What the language model is asked, with the previous question written in full. */
    public String instruction(String question) {
        switch (this) {
            case SHORTER: return "Resuma em no máximo duas frases curtas a sua resposta anterior, sem acrescentar nada novo. A pergunta era: " + question;
            case SIMPLER: return "Responda de novo como se eu tivesse 10 anos, com palavras simples e uma comparação do dia a dia: " + question;
            case EXAMPLE: return "Dê um exemplo prático e curto sobre a sua resposta anterior. A pergunta era: " + question;
            case CONTINUE: return "Continue a sua resposta anterior de onde parou, sem repetir. A pergunta era: " + question;
            default: return "Explique melhor e com mais detalhes, de um jeito diferente da resposta anterior: " + question;
        }
    }
}
