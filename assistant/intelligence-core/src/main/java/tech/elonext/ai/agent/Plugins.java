package tech.elonext.ai.agent;

import tech.elonext.ai.security.AuditLog;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Json;
import tech.elonext.ai.util.Text;
import tech.elonext.neural.api.*;
import tech.elonext.neural.core.Executor;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.regex.*;

/**
 * Plugin manager (§16). A plugin is a declarative manifest, never code: phrases with slots, each mapped to
 * a short sequence of calls to tools ELONEXT already has. Nothing is downloaded or executed from a plugin;
 * the worst a plugin can do is call the tools it declared, with values the {@link ToolSpec}s accept.
 *
 * <pre>
 * {"format": "elonext-plugin", "id": "org.exemplo.cozinha", "name": "Cozinha", "version": "1.0.0",
 *  "description": "Medidas de cozinha", "permissions": ["math.evaluate"],
 *  "commands": [{"phrase": "quantos gramas tem {n} xicaras de farinha",
 *                "steps": [{"tool": "math.evaluate", "args": {"expression": "{n} * 120"}}]}]}
 * </pre>
 *
 * Rules, all checked at install:
 * <ul>
 *   <li>tools must exist, be listed in permissions, and be read-only or reversible: sensitive and forbidden tools are refused;</li>
 *   <li>at most 10 commands of at most 5 steps; phrases up to 80 characters; slots are words, matched with bounded patterns;</li>
 *   <li>a new install, and any update that adds permissions, starts disabled until the owner enables it;</li>
 *   <li>an update must raise the version; the manifest's SHA-256 is recorded and shown;</li>
 *   <li>{@code api} (default 1) names the plugin contract it was written for; a newer contract is refused, not guessed;</li>
 *   <li>optional {@code "requires": {"org.x.y": "1.0.0"}} (other plugins, minimum version) and {@code "minApp": "0.3.0"};
 *       a plugin runs only when its requirements are installed and enabled, and a plugin others rely on cannot
 *       be disabled or removed first;</li>
 *   <li>a signed package ({@code "format": "elonext-plugin-signed"}: manifest text, EC P-256 public key, ECDSA-SHA256
 *       signature) is verified at install; the key is pinned, so updates must come signed by the same key.</li>
 * </ul>
 * At run time: the stored hash is checked on every load (an edited row is quarantined and never runs), each plugin
 * may run at most {@link #MAX_RUNS_PER_MINUTE} times a minute, {@link #MAX_FAILURES} failures in a row suspend it
 * (the utterance then falls back to the normal pipeline), a revoked plugin cannot be enabled or updated until the
 * owner removes it, and every lifecycle change and run is written to the tamper-evident {@link AuditLog}.
 * Plugin calls run with origin ROUTINE (the executor refuses anything needing confirmation) through {@link Workflow}.
 * Built-in commands are matched before plugins, so a plugin cannot shadow "esqueça", "cancela" and the like.
 */
public final class Plugins {
    public static final int MAX_COMMANDS = 10, MAX_STEPS = 5, MAX_PHRASE = 80;
    /** Plugin contract offered by this build. */
    public static final int API = 1;
    public static final int MAX_MANIFEST_BYTES = 64 << 10, MAX_RUNS_PER_MINUTE = 30, MAX_FAILURES = 3;
    static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z0-9_]+){1,4}");
    static final Pattern VERSION = Pattern.compile("\\d{1,4}\\.\\d{1,4}\\.\\d{1,4}");
    static final Pattern SLOT = Pattern.compile("\\{([a-z][a-z0-9_]{0,15})\\}");
    public static final String SIGNED_FORMAT = "elonext-plugin-signed";

    /**
     * DISABLED and ENABLED are the owner's choice; SUSPENDED is set after {@link #MAX_FAILURES} failures in a row
     * (the owner may enable it again); REVOKED is the owner's withdrawal (no enabling, no updates; remove to reinstall);
     * QUARANTINED means the stored manifest no longer matches the hash recorded at install.
     */
    public enum State { DISABLED, ENABLED, SUSPENDED, REVOKED, QUARANTINED }

    public static final class Plugin {
        public final String id, name, version, description, sha256, minApp;
        public final int api;
        public final List<String> permissions;
        /** Other plugins this one needs, with their minimum version. */
        public final Map<String, String> requires;
        public final State state;
        /** Why the plugin is in its state (suspension, revocation, quarantine), or null. */
        public final String reason;
        final List<Command> commands;
        /** SHA-256 of the publisher's public key, or null when the plugin is not signed. */
        public String signer;
        /** Diagnostics: runs, failed runs (total), last result and when. */
        public long runs, failTotal, lastRun;
        public String lastResult = "";
        Plugin(String id, String name, String version, String description, String sha256, String minApp, int api, List<String> permissions,
               Map<String, String> requires, List<Command> commands, State state, String reason) {
            this.id = id; this.name = name; this.version = version; this.description = description; this.sha256 = sha256; this.minApp = minApp; this.api = api;
            this.permissions = permissions; this.requires = requires; this.commands = commands; this.state = state; this.reason = reason;
        }
        Plugin with(State s, String why) {
            Plugin p = new Plugin(id, name, version, description, sha256, minApp, api, permissions, requires, commands, s, why);
            p.signer = signer; p.runs = runs; p.failTotal = failTotal; p.lastRun = lastRun; p.lastResult = lastResult;
            return p;
        }
        public int commandCount() { return commands.size(); }
        /** The phrases this plugin answers to, as shown to the owner (capability registry). */
        public List<String> phrases() { List<String> out = new ArrayList<>(); for (Command c : commands) out.add(c.phrase); return out; }
    }

    /** A catalog entry: the plugin as offered, and what is installed of it. */
    public static final class CatalogEntry {
        public final Plugin offered;
        /** The package text to install, as shipped. */
        public final String text, installedVersion;
        CatalogEntry(Plugin offered, String pkg, String installedVersion) { this.offered = offered; this.text = pkg; this.installedVersion = installedVersion; }
        public boolean installed() { return installedVersion != null; }
        public boolean updatable() { return installedVersion != null && compare(offered.version, installedVersion) > 0; }
    }

    static final class Command {
        final String phrase;
        final Pattern pattern;
        final List<String> slots;
        final List<Map.Entry<String, Map<String, String>>> steps;
        Command(String phrase, Pattern pattern, List<String> slots, List<Map.Entry<String, Map<String, String>>> steps) {
            this.phrase = phrase; this.pattern = pattern; this.slots = slots; this.steps = steps;
        }
    }

    private final Db db;
    private final Executor executor;
    private final Map<String, ToolSpec> tools;
    private final LongSupplier clock;
    private final AuditLog audit;
    private final Map<String, Deque<Long>> runs = new HashMap<>();
    private volatile String appVersion = APP_VERSION;
    /** Version of this build's core, the default for {@link #setAppVersion}; the app passes its own versionName. */
    public static final String APP_VERSION = "0.3.0";

    /** The running app's version ("0.3.0-dev" counts as 0.3.0), checked against a plugin's minApp. */
    public void setAppVersion(String v) {
        Matcher m = Pattern.compile("(\\d{1,4}\\.\\d{1,4}\\.\\d{1,4})").matcher(v == null ? "" : v);
        if (m.find()) appVersion = m.group(1);
    }

    public Plugins(Db db, Executor executor, Collection<ToolSpec> registered, LongSupplier clock) { this(db, executor, registered, clock, null); }

    public Plugins(Db db, Executor executor, Collection<ToolSpec> registered, LongSupplier clock, AuditLog audit) {
        this.db = db; this.executor = executor; this.clock = clock; this.audit = audit;
        this.tools = new HashMap<>();
        for (ToolSpec t : registered) tools.put(t.id, t);
    }

    /** Validates and stores a manifest; returns the stored plugin. Throws IllegalArgumentException with the reason. */
    public Plugin install(String text) {
        if (text == null || text.getBytes(StandardCharsets.UTF_8).length > MAX_MANIFEST_BYTES)
            throw new IllegalArgumentException("manifesto ausente ou maior que " + (MAX_MANIFEST_BYTES >> 10) + " KB");
        String[] unwrapped = unwrap(text);
        String manifest = unwrapped[0], signer = unwrapped[1];
        Plugin p = parse(manifest, State.DISABLED, null);
        if (compare(p.minApp, appVersion) > 0) throw new IllegalArgumentException("exige o ELONEXT " + p.minApp + " ou mais novo (este é " + appVersion + ")");
        Plugin old = get(p.id);
        State state = State.DISABLED;
        if (old != null && old.state == State.REVOKED)
            throw new IllegalArgumentException("plugin revogado pelo dono; remova-o antes de instalar de novo");
        if (old != null && old.state != State.QUARANTINED) {   // a quarantined row's version cannot be trusted
            if (compare(p.version, old.version) <= 0) throw new IllegalArgumentException("a versão precisa ser maior que " + old.version);
            // The publisher key is pinned: a signed plugin is only updated by the same key (as Android does with APKs).
            if (old.signer != null && signer == null) throw new IllegalArgumentException("a versão instalada é assinada; a atualização também precisa ser");
            if (old.signer != null && !old.signer.equals(signer)) throw new IllegalArgumentException("atualização assinada por outra chave: recusada");
            // An update keeps the owner's approval only if it asks for nothing new, comes from the same signer and can run.
            p.signer = signer;
            if (old.state == State.ENABLED && old.permissions.containsAll(p.permissions) && Objects.equals(old.signer, signer)
                    && blocked(p) == null) state = State.ENABLED;
        }
        long now = clock.getAsLong();
        if (old != null)   // keeps the run diagnostics across updates
            db.update("UPDATE plugin_registry SET manifest = ?, state = ?, updated = ?, sha256 = ?, failures = 0, reason = NULL, signer = ? WHERE id = ?",
                manifest, state.name(), now, p.sha256, signer, p.id);
        else
            db.update("INSERT INTO plugin_registry(id, manifest, state, updated, sha256, failures, reason, signer) VALUES (?,?,?,?,?,0,NULL,?)",
                p.id, manifest, state.name(), now, p.sha256, signer);
        record(p.id + " " + p.version + (old == null ? " instalado" : " atualizado de " + old.version) + " (" + state + ") sha256 " + p.sha256.substring(0, 16)
            + (signer == null ? " sem assinatura" : " assinado por " + signer.substring(0, 16)));
        return get(p.id);
    }

    /**
     * Owner's switch. Refused (false) for a revoked or quarantined plugin; enabling a suspended one clears its failures.
     * Throws IllegalArgumentException with the reason when its requirements are not met (enabling) or when an enabled
     * plugin relies on it (disabling).
     */
    public boolean setEnabled(String id, boolean on) {
        Plugin p = get(id);
        if (p == null || (on && (p.state == State.REVOKED || p.state == State.QUARANTINED))) return false;
        if (!on && (p.state == State.REVOKED || p.state == State.QUARANTINED)) return true;
        if (on) {
            String why = blocked(p);
            if (why != null) throw new IllegalArgumentException(why);
        } else {
            String dep = dependents(id);
            if (dep != null) throw new IllegalArgumentException(dep + " depende dele: desative " + dep + " antes");
        }
        setState(id, on ? State.ENABLED : State.DISABLED, null);
        record(id + (on ? " ativado" : " desativado"));
        return true;
    }

    /** Owner withdraws a plugin: it stops at once and cannot be enabled or updated until removed. */
    public boolean revoke(String id, String why) {
        if (get(id) == null) return false;
        String reason = why == null || why.trim().isEmpty() ? "revogado pelo dono" : why.trim();
        setState(id, State.REVOKED, reason);
        record(id + " revogado: " + reason);
        return true;
    }

    public boolean remove(String id) {
        String dep = dependents(id);
        if (dep != null) throw new IllegalArgumentException(dep + " depende dele: desative " + dep + " antes");
        boolean gone = db.update("DELETE FROM plugin_registry WHERE id = ?", id) > 0;
        if (gone) { record(id + " removido"); synchronized (runs) { runs.remove(id); } }
        return gone;
    }

    /** Why a plugin cannot run now (requirements missing, disabled or too old, app too old), or null. */
    public String blocked(Plugin p) {
        if (compare(p.minApp, appVersion) > 0) return "exige o ELONEXT " + p.minApp + " ou mais novo";
        for (Map.Entry<String, String> r : p.requires.entrySet()) {
            Plugin d = get(r.getKey());
            if (d == null) return "precisa do plugin " + r.getKey() + " " + r.getValue() + " ou mais novo";
            if (compare(d.version, r.getValue()) < 0) return "precisa do plugin " + r.getKey() + " " + r.getValue() + " ou mais novo (instalado: " + d.version + ")";
            if (d.state != State.ENABLED) return "ative antes o plugin " + d.name;
        }
        return null;
    }

    /** The first enabled plugin that requires this one, or null. */
    private String dependents(String id) {
        for (Plugin q : list()) if (q.state == State.ENABLED && q.requires.containsKey(id)) return q.name;
        return null;
    }

    private static final String COLUMNS = "id, manifest, state, sha256, reason, signer, runs, fail_total, last_result, last_run";

    public Plugin get(String id) {
        for (Db.Row r : db.query("SELECT " + COLUMNS + " FROM plugin_registry WHERE id = ?", id)) return load(r);
        return null;
    }

    public List<Plugin> list() {
        List<Plugin> out = new ArrayList<>();
        for (Db.Row r : db.query("SELECT " + COLUMNS + " FROM plugin_registry ORDER BY id")) {
            Plugin p = load(r);
            if (p != null) out.add(p);
        }
        return out;
    }

    /** Enabled plugins' phrases, "Nome: frase", for the owner's view of what was added (capability registry). */
    public List<String> capabilities() {
        List<String> out = new ArrayList<>();
        for (Plugin p : list()) if (p.state == State.ENABLED) for (String ph : p.phrases()) out.add(p.name + ": " + ph);
        return out;
    }

    /** Loads a row, checking the stored manifest against the hash recorded at install. */
    private Plugin load(Db.Row r) {
        String manifest = r.str("manifest"), stored = r.str("sha256"), actual = sha256(manifest), id = r.str("id");
        State state;
        try { state = State.valueOf(r.str("state")); } catch (RuntimeException e) { state = State.QUARANTINED; }
        if (stored == null) {   // installed before v4 through the validating installer: record its hash now
            db.update("UPDATE plugin_registry SET sha256 = ? WHERE id = ?", actual, id);
            stored = actual;
        }
        Plugin p;
        try { p = parse(manifest, state, r.str("reason")); }
        catch (IllegalArgumentException e) { return null; /* a tool it needs was removed or the row is not a manifest: never runs */ }
        p.signer = r.str("signer");
        p.runs = r.num("runs"); p.failTotal = r.num("fail_total"); p.lastRun = r.num("last_run");
        p.lastResult = r.str("last_result") == null ? "" : r.str("last_result");
        if (!stored.equals(actual) && state != State.QUARANTINED) {
            String why = "manifesto alterado depois da instalação";
            setState(id, State.QUARANTINED, why);
            record(id + " em quarentena: " + why);
            return p.with(State.QUARANTINED, why);
        }
        return p;
    }

    private void setState(String id, State s, String reason) {
        db.update("UPDATE plugin_registry SET state = ?, reason = ?, failures = 0, updated = ? WHERE id = ?", s.name(), reason, clock.getAsLong(), id);
    }

    private void record(String detail) { if (audit != null) audit.record("plugin", "owner", detail); }

    /** A matched plugin command, ready to run. */
    public static final class Match {
        public final Plugin plugin;
        public final String phrase;
        /** Non-null when the plugin may not run now (rate limit); the reply says so instead of running. */
        public final String refusal;
        final Workflow workflow;
        private final Plugins owner;
        Match(Plugins owner, Plugin plugin, String phrase, Workflow workflow, String refusal) {
            this.owner = owner; this.plugin = plugin; this.phrase = phrase; this.workflow = workflow; this.refusal = refusal;
        }
        /** Runs the steps, records the outcome (audit, circuit breaker) and returns the real report. */
        public Workflow.Report run() {
            if (refusal != null) throw new IllegalStateException(refusal);
            Workflow.Report rep = workflow.run();
            owner.outcome(plugin, rep);
            return rep;
        }
    }

    private void outcome(Plugin p, Workflow.Report rep) {
        if (audit != null) audit.record("plugin", "owner", p.id + " " + p.version + ": " + rep.state);
        String result = Text.clip(rep.text() == null ? "" : rep.text(), 120);
        if (rep.done()) {
            db.update("UPDATE plugin_registry SET failures = 0, runs = runs + 1, last_result = ?, last_run = ? WHERE id = ?", result, clock.getAsLong(), p.id);
            return;
        }
        db.update("UPDATE plugin_registry SET failures = failures + 1, runs = runs + 1, fail_total = fail_total + 1, last_result = ?, last_run = ? WHERE id = ?",
            result, clock.getAsLong(), p.id);
        if (db.count("SELECT failures FROM plugin_registry WHERE id = ?", p.id) >= MAX_FAILURES) {
            String why = MAX_FAILURES + " falhas seguidas";
            setState(p.id, State.SUSPENDED, why);
            record(p.id + " suspenso: " + why);
        }
    }

    /** Sliding one-minute window per plugin; true if one more run is allowed (and counts it). */
    private boolean admit(String id) {
        long now = clock.getAsLong();
        synchronized (runs) {
            Deque<Long> q = runs.computeIfAbsent(id, k -> new ArrayDeque<>());
            while (!q.isEmpty() && now - q.peekFirst() >= 60_000) q.pollFirst();
            if (q.size() >= MAX_RUNS_PER_MINUTE) return false;
            q.addLast(now);
            return true;
        }
    }

    /** The first enabled plugin command whose phrase matches the whole normalized utterance, or null. */
    public Match match(String normalized, String requestId) {
        // Number words become digits ("duas" → 2) and decimal commas become points, so slots carry tool-ready numbers.
        String text = tech.elonext.ai.language.Entities.digits(Text.fold(normalized)).replaceAll("(\\d),(\\d)", "$1.$2");
        for (Plugin p : list()) {
            if (p.state != State.ENABLED || blocked(p) != null) continue;
            for (Command c : p.commands) {
                Matcher m = c.pattern.matcher(text);
                if (!m.matches()) continue;
                Map<String, String> slots = new HashMap<>();
                for (int i = 0; i < c.slots.size(); i++) slots.put(c.slots.get(i), m.group(i + 1));
                if (!admit(p.id)) return new Match(this, p, c.phrase, null,
                    "O plugin " + p.name + " atingiu o limite de " + MAX_RUNS_PER_MINUTE + " execuções por minuto. Tente de novo em instantes.");
                return new Match(this, p, c.phrase, workflow(p, c, slots, requestId), null);
            }
        }
        return null;
    }

    private Workflow workflow(Plugin p, Command c, Map<String, String> slots, String requestId) {
        List<Workflow.Step> steps = new ArrayList<>();
        for (int i = 0; i < c.steps.size(); i++) {
            Map.Entry<String, Map<String, String>> s = c.steps.get(i);
            Map<String, String> args = new LinkedHashMap<>();
            for (Map.Entry<String, String> a : s.getValue().entrySet()) args.put(a.getKey(), fill(a.getValue(), slots));
            ToolCall call = new ToolCall(s.getKey(), args, requestId + ":" + p.id + ":" + i, ToolCall.Origin.ROUTINE);
            steps.add(new Workflow.Step("s" + i, p.name + ": " + s.getKey(), i == 0 ? null : Collections.singletonList("s" + (i - 1)),
                results -> executor.execute(call, null)));
        }
        return new Workflow(steps, clock, 15_000);
    }

    static String fill(String template, Map<String, String> slots) {
        Matcher m = SLOT.matcher(template);
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement(slots.getOrDefault(m.group(1), "")));
        m.appendTail(b);
        return b.toString();
    }

    Plugin parse(String manifest, State state, String reason) {
        Map<String, Object> o;
        try { o = Json.object(manifest); } catch (RuntimeException e) { throw new IllegalArgumentException("manifesto não é JSON válido"); }
        if (!"elonext-plugin".equals(Json.str(o, "format", ""))) throw new IllegalArgumentException("formato desconhecido");
        String id = Json.str(o, "id", ""), name = Json.str(o, "name", "").trim(), version = Json.str(o, "version", "");
        if (!ID.matcher(id).matches()) throw new IllegalArgumentException("id inválido (use domínio invertido, ex.: org.exemplo.nome)");
        if (name.isEmpty() || name.length() > 40) throw new IllegalArgumentException("nome ausente ou longo demais");
        if (!VERSION.matcher(version).matches()) throw new IllegalArgumentException("versão inválida (use 1.2.3)");
        Object apiField = o.get("api");
        int api;
        if (apiField == null) api = 1;
        else if (apiField instanceof Number && ((Number) apiField).doubleValue() == Math.rint(((Number) apiField).doubleValue())) api = ((Number) apiField).intValue();
        else throw new IllegalArgumentException("api inválida (use um número inteiro)");
        if (api < 1 || api > API) throw new IllegalArgumentException("o plugin exige a API " + api + "; este ELONEXT oferece a API " + API);
        List<String> permissions = Json.strings(o, "permissions");
        for (String t : permissions) {
            ToolSpec spec = tools.get(t);
            if (spec == null) throw new IllegalArgumentException("ferramenta desconhecida: " + t);
            if (spec.risk == Risk.SENSITIVE || spec.risk == Risk.FORBIDDEN) throw new IllegalArgumentException("plugins não podem usar ferramentas sensíveis: " + t);
        }
        List<Object> cmds = Json.list(o, "commands");
        if (cmds.isEmpty() || cmds.size() > MAX_COMMANDS) throw new IllegalArgumentException("de 1 a " + MAX_COMMANDS + " comandos");
        List<Command> commands = new ArrayList<>();
        for (Object co : cmds) {
            if (!(co instanceof Map)) throw new IllegalArgumentException("comando inválido");
            @SuppressWarnings("unchecked") Map<String, Object> cm = (Map<String, Object>) co;
            String raw = Json.str(cm, "phrase", "");
            if (raw.trim().isEmpty() || raw.length() > MAX_PHRASE) throw new IllegalArgumentException("frase ausente ou longa demais");
            // Literal parts are folded like user text; slots stay; parts are joined by single spaces, as normalized text is.
            List<String> slots = new ArrayList<>(), shown = new ArrayList<>(), re = new ArrayList<>();
            Matcher sm = SLOT.matcher(raw);
            int last = 0, fixed = 0;
            while (true) {
                boolean found = sm.find();
                String literal = Text.fold(raw.substring(last, found ? sm.start() : raw.length())).trim();
                if (!literal.isEmpty()) { shown.add(literal); re.add(Pattern.quote(literal)); fixed += literal.split(" ").length; }
                if (!found) break;
                if (slots.contains(sm.group(1))) throw new IllegalArgumentException("espaço repetido: {" + sm.group(1) + "}");
                slots.add(sm.group(1));
                shown.add("{" + sm.group(1) + "}");
                re.add("([a-z0-9.,]+(?: [a-z0-9.,]+){0,3}?)");   // bounded: up to 4 words, no nested quantifiers
                last = sm.end();
            }
            if (fixed < 2) throw new IllegalArgumentException("frase precisa de pelo menos duas palavras fixas: " + raw);
            String phrase = String.join(" ", shown);
            List<Object> st = Json.list(cm, "steps");
            if (st.isEmpty() || st.size() > MAX_STEPS) throw new IllegalArgumentException("de 1 a " + MAX_STEPS + " passos por comando");
            List<Map.Entry<String, Map<String, String>>> steps = new ArrayList<>();
            for (Object so : st) {
                if (!(so instanceof Map)) throw new IllegalArgumentException("passo inválido");
                @SuppressWarnings("unchecked") Map<String, Object> sp = (Map<String, Object>) so;
                String tool = Json.str(sp, "tool", "");
                if (!permissions.contains(tool)) throw new IllegalArgumentException("ferramenta fora das permissões declaradas: " + tool);
                Map<String, String> args = new LinkedHashMap<>();
                for (Map.Entry<String, Object> a : Json.map(sp, "args").entrySet()) {
                    String v = String.valueOf(a.getValue());
                    Matcher used = SLOT.matcher(v);
                    while (used.find()) if (!slots.contains(used.group(1))) throw new IllegalArgumentException("espaço não declarado na frase: {" + used.group(1) + "}");
                    args.put(a.getKey(), v);
                }
                for (ArgSpec as : tools.get(tool).args)
                    if (as.required && !args.containsKey(as.name)) throw new IllegalArgumentException(tool + ": falta o argumento " + as.name);
                steps.add(new AbstractMap.SimpleEntry<>(tool, args));
            }
            commands.add(new Command(phrase, Pattern.compile(String.join(" ", re)), slots, steps));
        }
        String minApp = Json.str(o, "minApp", "0.0.0");
        if (!VERSION.matcher(minApp).matches()) throw new IllegalArgumentException("minApp inválido (use 1.2.3)");
        Map<String, String> requires = new LinkedHashMap<>();
        for (Map.Entry<String, Object> r : Json.map(o, "requires").entrySet()) {
            String v = String.valueOf(r.getValue());
            if (!ID.matcher(r.getKey()).matches() || !VERSION.matcher(v).matches()) throw new IllegalArgumentException("requisito inválido: " + r.getKey());
            if (r.getKey().equals(id)) throw new IllegalArgumentException("um plugin não pode exigir a si mesmo");
            requires.put(r.getKey(), v);
        }
        if (requires.size() > 5) throw new IllegalArgumentException("no máximo 5 requisitos");
        return new Plugin(id, name, version, Json.str(o, "description", ""), sha256(manifest), minApp, api, Collections.unmodifiableList(new ArrayList<>(permissions)),
            Collections.unmodifiableMap(requires), commands, state, reason);
    }

    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < 3; i++) { int c = Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i])); if (c != 0) return c; }
        return 0;
    }

    /**
     * The catalog shipped with the app (file name → package text): each offered plugin, validated like an install,
     * with the installed version if any. Entries that do not validate are left out, never offered.
     */
    public List<CatalogEntry> catalog(Map<String, String> packages) {
        List<CatalogEntry> out = new ArrayList<>();
        for (String text : packages.values()) {
            try {
                String[] u = unwrap(text);
                Plugin p = parse(u[0], State.DISABLED, null);
                p.signer = u[1];
                Plugin inst = get(p.id);
                out.add(new CatalogEntry(p, text, inst == null ? null : inst.version));
            } catch (IllegalArgumentException ignored) { }
        }
        out.sort(Comparator.comparing(e -> e.offered.name));
        return out;
    }

    /** Bare manifest → {manifest, null}; signed package → {manifest, key fingerprint} after verifying the signature. */
    static String[] unwrap(String text) {
        Map<String, Object> o;
        try { o = Json.object(text); } catch (RuntimeException e) { throw new IllegalArgumentException("manifesto não é JSON válido"); }
        if (!SIGNED_FORMAT.equals(Json.str(o, "format", ""))) return new String[] {text, null};
        String manifest = Json.str(o, "manifest", ""), key = Json.str(o, "key", ""), sig = Json.str(o, "signature", "");
        if (manifest.isEmpty() || key.isEmpty() || sig.isEmpty()) throw new IllegalArgumentException("pacote assinado incompleto");
        byte[] k, s;
        try { k = Base64.getDecoder().decode(key.trim()); s = Base64.getDecoder().decode(sig.trim()); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("chave ou assinatura mal codificada"); }
        boolean ok;
        try {
            PublicKey pk = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(k));
            if (((ECPublicKey) pk).getParams().getCurve().getField().getFieldSize() < 256) throw new IllegalArgumentException("chave curta demais (use P-256)");
            Signature v = Signature.getInstance("SHA256withECDSA");
            v.initVerify(pk);
            v.update(manifest.getBytes(StandardCharsets.UTF_8));
            ok = v.verify(s);
        } catch (GeneralSecurityException | ClassCastException e) { throw new IllegalArgumentException("chave ou assinatura inválida"); }
        if (!ok) throw new IllegalArgumentException("assinatura não confere: o manifesto foi alterado ou a chave é outra");
        return new String[] {manifest, hex(k)};
    }

    static String sha256(String s) { return hex(s.getBytes(StandardCharsets.UTF_8)); }

    static String hex(byte[] data) {
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(data)) b.append(String.format("%02x", x));
            return b.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
