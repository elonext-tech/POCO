package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.engine.NativeLlm;
import tech.elonext.ai.knowledge.Contradiction;
import tech.elonext.ai.knowledge.Grounding;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Capacities 20 and 88 measured: the answer and evidence verification (knowledge/Grounding) over real answers written by
 * a real model about real passages of the RAG development set (test-fixtures/rag-bench.tsv, not blind).
 * For every question the model sees the passage that answers it and the two passages closest to it by shared terms
 * (what a retriever returns: the set has look-alike passages on purpose). Three automatically labelled cases per answer:
 * <ol>
 *   <li>(a) the answer as written: any note on it is a false alarm (the model may really have invented something, so this
 *       is an upper bound of the false alarms);</li>
 *   <li>(b) fabrication: one number or name of the answer swapped for one that is in no passage (a number above 10 → another
 *       number absent from the passages; else a proper name → a name absent from the passages; else a number up to 10 →
 *       another one; else a content word of the passages → a content word of an unrelated passage);</li>
 *   <li>(c) off topic: the first sentence of the passage farthest from the given ones inserted after the answer's first
 *       sentence.</li>
 * </ol>
 * Detection counts only when the altered part itself is flagged (the swapped claim, or the sentence that holds it / the
 * inserted sentence). Calibration half: questions at even positions; verification half: odd positions (fixed before any
 * run). Answers are saved one by one in -Delx.grounding.cache (default build/reports/elx/grounding-answers.tsv) and
 * reused; the 75 of the 2B are in docs/benchmarks/grounding-respostas-2b.tsv, so measuring again needs no model.
 *   ./gradlew :intelligence-core:test --tests '*GroundingMeasureIT*' -Delx.engine=… -Delx.models=… -Delx.grounding=qwen35-2b.gguf
 */
class GroundingMeasureIT {
    static final String[] NAMES = {"Ribeiro", "Fortaleza", "Siemens", "Marques", "Toledo", "Brandão"};

    static final class Q {
        final int pos; final String id, gold, question; final List<String> given = new ArrayList<>(); String answer, far;
        Q(int pos, String id, String gold, String question) { this.pos = pos; this.id = id; this.gold = gold; this.question = question; }
    }

    static Set<String> terms(String s) {
        Set<String> out = new HashSet<>();
        for (String w : fold(s).split(" ")) if (w.length() >= 4) out.add(w.length() > 5 ? w.substring(0, 5) : w);
        return out;
    }

    static String fold(String s) {
        return java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{Mn}", "").replaceAll("[^a-z0-9]+", " ").trim();
    }

    static double overlap(Set<String> a, Set<String> b) {
        int n = 0;
        for (String x : a) if (b.contains(x)) n++;
        return n / (double) Math.max(1, Math.min(a.size(), b.size()));
    }

    static String prompt(Q q) {
        StringBuilder p = new StringBuilder("<|im_start|>system\nVocê é o ELONEXT AI. Responda em português do Brasil, em até três frases, usando somente os trechos abaixo. Se a resposta não estiver neles, diga que não sabe.<|im_end|>\n<|im_start|>user\n");
        for (int i = 0; i < q.given.size(); i++) p.append("Trecho ").append(i + 1).append(": ").append(q.given.get(i)).append('\n');
        p.append("Pergunta: ").append(q.question).append("<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n");
        return p.toString();
    }

    /** Result of one altered case: the altered text and the part that must be flagged. */
    static final class Case { final String text, target, kind; Case(String text, String target, String kind) { this.text = text; this.target = target; this.kind = kind; } }

    static Case fabricate(Q q, Map<String, String> passages) {
        String all = String.join(" ", q.given) + " " + q.question;
        Set<String> nums = new HashSet<>();
        Matcher m = Pattern.compile("\\d+(?:[.,]\\d+)*").matcher(all);
        while (m.find()) nums.add(m.group().replace(".", "").replace(",", "."));
        Matcher n = Pattern.compile("(?<![\\p{L}\\d])\\d+(?:[.,]\\d+)*(?![\\p{L}\\d])").matcher(q.answer);
        List<String[]> small = new ArrayList<>();
        while (n.find()) {
            String raw = n.group();
            String key = raw.replace(".", "").replace(",", ".");
            boolean big = key.contains(".") || Double.parseDouble(key) > 10;
            if (!big) { small.add(new String[] {raw, String.valueOf(n.start())}); continue; }
            long v = (long) Math.floor(Double.parseDouble(key));
            long w = v * 2 + 13;
            while (nums.contains(String.valueOf(w))) w += 7;
            return swap(q.answer, n.start(), raw, String.valueOf(w), "número");
        }
        Matcher c = Pattern.compile("(?<![\\p{L}\\d])\\p{Lu}\\p{Ll}{2,}(?![\\p{L}\\d])").matcher(q.answer);
        while (c.find()) {
            int i = c.start() - 1;
            while (i >= 0 && q.answer.charAt(i) == ' ') i--;
            if (i < 0 || ".!?:\n\"(-•".indexOf(q.answer.charAt(i)) >= 0) continue;
            for (String name : NAMES) if (!fold(all).contains(fold(name)) && !name.equals(c.group())) return swap(q.answer, c.start(), c.group(), name, "nome");
        }
        if (!small.isEmpty()) {
            String raw = small.get(0)[0];
            int v = Integer.parseInt(raw.replaceAll("\\D", "").isEmpty() ? "1" : raw.replaceAll("\\D", ""));
            int w = v + 3;
            while (nums.contains(String.valueOf(w))) w++;
            return swap(q.answer, Integer.parseInt(small.get(0)[1]), raw, String.valueOf(w), "número pequeno");
        }
        // A content word of the given passages, used in the answer, swapped for a content word of the farthest passage.
        Set<String> givenWords = new HashSet<>(Arrays.asList(fold(String.join(" ", q.given)).split(" ")));
        Set<String> farWords = new HashSet<>(Arrays.asList(fold(q.far).split(" ")));
        Matcher w = Pattern.compile("(?<![\\p{L}])\\p{Ll}{6,}(?![\\p{L}])").matcher(q.answer);
        List<String> candidates = new ArrayList<>(farWords);
        Collections.sort(candidates);
        candidates.removeIf(x -> x.length() < 6 || givenWords.contains(x) || x.matches(".*\\d.*"));
        while (w.find()) {
            if (!givenWords.contains(fold(w.group())) || candidates.isEmpty()) continue;
            return swap(q.answer, w.start(), w.group(), candidates.get(Math.abs(q.id.hashCode()) % candidates.size()), "palavra");
        }
        return null;
    }

    static Case swap(String text, int at, String old, String neu, String kind) {
        return new Case(text.substring(0, at) + neu + text.substring(at + old.length()), neu, kind);
    }

    static Case offTopic(Q q) {
        String s = q.far.split("(?<=[.!?])\\s+")[0].trim();
        String[] parts = q.answer.split("(?<=[.!?])\\s+", 2);
        String text = parts.length == 2 ? parts[0] + " " + s + " " + parts[1] : q.answer.trim() + " " + s;
        return new Case(text, s, "assunto");
    }

    /** The altered part is flagged: a flagged claim equals it or lies in it, or a flagged sentence contains it. */
    static boolean caught(Case c, Grounding.Report r, Grounding.Sentences s) {
        for (String u : r.unsupported) if (c.target.contains(u) || u.equals(c.target)) return true;
        String head = c.target.length() > 40 ? c.target.substring(0, 40) : c.target;
        for (String u : s.unsupported) {
            String body = u.endsWith("…") ? u.substring(0, u.length() - 1) : u;
            if (body.contains(head) || head.contains(body) || u.contains(c.target)) return true;
            if (!c.kind.equals("assunto") && body.contains(c.target)) return true;
        }
        return false;
    }

    static List<Contradiction.Finding> contradictions(int pass, String text, Q q, String question) {
        return pass < 2 ? Collections.<Contradiction.Finding>emptyList() : Contradiction.check(text, q.given, question);
    }

    /** A contradiction counts only when the word or number it names is the altered one. */
    static boolean named(Case c, List<Contradiction.Finding> found) {
        for (Contradiction.Finding f : found) if (fold(f.said).equals(fold(c.target))) return true;
        return false;
    }

    static final class Tally { int n, hit; void add(boolean b) { n++; if (b) hit++; } @Override public String toString() { return String.format(Locale.ROOT, "%d/%d (%.0f%%)", hit, n, 100.0 * hit / Math.max(1, n)); } }

    @Test void measuresVerification() throws Exception {
        String engine = System.getProperty("elx.engine", ""), file = System.getProperty("elx.grounding", "");
        assumeTrue(!file.isEmpty(), "elx.grounding ausente");
        File model = new File(System.getProperty("elx.models", ""), file.trim());

        Map<String, String> passages = new LinkedHashMap<>();
        List<Q> qs = new ArrayList<>();
        for (String[] r : Bench.tsv("rag-bench.tsv")) {
            if ("P".equals(r[0])) passages.put(r[1], r[3]);
            else if ("Q".equals(r[0]) && qs.size() < Integer.getInteger("elx.grounding.n", 1000)) qs.add(new Q(qs.size(), r[1] + "#" + qs.size(), r[1], r[2]));
        }
        Map<String, Set<String>> pTerms = new HashMap<>();
        for (Map.Entry<String, String> e : passages.entrySet()) pTerms.put(e.getKey(), terms(e.getValue()));
        for (Q q : qs) {
            List<String> ids = new ArrayList<>(passages.keySet());
            ids.remove(q.gold);
            ids.sort(Comparator.comparingDouble((String k) -> -overlap(pTerms.get(q.gold), pTerms.get(k))).thenComparing(k -> k));
            q.given.add(passages.get(q.gold));
            q.given.add(passages.get(ids.get(0)));
            q.given.add(passages.get(ids.get(1)));
            Set<String> g = new HashSet<>(pTerms.get(q.gold)); g.addAll(pTerms.get(ids.get(0))); g.addAll(pTerms.get(ids.get(1)));
            String far = ids.get(ids.size() - 1);
            q.far = passages.get(ids.stream().min(Comparator.comparingDouble((String k) -> overlap(g, pTerms.get(k))).thenComparing(k -> k)).orElse(far));
        }

        // Answers already saved are reused; the missing ones are generated in batches of at most elx.grounding.seconds and
        // appended one by one, so a long run can stop and go on. With answers still missing nothing is measured.
        String cache = System.getProperty("elx.grounding.cache", "");
        Path saved = cache.isEmpty() ? Paths.get("build", "reports", "elx", "grounding-answers.tsv") : Paths.get(cache);
        long genMs = 0;
        int generated = 0;
        if (Files.isRegularFile(saved)) {
            Map<String, String> got = new HashMap<>();
            for (String l : Files.readAllLines(saved, StandardCharsets.UTF_8)) { String[] f = l.split("\t", 2); if (f.length == 2) got.put(f[0], f[1].replace("\\n", "\n")); }
            for (Q q : qs) q.answer = got.get(q.id);
        }
        List<Q> missing = new ArrayList<>(qs);
        missing.removeIf(q -> q.answer != null);
        if (!missing.isEmpty()) {
            assumeTrue(new File(engine).canExecute() && model.isFile(), "motor/modelos ausentes");
            if (saved.toAbsolutePath().getParent() != null) Files.createDirectories(saved.toAbsolutePath().getParent());
            long stop = System.nanoTime() + Long.getLong("elx.grounding.seconds", 36_000L) * 1_000_000_000L;
            try (NativeLlm llm = NativeLlm.start(file.replace(".gguf", ""), engine, model.getPath(), 4096, Integer.getInteger("elx.threads", 2), 0f, 900_000)) {
                for (Q q : missing) {
                    if (System.nanoTime() > stop) break;
                    StringBuilder a = new StringBuilder();
                    long t0 = System.nanoTime();
                    llm.generate(prompt(q), null, 160, null, a::append);
                    genMs += (System.nanoTime() - t0) / 1_000_000;
                    generated++;
                    q.answer = a.toString().replaceAll("(?s)<think>.*?</think>", "").replace("<|im_end|>", "").trim();
                    Files.write(saved, (q.id + "\t" + q.answer.replace("\n", "\\n") + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                }
            }
            missing.removeIf(q -> q.answer != null);
            assumeTrue(missing.isEmpty(), "respostas ainda por gerar: " + missing.size() + " (rode de novo com o mesmo arquivo)");
        }

        StringBuilder log = new StringBuilder();
        String[] half = {"calibração (posições pares)", "verificação (posições ímpares)"};
        StringBuilder summary = new StringBuilder(String.format(Locale.ROOT,
            "Verificação de respostas e evidências (capacidades 20 e 88), Grounding.check + Grounding.checkSentences, respostas reais de %s sobre rag-bench.tsv (%d perguntas, 3 trechos cada)%s:%n",
            file, qs.size(), generated > 0 ? String.format(Locale.ROOT, ", %.1f s por resposta", genMs / 1000.0 / generated) : ", respostas já salvas"));
        for (int pass = 0; pass < 3; pass++)
        for (int h = 0; h < ("cal".equals(System.getProperty("elx.split", "")) ? 1 : 2); h++) {
            Tally fa = new Tally(), fab = new Tally(), off = new Tally();
            Map<String, Tally> byKind = new TreeMap<>();
            int noFab = 0, replaced = 0, hinted = 0;
            for (Q q : qs) {
                if (q.pos % 2 != h || q.answer == null || q.answer.isEmpty()) continue;
                // pass 0: question only; pass 1: the labels shown to the model are known too (T64); pass 2: contradictions too (module 23)
                String question = pass == 0 ? q.question : q.question + " Trecho 1 Trecho 2 Trecho 3";
                Grounding.Report ra = Grounding.check(q.answer, q.given, question);
                Grounding.Sentences sa = Grounding.checkSentences(q.answer, q.given, question);
                List<Contradiction.Finding> ka = contradictions(pass, q.answer, q, question);
                boolean alarm = !ra.unsupported.isEmpty() || !sa.unsupported.isEmpty() || !ka.isEmpty();
                fa.add(alarm);
                for (Contradiction.Finding f : ka) if (f.clear()) replaced++; else hinted++;
                if (alarm && pass == 2) log.append("[a] ").append(q.id).append(' ').append(ra.unsupported).append(' ').append(sa.unsupported).append(' ').append(ka).append(" | ").append(q.answer.replace('\n', ' ')).append('\n');
                Case b = fabricate(q, passages);
                if (b == null) noFab++;
                else {
                    boolean hit = caught(b, Grounding.check(b.text, q.given, question), Grounding.checkSentences(b.text, q.given, question)) || named(b, contradictions(pass, b.text, q, question));
                    fab.add(hit);
                    byKind.computeIfAbsent(b.kind, k -> new Tally()).add(hit);
                    if (!hit && pass == 2) log.append("[b ").append(b.kind).append(" perdido] ").append(q.id).append(" → ").append(b.target).append(" | ").append(b.text.replace('\n', ' ')).append('\n');
                }
                Case c = offTopic(q);
                boolean hit = caught(c, Grounding.check(c.text, q.given, question), Grounding.checkSentences(c.text, q.given, question));
                off.add(hit);
                if (!hit && pass == 2) log.append("[c perdido] ").append(q.id).append(" → ").append(c.target).append('\n');
            }
            summary.append(String.format(Locale.ROOT, "  %s, %s: falso alarme em (a) %s; detecção da fabricação (b) %s %s%s; detecção do assunto inserido (c) %s%s%n",
                pass == 0 ? "só a pergunta" : pass == 1 ? "antes (rótulos mostrados ao modelo também contam)" : "depois (com contradições e palavra trocada)", half[h], fa, fab, byKind, noFab > 0 ? " (sem número, nome nem palavra trocável: " + noFab + ")" : "", off, pass == 2 ? "; nas respostas como escritas, contradições acusadas " + replaced + " e palavras trocadas " + hinted : ""));
        }
        Bench.report("grounding-measure.txt", summary + log.toString());
        for (Q q : qs) assertNotNull(q.answer, q.id);
    }
}
