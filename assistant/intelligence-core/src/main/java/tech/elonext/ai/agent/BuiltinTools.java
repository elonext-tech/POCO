package tech.elonext.ai.agent;

import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.memory.*;
import tech.elonext.ai.reasoning.*;
import tech.elonext.neural.api.*;
import java.util.*;

/**
 * Local tools with typed contracts (Neural Core ToolSpec). Each declares risk, timeout and arguments;
 * the Neural Core Executor validates and runs them. Tools return data; only verified effects are COMPLETED.
 */
public final class BuiltinTools {
    private BuiltinTools() {}

    /** At the end of the detail when that reminder was already waiting. */
    public static final String THERE = " (já existia)";

    public static List<Tool> create(MemoryStore memory, KnowledgeBase knowledge, Reminders reminders) {
        List<Tool> t = new ArrayList<>();
        t.add(simple(ToolSpec.builder("math.evaluate", Risk.READ_ONLY).description("Calcula uma conta com números: divisão, multiplicação, potência (^), raiz (sqrt) e as demais operações aritméticas")
                .arg(ArgSpec.text("expression", true, 200, "[0-9.+\\-*/^%() a-z]+")).timeoutMs(2000).maxAttempts(1).build(),
            a -> { MathEngine.Result r = MathEngine.evaluate(a.get("expression")); return Outcome.of(Outcome.Status.COMPLETED, r.formatted()); }));
        t.add(simple(ToolSpec.builder("units.convert", Risk.READ_ONLY).description("Converte uma medida de uma unidade para outra (distância, temperatura, tempo e outras grandezas); query traz a quantidade, a unidade de origem e a de destino")
                .arg(ArgSpec.text("query", true, 120)).timeoutMs(2000).build(),
            a -> { UnitConverter.Result r = UnitConverter.convert(tech.elonext.ai.util.Text.fold(a.get("query"))); /* the converter reads folded text */ return r == null ? Outcome.of(Outcome.Status.FAILED, "conversão desconhecida") : Outcome.of(Outcome.Status.COMPLETED, r.formatted()); }));
        t.add(simple(ToolSpec.builder("data.analyze", Risk.READ_ONLY).description("Resume uma tabela CSV/TSV: estatísticas por coluna numérica e soma por grupo")
                .arg(ArgSpec.text("table", true, 200_000)).arg(ArgSpec.text("group_by", false, 80)).timeoutMs(5000).maxAttempts(1).build(),
            a -> { String r = DataAnalysis.table(a.get("table"), a.get("group_by")); return r == null ? Outcome.of(Outcome.Status.FAILED, "tabela sem cabeçalho e linhas") : Outcome.of(Outcome.Status.COMPLETED, r); }));
        t.add(simple(ToolSpec.builder("sheet.evaluate", Risk.READ_ONLY).description("Calcula uma planilha CSV/TSV com fórmulas (=SOMA(B2:B9), =MÉDIA, =MIN, =MAX, =CONT, =ARRED, referências A1)")
                .arg(ArgSpec.text("table", true, 200_000)).timeoutMs(5000).maxAttempts(1).build(),
            a -> { Spreadsheet s = Spreadsheet.parse(a.get("table")); return s.rows() == 0 ? Outcome.of(Outcome.Status.FAILED, "planilha vazia") : Outcome.of(Outcome.Status.COMPLETED, s.toCsv().trim()); }));
        // Programming helpers (T44): read-only, deterministic, never execute the text they receive.
        t.add(simple(ToolSpec.builder("dev.json", Risk.READ_ONLY).description("Confere e formata um JSON, dizendo linha e coluna do erro")
                .arg(ArgSpec.text("json", true, DevTools.MAX_INPUT)).timeoutMs(2000).maxAttempts(1).build(),
            a -> Outcome.of(Outcome.Status.COMPLETED, DevTools.json(a.get("json")))));
        t.add(simple(ToolSpec.builder("dev.hash", Risk.READ_ONLY).description("Calcula o hash SHA-256, SHA-512, SHA-1 ou MD5 de um texto em UTF-8")
                .arg(ArgSpec.text("algorithm", true, 8, "(?i)sha-?256|sha-?512|sha-?1|md5")).arg(ArgSpec.text("text", true, DevTools.MAX_INPUT)).timeoutMs(2000).maxAttempts(1).build(),
            a -> Outcome.of(Outcome.Status.COMPLETED, DevTools.hash(a.get("algorithm"), a.get("text")))));
        t.add(simple(ToolSpec.builder("dev.base64", Risk.READ_ONLY).description("Codifica (encode) ou decodifica (decode) Base64")
                .arg(ArgSpec.text("mode", true, 6, "encode|decode")).arg(ArgSpec.text("text", true, DevTools.MAX_INPUT)).timeoutMs(2000).maxAttempts(1).build(),
            a -> Outcome.of(Outcome.Status.COMPLETED, "decode".equals(a.get("mode")) ? DevTools.base64Decode(a.get("text"))
                : java.util.Base64.getEncoder().encodeToString(a.get("text").getBytes(java.nio.charset.StandardCharsets.UTF_8)))));
        t.add(simple(ToolSpec.builder("dev.regex", Risk.READ_ONLY).description("Testa uma expressão regular num texto, com limite de tempo")
                .arg(ArgSpec.text("pattern", true, DevTools.MAX_PATTERN)).arg(ArgSpec.text("flags", false, 4, "[imsx]*")).arg(ArgSpec.text("text", true, DevTools.MAX_INPUT)).timeoutMs(2000).maxAttempts(1).build(),
            a -> Outcome.of(Outcome.Status.COMPLETED, DevTools.regex(a.get("pattern"), a.get("flags") == null ? "" : a.get("flags"), a.get("text")))));
        t.add(simple(ToolSpec.builder("dev.explain", Risk.READ_ONLY).description("Explica um trecho de código lendo o texto, sem executar")
                .arg(ArgSpec.text("code", true, DevTools.MAX_INPUT)).timeoutMs(2000).maxAttempts(1).build(),
            a -> Outcome.of(Outcome.Status.COMPLETED, DevTools.explain(a.get("code")))));
        t.add(simple(ToolSpec.builder("memory.search", Risk.READ_ONLY).description("Procura no que o proprietário contou, anotou ou pediu para lembrar: fatos pessoais, pessoas, anotações")
                .arg(ArgSpec.text("query", true, 300)).timeoutMs(5000).build(),
            a -> {
                List<MemoryStore.Hit> hits = memory.search(a.get("query"), 5);
                StringBuilder b = new StringBuilder();
                for (MemoryStore.Hit h : hits) b.append("- ").append(h.memory.text).append('\n');
                return Outcome.of(Outcome.Status.COMPLETED, hits.isEmpty() ? "nenhuma memória relevante" : b.toString().trim());
            }));
        t.add(simple(ToolSpec.builder("knowledge.search", Risk.READ_ONLY).description("Procura nos documentos que o proprietário importou: manuais, relatórios e outros textos salvos")
                .arg(ArgSpec.text("query", true, 300)).timeoutMs(8000).build(),
            a -> {
                List<KnowledgeBase.Evidence> ev = knowledge.search(a.get("query"), 4);
                StringBuilder b = new StringBuilder();
                for (KnowledgeBase.Evidence e : ev) b.append("[").append(e.citation()).append("] ").append(tech.elonext.ai.util.Text.clip(e.text, 600)).append('\n');
                return Outcome.of(Outcome.Status.COMPLETED, ev.isEmpty() ? "nada encontrado na biblioteca" : b.toString().trim());
            }));
        t.add(new Tool() {
            final ToolSpec spec = ToolSpec.builder("reminder.create", Risk.REVERSIBLE).description("Cria um lembrete (memória prospectiva)")
                .arg(ArgSpec.text("title", true, 200)).arg(ArgSpec.integer("due_epoch_ms", false, 0, 4_102_444_800_000L)).timeoutMs(3000).build();
            @Override public ToolSpec spec() { return spec; }
            @Override public Outcome run(Map<String, String> a) {
                String due = a.get("due_epoch_ms");
                Long at = due == null ? null : Long.valueOf(due);
                boolean there = reminders.same(a.get("title"), at) != null;
                return Outcome.of(Outcome.Status.COMPLETED, "lembrete #" + reminders.create(a.get("title"), at, "usuário") + (there ? THERE : ""));
            }
            /** Independent check: the pending reminder is readable back from storage with the same title and time. */
            @Override public Boolean verify(Map<String, String> a) {
                return reminders.same(a.get("title"), a.get("due_epoch_ms") == null ? null : Long.valueOf(a.get("due_epoch_ms"))) != null;
            }
        });
        t.add(new Tool() {
            final ToolSpec spec = ToolSpec.builder("reminder.cancel", Risk.REVERSIBLE).description("Cancela um lembrete pendente")
                .arg(ArgSpec.integer("id", true, 1, Long.MAX_VALUE)).timeoutMs(3000).build();
            @Override public ToolSpec spec() { return spec; }
            @Override public Outcome run(Map<String, String> a) {
                long id = Long.parseLong(a.get("id"));
                return reminders.cancel(id) ? Outcome.of(Outcome.Status.COMPLETED, "lembrete #" + id + " cancelado")
                    : Outcome.of(Outcome.Status.FAILED, "lembrete #" + id + " não está pendente");
            }
            /** Independent check: the reminder reads back as cancelled. */
            @Override public Boolean verify(Map<String, String> a) {
                Reminders.Item i = reminders.get(Long.parseLong(a.get("id")));
                return i != null && "cancelled".equals(i.status);
            }
        });
        return t;
    }

    /** A sentence that reaches the tool, for the "Comandos e ferramentas" screen. */
    static String example(String id) {
        switch (id) {
            case "math.evaluate": return "quanto é 15% de 300";
            case "units.convert": return "converte 10 km em milhas";
            case "data.analyze": return "média de 7, 8,5 e 10";
            case "sheet.evaluate": return "calcula esta planilha";
            case "memory.search": return "o que você lembra sobre mim";
            case "knowledge.search": return "procura nos meus documentos";
            case "reminder.create": return "me lembra amanhã às 9h de pagar a conta";
            case "reminder.cancel": return "cancela esse lembrete";
            case "dev.json": return "confere este JSON";
            case "dev.hash": return "sha256 de um texto";
            case "dev.base64": return "codifica em base64";
            case "dev.regex": return "testa esta regex";
            case "dev.explain": return "explica este código";
            default: return "";
        }
    }

    interface Body { Outcome run(Map<String, String> args) throws Exception; }

    static Tool simple(ToolSpec spec, Body body) {
        return new Tool() {
            @Override public ToolSpec spec() { return spec; }
            @Override public Outcome run(Map<String, String> args) throws Exception { return body.run(args); }
        };
    }
}
