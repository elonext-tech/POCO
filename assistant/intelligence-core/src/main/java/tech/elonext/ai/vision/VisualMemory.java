package tech.elonext.ai.vision;

import tech.elonext.ai.util.Text;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the owner asks to be kept from something the camera has just seen (module 62). By default nothing is kept:
 * "guarda isso" stores the description, its context and its date as an ordinary memory (searchable, correctable,
 * erasable); only "guarda essa foto" also stores the picture, which the app seals and erases with that memory.
 */
public final class VisualMemory {
    private VisualMemory() {}

    /** Source of these memories, shown in the memory list and used to find them. */
    public static final String SOURCE = "visão:";
    /** How long after the look "guarda isso" still refers to it. */
    public static final long FRESH_MS = 10 * 60_000L;

    /** The app's side: keeps one picture for a memory, sealed on the phone, and drops it when the memory goes. */
    public interface Pictures {
        /** Takes and seals a new picture if the camera is still open; the last one was already discarded. */
        boolean keep(long memory);
        boolean has(long memory);
        void drop(long memory);
    }

    public enum Kind { KEEP, KEEP_PICTURE, RECALL, FORGET }
    public static final class Ask {
        public final Kind kind; public final String label;
        Ask(Kind k, String l) { kind = k; label = l; }
    }

    private static final String KEEP = "(?:guard[ae]|guardar|lembr[ae]|memoriz[ae]|salv[ae]|grav[ae]|registr[ae]|anot[ae])", OPEN = "^(?:(?:pode|por favor|entao|ok|isso|beleza) )*",
        WHAT = "(?:(?:d)?isso|(?:d)?isto|(?:o|do) que (?:voce|vc|tu) (?:viu|ta vendo|esta vendo|leu)|(?:d)?ess[ea] (?:objeto|coisa|descricao|texto|lugar)|(?:d)?est[ea] (?:objeto|coisa|texto|lugar))",
        PIC = "(?:ess[ea]|est[ea]|a|uma) (?:foto|imagem)", LABEL = "(?:(?: aqui| ai)? ?(?:como|com o nome(?: de)?|que (?:e|eh)|e (?:o|a) nome (?:e|eh)) (?:sendo )?(.{2,60}))?", END = "(?: (?:na memoria|pra mim|para mim|por favor|pra depois))?$";
    private static final Pattern KEEP_THAT = Pattern.compile(OPEN + KEEP + " " + WHAT + LABEL + END), KEEP_PIC = Pattern.compile(OPEN + KEEP + " " + PIC + LABEL + END),
        THIS_IS = Pattern.compile("^(?:isso|isto|ess[ea]|est[ea]) (?:aqui )?(?:e|eh) ((?:o |a |um |uma )?(?:meu |minha |nosso |nossa )?.{2,60}?),? (?:e )?" + KEEP + "(?: (?:isso|a foto|a imagem))?" + END),
        SEEN = Pattern.compile("^(?:me (?:diz|fala|mostra|lembra) )?(?:o )?que (?:foi que )?(?:(?:voce|vc|tu) (?:ja )?(?:viu|guardou (?:do que viu|das? (?:imagens|fotos|camera)))|(?:eu )?(?:te )?mostrei(?: (?:pra|para|a) (?:voce|vc))?)(?: (?:com a|pela|na) camera)?(?: .{0,30})?$"
            + "|^(?:quais|que|mostr[ae]|list[ae]) (?:as )?(?:imagens|fotos|memorias visuais)(?: (?:que )?(?:voce|vc) guardou| guardadas)?$"),
        DROP = Pattern.compile("^(?:apag[ae]|esquec[ae]|exclu[ai]|delet[ae]|remov[ae]) (?:tod[ao]s )?(?:(?:as|minhas|as minhas|tuas|suas) )?(?:(?:imagens|fotos) (?:que (?:voce|vc) )?guard(?:ou|adas)|memorias visuais|(?:tudo )?(?:o )?que (?:voce|vc) (?:viu|guardou)(?: (?:com a|pela|na|da) camera| (?:das|nas) (?:imagens|fotos))?)$");

    /** @param fresh something was seen a moment ago, so "guarda isso" means it; without it only recall and erasing match. */
    public static Ask parse(String norm, boolean fresh) {
        if (norm == null) return null;
        String t = Text.fold(norm).replaceAll("[,.!?:]+", " ").replaceAll("\\s+", " ").trim();
        if (DROP.matcher(t).matches()) return new Ask(Kind.FORGET, null);
        Matcher m = KEEP_PIC.matcher(t);
        if (fresh && m.matches()) return new Ask(Kind.KEEP_PICTURE, label(m.group(1)));
        if (fresh && (m = KEEP_THAT.matcher(t)).matches()) return new Ask(Kind.KEEP, label(m.group(1)));
        if (fresh && (m = THIS_IS.matcher(t)).matches()) return new Ask(t.matches(".* (?:a foto|a imagem)$") ? Kind.KEEP_PICTURE : Kind.KEEP, label(m.group(1)));
        return SEEN.matcher(t).matches() ? new Ask(Kind.RECALL, null) : null;
    }

    private static String label(String s) {
        if (s == null) return null;
        s = s.replaceAll("^(?:o|a|um|uma) ", "").trim();
        return s.isEmpty() ? null : s;
    }
}
