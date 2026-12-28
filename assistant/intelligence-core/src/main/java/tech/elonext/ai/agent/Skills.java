package tech.elonext.ai.agent;

import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Json;

import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * One manager for everything the owner taught (module 77): commands called by a phrase ({@link Procedures}) and
 * routines started by a time or an event ({@link Routines}). Turning on and off, trying without doing, history, earlier
 * versions, what each one needs, and a JSON file to take them elsewhere. A skill is a list of the phone tools already
 * registered; it never holds code. What comes from a file is checked whole and stays off until the owner turns it on.
 */
public final class Skills {
    public static final String FORMAT = "elonext-skills";
    public static final int VERSION = 1, MAX_FILE = 64 * 1024, KEEP_VERSIONS = 10;

    public static final class Skill {
        public final long id; public final boolean routine, active; public final String name, trigger; public final List<String> steps; public final long uses;
        final String key, payload;
        Skill(long id, boolean routine, String name, String trigger, List<String> steps, boolean active, long uses, String key, String payload) {
            this.id = id; this.routine = routine; this.name = name; this.trigger = trigger; this.steps = steps; this.active = active; this.uses = uses; this.key = key; this.payload = payload;
        }
    }

    public static final class Imported {
        public final List<String> added, skipped; public final String error;
        Imported(List<String> added, List<String> skipped, String error) { this.added = added; this.skipped = skipped; this.error = error; }
    }

    private final Db db;
    private final LongSupplier clock;
    private final Procedures procedures;
    private final Routines routines;

    public Skills(Db db, LongSupplier clock, Procedures procedures, Routines routines) { this.db = db; this.clock = clock; this.procedures = procedures; this.routines = routines; }

    /** Commands first, then routines, in the order they were taught; the position + 1 is the number the owner says. */
    public List<Skill> list() {
        List<Skill> out = new ArrayList<>();
        for (Procedures.Procedure p : procedures.listAll())
            out.add(new Skill(p.id, false, p.name, "quando você disser \"" + p.name + "\"", p.steps, p.active, p.uses, p.name, String.join("\n", p.steps)));
        int n = 0;
        for (Routines.Routine r : routines.list()) {
            n++;
            boolean manual = r.trigger.type == Routines.Type.MANUAL;
            out.add(new Skill(r.id, true, manual ? r.trigger.arg : "rotina " + n, r.trigger.describe(), routines.stepsOf(r), r.active, r.uses, r.trigger.spec(), r.procedure != null ? "proc:" + r.procedure : String.join("\n", r.steps)));
        }
        return out;
    }

    /** By name, by "rotina 2", or by its number in the list. */
    public Skill find(String said) {
        String s = said.trim();
        List<Skill> all = list();
        for (Skill k : all) if (k.name.equals(s)) return k;
        if (s.matches("\\d{1,2}")) { int n = Integer.parseInt(s); return n >= 1 && n <= all.size() ? all.get(n - 1) : null; }
        return null;
    }

    public Skill byId(long id) { for (Skill k : list()) if (k.id == id) return k; return null; }

    /** "abrir o Free Fire e deixar o volume em 40%" */
    public static String words(List<String> steps) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) b.append(i == 0 ? "" : i == steps.size() - 1 ? " e " : ", ").append(word(steps.get(i)));
        return b.toString();
    }

    static String word(String step) {
        if (Routines.isNotice(step)) return Routines.describeNotice(step);
        DeviceCommands.Command c = DeviceCommands.parse(step);
        return c == null ? step : c.describe();
    }

    public boolean setActive(Skill s, boolean on) {
        return db.update("UPDATE learned_skills SET status = ? WHERE id = ? AND status IN ('active','paused')", on ? "active" : "paused", s.id) > 0;
    }

    /** Out of use, not out of the record: the learning list can still show it was there. */
    public boolean forget(Skill s) { return db.update("UPDATE learned_skills SET status = 'rolled_back' WHERE id = ? AND status IN ('active','paused')", s.id) > 0; }

    // ------------------------------------------------------------------ versions

    /** Keeps the present form of a skill before it changes. */
    public void keep(long id, String reason) {
        Db.Row r = db.first("SELECT key, payload FROM learned_skills WHERE id = ?", id);
        if (r == null) return;
        db.insert("INSERT INTO skill_versions(skill, key, payload, at, reason) VALUES (?,?,?,?,?)", id, r.str("key"), r.str("payload"), clock.getAsLong(), reason);
        db.update("DELETE FROM skill_versions WHERE skill = ? AND id NOT IN (SELECT id FROM skill_versions WHERE skill = ? ORDER BY id DESC LIMIT " + KEEP_VERSIONS + ")", id, id);
    }

    public int versions(long id) { return (int) db.count("SELECT COUNT(*) FROM skill_versions WHERE skill = ?", id); }

    /** Changes a taught command: a new name, new steps, or both; the form before is kept. */
    public Skill change(Skill s, String name, List<String> steps, String reason) {
        db.transaction(() -> {
            keep(s.id, reason);
            db.update("UPDATE learned_skills SET key = ?, payload = ? WHERE id = ?", name, String.join("\n", steps), s.id);
            return null;
        });
        return byId(s.id);
    }

    /** As it was before the last change; the present form becomes the previous one, so it can be undone too. Null when there is none. */
    public Skill rollback(Skill s) {
        Db.Row v = db.first("SELECT id, key, payload FROM skill_versions WHERE skill = ? ORDER BY id DESC", s.id);
        if (v == null) return null;
        if (!s.routine && !v.str("key").equals(s.name)) { Skill other = find(v.str("key")); if (other != null && other.id != s.id) return null; }   // the old name has another owner now
        db.transaction(() -> {
            db.update("DELETE FROM skill_versions WHERE id = ?", v.num("id"));
            keep(s.id, "volta de versão");
            db.update("UPDATE learned_skills SET key = ?, payload = ? WHERE id = ?", v.str("key"), v.str("payload"), s.id);
            return null;
        });
        return byId(s.id);
    }

    // ------------------------------------------------------------------ history, needs and trying without doing

    /** One use of a taught command; routines write theirs when they fire. */
    public void ran(long id, String what, boolean ok, String why) {
        db.insert("INSERT INTO routine_runs(routine, at, what, result, reason) VALUES (?,?,?,?,?)", id, clock.getAsLong(), what, ok ? "done" : "failed", "você pediu" + (ok || why == null || why.isEmpty() ? "" : "; " + why.replace('\n', ' ')));
        db.exec("DELETE FROM routine_runs WHERE id <= (SELECT MAX(id) FROM routine_runs) - " + Routines.MAX_HISTORY);
    }

    public List<Routines.Run> history(Skill s, int limit) { return routines.history(s.id, limit); }

    /** What Android asks for this skill to work, without repetition; empty when nothing. */
    public List<String> permissions(Skill s) {
        Set<String> out = new LinkedHashSet<>();
        for (String step : s.steps) {
            DeviceCommands.Command c = Routines.isNotice(step) ? null : DeviceCommands.parse(step);
            if (c == null) { if (Routines.isNotice(step)) out.add("Notificações"); continue; }
            String p = DeviceTools.permission(c.kind);
            if (!p.isEmpty()) out.add(p);
            if (c.sensitive) out.add("Sua confirmação a cada uso, para " + c.describe());
        }
        if (s.routine) {
            if (s.key.startsWith("app:") || s.key.startsWith("game:")) out.add("Acesso ao uso, para saber qual aplicativo está aberto");
            if (!s.key.startsWith("manual:")) out.add("Notificações");
        }
        return new ArrayList<>(out);
    }

    /** What each step would do now, one line each, checked against the phone; nothing runs. */
    public List<String> dryRun(Skill s, DeviceCommands.Executor dx) {
        List<String> out = new ArrayList<>();
        if (s.steps.isEmpty()) out.add("Nada: o comando que ela usava foi esquecido.");
        for (String step : s.steps) {
            if (Routines.isNotice(step)) { out.add(word(step)); continue; }
            DeviceCommands.Command c = DeviceCommands.parse(step);
            if (c == null) { out.add(step + ": não reconheço mais esse comando"); continue; }
            String line = c.describe(), why = dx == null || c.kind == DeviceCommands.Kind.PROFILE ? null : dx.unavailable(c.kind);
            if (c.kind == DeviceCommands.Kind.OPEN_APP && dx != null) {
                DeviceCommands.AppMatch m = DeviceCommands.matchApp(c.arg("app"), dx.launchableApps());
                if (m.found()) line = "abrir " + m.label;
                else why = m.alternatives.isEmpty() ? "esse aplicativo não está instalado" : "há mais de um com esse nome";
            }
            out.add(line + (why != null ? ": hoje não daria certo, " + why : c.sensitive ? " (antes eu peço a sua confirmação)" : ""));
        }
        return out;
    }

    // ------------------------------------------------------------------ file

    public String exportJson(Collection<Skill> skills) {
        List<Object> rows = new ArrayList<>();
        for (Skill s : skills) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("type", s.routine ? "routine" : "command");
            o.put(s.routine ? "trigger" : "name", s.key);
            o.put("steps", new ArrayList<Object>(s.steps));
            rows.add(o);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", FORMAT); root.put("version", VERSION); root.put("skills", rows);
        return Json.write(root);
    }

    /**
     * Adds the skills of a file, all turned off. The whole file is checked first: another format, an unknown field, a
     * step that is not one of the known tools or a trigger this version does not have refuses all of it. A name already
     * in use is skipped, never replaced.
     * @param nameProblem why a command name cannot be used, or null
     */
    public Imported importJson(String json, java.util.function.Function<String, String> nameProblem) {
        List<String> added = new ArrayList<>(), skipped = new ArrayList<>();
        List<Object[]> ready = new ArrayList<>();   // {routine, key, steps}
        try {
            if (json == null || json.length() > MAX_FILE) throw new IllegalArgumentException("o arquivo é grande demais");
            Map<String, Object> root = Json.object(json);
            only(root, "format", "version", "skills");
            if (!FORMAT.equals(root.get("format"))) throw new IllegalArgumentException("não é um arquivo de habilidades do ELONEXT");
            if (Json.num(root, "version", 0) != VERSION) throw new IllegalArgumentException("foi feito para outra versão");
            List<Object> rows = Json.list(root, "skills");
            if (rows.isEmpty() || rows.size() > Procedures.MAX + Routines.MAX) throw new IllegalArgumentException("a quantidade de habilidades não é válida");
            for (Object o : rows) ready.add(check(o));
        } catch (RuntimeException e) {
            return new Imported(added, skipped, e.getMessage() == null ? "não consegui ler o arquivo" : e.getMessage());
        }
        db.transaction(() -> {
            for (Object[] r : ready) {
                boolean routine = (Boolean) r[0];
                String key = (String) r[1];
                @SuppressWarnings("unchecked") List<String> steps = (List<String>) r[2];
                String label = routine ? Routines.Trigger.parseSpec(key).describe() : key;
                if (routine) {
                    boolean same = false;
                    for (Skill s : list()) same |= s.routine && s.key.equals(key) && s.steps.equals(steps);
                    if (same) { skipped.add(label + ": você já tem"); continue; }
                    if (routines.count() >= Routines.MAX) { skipped.add(label + ": já há " + Routines.MAX + " rotinas"); continue; }
                    db.insert("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence) VALUES (?,?,?,?,?,?,?)", Routines.KIND, key, String.join("\n", steps), "paused", "importada", clock.getAsLong(), 1.0);
                } else {
                    String why = nameProblem.apply(key);
                    if (why == null) why = procedures.create(key, steps, "importada", true, false).refusal;
                    if (why != null) { skipped.add(key + ": " + why); continue; }
                }
                added.add(label);
            }
            return null;
        });
        return new Imported(added, skipped, null);
    }

    private static void only(Map<String, Object> m, String... allowed) {
        for (String k : m.keySet()) if (!Arrays.asList(allowed).contains(k)) throw new IllegalArgumentException("tem um campo que não conheço (" + tech.elonext.ai.util.Text.clip(k, 30) + ")");
    }

    @SuppressWarnings("unchecked")
    private static Object[] check(Object o) {
        if (!(o instanceof Map)) throw new IllegalArgumentException("uma das habilidades está incompleta");
        Map<String, Object> m = (Map<String, Object>) o;
        String type = Json.str(m, "type", "");
        boolean routine = "routine".equals(type);
        if (!routine && !"command".equals(type)) throw new IllegalArgumentException("tem um tipo de habilidade que não conheço");
        only(m, "type", routine ? "trigger" : "name", "steps");
        String key = Json.str(m, routine ? "trigger" : "name", "");
        if (routine) { if (!Routines.validSpec(key)) throw new IllegalArgumentException("tem um gatilho que não conheço"); }
        else if (!key.matches("[a-z0-9][a-z0-9 ]{1,59}")) throw new IllegalArgumentException("tem um nome que não é válido");
        List<Object> raw = Json.list(m, "steps");
        if (raw.isEmpty() || raw.size() > Procedures.MAX_STEPS) throw new IllegalArgumentException("cada habilidade precisa de 1 a " + Procedures.MAX_STEPS + " passos");
        List<String> steps = new ArrayList<>();
        for (Object s : raw) {
            String t = s instanceof String ? (String) s : "";
            if (t.isEmpty() || t.length() > 200 || t.indexOf('\n') >= 0) throw new IllegalArgumentException("tem um passo que não é válido");
            boolean notice = routine && Routines.isNotice(t);
            DeviceCommands.Command c = notice ? null : DeviceCommands.parse(t);
            if (!notice && !allowed(c, routine)) throw new IllegalArgumentException("tem um passo que não é um comando que eu aceite (" + tech.elonext.ai.util.Text.clip(t, 40) + ")");
            steps.add(t);
        }
        return new Object[] {routine, key, steps};
    }

    /** What may be a step at all: tools that run by themselves, or ones that ask first (only in what the owner calls). */
    static boolean allowed(DeviceCommands.Command c, boolean routine) {
        return c != null && c.kind != DeviceCommands.Kind.EXPLAIN && (c.sensitive ? !routine : DeviceTools.automatable(c.kind));
    }

    /** The same rule for the words being taught now, with the app to open installed. */
    public static Predicate<DeviceCommands.Command> usable(DeviceCommands.Executor dx) {
        return c -> allowed(c, false) && (c.kind != DeviceCommands.Kind.OPEN_APP || dx == null || DeviceCommands.matchApp(c.arg("app"), dx.launchableApps()).found());
    }
}
