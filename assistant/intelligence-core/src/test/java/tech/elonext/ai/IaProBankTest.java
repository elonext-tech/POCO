package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.knowledge.packs.*;
import tech.elonext.ai.util.Text;
import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The IA PRO question bank (scripts/gerar-ia-pro.py): questions with a checkable answer, asked to the whole assistant
 * without a language model, on the computer. The questions were written by this project, so the rates say how much of
 * what we decided to cover works, not how it does on questions from other people, nor on the phone.
 * "val" went from 585/702 untouched to 648/702 with fixes made only from "dev"; its errors were then read and fixed,
 * so from that point on "val" is a regression set and no longer estimates unseen questions.
 */
class IaProBankTest {
    @TempDir File dir;

    private static final class Session {
        final Intelligence ai; final List<String> ran = new ArrayList<>(); long now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli();
        Session(JdbcDb pack) throws Exception {
            ai = new Intelligence(JdbcDb.memory(), () -> now, () -> ZoneId.of("America/Sao_Paulo"));
            ai.packs.add(pack);
            FakeLlm llm = new FakeLlm();
            llm.installed = false;
            ai.setLlmProvider(llm);
            ai.setDevice(() -> new DeviceSnapshot(7680, 4000, false, 0, 80, false, false, false, 8, 216));
            ai.setDeviceExecutor(new DeviceCommands.Executor() {
                @Override public Map<String, String> launchableApps() {
                    Map<String, String> m = new TreeMap<>();
                    m.put("WhatsApp", "com.whatsapp"); m.put("Free Fire", "com.dts.freefireth"); m.put("Instagram", "com.instagram.android"); m.put("YouTube", "com.google.android.youtube");
                    return m;
                }
                @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe() + (c.kind == DeviceCommands.Kind.MEDIA || c.kind == DeviceCommands.Kind.MEDIA_SEARCH ? " música" : "") + " " + pkg); return new DeviceCommands.Result(true, "Feito."); }
            });
        }
        Response say(String turns) { Response r = null; for (String t : turns.split(" \\|\\| ")) { ran.clear(); now += 1000; r = ai.handle(Request.text(t), null); } return r; }
    }

    private static final Pattern NUMBER = Pattern.compile("(?<![\\d.,])-?\\d+(?:\\.\\d{3})*(?:,\\d+)?(?:/\\d+)?");

    /** The expected value is stated in the first line, as a decimal, a rounded decimal or a fraction. */
    static boolean states(String text, String expected) {
        double want = Double.parseDouble(expected);
        for (Matcher m = NUMBER.matcher(text.split("\n")[0].replace('−', '-')); m.find(); ) {
            String[] p = m.group().replaceAll("\\.(?=\\d{3})", "").replace(',', '.').split("/");
            double got = Double.parseDouble(p[0]) / (p.length > 1 ? Double.parseDouble(p[1]) : 1);
            if (Math.abs(got - want) <= Math.max(5.1e-5, Math.abs(want) * 1e-9)) return true;
        }
        return false;
    }

    static boolean right(String kind, String expected, Response r, List<String> ran) {
        switch (kind) {
            case "num": return states(r.text, expected);
            case "cmd": return ran.size() == 1 && Text.fold(ran.get(0)).contains(Text.fold(expected));
            case "fora":
                if (r.route == Response.Route.CLARIFY || r.route == Response.Route.REFUSE || r.route == Response.Route.ERROR || r.route == Response.Route.DELEGATE) return true;
                return r.text.matches("(?s)^(?:Não tenho|Não encontrei|Ainda não sei|Ainda não tenho).*");
            default:
                if (r.route == Response.Route.REFUSE || r.route == Response.Route.DELEGATE || r.route == Response.Route.ERROR) return false;   // a refusal that repeats the word is not an answer
                for (String e : expected.split("\\|")) if (Text.fold(r.text).contains(Text.fold(e))) return true;
                return false;
        }
    }

    @Test void bank() throws Exception {
        JdbcDb pack = JdbcDb.memory();
        EssentialPack.build(pack, dir);
        StringBuilder report = new StringBuilder("Banco IA PRO (perguntas escritas pela equipe, sem modelo de linguagem, no computador)\n");
        int grand = 0;
        for (String split : new String[] {"dev", "val", "independente", "independente2"}) {
            Map<String, int[]> area = new LinkedHashMap<>();
            StringBuilder wrong = new StringBuilder();
            Session shared = null;
            for (String l : Files.readAllLines(Bench.fixtures().resolve("ia-pro-" + split + ".tsv"), StandardCharsets.UTF_8)) {
                if (l.startsWith("#") || l.trim().isEmpty()) continue;
                String[] c = l.split("\t");
                // Conversations and personal questions start clean; independent questions share one assistant.
                boolean alone = c[1].equals("coloquial") || c[1].equals("fora de escopo");
                if (alone) { ask(new Session(pack), c, area, wrong); continue; }
                if (shared == null) shared = new Session(pack);
                shared.ai.newConversation();   // no follow-up between independent questions, and the clock stays at 10:00
                ask(shared, c, area, wrong);
            }
            int ok = 0, n = 0;
            report.append("\nLote ").append(split).append('\n');
            for (Map.Entry<String, int[]> e : area.entrySet()) {
                int[] v = e.getValue(); ok += v[0]; n += v[1];
                report.append(String.format(Locale.ROOT, "  %-16s %3d/%3d  %.1f%%%n", e.getKey(), v[0], v[1], 100.0 * v[0] / v[1]));
            }
            report.append(String.format(Locale.ROOT, "  %-16s %3d/%3d  %.1f%%%n", "total", ok, n, 100.0 * ok / n));
            new File("build/reports/elx").mkdirs();
            Files.write(new File("build/reports/elx/ia-pro-" + split + "-erros.txt").toPath(), wrong.toString().getBytes(StandardCharsets.UTF_8));
            grand += n;
            if (!split.startsWith("independente")) for (Map.Entry<String, int[]> e : area.entrySet()) assertTrue(e.getValue()[0] >= e.getValue()[1] * floor(e.getKey()), split + " " + e.getKey() + " abaixo do piso:\n" + wrong);
        }
        Bench.report("ia-pro-banco.txt", report.toString());
        assertTrue(grand >= 1000, "" + grand);
    }

    /**
     * The same questions with a real conversation model on this computer, for any file in the bank's format.
     * Prints the rate and writes the misses; it decides nothing. Runs only with -Delx.bank=file[,file] (and the engine).
     * In batches: -Delx.bank.out=file keeps each answer and a new run goes on from there; -Delx.bank.seconds=n stops asking after n.
     */
    @Test void bankWithTheRealModel() throws Exception {
        String files = System.getProperty("elx.bank", ""), engine = System.getProperty("elx.engine", ""), gen = System.getProperty("elx.gen", "");
        org.junit.jupiter.api.Assumptions.assumeTrue(!files.isEmpty(), "sem -Delx.bank");
        boolean real = new File(engine).canExecute();
        JdbcDb pack = JdbcDb.memory();
        EssentialPack.build(pack, dir);
        for (String file : files.split(",")) {
            Map<String, int[]> area = new LinkedHashMap<>(), routes = new LinkedHashMap<>();
            StringBuilder wrong = new StringBuilder();
            long worst = 0, sum = 0; int n = 0, rows = 0;
            // One line per answered question, written as soon as it is answered: a run cut short goes on from there.
            String kept = System.getProperty("elx.bank.out", "");
            File progress = kept.isEmpty() ? null : new File(kept);
            Map<String, String[]> done = new LinkedHashMap<>();
            if (progress != null && progress.isFile()) for (String l : Files.readAllLines(progress.toPath(), StandardCharsets.UTF_8)) { String[] d = l.split("\t", 7); if (d.length == 7) done.put(d[0], d); }
            String budget = System.getProperty("elx.bank.seconds", "");
            long until = budget.isEmpty() ? Long.MAX_VALUE : System.nanoTime() + Long.parseLong(budget) * 1_000_000_000L;
            try (tech.elonext.ai.engine.NativeLlm llm = real ? tech.elonext.ai.engine.NativeLlm.start(gen.replace(".gguf", ""), engine, new File(System.getProperty("elx.models", ""), gen).getPath(), 4096, 4, 0.6f, 300_000) : null) {
                Session shared = null;
                for (String l : Files.readAllLines(new File(file).toPath(), StandardCharsets.UTF_8)) {
                    if (l.startsWith("#") || l.trim().isEmpty()) continue;
                    String[] c = l.split("\t");
                    rows++;
                    String[] d = done.get(c[0]);
                    if (d == null) {
                        if (System.nanoTime() > until) continue;
                        boolean alone = c[1].equals("coloquial") || c[1].equals("fora de escopo");
                        Session s = alone || shared == null ? new Session(pack) : shared;
                        if (!alone) { shared = s; s.ai.newConversation(); }
                        if (real) s.ai.setLlmProvider(new LlmProvider() {
                            @Override public List<tech.elonext.neural.core.Router.Model> installed() { return Collections.singletonList(new tech.elonext.neural.core.Router.Model(llm.modelId(), 900, 1, false)); }
                            @Override public tech.elonext.ai.engine.LlmEngine acquire(String id, tech.elonext.ai.governor.ResourceGovernor.Budget b) { return llm; }
                            @Override public String template(String id) { return gen.startsWith("gemma4") ? "gemma4" : "chatml"; }
                        });
                        long t = System.nanoTime();
                        Response r = s.say(c[2]);
                        long ms = (System.nanoTime() - t) / 1_000_000;
                        d = new String[] {c[0], c[1], right(c[3], c[4], r, s.ran) ? "1" : "0", r.route.name(), Long.toString(ms), c[2], Text.clip(r.text.replace('\n', '|').replace('\t', ' '), 400)};
                        if (progress != null) Files.write(progress.toPath(), (String.join("\t", d) + "\n").getBytes(StandardCharsets.UTF_8), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                    }
                    boolean ok = d[2].equals("1");
                    long ms = Long.parseLong(d[4]);
                    sum += ms; worst = Math.max(worst, ms); n++;
                    int[] v = area.computeIfAbsent(c[1], k -> new int[2]); v[1]++; if (ok) v[0]++;
                    v = routes.computeIfAbsent(d[3], k -> new int[2]); v[1]++; if (ok) v[0]++;
                    if (!ok) wrong.append(c[0]).append('\t').append(c[2]).append("\tesperado ").append(c[4]).append("\tveio ").append(d[3]).append(": ").append(Text.clip(d[6], 170)).append('\n');
                }
            }
            StringBuilder out = new StringBuilder("Arquivo " + new File(file).getName() + (real ? ", com " + gen : ", sem modelo") + ", neste computador" + (n < rows ? "; PARCIAL, " + n + " de " + rows + " perguntas" : "") + "\n");
            int ok = 0;
            for (Map<String, int[]> m : Arrays.asList(area, routes)) for (Map.Entry<String, int[]> e : m.entrySet()) {
                int[] v = e.getValue(); if (m == area) ok += v[0];
                out.append(String.format(Locale.ROOT, "  %-16s %3d/%3d%n", e.getKey(), v[0], v[1]));
            }
            out.append(String.format(Locale.ROOT, "  total %d/%d = %.1f%%; média %d ms, pior %d ms%n", ok, n, 100.0 * ok / n, sum / Math.max(1, n), worst));
            new File("build/reports/elx").mkdirs();
            Files.write(new File("build/reports/elx/modelo-" + new File(file).getName() + ".txt").toPath(), (out + "\n" + wrong).getBytes(StandardCharsets.UTF_8));
            System.out.println(out);
        }
    }

    /** Regression floors, set below what was measured: arithmetic has one right answer; retrieval and small talk vary more. */
    private static double floor(String area) { return area.equals("conhecimento") ? 0.75 : area.equals("coloquial") || area.equals("fora de escopo") ? 0.85 : 0.95; }

    private static Response ask(Session s, String[] c, Map<String, int[]> area, StringBuilder wrong) {
        Response r = s.say(c[2]);
        int[] v = area.computeIfAbsent(c[1], k -> new int[2]);
        v[1]++;
        if (right(c[3], c[4], r, s.ran)) v[0]++;
        else wrong.append(c[0]).append('\t').append(c[2]).append("\tesperado ").append(c[4]).append("\tveio ").append(r.route).append(": ").append(Text.clip(r.text.replace('\n', '|'), 170)).append('\n');
        return r;
    }
}
