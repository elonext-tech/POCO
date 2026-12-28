package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.engine.*;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.neural.core.Router;
import java.io.File;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * §11 benchmark with real models: word problems answered by free generation versus program-aided reasoning
 * (grammar-constrained expression + MathEngine + verifier), through the orchestrator.
 *   ./gradlew :intelligence-core:test --tests '*ReasoningIT*' -Delx.engine=… -Delx.models=… -Delx.reason=qwen35-08b.gguf,qwen35-2b.gguf
 */
class ReasoningIT {
    static final Pattern NUM = Pattern.compile("-?\\d+(?:[.,]\\d+)?");

    @Test void programAidedVersusFreeGeneration() throws Exception {
        String engine = System.getProperty("elx.engine", ""), list = System.getProperty("elx.reason", "");
        assumeTrue(new File(engine).canExecute() && !list.isEmpty(), "motor/modelos ausentes");
        List<String[]> cases = Bench.split(Bench.tsv(System.getProperty("elx.set", "").isEmpty() ? "reasoning-bench.tsv" : System.getProperty("elx.set")));
        StringBuilder r = new StringBuilder("Raciocínio com programa (§11), " + cases.size() + " problemas (" + (System.getProperty("elx.set", "").isEmpty() ? "dev, otimista, " : System.getProperty("elx.set") + ", ") + Bench.splitLabel() + "), host x86-64, " + Integer.getInteger("elx.threads", 4) + " threads, temp 0,6:\n");
        for (String file : list.split(",")) {
            File model = new File(System.getProperty("elx.models", ""), file.trim());
            assumeTrue(model.isFile(), "modelo ausente: " + model);
            try (NativeLlm llm = NativeLlm.start(file.replace(".gguf", ""), engine, model.getPath(), 4096, Integer.getInteger("elx.threads", 4), 0.6f, 300_000)) {
                int repeats = Integer.getInteger("elx.reason.repeats", 1);
                for (String m : System.getProperty("elx.reason.modes", "0,1,3").split(",")) for (int mode : new int[] {Integer.parseInt(m.trim())}) for (int rep = 0; rep < repeats; rep++) {
                    boolean pal = mode > 0;
                    int solvable = 0, right = 0, unsolvable = 0, abstained = 0, wrongAbstain = 0, rejected = 0;
                    long ms = 0;
                    StringBuilder errors = new StringBuilder();
                    for (String[] c : cases) {
                        Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
                        ai.setProgramAided(pal);
                        if (pal) ai.setProgramAidedSamples(mode);
                        ai.setLlmProvider(new LlmProvider() {
                            @Override public List<Router.Model> installed() { return Collections.singletonList(new Router.Model(llm.modelId(), 900, 1, false)); }
                            @Override public LlmEngine acquire(String id, ResourceGovernor.Budget b) { return llm; }
                            @Override public String template(String id) { return "chatml"; }
                        });
                        long t0 = System.nanoTime();
                        Response resp = ai.handle(Request.text(c[0]), null);
                        ms += (System.nanoTime() - t0) / 1_000_000;
                        if (ai.lastReasoning != null && ai.lastReasoning.status == tech.elonext.ai.reasoning.ProgramAidedSolver.Status.REJECTED) rejected++;
                        boolean abstain = resp.route == Response.Route.CLARIFY || resp.text.toLowerCase(Locale.ROOT).matches("(?s).*(\\bfalta\\b|não (é possível|dá para|consigo|sei|posso)|não há informaç|não foi informad|sem (saber|informaç)|precis[oa] saber|não (diz|informa)).*");
                        if (c[1].equals("?")) {
                            unsolvable++;
                            if (abstain) abstained++; else errors.append("  [inventou] ").append(c[0]).append(" → ").append(clip(resp.text)).append('\n');
                        } else {
                            solvable++;
                            String last = lastNumber(resp.text);
                            boolean ok = last != null && Math.abs(Double.parseDouble(last) - Double.parseDouble(c[1])) < 1e-6;
                            if (ok) right++;
                            else { if (abstain) wrongAbstain++; errors.append("  [").append(c[1]).append("] ").append(c[0]).append(" → ").append(clip(resp.text)).append('\n'); }
                        }
                    }
                    r.append(String.format(Locale.ROOT, "%s, %s: acertos %d/%d (%.3f); abstenção correta %d/%d; abstenções indevidas %d; propostas rejeitadas pelo verificador %d; %.1f s por problema%n",
                        file, (pal ? "com programa (GBNF), amostras=" + mode : "geração livre") + ", rodada " + (rep + 1), right, solvable, right / (double) solvable, abstained, unsolvable, wrongAbstain, rejected, ms / 1000.0 / cases.size()));
                    r.append(errors);
                }
            }
        }
        Bench.report("reasoning" + (System.getProperty("elx.set", "").isEmpty() ? "" : "-novo") + System.getProperty("elx.split", "") + ".txt", r.toString());
        assertTrue(r.length() > 0);
    }

    /**
     * The answer's number: in "O resultado é 40 (conta: …)" the first; in free text the last one stated, before any
     * "Passo a passo" explanation (the deterministic solvers answer "Dá 168. Passo a passo: 24 × 7.", whose last
     * number is a factor of the sum, not the answer; reviewed by evaluation-reviewer, same rule for every mode).
     */
    static String lastNumber(String text) {
        int steps = text.indexOf("Passo a passo");
        if (steps > 0) text = text.substring(0, steps);
        String t = text.replaceAll("(\\d)\\.(\\d{3})(?!\\d)", "$1$2");
        Matcher res = Pattern.compile("resultado é (-?\\d+(?:[.,]\\d+)?)").matcher(t);
        if (res.find()) return res.group(1).replace(',', '.');
        Matcher m = NUM.matcher(t);
        String last = null;
        while (m.find()) last = m.group();
        return last == null ? null : last.replace(',', '.');
    }

    static String clip(String s) { s = s.replace('\n', ' '); return s.length() > 160 ? s.substring(0, 160) + "…" : s; }
}
