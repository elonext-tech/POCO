package tech.elonext.ai.memory;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/**
 * What kind of memory a statement is (homologação 2026-12-21: the owner's name was stored as a preference and
 * preferences as episodes). Six categories, decided by rules over the structured fact and the owner's own words:
 * <ul>
 *   <li>IDENTITY: who the owner is (name, nickname, age, birthday, birthplace, nationality, pronouns);</li>
 *   <li>PREFERENCE: likes, dislikes, favorites;</li>
 *   <li>PROCEDURE: how something is done ("para ligar o ar, primeiro …", "sempre que chover, …");</li>
 *   <li>EPISODE: something that happened at a time ("ontem fui ao médico");</li>
 *   <li>FACT: lasting facts about the owner or people in their life (address, work, relatives);</li>
 *   <li>KNOWLEDGE: general statements not about the owner.</li>
 * </ul>
 * The category also fixes the storage layer, so the two can no longer disagree.
 */
public final class MemoryTaxonomy {
    private MemoryTaxonomy() {}

    public enum Category {
        IDENTITY("Identidade"), PREFERENCE("Preferência"), FACT("Fato pessoal"), EPISODE("Episódio"), PROCEDURE("Procedimento"), KNOWLEDGE("Conhecimento");
        public final String label;
        Category(String l) { label = l; }
        public static Category parse(String s) {
            if (s == null) return null;
            try { return valueOf(s); } catch (IllegalArgumentException e) { return null; }
        }
    }

    public static Layer layerOf(Category c) {
        switch (c) {
            case PREFERENCE: return Layer.PREFERENCE;
            case EPISODE: return Layer.EPISODIC;
            case PROCEDURE: return Layer.PROCEDURAL;
            default: return Layer.SEMANTIC;
        }
    }

    static final Set<String> IDENTITY_ATTRS = new HashSet<>(Arrays.asList("nome", "nome completo", "sobrenome", "apelido", "idade",
        "aniversario", "data de nascimento", "nascimento", "naturalidade", "nacionalidade", "pronome", "pronomes", "genero", "nome social"));
    static final Pattern IDENTITY_TEXT = Pattern.compile("^(?:eu )?(?:me chamo|meu nome (?:completo )?e|meu apelido e|pode me chamar de|me chame de|tenho \\d{1,3} anos|nasci (?:em|no dia|dia|na|no)|meu aniversario e|sou (?:brasileir[oa]|haitian[oa]|frances[a]?|american[oa]))\\b.*");
    static final Pattern PREFERENCE_TEXT = Pattern.compile("^(?:eu )?(?:nao |realmente |muito |tambem )?(?:gosto|adoro|amo|curto|prefiro|detesto|odeio|sou fa|torco|nao suporto|nao curto)\\b.*"
        + "|.*\\b(?:favorit[oa]s?|preferid[oa]s?|predilet[oa]s?)\\b.*|^(?:meu|minha) (?:time|banda|cantor[a]?|estilo|comida|bebida|cor|musica|filme|serie|livro|jogo)\\b.*");
    static final Pattern PREFERENCE_ANYWHERE = Pattern.compile(".*\\b(?:eu |nao )?(?:gosto|adoro|curto|prefiro|detesto|odeio) (?:de|do|da|dos|das|muito|mais|quando|que|bastante)\\b.*");
    /** Attributes that make a statement about a person a personal fact; other "X de Y é Z" statements are general knowledge. */
    static final Pattern PERSONAL_ATTR = Pattern.compile("(?:aniversario|telefone|celular|numero|endereco|email|e mail|idade|nome|apelido|profissao|trabalho|emprego|esposa|marido|namorad[oa]|filh[oa]s?|mae|pai|irma[o]?|av[oó]|tio|tia|prim[oa]|cachorro|gato|carro|moto|casa|medico|dentista|aniversario de casamento|tipo sanguineo|alergia|.*gosto.*|.*favorit.*|.*preferid.*)");
    static final Pattern PREFERENCE_ATTR = Pattern.compile(".*(?:favorit|preferid|predilet|prefer|gosta de|nao gosta de|time|estilo musical).*");
    static final Pattern PROCEDURE_TEXT = Pattern.compile("^(?:para|pra) [a-z].{2,}?(?:,| primeiro | tem que | basta | e so | precisa ).*|^(?:sempre que|toda vez que|quando) .+, .+|.*\\bpasso a passo\\b.*|^primeiro .+ depois .+|^(?:o |a )?(?:jeito|forma|maneira|modo) de .+");
    static final Pattern EPISODE_TEXT = Pattern.compile(".*\\b(?:hoje|ontem|anteontem|semana passada|mes passado|ano passado|nesse fim de semana|neste fim de semana|no fim de semana|hoje cedo|agora ha pouco|mais cedo|no domingo|na segunda|na terca|na quarta|na quinta|na sexta|no sabado|em (?:19|20)\\d{2}|no dia \\d{1,2})\\b.*"
        + "|^(?:eu )?(?:fui|comprei|vi|conheci|encontrei|tive|fiz|viajei|estive|almocei|jantei|paguei|recebi|perdi|ganhei|esqueci|liguei)\\b.*");
    static final Pattern FIRST_PERSON = Pattern.compile(".*\\b(?:eu|meu|minha|meus|minhas|mim|comigo|me)\\b.*");

    /** Category of a fact: the structured key first, then the owner's words. */
    public static Category classify(String entity, String attribute, String text) {
        String f = Text.foldSameLength(text == null ? "" : text).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9, ]", " ").replaceAll("\\s+", " ").replace(" ,", ",").trim();
        String attr = attribute == null ? null : Text.fold(attribute).trim();
        boolean user = entity != null && Text.fold(entity).startsWith("usuario");
        if (user && attr != null && IDENTITY_ATTRS.contains(attr)) return Category.IDENTITY;
        if (IDENTITY_TEXT.matcher(f).matches()) return Category.IDENTITY;
        if (attr != null && PREFERENCE_ATTR.matcher(attr).matches()) return Category.PREFERENCE;
        if (PREFERENCE_TEXT.matcher(f).matches() || PREFERENCE_ANYWHERE.matcher(f).matches()) return Category.PREFERENCE;
        if (PROCEDURE_TEXT.matcher(f).matches()) return Category.PROCEDURE;
        if (EPISODE_TEXT.matcher(f).matches()) return Category.EPISODE;
        if (user || FIRST_PERSON.matcher(f).matches()) return Category.FACT;
        if (entity != null && attr != null && PERSONAL_ATTR.matcher(attr).matches()) return Category.FACT;
        return Category.KNOWLEDGE;
    }

    /**
     * Confidence from evidence, not a fixed percentage: Laplace's rule of succession over how many times the owner
     * stated or confirmed the value and how many times it was contradicted. One statement gives 2/3, a confirmation
     * 3/4, three statements 4/5; each contradiction pulls it down. A value that came from another app through the
     * Neural Bridge counts as half a statement until the owner confirms it.
     */
    public static double confidence(double confirmations, int contradictions) {
        return (confirmations + 1) / (confirmations + contradictions + 2);
    }
}
