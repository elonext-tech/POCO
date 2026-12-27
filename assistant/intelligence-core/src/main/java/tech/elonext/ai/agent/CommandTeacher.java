package tech.elonext.ai.agent;

import tech.elonext.ai.agent.DeviceCommands.Command;
import tech.elonext.ai.agent.DeviceCommands.Kind;

import java.util.*;
import java.util.function.Predicate;
import java.util.regex.*;

/**
 * Reads a command the owner is teaching (module 76): the words that will call it and what it does, step by step. A step
 * that is clear but lacks one thing ("ajusta o volume") becomes a question instead of a refusal. Only commands the
 * phone tools already know count as steps; nothing is guessed and nothing is stored here.
 */
public final class CommandTeacher {
    private CommandTeacher() {}

    /** One step: an exact command, or a command waiting for {@link #ask}, whose answer goes after {@link #prefix}. */
    public static final class Part {
        public final String text, ask, prefix;
        public Part(String text, String ask, String prefix) { this.text = text; this.ask = ask; this.prefix = prefix; }
        public boolean missing() { return ask != null; }
        @Override public String toString() { return missing() ? prefix + "?" : text; }
    }

    /** What the owner said: the name (null when it was not said) and the steps (null when none were recognized). */
    public static final class Lesson {
        public final String name; public final List<Part> parts;
        /** The words after the name that are not a command, when that is what stopped the lesson. */
        public final String unknown;
        Lesson(String name, List<Part> parts, String unknown) { this.name = name; this.parts = parts; this.unknown = unknown; }
    }

    private static final Pattern BY_PHRASE = Pattern.compile("^(?:(?:aprende|aprenda|guarda|guarde|grava|grave|anota|anote)(?: isso| ai| uma coisa| um comando)?[ :,]+)?(?:quando|sempre que|toda vez que|se) eu (?:te )?(?:falar|disser|pedir|mandar|gritar|escrever)(?: assim| so)? (.+)$");
    private static final Pattern BY_NAME = Pattern.compile("^(?:(?:quero|vou|deixa eu) (?:te )?ensinar|me deixa te ensinar|aprende|aprenda|cria|crie|criar|grava|grave|salva|salve|guarda|guarde|inventa|invente)(?: (?:o|a|um|uma|esse|essa|este|esta))?(?: novo| nova)?"
        + " (?:comando|atalho|procedimento|habilidade)(?: novo| nova)?(?: (?:chamad[oa]|de nome|com o nome(?: de)?|para))?(?: (.+))?$");
    /** "quando eu falar com meu chefe …" and "quando eu disser que sim …" tell something; they teach no command. */
    private static final Pattern NOT_NAME = Pattern.compile("^(?:com|sobre|de|do|da|em|no|na|mais|menos|que|para|a|o que|isso|algo|alguma coisa)\\b.*");

    private static final Pattern VOLUME = Pattern.compile("^(?:ajust[ae]|ajustar|mud[ae]|mudar|mex[ae]|mexer|regul[ae]|regular|coloc[ae]|coloque|colocar|bot[ae]|poe|deix[ae]|arrum[ae]|defin[ae])(?: n?o)? (?:volume|som)$");
    private static final Pattern TIMER = Pattern.compile("^(?:coloc[ae]|coloque|colocar|cri[ae]|criar|inici[ae]|iniciar|bot[ae]|marc[ae]|marque|program[ae]|lig[ae]|ligue)(?: um| o)? (?:timer|temporizador|cronometro)$");
    private static final Pattern ALARM = Pattern.compile("^(?:coloc[ae]|coloque|colocar|cri[ae]|criar|bot[ae]|marc[ae]|marque|program[ae]|ativ[ae]|defin[ae])(?: um| o)? (?:alarme|despertador)$");
    private static final Pattern APP = Pattern.compile("^(?:abr[ae]|abrir)(?: (?:o|a|um|uma))? (?:app|aplicativo|jogo)$");

    /** Null when the owner is not teaching a command. */
    public static Lesson read(String norm, Predicate<Command> usable) {
        Matcher m = BY_PHRASE.matcher(norm);
        String rest;
        if (m.matches()) {
            rest = m.group(1).trim();
            if (NOT_NAME.matcher(rest).matches() || norm.matches(".* (?:quero dizer|significa|e o mesmo que|entenda|estou dizendo|to dizendo) .*")) return null;
        } else {
            if (!(m = BY_NAME.matcher(norm)).matches()) return null;
            rest = m.group(1) == null ? "" : m.group(1).trim();
        }
        rest = rest.replaceAll("^[\"' :,]+", "");
        if (rest.isEmpty()) return new Lesson(null, null, null);
        String[] w = rest.split(" +");
        for (int pass = 0; pass < 3; pass++)
            for (int k = 1; k <= Math.min(Procedures.MAX_NAME_WORDS, w.length - 1); k++) {
                List<Part> parts = split(w, k, usable, pass);
                if (parts != null && !parts.isEmpty()) return new Lesson(name(w, k), parts, null);
            }
        // No command found: a short sentence is just the name; a longer one has something that is not a command.
        int verb = -1;
        for (int i = 1; i < w.length && verb < 0; i++) if (w[i].matches("(?:abr|lig|deslig|aument|diminu|toc|manda|coloc|bot|faz|faca|ajust|silenc|paus|cri|mostr|poe|acend|apag|busc|procur|pesquis)[a-z]*")) verb = i;
        return verb < 0 && w.length <= 4 ? new Lesson(name(w, w.length), null, null) : new Lesson(name(w, Math.max(1, verb)), null, String.join(" ", Arrays.copyOfRange(w, Math.max(1, verb), w.length)));
    }

    /** The steps in words said on their own ("abre o Spotify e ajusta o volume"), or null. */
    public static List<Part> steps(String norm, Predicate<Command> usable) {
        String[] w = norm.trim().split(" +");
        for (int pass = 0; pass < 3; pass++) {
            List<Part> p = split(w, 0, usable, pass);
            if (p != null && !p.isEmpty()) return p;
        }
        return null;
    }

    static String name(String[] w, int k) { return String.join(" ", Arrays.copyOf(w, k)).replaceAll("^[\"' ]+|[\"' :,.;]+$", "").replaceAll(" (?:ai|entao|voce|vc)$", ""); }

    /** Shortest-first, like {@link Procedures#segment}. Pass 0 takes exact commands only, 1 also gaps, 2 also apps not found. */
    private static List<Part> split(String[] w, int from, Predicate<Command> usable, int pass) {
        if (from >= w.length) return new ArrayList<>();
        for (int to = from + 1; to <= w.length; to++) {
            String piece = String.join(" ", Arrays.copyOfRange(w, from, to)).replaceAll("^[ ,;:]+|[ ,;:.\"]+$", "");
            piece = Procedures.LEAD.matcher(piece).replaceFirst("").trim();
            Part p = piece.isEmpty() ? null : part(piece, usable, pass, to == w.length || w[to].equals("e") || w[to - 1].endsWith(",") || w[to].equals("depois"));
            if (p == null) continue;
            List<Part> rest = split(w, to, usable, pass);
            if (rest != null) { rest.add(0, p); return rest.size() > Procedures.MAX_STEPS ? null : rest; }
        }
        return null;
    }

    private static Part part(String piece, Predicate<Command> usable, int pass, boolean ends) {
        Command c = DeviceCommands.parse(piece);
        if (c != null && c.kind != Kind.EXPLAIN && usable.test(c)) return new Part(piece, null, null);
        if (pass == 0) return null;
        if (VOLUME.matcher(piece).matches()) return new Part(piece, "Volume em quanto? Diga de 0 a 100.", "volume em ");
        if (TIMER.matcher(piece).matches()) return new Part(piece, "Timer de quanto tempo?", "timer de ");
        if (ALARM.matcher(piece).matches()) return new Part(piece, "Alarme para que horas?", "cria um alarme para ");
        if (APP.matcher(piece).matches()) return new Part(piece, "Qual aplicativo eu abro?", "abre o ");
        if (c != null && c.kind == Kind.EXPLAIN && c.arg("ask") != null) return new Part(piece, c.arg("text"), c.arg("ask"));
        if (pass == 2 && ends && c != null && c.kind == Kind.OPEN_APP && !c.arg("app").contains(" e "))
            return new Part(piece, "Não achei \"" + c.arg("app") + "\" entre os seus aplicativos. Qual é o nome dele?", "abre o ");
        return null;
    }

    /** The step completed by the owner's answer; null when the answer does not complete it. */
    public static Part fill(Part gap, String answer, Predicate<Command> usable) {
        String a = answer.trim().replaceAll("[.!]+$", "");
        String bare = a.replaceFirst("^(?:e |pode ser |deixa |deixe |coloca |quero |uns |umas )+", "").replaceFirst("^(?:em|no|na|ao|para|pro|ate|de|o|a|as) ", "");
        if (gap.prefix.startsWith("volume") && bare.matches("mudo|mutado|sem som|silencioso|silenciado|zerado")) return new Part("silencia o som", null, null);
        for (String t : new String[] {gap.prefix + a, gap.prefix + bare, gap.prefix + bare + (gap.prefix.startsWith("timer") ? " minutos" : " horas"), a}) {
            Command c = DeviceCommands.parse(t);
            // A whole command as the answer counts only when it is the one that was missing ("volume em 40", never "abre o zap").
            if (c != null && c.kind != Kind.EXPLAIN && usable.test(c) && (!t.equals(a) || c.kind == kind(gap))) return new Part(t, null, null);
        }
        return null;
    }

    private static Kind kind(Part gap) { return gap.prefix.startsWith("volume") ? Kind.VOLUME : gap.prefix.startsWith("timer") ? Kind.TIMER : gap.prefix.contains("alarme") ? Kind.ALARM : gap.prefix.startsWith("abre") ? Kind.OPEN_APP : null; }
}
