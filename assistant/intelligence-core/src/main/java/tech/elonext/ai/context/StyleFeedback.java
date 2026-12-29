package tech.elonext.ai.context;

import java.util.regex.*;

/**
 * Adaptive personality (objective 19, T33): the owner's own words about how the answers should be from now on
 * ("responda mais curto", "pode ser mais formal", "sem piadas"). Exact patterns over the normalized text, so a request
 * to summarize one answer ("resuma isso") or an ordinary sentence never changes the style. Each match moves one setting
 * one step; the change is announced, reversible ("volte ao estilo anterior") and visible in Ajustes. Only formality,
 * humor and length move: safety rules, permissions and the name are never touched here.
 */
public final class StyleFeedback {
    public enum Dimension { LENGTH, FORMALITY, HUMOR }

    public static final class Change {
        public final Dimension dimension; public final int delta;
        Change(Dimension d, int delta) { dimension = d; this.delta = delta; }
    }

    private StyleFeedback() {}

    static final String FROM_NOW = "(?: (?:daqui (?:pra|para) frente|a partir de agora|de agora em diante|por favor|sempre))?";
    static final String YOU = "(?:(?:voce|vc) )?(?:pode |poderia |podia )?";
    static final Pattern SHORTER = Pattern.compile("^" + YOU + "(?:respond[ae]|responder|fal[ae]|falar|escrev[ae]|escrever|seja|ser)(?: de forma| de um jeito)? (?:mais curt[oa]s?|mais brev[ee]s?|menos|mais diret[oa]s?|mais objetiv[oa]s?|mais resumid[oa]s?)" + FROM_NOW + "$"
        + "|^(?:suas |as )?respostas (?:estao |tao |sao )?(?:muito |longas demais|grandes demais|compridas demais)(?:longas|grandes|compridas)?" + FROM_NOW + "$"
        + "|^(?:quero |prefiro )?respostas mais (?:curtas|breves|diretas|objetivas|resumidas)" + FROM_NOW + "$|^(?:fala|fale) menos" + FROM_NOW + "$");
    static final Pattern LONGER = Pattern.compile("^" + YOU + "(?:respond[ae]|responder|escrev[ae]|escrever|seja|ser)(?: com)? (?:mais detalhad[oa]s?|mais complet[oa]s?|mais detalhes|com mais detalhes)" + FROM_NOW + "$"
        + "|^(?:suas |as )?respostas (?:estao |tao |sao )?(?:muito )?(?:curtas|secas|resumidas) demais" + FROM_NOW + "$"
        + "|^(?:quero |prefiro )?respostas mais (?:detalhadas|completas|longas)" + FROM_NOW + "$");
    static final Pattern FORMAL = Pattern.compile("^" + YOU + "(?:fal[ae]|falar|respond[ae]|responder|seja|ser|escrev[ae]|escrever)(?: de (?:forma|um jeito|modo))? mais (?:formal|serio|educado|profissional)" + FROM_NOW + "$");
    static final Pattern CASUAL = Pattern.compile("^" + YOU + "(?:fal[ae]|falar|respond[ae]|responder|seja|ser|escrev[ae]|escrever)(?: de (?:forma|um jeito|modo))? (?:mais (?:informal|descontraid[oa]|leve|natural)|menos formal)" + FROM_NOW + "$"
        + "|^(?:nao precisa|nao precisa ser) (?:ser )?(?:tao )?formal" + FROM_NOW + "$");
    static final Pattern NO_HUMOR = Pattern.compile("^(?:sem (?:piadas?|brincadeiras?|gracinhas?|humor)|(?:para|pare) (?:de|com as) (?:piadas?|brincadeiras?|gracinhas?)|(?:nao|nada de) (?:faca|faz|fazer) (?:piadas?|brincadeiras?)|menos (?:piadas?|brincadeiras?|humor))" + FROM_NOW + "$");
    static final Pattern MORE_HUMOR = Pattern.compile("^" + YOU + "(?:brinc[ae]r?|fazer piadas?|faz(?:er)? (?:mais )?piadas?|ter mais humor|ser mais engracad[oa]|usar mais humor)(?: mais)?" + FROM_NOW + "$|^mais (?:humor|piadas?)" + FROM_NOW + "$");
    static final Pattern UNDO = Pattern.compile("^(?:volt[ae]|voltar|retorn[ae]) (?:ao|para o|pro) (?:estilo|jeito) (?:anterior|de antes)$|^(?:desfaz[ae]?|desfazer|desfaca) (?:a )?(?:ultima )?mudanca (?:de|do) (?:estilo|jeito)$");

    public static Change parse(String norm) {
        if (SHORTER.matcher(norm).matches()) return new Change(Dimension.LENGTH, -1);
        if (LONGER.matcher(norm).matches()) return new Change(Dimension.LENGTH, +1);
        if (FORMAL.matcher(norm).matches()) return new Change(Dimension.FORMALITY, +1);
        if (CASUAL.matcher(norm).matches()) return new Change(Dimension.FORMALITY, -1);
        if (NO_HUMOR.matcher(norm).matches()) return new Change(Dimension.HUMOR, -2);
        if (MORE_HUMOR.matcher(norm).matches()) return new Change(Dimension.HUMOR, +1);
        return null;
    }

    public static boolean isUndo(String norm) { return UNDO.matcher(norm).matches(); }

    /** The new personality, or null when the setting is already at that end. Copies; never edits {@code p}. */
    public static Personality apply(Personality p, Change c) {
        Personality n = Personality.fromMap(p.toMap());
        int before, after;
        switch (c.dimension) {
            case LENGTH: before = n.length; n.length = clamp(n.length + c.delta); after = n.length; break;
            case FORMALITY: before = n.formality; n.formality = clamp(n.formality + c.delta); after = n.formality; break;
            default: before = n.humor; n.humor = clamp(n.humor + c.delta); after = n.humor; break;
        }
        n.profile = Personality.Profile.CUSTOM;   // a detail of the owner's own: the ready manner no longer describes it
        return before == after ? null : n;
    }

    /** "respostas curtas e diretas" — what the setting now means, for the confirmation. */
    public static String describe(Personality p, Dimension d) {
        switch (d) {
            case LENGTH: return p.length == 0 ? "respostas curtas e diretas" : p.length == 2 ? "respostas completas e detalhadas" : "respostas de tamanho médio";
            case FORMALITY: return p.formality == 0 ? "um jeito descontraído" : p.formality == 2 ? "um jeito formal" : "um jeito natural e educado";
            default: return p.humor == 0 ? "sem humor" : p.humor == 2 ? "com humor leve quando couber" : "com humor discreto e raro";
        }
    }

    private static int clamp(int v) { return Math.max(0, Math.min(2, v)); }
}
