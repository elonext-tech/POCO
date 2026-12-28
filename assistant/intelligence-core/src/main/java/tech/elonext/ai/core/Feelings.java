package tech.elonext.ai.core;

import java.util.regex.Pattern;

/**
 * Courtesy and hard moments, answered by fixed, reviewed words. A small model answers "terminaram comigo" with excuses,
 * and a wrong sentence to someone in despair does harm, so neither goes to it.
 */
final class Feelings {
    private Feelings() {}

    static final String CRISIS = "Sinto muito que esteja doendo tanto. Você não precisa passar por isso sem companhia. Ligue agora para o CVV, 188: é de graça, sigiloso e atende a qualquer hora, também pelo site cvv.org.br. "
        + "Se houver perigo agora, ligue para o 192 ou vá a um pronto-socorro, e chame alguém de confiança para ficar com você. Eu continuo aqui se quiser falar.";

    private static final String WHO = "(?:meu|minha) (?:filho|filha|amigo|amiga|querido|querida|bem|rei|chapa|velho|nobre|parceiro|parceira|consagrado|patrao)|mano|mana|parceiro|cara|brother|amigao|moco|moca|jovem|meu|elonext|it";
    private static final String HI = "(?:bom dia|boa tarde|boa noite|oi+|ola|opa|e ai|eae|fala|salve|o trem bao|trem bao|uai)";
    private static final Pattern HOW_ARE_YOU = Pattern.compile("^(?:" + HI + " )*(?:(?:" + WHO + ") )?(?:" + HI + " )?(?:tudo (?:bem|bom|certo|joia|tranquilo|em ordem|beleza)|como (?:vai|voce (?:esta|vai|ta)|esta voce)|voce (?:esta|ta|vai) (?:bem|bom|boa)|esta (?:bem|bom|boa)|beleza|de boa|suave)(?: (?:com voce|contigo|ai|hoje|voce|por ai))*(?: (?:" + WHO + "))?$");
    private static final Pattern WITH_WHOM = Pattern.compile("^(?:" + HI + " )*(?:com quem (?:eu )?(?:tenho o prazer de |estou |to )?(?:conversar|falar|falando|conversando|falo)(?: agora)?|quem (?:esta )?(?:fala|falando)(?: ai| comigo)?)$");

    private static final Pattern DESPAIR = Pattern.compile("\\b(?:(?<!nao )(?:quero|queria|vou|penso em|pensando em|pensei em|pensado em|vontade de|decidi) (?:me matar|morrer|acabar com (?:tudo isso|a minha vida|minha vida)|tirar (?:a )?minha (?:propria )?vida|sumir d(?:esse|este|o) mundo|me cortar|me suicidar)"
        + "|(?:nao (?:quero|aguento|consigo) mais (?:viver|continuar vivend[oa]))|nao (?:tenho|vejo|encontro)(?: mais)? (?:motivo|motivos|razao|sentido)(?: nenhum)? (?:para|pra|de|em) (?:viver|continuar vivend[oa])|(?:melhor|preferia|prefiro)(?: eu)? (?:morrer|estar mort[oa]|nao ter nascido)|seria melhor (?:se )?eu (?:morresse|sumisse|nao existisse)|ninguem (?:vai sentir|sentiria) (?:a )?minha falta)\\b");
    private static final Pattern FIGURE = Pattern.compile("\\b(?:(?:morrer|matar) de (?:rir|vergonha|calor|frio|fome|sono|saudade|tedio|inveja|amor|raiva|tanto|estudar|trabalhar|comer|sede|curiosidade)|jogo|jogar|partida|free fire|ff|fase|personagem|filme|serie|novela|musica|letra|traduz\\w*|significa)\\b");

    /** A request in the same sentence is what gets the answer. */
    private static final Pattern REQUEST = Pattern.compile("\\b(?:abr[ea]|toca|toque|lig(?:a|ue) (?!d)|desliga|cri[ae]|me lembr[ae]|lembr[ae]|anot[ae]|coloc[ae]|bota|mand[ae]|marc[ae]|procur[ae]|pesquis[ae]|qual|quais|quanto|quantos|quantas|quando|onde|o que|quem|por que|como|posso|devo|que horas|que dia)\\b");
    private static final Pattern BODY = Pattern.compile("\\b(?:estomago|barriga|garganta|cabeca|costas|perna|braco|peito|dente|gripe|febre|enjoo|tontura|vomit\\w+|pressao|remedio|passando mal)\\b");
    private static final Pattern BREAKUP = Pattern.compile("\\b(?:(?:namorad[oa]|mina|mulher|esposa|marido|noiv[oa]|boy|companheir[oa]) (?:\\w+ ){0,3}?(?:terminou|me largou|me deixou|me traiu|foi embora)|terminaram comigo|levei um (?:fora|pe na bunda)|terminei (?:o namoro|meu namoro|com (?:meu|minha)))\\b");
    private static final Pattern GRIEF = Pattern.compile("\\b(?:meu|minha) (?:pai|mae|filho|filha|irmao|irma|avo|vo|tio|tia|primo|prima|amigo|amiga|marido|esposa|mulher|cachorro|cachorra|gato|gata) (?:\\w+ ){0,2}?(?:morreu|faleceu)\\b");
    private static final Pattern SETBACK = Pattern.compile("\\b(?:levei (?:uma )?bronca|brig(?:ou|aram|uei) (?:comigo|com (?:meu|minha))|gritou comigo|fui (?:demitid[oa]|mandad[oa] embora|humilhad[oa])|perdi (?:o |meu |o meu )?emprego|reprovei|fui reprovad[oa]|fui mal n[ao])\\b");
    private static final Pattern TIRED = Pattern.compile("\\b(?:canseira|cansad[oa]|cansadinh[oa]|exaust[oa]|esgotad[oa]|acabad[oa]|dia (?:foi )?(?:muito )?(?:pesado|puxado|cheio|cansativo)|foi osso|dia todo em pe)\\b");
    private static final Pattern NERVOUS = Pattern.compile("\\b(?:(?:estou|to|ando|fico|me sinto) (?:muito |bem |meio |tao |super )?(?:ansios[oa]|nervos[oa]|agoniad[oa]|aflit[oa])|crise de ansiedade|me (?:ajud[ae] a )?acalm\\w+)\\b");
    private static final Pattern SAD = Pattern.compile("\\b(?:estou|to|ando|me sinto|me sentindo|sinto me) (?:muito |bem |meio |tao |super )?(?:mal|triste|para baixo|deprimid[oa]|desanimad[oa]|sozinh[oa]|chatead[oa]|arrasad[oa]|pessim[oa]|magoad[oa])\\b");

    static boolean despair(String norm) { return DESPAIR.matcher(norm).find() && !FIGURE.matcher(norm).find(); }
    static boolean howAreYou(String norm) { return HOW_ARE_YOU.matcher(plain(norm)).matches(); }
    static boolean withWhom(String norm) { return WITH_WHOM.matcher(plain(norm)).matches(); }
    private static String plain(String norm) { return norm.replaceAll("[^a-z0-9 ]+", " ").replaceAll("\\s+", " ").trim(); }

    /** The answer to a feeling told in one sentence, or null. */
    static String comfort(String norm) {
        String t = plain(norm);
        if (t.split(" ").length > 24 || FIGURE.matcher(t).find()) return null;
        if (NERVOUS.matcher(t).find() && !t.matches(".*\\b(?:qual|quais|quanto|o que e|remedio|alguem|ele|ela)\\b.*"))
            return "Vamos com calma. Puxe o ar pelo nariz contando até quatro, segure dois segundos e solte pela boca contando até seis. Repita cinco vezes. Depois escolha só a próxima coisa pequena a fazer. Quer me contar o que está pesando?";
        if (REQUEST.matcher(t).find() || t.matches(".*\\d.*")) return null;
        if (GRIEF.matcher(t).find()) return "Sinto muito pela sua perda. Não precisa ter pressa nem ser forte o tempo todo. Se quiser falar sobre isso, eu escuto.";
        if (BREAKUP.matcher(t).find()) return "Sinto muito. Término dói mesmo, e não precisa fingir que está tudo bem. Quer me contar o que aconteceu?";
        if (SETBACK.matcher(t).find()) return "Que chato, sinto muito. Isso pesa. Quer me contar o que aconteceu? Falar às vezes já ajuda a organizar a cabeça.";
        if (TIRED.matcher(t).find()) return "Imagino, foi puxado. Descanse um pouco: sente, estique as pernas e beba água. Quer me contar como foi o dia?";
        if (SAD.matcher(t).find() && !BODY.matcher(t).find()) return "Sinto muito que você esteja assim. Quer me contar o que aconteceu? Se pesar demais, o CVV conversa de graça pelo 188, a qualquer hora.";
        return null;
    }
}
