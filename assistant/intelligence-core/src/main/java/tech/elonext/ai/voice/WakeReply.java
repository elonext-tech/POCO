package tech.elonext.ai.voice;

import tech.elonext.ai.context.Personality;

import java.util.*;

/**
 * The short words said when the owner calls ("Fala, senhor.") and when an order starts to be carried out ("Pode deixar.").
 * Never the same twice in a row, and the treatment only now and then. Accepting an order never says that it is done:
 * the result comes after it, from whoever carried it out.
 */
public final class WakeReply {
    /** {t} takes ", senhor" or nothing. */
    private static final String[] USUAL = {"Fala{t}.", "À disposição{t}.", "Pois não{t}?", "Manda, estou ouvindo.", "Pode falar{t}.", "O que vamos resolver{t}?", "Estou aqui{t}.", "Diga{t}."};
    private static final String[] CLOSE = {"Oi{t}, estou aqui.", "Fala{t}.", "Pode falar{t}.", "Que bom te ouvir{t}.", "Estou com você{t}.", "Me conta{t}."};
    private static final String[] FUNNY = {"Fala{t}, qual é a missão?", "Chamou{t}? Cheguei.", "Manda, estou ouvindo.", "Presente{t}!", "Pode falar{t}.", "Lá vem coisa boa{t}."};
    private static final String[] FORMAL = {"Pois não{t}?", "À disposição{t}.", "Pode falar{t}.", "Em que posso ajudar{t}?"};
    private static final String[] GAME = {"Na escuta{t}.", "Bora{t}.", "Fala{t}, qual é a jogada?", "Pronto pra partida{t}.", "Manda{t}."};
    private static final String[] SHORT = {"Sim?", "Diga.", "Ouvindo."};

    private static final String[] ACCEPT = {"Pode deixar{t}.", "É pra já{t}.", "Deixa comigo{t}.", "Agora mesmo{t}."};
    private static final String[] ACCEPT_FORMAL = {"Pois não{t}.", "Agora mesmo{t}.", "Pode deixar{t}."};
    private static final String[] ACCEPT_FUNNY = {"Missão aceita{t}.", "Deixa comigo{t}.", "É pra já{t}.", "Pode deixar{t}."};

    private final Random random;
    private String lastCall = "", lastAccept = "";
    private boolean treated;

    public WakeReply(Random random) { this.random = random; }
    public WakeReply() { this(new Random()); }

    /** Said when only the name was heard. */
    public synchronized String called(Personality p) {
        String[] own = p.wakeReplies.toArray(new String[0]);
        return lastCall = pick(own.length > 0 ? own : ready(p.profile), p, lastCall);
    }

    /** Said when an order starts; "" for who wants only the result. */
    public synchronized String accepted(Personality p) {
        switch (p.profile) {
            case MINIMAL: return "";
            case EXECUTIVE: return lastAccept = pick(ACCEPT_FORMAL, p, lastAccept);
            case HUMOR: case GAMER: return lastAccept = pick(ACCEPT_FUNNY, p, lastAccept);
            default: return lastAccept = pick(ACCEPT, p, lastAccept);
        }
    }

    private static String[] ready(Personality.Profile f) {
        switch (f) {
            case COMPANION: case AFFECTION: return CLOSE;
            case HUMOR: return FUNNY;
            case EXECUTIVE: return FORMAL;
            case GAMER: return GAME;
            case MINIMAL: return SHORT;
            default: return USUAL;
        }
    }

    private String pick(String[] from, Personality p, String last) {
        String s = last;
        for (int i = 0; i < 12 && s.equals(last); i++) s = fill(from[random.nextInt(from.length)], p);
        // One phrase of the owner's own is all there is: said again.
        return s;
    }

    private String fill(String phrase, Personality p) {
        String t = "";
        if (phrase.contains("{t}")) {
            List<String> names = !p.treatments.isEmpty() ? p.treatments : p.ownerTreatment.isEmpty() ? Collections.<String>emptyList() : Collections.singletonList(p.ownerTreatment);
            if (!names.isEmpty() && (!treated || random.nextInt(3) > 0)) t = ", " + names.get(random.nextInt(names.size()));
            treated = !t.isEmpty();
        }
        String s = phrase.replace("{t}", t).trim();
        return s.matches(".*[.!?…]$") ? s : s + ".";
    }
}
