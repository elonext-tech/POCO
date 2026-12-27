package tech.elonext.ai.vision.scene;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The questions the fast detector can answer by itself: what is here, how many, is there one, where, which is nearer,
 * how two things stand, what changed, and the posture or movement of the person in front of the camera. Everything else (colours,
 * brands, free description) is left to the visual language model.
 */
public final class SceneQuestion {
    public enum Kind { IDENTIFY, OVERVIEW, COUNT_ALL, COUNT, PRESENT, WHERE, NEAREST, FARTHEST, RELATION, CHANGED, POSTURE, MOVEMENT }

    public final Kind kind;
    /** Classes asked about; -1 when none or when the detector does not know the thing. */
    public final int a, b;
    /** The thing as the owner called it; the whole question when it is about posture. */
    public final String word;
    /** Says by itself that it is about what is in front of the camera ("aqui", "na imagem"). */
    public final boolean pointed;

    private SceneQuestion(Kind kind, int a, int b, String word, boolean pointed) { this.kind = kind; this.a = a; this.b = b; this.word = word; this.pointed = pointed; }

    private static final String HERE = "(?: (aqui|ai|aqui na frente|ai na frente|aqui na mesa|na mesa|aqui em cima|na minha frente|na sua frente|nessa cena|nesta cena|na cena|na imagem|nessa imagem|nesta imagem|na foto|nessa foto|nesta foto|na camera|na frente da camera|em volta|ao redor|no comodo|nesse lugar|neste lugar))?(?: agora)?";
    private static final String SEE = "(?:(?:voce )?(?:ve|enxerga|esta vendo|ta vendo|consegue ver)|tem|ha|existem?|aparecem?|estao aparecendo|da para ver)";
    private static final String THING = "([a-z][a-z -]{1,30}?)";
    private static final Pattern
        // "o que é isso?" is also said about the conversation: only the form that names an object points by itself.
        IDENTIFY = Pattern.compile("^(?:(?:o )?que (?:e|eh) (?:isso|isto|aquilo|ess[ea] (?:objeto|coisa)|est[ea] (?:objeto|coisa))|(?:que|qual)(?: e)? (?:objeto|coisa) (?:e )?(?:ess[ea]|est[ea]|isso|isto|aquilo)|qual (?:e )?(?:ess[ea]|est[ea]) (?:objeto|coisa))(?: aqui| ai| na minha mao)?$"),
        OVERVIEW = Pattern.compile("^(?:me (?:diz|diga|fala|fale) )?(?:o )?que (?:e que )?" + SEE + HERE + "$"),
        OBJECTS = Pattern.compile("^(?:quais|que)(?: sao)?(?: os| as)? (?:objetos|coisas)(?: (?:que )?" + SEE + ")?" + HERE + "$"),
        COUNT_ALL = Pattern.compile("^quant[ao]s (?:objetos|coisas)(?: diferentes)?(?: " + SEE + ")?" + HERE + "$"),
        COUNT = Pattern.compile("^(?:me (?:diz|diga|fala|fale) )?quant[ao]s " + THING + "(?: (?:que )?" + SEE + ")?" + HERE + "$"),
        PRESENT = Pattern.compile("^(?:sera que )?" + SEE + " (?:algum |alguma |alguns |algumas |um |uma )?" + THING + HERE + "$"),
        WHERE = Pattern.compile("^(?:onde (?:esta|ta|fica|estao|tao)|cade|de que lado (?:esta|ta|fica)|em que lado (?:esta|ta|fica)) (?:o |a |os |as |meu |minha )?" + THING + HERE + "$"),
        NEAREST = Pattern.compile("^(?:(?:o )?que|qual(?: objeto| deles| coisa)?|quem)(?: e que)? (?:esta|ta|e|fica) (?:o |a )?mais (perto|proximo|proxima|longe|distante)(?: de mim| da camera)?" + HERE + "$"),
        RELATION = Pattern.compile("^(?:(?:como|onde) (?:esta|ta|fica) )?(?:o |a )?" + THING + " (?:esta |ta |fica )?(?:em relacao|(?:mais )?(?:perto|longe)|ao lado|do lado|em cima|embaixo|a esquerda|a direita|na frente|atras) (?:ao |a |do |da |de )(?:um |uma |o |a )?" + THING + HERE + "$"),
        CHANGED = Pattern.compile("^(?:(?:o )?que (?:foi que )?mudou|mudou (?:algo|alguma coisa)|(?:tem )?alguma coisa mudou|(?:o )?que (?:esta|ta) diferente)" + HERE + "$"),
        POSTURE = Pattern.compile("^(?:(?:eu )?(?:estou|to|tou) (?:em pe|de pe|sentad[oa]|com (?:os|o) bracos? (?:levantados?|para cima|erguidos?))|(?:qual (?:e )?)?(?:a )?minha (?:postura|posicao)|como (?:eu )?(?:estou|to|tou) (?:posicionad[oa]|parad[oa])|(?:meus|os meus) bracos estao (?:levantados|para cima|erguidos))(?: agora)?$"),
        MOVEMENT = Pattern.compile("^(?:(?:eu )?(?:estou|to|tou) (?:me mexendo|parad[oa]|me movendo|andando)|tem (?:alguem|gente) se (?:mexendo|movendo)|(?:a pessoa|alguem) (?:esta|ta) (?:se mexendo|se movendo|parad[oa]|andando))" + HERE + "$");

    /** @param folded lower case, no accents (Text.fold); returns null when the detector has no business with it */
    public static SceneQuestion parse(String folded) {
        if (folded == null) return null;
        String t = folded.replaceAll("[?!.,]", " ").replaceAll("\\s+", " ").trim().replaceFirst("^(?:e|entao|agora|olha|olhe|ei) ", "");
        Matcher m;
        if ((m = IDENTIFY.matcher(t)).matches()) return new SceneQuestion(Kind.IDENTIFY, -1, -1, null, t.contains("objeto"));
        if (POSTURE.matcher(t).matches()) return new SceneQuestion(Kind.POSTURE, ObjectNames.PERSON, -1, t, false);
        if ((m = MOVEMENT.matcher(t)).matches()) return new SceneQuestion(Kind.MOVEMENT, ObjectNames.PERSON, -1, null, m.group(1) != null);
        if ((m = CHANGED.matcher(t)).matches()) return new SceneQuestion(Kind.CHANGED, -1, -1, null, m.group(1) != null);
        if ((m = OVERVIEW.matcher(t)).matches() || (m = OBJECTS.matcher(t)).matches()) return new SceneQuestion(Kind.OVERVIEW, -1, -1, null, m.group(1) != null);
        if ((m = COUNT_ALL.matcher(t)).matches()) return new SceneQuestion(Kind.COUNT_ALL, -1, -1, null, m.group(1) != null);
        if ((m = NEAREST.matcher(t)).matches()) return new SceneQuestion("longe".equals(m.group(1)) || "distante".equals(m.group(1)) ? Kind.FARTHEST : Kind.NEAREST, -1, -1, null, m.group(2) != null);
        if ((m = COUNT.matcher(t)).matches()) return thing(Kind.COUNT, m);
        if ((m = RELATION.matcher(t)).matches()) {
            int a = ObjectNames.find(m.group(1)), b = ObjectNames.find(m.group(2));
            if (a >= 0 && b >= 0 && a != b) return new SceneQuestion(Kind.RELATION, a, b, m.group(1), m.group(3) != null);
        }
        if ((m = WHERE.matcher(t)).matches()) return thing(Kind.WHERE, m);
        if ((m = PRESENT.matcher(t)).matches()) return thing(Kind.PRESENT, m);
        return null;
    }

    private static SceneQuestion thing(Kind k, Matcher m) { return new SceneQuestion(k, ObjectNames.find(m.group(1)), -1, m.group(1), m.group(2) != null); }

    /**
     * Whether this request is for the camera. With the camera open, any question the detector knows. With it closed, only
     * one that points at what is in front ("quantas pessoas tem aqui?") and names a known thing; "tem alguém aí?" is
     * usually said to the assistant and "onde está meu carro?" may be about something remembered, so neither opens it.
     */
    public boolean forCamera(boolean open) {
        boolean known = kind == Kind.IDENTIFY || kind == Kind.OVERVIEW || kind == Kind.COUNT_ALL || kind == Kind.NEAREST || kind == Kind.FARTHEST || kind == Kind.CHANGED || kind == Kind.POSTURE || a >= 0;
        if (open) return known;
        if (!pointed || !known || kind == Kind.CHANGED || kind == Kind.MOVEMENT) return false;
        return kind != Kind.PRESENT || !word.equals("alguem") && !word.equals("gente");
    }
}
