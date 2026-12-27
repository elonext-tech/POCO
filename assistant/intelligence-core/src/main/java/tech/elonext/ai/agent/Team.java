package tech.elonext.ai.agent;

import tech.elonext.ai.core.Response;
import tech.elonext.neural.api.Outcome;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/**
 * The agents of the ELONEXT as what they are: one coordinator, six specialists and twelve subagents, all logical roles of
 * the same process and the same shared model (never nineteen models or processes). The coordinator is the deterministic
 * router of {@code Intelligence}; a simple command goes interpreter → executor → confirmation and calls nobody else.
 * This class names the roles and keeps which of them really took part in each of the last answers, read from the answer
 * itself (route, tools, sources, model), so the history can never show an agent that did not work.
 *
 * <p>Since 0.8.0 a plan is also dispatched through the team ({@link Dispatch}): before a step runs, the coordinator
 * hands it to one role chosen from what the step is, every role has a step limit, the supervisor checks each result
 * before the next step may use it, and the run keeps who did which step and how it ended.
 */
public final class Team {
    public enum Kind { COORDINATOR, SPECIALIST, SUBAGENT }

    public enum Role {
        ORQUESTRADOR(Kind.COORDINATOR, "Coordenador", "Entende o pedido e chama só quem precisa"),
        ORGANIZADOR(Kind.SPECIALIST, "Organizador", "Tarefas, projetos, prioridades e contexto"),
        PLANEJADOR(Kind.SPECIALIST, "Planejador", "Divide um pedido grande em passos"),
        PESQUISADOR(Kind.SPECIALIST, "Pesquisador", "Procura em conhecimento, documentos e memórias"),
        RACIOCINADOR(Kind.SPECIALIST, "Raciocinador", "Analisa, compara e resolve"),
        EXECUTOR(Kind.SPECIALIST, "Executor", "Usa ferramentas e comandos do celular"),
        SUPERVISOR(Kind.SPECIALIST, "Supervisor", "Confere resultado, segurança e falhas"),
        MEMORIA(Kind.SUBAGENT, "Memória", "Guarda e encontra o que você contou"),
        APRENDIZADO(Kind.SUBAGENT, "Aprendizado", "Aprende com as suas correções"),
        CONHECIMENTO(Kind.SUBAGENT, "Conhecimento", "Consulta os pacotes instalados"),
        MATEMATICA(Kind.SUBAGENT, "Matemática", "Contas, conversões e datas exatas"),
        PROGRAMACAO(Kind.SUBAGENT, "Programação", "Explica e revisa código"),
        DOCUMENTOS(Kind.SUBAGENT, "Documentos", "Lê e compara os seus arquivos"),
        TRADUCAO(Kind.SUBAGENT, "Tradução", "Passa de um idioma para outro"),
        VISAO(Kind.SUBAGENT, "Visão", "Entende imagens quando você pede"),
        VOZ(Kind.SUBAGENT, "Voz", "Ouve e fala"),
        ANDROID(Kind.SUBAGENT, "Controle do Android", "Aplicativos, mídia, alarmes e ajustes"),
        SEGURANCA(Kind.SUBAGENT, "Segurança", "Permissões e confirmações"),
        DESEMPENHO(Kind.SUBAGENT, "Desempenho e diagnóstico", "Memória, calor e bateria");

        public final Kind kind; public final String name, purpose;
        Role(Kind kind, String name, String purpose) { this.kind = kind; this.name = name; this.purpose = purpose; }
    }

    /** One step of a plan as dispatched: which role did it and how it ended (after the supervisor's check). */
    public static final class Assignment {
        public final String step; public final Role role; public final Outcome.Status status; public final String detail;
        Assignment(String step, Role role, Outcome.Status status, String detail) { this.step = step; this.role = role; this.status = status; this.detail = detail; }
        @Override public String toString() { return role.name + ": " + step + " (" + status + (detail.isEmpty() ? "" : ", " + detail) + ")"; }
    }

    /**
     * Hands the steps of one plan to roles. All roles share the process and the one loaded model; a step runs only
     * after the coordinator assigned it, a role gets at most {@link #PER_ROLE} steps of one plan (a plan that would
     * keep one role busy is stopped there), and the supervisor rejects a result that is empty or that speaks of the
     * engine's internals instead of answering, so the next step never builds on it.
     */
    public static final class Dispatch {
        public static final int PER_ROLE = 4;
        private final List<Assignment> done = new ArrayList<>();
        private final java.util.Map<Role, Integer> load = new java.util.EnumMap<>(Role.class);

        public Workflow.Action assign(final Role role, final String step, final Workflow.Action work) {
            return results -> {
                synchronized (Dispatch.this) {
                    int n = load.containsKey(role) ? load.get(role) : 0;
                    if (n >= PER_ROLE) return note(step, role, Outcome.of(Outcome.Status.REJECTED, "limite de " + PER_ROLE + " passos para " + role.name));
                    load.put(role, n + 1);
                }
                Outcome o;
                try { o = work.run(results); }
                catch (Exception e) { o = Outcome.of(Outcome.Status.FAILED, e.getClass().getSimpleName()); }
                return note(step, role, supervise(o));
            };
        }

        private synchronized Outcome note(String step, Role role, Outcome o) {
            done.add(new Assignment(step, role, o.status, o.ok() ? "" : o.detail));
            return o;
        }

        public synchronized List<Assignment> assignments() { return Collections.unmodifiableList(new ArrayList<>(done)); }
    }

    private static final java.util.regex.Pattern INTERNAL = java.util.regex.Pattern.compile("(?i).*\\b(?:memória livre|memória ram|orçamento de memória|motor de (?:inferência|linguagem)|modelo não carregado|llama|gguf|exception|stack ?trace|null ?pointer)\\b.*");

    /** The supervisor's check of one result: completed means a real answer, not an empty text or an internal state. */
    public static Outcome supervise(Outcome o) {
        if (o == null) return Outcome.of(Outcome.Status.FAILED, "sem resultado");
        if (o.status != Outcome.Status.COMPLETED) return o;
        String d = o.detail == null ? "" : o.detail.trim();
        if (d.isEmpty()) return Outcome.of(Outcome.Status.FAILED, "resultado vazio");
        if (INTERNAL.matcher(d).matches()) return Outcome.of(Outcome.Status.FAILED, "resultado falava do funcionamento interno, não do pedido");
        return o;
    }

    /** The role a step goes to, chosen before it runs: a phone command, else by what the request is (its intent). */
    public static Role roleFor(boolean phoneCommand, String intent) {
        if (phoneCommand) return Role.ANDROID;
        String i = intent == null ? "" : intent.toLowerCase(Locale.ROOT);
        if (i.startsWith("reminder") || i.startsWith("alarm") || i.startsWith("timer") || i.startsWith("calendar") || i.startsWith("routine")) return Role.ORGANIZADOR;
        if (i.startsWith("math") || i.startsWith("unit") || i.startsWith("datetime") || i.startsWith("date")) return Role.MATEMATICA;
        if (i.startsWith("memory") || i.startsWith("remember") || i.startsWith("forget")) return Role.MEMORIA;
        if (i.startsWith("translate")) return Role.TRADUCAO;
        if (i.startsWith("device")) return Role.ANDROID;
        if (i.startsWith("knowledge") || i.startsWith("chat") || i.startsWith("define")) return Role.CONHECIMENTO;
        return Role.EXECUTOR;
    }

    /** One answered request: when, how long, and who took part, in working order. */
    public static final class Run {
        public final long time, latencyMs; public final List<Role> roles;
        /** The plan's steps as dispatched; empty for an answer given in one go. */
        public final List<Assignment> steps;
        Run(long time, long latencyMs, List<Role> roles, List<Assignment> steps) { this.time = time; this.latencyMs = latencyMs; this.roles = roles; this.steps = steps; }
        public String names() {
            StringBuilder b = new StringBuilder();
            for (Role r : roles) b.append(b.length() == 0 ? "" : ", ").append(r.name);
            return b.toString();
        }
    }

    private static final int KEEP = 50;
    private final Deque<Run> runs = new ArrayDeque<>();

    public synchronized Run record(long time, Response r) { return record(time, r, null); }

    /** With the dispatch of a plan: the roles that really got steps join the ones read from the answer. */
    public synchronized Run record(long time, Response r, Dispatch d) {
        List<Assignment> steps = d == null ? Collections.<Assignment>emptyList() : d.assignments();
        EnumSet<Role> in = EnumSet.copyOf(of(r));
        if (!steps.isEmpty()) { in.add(Role.PLANEJADOR); in.add(Role.SUPERVISOR); }
        for (Assignment a : steps) in.add(a.role);
        Run run = new Run(time, r.latencyMs, Collections.unmodifiableList(new ArrayList<>(in)), steps);
        runs.addFirst(run);
        while (runs.size() > KEEP) runs.removeLast();
        return run;
    }

    /** Newest first. */
    public synchronized List<Run> recent(int n) {
        List<Run> out = new ArrayList<>(runs);
        return out.subList(0, Math.min(n, out.size()));
    }

    /** Who produced this answer. Simple commands: coordinator, executor and at most one subagent. */
    public static List<Role> of(Response r) {
        EnumSet<Role> in = EnumSet.of(Role.ORQUESTRADOR);
        String intent = r.intent == null ? "" : r.intent.toLowerCase(Locale.ROOT);
        switch (r.route) {
            case TOOL: case DELEGATE: in.add(Role.EXECUTOR); break;
            case MEMORY: in.add(Role.PESQUISADOR); in.add(Role.MEMORIA); break;
            case KNOWLEDGE: in.add(Role.PESQUISADOR); in.add(Role.CONHECIMENTO); break;
            case PLAN: in.add(Role.PLANEJADOR); in.add(Role.EXECUTOR); in.add(Role.SUPERVISOR); break;
            case GENERATIVE: in.add(Role.RACIOCINADOR); break;
            case REFUSE: in.add(Role.SEGURANCA); break;
            case ERROR: in.add(Role.SUPERVISOR); break;
            default: break;
        }
        if (!r.sources.isEmpty() && r.route == Response.Route.GENERATIVE) in.add(Role.PESQUISADOR);
        for (String t : r.tools) {
            String id = t.toLowerCase(Locale.ROOT);
            if (id.startsWith("grounding")) in.add(Role.SUPERVISOR);
            else if (id.startsWith("math") || id.startsWith("units") || id.startsWith("data.stats") || id.startsWith("datetime")) in.add(Role.MATEMATICA);
            else if (id.startsWith("device")) in.add(Role.ANDROID);
            else if (id.startsWith("governor")) in.add(Role.DESEMPENHO);
            else if (id.startsWith("dev.")) in.add(Role.PROGRAMACAO);
            else if (id.startsWith("reasoning")) in.add(Role.RACIOCINADOR);
            else if (id.startsWith("reminder")) in.add(Role.ORGANIZADOR);
        }
        if (intent.equals("translate")) in.add(Role.TRADUCAO);
        if (intent.equals("teach") || intent.equals("lexicon")) in.add(Role.APRENDIZADO);
        return Collections.unmodifiableList(new ArrayList<>(in));
    }
}
