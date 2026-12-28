package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.engine.NativeLlm;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.memory.MemoryStore;
import tech.elonext.neural.api.*;
import tech.elonext.neural.core.*;
import java.io.File;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * §12 function calling with real models: the model picks one read-only tool (or none) under a grammar
 * generated from the tool contracts, and the Neural Core executor runs it.
 *   ./gradlew :intelligence-core:test --tests '*ToolCallingIT*' -Delx.engine=… -Delx.models=… -Delx.reason=qwen35-08b.gguf,qwen35-2b.gguf
 */
class ToolCallingIT {
    /** -Delx.tools.rules=false measures the model alone; the default measures the production path (rules, then the model, with argument repair). */
    static final boolean RULES = Boolean.parseBoolean(System.getProperty("elx.tools.rules", "true"));

    @Test void modelChoosesToolsUnderTheGrammar() throws Exception {
        String engine = System.getProperty("elx.engine", ""), list = System.getProperty("elx.reason", "");
        assumeTrue(new File(engine).canExecute() && !list.isEmpty(), "motor/modelos ausentes");
        List<String[]> cases = Bench.split(Bench.tsv(System.getProperty("elx.set", "").isEmpty() ? "tool-routing.tsv" : System.getProperty("elx.set")));
        tech.elonext.ai.storage.Db db = JdbcDb.memory();
        MemoryStore memory = new MemoryStore(db, System::currentTimeMillis);
        KnowledgeBase knowledge = new KnowledgeBase(db, System::currentTimeMillis);
        Reminders reminders = new Reminders(db, System::currentTimeMillis);
        List<ToolSpec> offered = new ArrayList<>();
        try (Executor executor = new Executor(System::currentTimeMillis, Thread::sleep, new Backoff(50, 200, new Random(1)), 1, 3000)) {
            for (Tool t : BuiltinTools.create(memory, knowledge, reminders)) {
                executor.register(t);
                if (t.spec().risk == Risk.READ_ONLY) offered.add(t.spec());
            }
            StringBuilder r = new StringBuilder("Chamada de ferramentas com gramática (§12), " + cases.size() + " pedidos (" + System.getProperty("elx.set", "") + " " + Bench.splitLabel() + (RULES ? ", regras determinísticas antes do modelo" : ", só o modelo") + "), ferramentas oferecidas "
                + offered.size() + " (somente leitura), host x86-64, " + Integer.getInteger("elx.threads", 4) + " threads, temp 0,6:\n");
            for (String file : list.split(",")) {
                File model = new File(System.getProperty("elx.models", ""), file.trim());
                assumeTrue(model.isFile(), "modelo ausente: " + model);
                try (NativeLlm llm = NativeLlm.start(file.replace(".gguf", ""), engine, model.getPath(), 4096, Integer.getInteger("elx.threads", 4), 0.6f, 300_000)) {
                    int choice = 0, valid = 0, resultOk = 0, withResult = 0, malformed = 0;
                    long ms = 0;
                    StringBuilder errors = new StringBuilder();
                    for (int i = 0; i < cases.size(); i++) {
                        String[] c = cases.get(i);
                        ToolCalling.Routed routed = ToolCalling.route(llm, executor, offered, c[0], "it" + i, RULES);
                        ms += routed.millis;
                        String got = routed.choice.none ? ToolCalling.NONE : routed.choice.call != null ? routed.choice.call.toolId : "erro: " + routed.choice.error;
                        if (routed.choice.error != null) malformed++; else valid++;
                        boolean right = got.equals(c[1]);
                        if (right) choice++;
                        String detail = routed.outcome == null ? "" : routed.outcome.toString();
                        if (c.length > 2 && !c[2].isEmpty()) {
                            withResult++;
                            if (right && detail.contains(c[2])) resultOk++;
                            else errors.append("  [resultado ").append(c[2]).append("] ").append(c[0]).append(" → ").append(got).append(' ')
                                .append(routed.choice.call == null ? "" : routed.choice.call.args).append(' ').append(detail).append('\n');
                        } else if (!right) errors.append("  [").append(c[1]).append("] ").append(c[0]).append(" → ").append(got).append('\n');
                    }
                    r.append(String.format(Locale.ROOT, "%s: ferramenta certa %d/%d (%.3f); saída válida %d/%d; resultado certo %d/%d; %.1f s por pedido%n",
                        file, choice, cases.size(), choice / (double) cases.size(), valid, cases.size(), resultOk, withResult, ms / 1000.0 / cases.size()));
                    r.append(errors);
                }
            }
            Bench.report("tool-calling" + (System.getProperty("elx.set", "").isEmpty() ? "" : "-novo") + System.getProperty("elx.split", "") + ".txt", r.toString());
            assertTrue(r.length() > 0);
        }
    }
}
