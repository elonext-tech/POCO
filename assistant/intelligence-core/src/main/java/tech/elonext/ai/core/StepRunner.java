package tech.elonext.ai.core;

import tech.elonext.ai.agent.*;
import tech.elonext.ai.language.IntentClassifier;
import tech.elonext.ai.language.Intents;
import tech.elonext.ai.util.Text;
import tech.elonext.neural.api.Outcome;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs the steps of what the owner taught, one by one, over {@link OpenTasks}: each step is taken before it runs and
 * settled after, so the same code starts a task, waits for a confirmation in the middle and picks it up after the
 * process died. A step that asks first is asked at every use, by itself; the confirmation is worth that one step only.
 */
final class StepRunner {
    private static final long ANSWER_MS = 120_000L;

    /** The step waiting for the owner: which task, which step, and whether it is a confirmation or a doubt. */
    private static final class Wait {
        final long task; final int step; final boolean doubt; final long until;
        Wait(long task, int step, boolean doubt, long until) { this.task = task; this.step = step; this.doubt = doubt; this.until = until; }
    }

    private final Intelligence ai;
    private final Map<String, Wait> waiting = new HashMap<>();

    StepRunner(Intelligence ai) { this.ai = ai; }

    void forget(String client) { waiting.remove(client); }
    boolean waits(String client) { Wait w = waiting.get(client); return w != null && w.until >= ai.now(); }

    Runnable waiting() { Map<String, Wait> was = new HashMap<>(waiting); return () -> { waiting.clear(); waiting.putAll(was); }; }

    /** The step that waits: {itself, until, true for a doubt}; null when none. */
    Object[] waitsForYes(String client) { Wait w = waiting.get(client); return w == null ? null : new Object[] {w, w.until, w.doubt}; }

    /** @param asks the owner is here to confirm a sensitive step; false for a routine, where such a step fails */
    Response start(Request req, long t0, String what, String name, List<String> steps, Intelligence.Sink sink, boolean asks) {
        return run(req, t0, ai.openTasks.get(ai.openTasks.begin(what, name, steps)), -1, sink, asks);
    }

    /** Continues a task where it stopped. A step whose end is unknown is repeated only when that changes nothing. */
    Response resume(Request req, long t0, OpenTasks.Task t, Intelligence.Sink sink) {
        for (OpenTasks.Step s : t.steps) {
            if (!s.unsure()) continue;
            if (repeatable(s.text)) { ai.openTasks.step(t.id, s.index, OpenTasks.PENDING, ""); continue; }
            waiting.put(req.client, new Wait(t.id, s.index, true, ai.now() + ANSWER_MS));
            return ai.reply(req, t0, Response.Route.CLARIFY, "Parei no meio de " + s.describe() + " e não sei se chegou a acontecer. Faço de novo ou pulo?", "task", 1, null, null);
        }
        ai.audit.record("task", req.client, "retomada: " + t.name);
        return run(req, t0, ai.openTasks.get(t.id), -1, sink, true);
    }

    private boolean repeatable(String step) {
        if (Routines.isNotice(step)) return true;
        DeviceCommands.Command c = DeviceCommands.parse(step);
        if (c != null) return DeviceTools.repeatable(c);
        String intent = ai.classifier.predict(step).intent;
        return Intents.MATH.equals(intent) || Intents.CONVERT.equals(intent) || Intents.DATETIME.equals(intent);
    }

    /** The owner's answer to a confirmation or a doubt; null when the words are about something else (the task keeps waiting). */
    Response answer(Request req, long t0, String norm, Intelligence.Sink sink) {
        Wait w = waiting.remove(req.client);
        if (w == null || ai.now() > w.until) return null;
        OpenTasks.Task t = ai.openTasks.get(w.task);
        if (t == null || w.step >= t.steps.size()) return null;
        OpenTasks.Step s = t.steps.get(w.step);
        if (norm.matches("^(?:cancela|cancelar|cancele|para|pare|deixa|deixa para la|esquece|nao quero mais)(?: tudo| isso)?$")) {
            ai.openTasks.state(t.id, OpenTasks.CANCELLED);
            return ai.reply(req, t0, Response.Route.RULE, "Certo, parei aqui. Não fiz: " + words(t.left()) + ".", "task", 1, null, null);
        }
        if (w.doubt) {
            boolean again = norm.matches("^(?:sim |pode )?(?:faz|faca|fazer|refaz|refaca|repete|repita|tenta|tente)(?: isso)?(?: de novo| outra vez| novamente)?$|^de novo$");
            boolean skip = norm.matches("^(?:nao |pode )?(?:pula|pule|pular|segue|siga|ja (?:foi|fez|aconteceu|estava feito)|aconteceu)(?: esse| essa| isso| esse passo)?$|^nao$");
            if (!again && !skip) {
                if (!norm.matches("^(?:sim|ok|pode)$")) return drop(req);
                waiting.put(req.client, new Wait(w.task, w.step, true, w.until));
                return ai.reply(req, t0, Response.Route.CLARIFY, "Diga \"faz de novo\" ou \"pula\".", "task", 1, null, null);
            }
            ai.openTasks.step(t.id, s.index, again ? OpenTasks.PENDING : OpenTasks.DONE, again ? "" : "o dono disse que já aconteceu");
            return resume(req, t0, ai.openTasks.get(t.id), sink);
        }
        if (norm.equals("sim")) { waiting.put(req.client, new Wait(w.task, w.step, false, w.until)); return ai.reply(req, t0, Response.Route.CLARIFY, "Para " + s.describe() + ", diga \"confirmo\".", "task", 1, null, null); }
        if (norm.equals("nao")) {
            ai.openTasks.step(t.id, s.index, OpenTasks.SKIPPED, "não confirmado");
            ai.audit.record("device", req.client, "não confirmado: " + s.describe());
            t = ai.openTasks.get(t.id);
            if (t.left().isEmpty()) { ai.openTasks.state(t.id, OpenTasks.CANCELLED); return ai.reply(req, t0, Response.Route.RULE, "Certo, não vou " + s.describe() + ".", "task", 1, null, null); }
            return run(req, t0, t, -1, sink, true);
        }
        if (!Intelligence.CONFIRM_DEVICE.matcher(norm).matches()) return drop(req);
        ai.yesTo(w);
        return run(req, t0, t, s.index, sink, true);
    }

    private Response drop(Request req) { waiting.remove(req.client); return null; }

    private static String words(List<OpenTasks.Step> steps) {
        List<String> l = new ArrayList<>();
        for (OpenTasks.Step s : steps) l.add(s.describe());
        return String.join(", ", l);
    }

    private Response run(Request req, long t0, OpenTasks.Task t, int confirmed, Intelligence.Sink sink, boolean asks) {
        final List<String> tools = new ArrayList<>();
        final List<OpenTasks.Step> left = t.left();
        final int total = t.steps.size();
        final AtomicInteger finished = new AtomicInteger(total - left.size());
        ai.openTasks.state(t.id, OpenTasks.RUNNING);
        sink.stage("executando");
        sink.progress(finished.get() / (float) total);
        List<Workflow.Step> flow = new ArrayList<>();
        String before = null;
        for (OpenTasks.Step s : left) {
            final String id = "s" + s.index;
            flow.add(new Workflow.Step(id, s.describe(), before == null ? null : Collections.singletonList(before), ai.openTasks.guard(t.id, s.index, results -> {
                Outcome o = one(req, t0, t, s, s.index == confirmed, asks, tools);
                if (o.ok()) sink.progress(finished.incrementAndGet() / (float) total);
                return o;
            })));
            before = id;
        }
        String what = t.what;
        Workflow.Report report = ai.tasks.run(what + " " + t.name, req.client, new Workflow(flow, ai::now, 30_000), Workflow.MAX_STEPS, 30_000).report();
        ai.lastWorkflow = report;
        ai.openTasks.end(t.id, report.state);
        String kind = "rotina".equals(what) ? "routine" : "comando".equals(what) ? "procedure" : "plan";
        ai.audit.record(kind, req.client, "executado: " + t.name + " (" + report.state + ")");
        tools.add(0, kind + ":" + t.name);
        String head = (total == left.size() ? "" : "Já estava feito: " + words(t.done()) + ".\n") + Text.capitalize(t.title()) + ":\n" + report.text();
        if (report.state != Workflow.State.WAITING) return ai.reply(req, t0, Response.Route.PLAN, head, kind, 1, null, tools);
        for (OpenTasks.Step s : ai.openTasks.get(t.id).steps)
            if (OpenTasks.WAITING.equals(s.state)) {
                waiting.put(req.client, new Wait(t.id, s.index, false, ai.now() + ANSWER_MS));
                return ai.reply(req, t0, Response.Route.CLARIFY, head + "\nConfirma " + s.describe() + "? Diga \"confirmo\" para seguir ou \"não\" para pular.", kind, 1, null, tools);
            }
        return ai.reply(req, t0, Response.Route.PLAN, head, kind, 1, null, tools);
    }

    /** One step, checked again now: only a known tool runs, and a sensitive one only with its own confirmation. */
    private Outcome one(Request req, long t0, OpenTasks.Task t, OpenTasks.Step s, boolean confirmed, boolean asks, List<String> tools) throws Exception {
        if (Routines.isNotice(s.text)) return Outcome.of(Outcome.Status.COMPLETED, Routines.noticeText(s.text, t.name));   // text only, nothing on the phone
        DeviceCommands.Command c = DeviceCommands.parse(s.text);
        Response r;
        if (c != null && c.kind != DeviceCommands.Kind.EVENT || !"pedido".equals(t.what) && !"plano".equals(t.what)) {
            if (c == null || !c.sensitive && !DeviceTools.automatable(c.kind) || c.sensitive && !asks) return Outcome.of(Outcome.Status.FAILED, "não é mais um comando que roda sem confirmação");
            if (c.sensitive && !confirmed) return Outcome.of(Outcome.Status.NEEDS_CONFIRMATION, "");
            DeviceCommands.Executor dx = ai.deviceExec();
            if (dx == null && c.kind != DeviceCommands.Kind.PROFILE) return Outcome.of(Outcome.Status.FAILED, "o aplicativo não está ligado ao aparelho agora");
            r = ai.runDevice(req, t0, dx, c);
            tools.addAll(r.tools);
            return Outcome.of(r.route == Response.Route.TOOL ? Outcome.Status.COMPLETED : Outcome.Status.FAILED, r.route == Response.Route.TOOL ? r.text : Text.clip(r.text, 160));
        }
        IntentClassifier.Prediction p = ai.classifier.predict(s.text);
        r = ai.deterministic(new Request(req.id + ":" + s.key, s.text, req.client, req.session, false, 64, req.grants), t0, s.text, s.text, p.intent, p.confidence, ai.zoned());
        if (r == null) return Outcome.of(Outcome.Status.FAILED, "não reconheci como um comando");
        tools.addAll(r.tools);
        boolean ok = r.route != Response.Route.ERROR && r.route != Response.Route.REFUSE && r.route != Response.Route.CLARIFY;
        return Outcome.of(ok ? Outcome.Status.COMPLETED : Outcome.Status.FAILED, ok ? r.text : Text.clip(r.text, 160));
    }
}
