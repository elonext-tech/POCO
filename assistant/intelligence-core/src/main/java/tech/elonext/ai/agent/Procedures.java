package tech.elonext.ai.agent;

import tech.elonext.ai.storage.Db;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.regex.*;

/**
 * Procedural memory (objective 7, T31): named step lists the owner teaches in words ("quando eu disser modo foco,
 * silencia o som, abre o Spotify e coloca um timer de 25 minutos") and runs later by saying the name.
 *
 * <p>Every step must be an exact {@link DeviceCommands} command when it is taught, so a procedure never holds a
 * guess and never runs anything the owner could not have asked for directly. Steps that need a confirmation
 * (dialing, messages) are refused here: those are asked for at the moment, one by one. Teaching changes no
 * permission and no safety rule. Procedures are kept in {@code learned_skills} (kind {@code procedure}), so they show
 * in the learning list, can be rolled back there, and are erased with the rest of the personal data.
 *
 * <p>Voice transcripts have no commas, so the steps are found by segmentation: the shortest prefix that parses as a
 * command whose remainder also splits into commands, with connectives ("e", "depois", "em seguida") between them.
 */
public final class Procedures {
    public static final String KIND = "procedure";
    public static final int MAX = 30, MAX_STEPS = Planner.MAX_STEPS, MAX_NAME_WORDS = 6;

    public static final class Procedure {
        public final long id; public final String name; public final List<String> steps; public final long uses; public final boolean active;
        Procedure(long id, String name, List<String> steps, long uses) { this(id, name, steps, uses, true); }
        Procedure(long id, String name, List<String> steps, long uses, boolean active) { this.id = id; this.name = name; this.steps = Collections.unmodifiableList(steps); this.uses = uses; this.active = active; }
    }

    /** Outcome of a teaching attempt: either a stored procedure or the reason it was refused. */
    public static final class Taught {
        public final Procedure procedure; public final boolean replaced; public final String refusal;
        Taught(Procedure p, boolean replaced, String refusal) { procedure = p; this.replaced = replaced; this.refusal = refusal; }
    }

    private final Db db;
    private final LongSupplier clock;
    public Procedures(Db db, LongSupplier clock) { this.db = db; this.clock = clock; }

    static final Pattern TEACH = Pattern.compile("^(?:quando eu (?:disser|falar)|se eu (?:disser|falar)|sempre que eu (?:disser|falar)|(?:aprenda|aprende|crie|cria|grave|grava|salve|salva) (?:o |um )?procedimento(?: chamado)?) (.+)$");
    static final Pattern LIST = Pattern.compile("^(?:(?:quais|que) (?:sao )?(?:os )?(?:meus )?procedimentos(?: (?:voce|vc) (?:sabe|conhece|aprendeu|tem|guardou))?|(?:liste|lista|listar|mostre|mostra|mostrar)(?: os)?(?: meus)? procedimentos)$");
    static final Pattern FORGET = Pattern.compile("^(?:esquec[ae]|esqueca|apag[ae]|apagar|remov[ae]|remover|delet[ae]|deletar) (?:o )?procedimento (.{2,60})$");
    static final Pattern RUN = Pattern.compile("^(?:(?:faca|faz|fazer|execute|executa|executar|rode|roda|rodar|ative|ativa|ativar|inicie|inicia|iniciar|comece|comeca)(?: o| a)?(?: procedimento)? )?(.{2,60})$");
    static final Pattern LEAD = Pattern.compile("^(?:(?:e depois|depois disso|e em seguida|em seguida|e entao|e tambem|depois|entao|e|voce|vc|faca|faz|execute|executa|quero que voce|por favor) )+");
    static final Set<String> RESERVED = new HashSet<>(Arrays.asList("sim", "nao", "confirmo", "cancela", "cancelar", "pare", "para", "parar", "ok", "obrigado", "oi", "tchau"));

    /** Words that answer or stop something, and so can name nothing. */
    public static boolean reserved(String name) { return RESERVED.contains(name); }
    public static boolean isList(String norm) { return LIST.matcher(norm).matches(); }
    public static String forgetName(String norm) { Matcher m = FORGET.matcher(norm); return m.matches() ? m.group(1).trim() : null; }
    public static boolean looksLikeTeaching(String norm) { return TEACH.matcher(norm).matches(); }

    /** Splits the words after the trigger into a name and command steps; null when no split gives only commands. */
    static String[] nameAndSteps(String rest, Predicate<DeviceCommands.Command> usable) {
        String[] w = rest.trim().split(" +");
        for (int k = 1; k <= Math.min(MAX_NAME_WORDS, w.length - 1); k++) {
            List<String> steps = segment(w, k, usable);
            if (steps != null) {
                String[] out = new String[steps.size() + 1];
                out[0] = String.join(" ", Arrays.copyOfRange(w, 0, k));
                for (int i = 0; i < steps.size(); i++) out[i + 1] = steps.get(i);
                return out;
            }
        }
        return null;
    }

    /**
     * Shortest-first segmentation of w[from..] into exact device commands that {@code usable} accepts (the app checks
     * that an app to open is installed, so "abre o spotify e coloca …" can never become an app named "spotify e coloca
     * …"); null when impossible.
     */
    static List<String> segment(String[] w, int from, Predicate<DeviceCommands.Command> usable) {
        if (from >= w.length) return new ArrayList<>();
        for (int to = from + 1; to <= w.length; to++) {
            String piece = LEAD.matcher(String.join(" ", Arrays.copyOfRange(w, from, to))).replaceFirst("").trim();
            DeviceCommands.Command c = piece.isEmpty() ? null : DeviceCommands.parse(piece);
            if (c == null || !usable.test(c)) continue;
            List<String> rest = segment(w, to, usable);
            if (rest != null) { rest.add(0, piece); return rest.size() > MAX_STEPS ? null : rest; }
        }
        return null;
    }

    /**
     * Teaches from a normalized utterance. Returns null when it is not a teaching request at all.
     * @param usable whether a parsed step can run here (e.g. the app to open is installed)
     */
    public Taught teach(String norm, String source, Predicate<DeviceCommands.Command> usable) {
        Matcher m = TEACH.matcher(norm);
        if (!m.matches()) return null;
        String[] parts = nameAndSteps(m.group(1), usable);
        if (parts == null)
            return new Taught(null, false, "Não reconheci todos os passos como comandos do aparelho, com os aplicativos instalados. Diga, por exemplo: \"quando eu disser modo foco, silencia o som, abre o Spotify e coloca um timer de 25 minutos\". Até " + MAX_STEPS + " passos.");
        return create(parts[0], new ArrayList<>(Arrays.asList(parts).subList(1, parts.length)), source);
    }

    /**
     * Stores a procedure from steps already split (teaching, or a habit the owner accepted, T52). Every step must be an
     * exact, non-sensitive device command; the name must not be a command itself.
     */
    public Taught create(String name, List<String> steps, String source) { return create(name, steps, source, false, true); }

    /** @param sensitive accept steps that ask for the owner's confirmation at every use; {@code active} false keeps it off. */
    public Taught create(String name, List<String> steps, String source, boolean sensitive, boolean active) {
        name = name == null ? "" : name.trim();
        if (name.length() < 2 || name.length() > 60) return new Taught(null, false, "Dê ao procedimento um nome de 2 a 60 letras.");
        if (steps.isEmpty() || steps.size() > MAX_STEPS) return new Taught(null, false, "Um procedimento tem de 1 a " + MAX_STEPS + " passos.");
        for (String s : steps)
            if (DeviceCommands.parse(s) == null) return new Taught(null, false, "\"" + s + "\" não é um comando do aparelho que eu reconheça.");
        // "modo jogo" may be taught only as more than the mode it already is: the mode stays as one of the steps.
        DeviceCommands.Command own = DeviceCommands.parse(name);
        boolean mode = false;
        for (String s : steps) mode |= sensitive && own != null && own.kind == DeviceCommands.Kind.PROFILE && DeviceCommands.parse(s).kind == DeviceCommands.Kind.PROFILE;
        if (RESERVED.contains(name) || own != null && !mode)
            return new Taught(null, false, "\"" + name + "\" já é um comando; escolha outro nome para o procedimento.");
        for (String s : steps)
            if (!sensitive && DeviceCommands.parse(s).sensitive)
                return new Taught(null, false, "Ligar ou mandar mensagem não entra em procedimento: peça na hora, que eu confirmo com você.");
        final String key = name;
        final List<String> list = new ArrayList<>(steps);
        Procedure old = find(key);
        if (old == null && count() >= MAX) return new Taught(null, false, "Já guardei " + MAX + " procedimentos. Esqueça algum antes de criar outro.");
        long id = db.transaction(() -> {
            if (old != null) db.update("UPDATE learned_skills SET status = 'rolled_back' WHERE id = ?", old.id);
            return db.insert("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence) VALUES (?,?,?,?,?,?,?)",
                KIND, key, String.join("\n", list), active ? "active" : "paused", source, clock.getAsLong(), 1.0);
        });
        return new Taught(new Procedure(id, key, list, 0), old != null, null);
    }

    /** The active procedure whose name is the whole utterance, optionally after "faz/executa/ativa …". */
    public Procedure match(String norm) {
        Procedure p = find(norm);
        if (p != null) return p;
        Matcher m = RUN.matcher(norm);
        return m.matches() && !m.group(1).equals(norm) ? find(m.group(1)) : null;
    }

    public Procedure find(String name) {
        Db.Row r = db.first("SELECT id, key, payload, uses FROM learned_skills WHERE kind = ? AND key = ? AND status = 'active' ORDER BY id DESC", KIND, name.trim());
        return r == null ? null : new Procedure(r.num("id"), r.str("key"), new ArrayList<>(Arrays.asList(r.str("payload").split("\n"))), r.num("uses"));
    }

    public List<Procedure> list() {
        List<Procedure> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT id, key, payload, uses FROM learned_skills WHERE kind = ? AND status = 'active' ORDER BY key", KIND))
            out.add(new Procedure(r.num("id"), r.str("key"), new ArrayList<>(Arrays.asList(r.str("payload").split("\n"))), r.num("uses")));
        return out;
    }

    /** The ones the owner turned off too. */
    public List<Procedure> listAll() {
        List<Procedure> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT id, key, payload, uses, status FROM learned_skills WHERE kind = ? AND status IN ('active','paused') ORDER BY id", KIND))
            out.add(new Procedure(r.num("id"), r.str("key"), new ArrayList<>(Arrays.asList(r.str("payload").split("\n"))), r.num("uses"), "active".equals(r.str("status"))));
        return out;
    }

    /** By its name, on or off; the active one first when both exist. */
    public Procedure any(String name) {
        Procedure off = null;
        for (Procedure p : listAll()) if (p.name.equals(name.trim())) { if (p.active) return p; off = p; }
        return off;
    }

    public long count() { return db.count("SELECT COUNT(*) FROM learned_skills WHERE kind = ? AND status IN ('active','paused')", KIND); }

    public boolean forget(String name) {
        Procedure p = find(name);
        return p != null && db.update("UPDATE learned_skills SET status = 'rolled_back' WHERE id = ?", p.id) > 0;
    }

    /** True when some procedure already runs {@code steps} in this order, back to back. */
    public boolean covers(List<String> steps) {
        for (Procedure p : list())
            for (int i = 0; i + steps.size() <= p.steps.size(); i++)
                if (p.steps.subList(i, i + steps.size()).equals(steps)) return true;
        return false;
    }

    public void used(Procedure p) { db.update("UPDATE learned_skills SET uses = uses + 1 WHERE id = ?", p.id); }

    /** "silenciar o som; abrir spotify; …" — the steps as the owner will see them confirmed and run. */
    public static String describe(Procedure p) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < p.steps.size(); i++)
        {
            DeviceCommands.Command c = DeviceCommands.parse(p.steps.get(i));
            b.append(i == 0 ? "" : "; ").append(i + 1).append(") ").append(c == null ? p.steps.get(i) : c.describe());
        }
        return b.toString();
    }
}
