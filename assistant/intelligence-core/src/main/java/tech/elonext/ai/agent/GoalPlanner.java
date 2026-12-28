package tech.elonext.ai.agent;

import tech.elonext.ai.language.Entities;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hierarchical planning (objective 41, T38): a request with several parts becomes a tree of subtasks with
 * dependencies, before anything runs.
 *
 * <ul>
 *   <li>Level 1: the parts of the sentence. "depois", "em seguida", "e então" make a part wait for the previous one;
 *       "se der certo" / "se funcionar" too (and say so); a plain "e", "também" or ";" makes it independent, so one
 *       failure does not skip unrelated work.</li>
 *   <li>Level 2: a part that names a procedure the owner taught (T31) expands into its steps, in order.</li>
 * </ul>
 *
 * <p>Only the owner's words are decomposed; nothing here comes from a model. The planner does not decide what a
 * leaf is: the caller checks every leaf against the deterministic engines and device commands and refuses the whole
 * plan if one is not recognized. Limits: {@link #MAX_PARTS} parts and {@link Workflow#MAX_STEPS} leaves.
 *
 * <p>Goal-oriented planning (capacidade 96): an open goal ("organize minha viagem para Salvador no dia 30") becomes
 * the steps of a fixed catalog ({@link #goal}), dated relative to the goal's date. Nothing comes from a model, the
 * steps only use tools already allowed (reminder, a checklist kept as an undated reminder, a search in the installed
 * packs, opening an installed app), and the caller shows the plan and creates nothing before "confirmo". A goal
 * outside the catalog is refused, never improvised.
 */
public final class GoalPlanner {
    public static final int MAX_PARTS = 5;

    public enum Link { FIRST, AFTER, IF_OK, INDEPENDENT }

    /** A subtask. A leaf has no children; a group (a procedure) has its steps as children, run in order. */
    public static final class Node {
        public final String id, text, procedure;
        public final Link link;
        public final List<Node> children = new ArrayList<>();
        /** Ids of the leaves this node waits for. */
        public final List<String> after = new ArrayList<>();
        Node(String id, String text, String procedure, Link link) { this.id = id; this.text = text; this.procedure = procedure; this.link = link; }
        public boolean leaf() { return children.isEmpty(); }
    }

    public static final class Plan {
        public final List<Node> parts;
        public final String refusal;
        Plan(List<Node> parts, String refusal) { this.parts = parts; this.refusal = refusal; }

        public List<Node> leaves() {
            List<Node> out = new ArrayList<>();
            for (Node p : parts) { if (p.leaf()) out.add(p); else out.addAll(p.children); }
            return out;
        }

        public boolean hierarchical() { for (Node p : parts) if (!p.leaf()) return true; return false; }

        /** The tree as the owner reads it before confirming. {@code label} names each leaf (the caller's words). */
        public String describe(Function<Node, String> label) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < parts.size(); i++) {
                Node p = parts.get(i);
                b.append(i == 0 ? "" : "\n").append(i + 1).append(". ").append(p.leaf() ? label.apply(p) : "procedimento \"" + p.procedure + "\"");
                if (p.link == Link.AFTER) b.append(" (depois do ").append(i).append(")");
                else if (p.link == Link.IF_OK) b.append(" (só se o ").append(i).append(" der certo)");
                else if (p.link == Link.INDEPENDENT) b.append(" (independente)");
                for (int k = 0; k < p.children.size(); k++) b.append("\n   ").append(i + 1).append('.').append(k + 1).append(' ').append(label.apply(p.children.get(k)));
            }
            return b.toString();
        }
    }

    private static final Pattern SEP = Pattern.compile(
        "\\s*(?:,\\s*)?\\b(e se der certo|se der certo|e se funcionar|se funcionar|e depois|depois disso|e em seguida|em seguida|e entao|depois|e tambem|tambem)\\b\\s*"
        + "|\\s*(;)\\s*"
        + "|\\s+(e)\\s+(?=(?:me |abr|calcul|convert|lembr|anot|guard|traduz|acend|aument|baix|lig|toc|paus|desl|cri|pesquis|procur|silenc|coloc|bot|faz|rod|execut))");

    /** Parts of the sentence and how each one is linked to the previous. */
    static List<Object[]> split(String norm) {
        List<Object[]> out = new ArrayList<>();
        Matcher m = SEP.matcher(norm);
        int at = 0; Link next = Link.FIRST;
        while (m.find()) {
            String part = norm.substring(at, m.start()).trim();
            if (!part.isEmpty()) out.add(new Object[]{part, next});
            String sep = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
            next = sep.contains("certo") || sep.contains("funcionar") ? Link.IF_OK
                : sep.equals(";") || sep.equals("e") || sep.contains("tambem") ? Link.INDEPENDENT : Link.AFTER;
            at = m.end();
        }
        String last = norm.substring(at).trim();
        if (!last.isEmpty()) out.add(new Object[]{last, next});
        if (!out.isEmpty()) out.get(0)[1] = Link.FIRST;
        return out;
    }

    private static final Pattern RUN = Pattern.compile("^(?:(?:faz|faca|fazer|roda|rode|rodar|executa|execute|executar|ativa|ative|ativar|inicia|inicie)(?: o| a)?(?: procedimento)? )?(.{2,60})$");

    /**
     * Decomposes the owner's normalized words; null when the sentence has a single part.
     * @param procedures the owner's procedures by name (null when unknown)
     */
    public static Plan decompose(String norm, Function<String, Procedures.Procedure> procedures) {
        List<Object[]> raw = split(norm);
        if (raw.size() < 2) return null;
        if (raw.size() > MAX_PARTS) return new Plan(Collections.<Node>emptyList(), "Esse pedido tem " + raw.size() + " partes; faço até " + MAX_PARTS + " de uma vez. Divida em pedidos menores.");
        List<Node> parts = new ArrayList<>();
        int leaves = 0;
        List<String> previousEnd = Collections.emptyList();
        for (int i = 0; i < raw.size(); i++) {
            String text = (String) raw.get(i)[0];
            Link link = (Link) raw.get(i)[1];
            Procedures.Procedure p = null;
            Matcher rm = RUN.matcher(text);
            if (procedures != null) { p = procedures.apply(text); if (p == null && rm.matches()) p = procedures.apply(rm.group(1)); }
            Node n = new Node("p" + i, text, p == null ? null : p.name, link);
            List<String> waits = link == Link.AFTER || link == Link.IF_OK ? previousEnd : Collections.<String>emptyList();
            if (p == null) { n.after.addAll(waits); leaves++; previousEnd = Collections.singletonList(n.id); }
            else {
                String prev = null;
                for (int k = 0; k < p.steps.size(); k++) {
                    Node c = new Node(n.id + "." + k, p.steps.get(k), null, k == 0 ? link : Link.AFTER);
                    if (k == 0) c.after.addAll(waits); else c.after.add(prev);
                    n.children.add(c); prev = c.id; leaves++;
                }
                previousEnd = Collections.singletonList(prev);
            }
            parts.add(n);
        }
        if (leaves > Workflow.MAX_STEPS) return new Plan(Collections.<Node>emptyList(), "O plano teria " + leaves + " passos; o limite é " + Workflow.MAX_STEPS + ". Divida o pedido.");
        return new Plan(parts, null);
    }

    // ------------------------------------------------------------------ goal catalog (capacidade 96)

    /** One step of a goal plan. A checklist is kept as a reminder without a time; nothing here runs by itself. */
    public static final class GoalStep {
        public enum Kind { CHECKLIST, SEARCH, OPEN_APP, REMINDER }
        public final Kind kind;
        /** Reminder or checklist title, the subject searched, or the app opened. */
        public final String text;
        /** Epoch ms of a reminder; null for the other kinds. */
        public final Long due;
        /** Why the app is opened (OPEN_APP only). */
        public final String purpose;
        GoalStep(Kind kind, String text, Long due, String purpose) { this.kind = kind; this.text = text; this.due = due; this.purpose = purpose; }
    }

    /** A catalog goal: its steps, or the one question to ask (the date), or a refusal. */
    public static final class Goal {
        public final String label;
        public final LocalDate date;
        public final List<GoalStep> steps;
        /** Steps left out because their date had already passed. */
        public final int dropped;
        public final String ask, refusal;
        Goal(String label, LocalDate date, List<GoalStep> steps, int dropped, String ask, String refusal) {
            this.label = label; this.date = date; this.steps = steps; this.dropped = dropped; this.ask = ask; this.refusal = refusal;
        }
        static Goal asking(String label, String q) { return new Goal(label, null, Collections.<GoalStep>emptyList(), 0, q, null); }

        /** The plan as the owner reads it before confirming; {@code fmt} writes a reminder's date. */
        public String describe(Function<Long, String> fmt) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < steps.size(); i++) {
                GoalStep s = steps.get(i);
                b.append('\n').append(i + 1).append(". ");
                switch (s.kind) {
                    case CHECKLIST: b.append("anotar o checklist \"").append(s.text).append('"'); break;
                    case SEARCH: b.append("procurar \"").append(s.text).append("\" nos pacotes de conhecimento"); break;
                    case OPEN_APP: b.append("abrir o ").append(s.text).append(' ').append(s.purpose); break;
                    default: b.append("lembrete \"").append(s.text).append("\" — ").append(fmt.apply(s.due));
                }
            }
            return b.toString();
        }
    }

    private static final Pattern GOAL = Pattern.compile("^(?:por favor )?(?:me )?(?:(?:ajuda|ajude)(?: me)? a )?(organiza|organize|organizar|planeja|planeje|planejar|prepara|prepare|preparar|estudar)(?: me)?\\b(.*)$");
    private static final Pattern OPEN_OBJECT = Pattern.compile("^ (?:minha|meu|minhas|meus|a|o|as|os|uma|um) (?!(?:arquivos?|downloads?|pastas?|fotos?|galeria|tela|apps?|aplicativos?|contatos?|memorias?|lembretes?|agenda|dia|semana|rotina|casa|quarto|mesa)\\b)\\S.{0,50}$");
    private static final String STOP = "(?=\\s+(?:no|na|nos|nas|em|dia|amanh\\p{L}*|hoje|depois|semana|às|as|nest\\p{L}*|próxim\\p{L}*|proxim\\p{L}*|daqui|segunda|terça|terca|quarta|quinta|sexta|sábado|sabado|domingo|de (?:segunda|ter|quarta|quinta|sexta|s\\p{L}bado|domingo|\\d))\\b|\\s+\\d|\\s*$)";
    private static final Pattern DESTINATION = Pattern.compile("(?i)\\b(?:viagem|viajar)\\s+(?:para|pra|a|ao|à)\\s+(.{2,40}?)" + STOP);
    private static final Pattern SUBJECT = Pattern.compile("(?i)\\b(?:prova|estudar)\\s+(?:de|do|da|sobre)\\s+(.{2,40}?)" + STOP);
    private static final Pattern WHOSE = Pattern.compile("(?i)\\banivers\\p{L}+\\s+(d[aeo]s?\\s+.{2,40}?)" + STOP);
    private static final Pattern DAY_ONLY = Pattern.compile("\\bdia (\\d{1,2})\\b");

    /**
     * The catalog plan for an open goal in the owner's words, or null when the words are not a goal.
     * @param norm the normalized request; @param original the words as said (for names with their accents)
     * @param apps launchable app labels (empty when the app cannot open apps)
     */
    public static Goal goal(String norm, String original, ZonedDateTime now, Collection<String> apps) {
        Matcher g = GOAL.matcher(norm);
        if (!g.matches()) return null;
        String rest = g.group(2);
        String said = original.replaceAll("[^\\p{L}\\p{N}\\s]", " ").replaceAll("\\s+", " ").trim();
        String kind = rest.matches(".*\\b(?:viagem|viagens|viajar)\\b.*") ? "viagem"
            : g.group(1).equals("estudar") || rest.matches(".*\\b(?:prova|estudar|estudo)\\b.*") ? "estudo"
            : rest.matches(".*\\bmudanca\\b.*") ? "mudanca"
            : rest.matches(".*\\b(?:festa|aniversario)\\b.*") ? "festa"
            : rest.matches(".*\\b(?:consulta|medico|medica)\\b.*") ? "consulta" : null;
        if (kind == null) {
            if (!OPEN_OBJECT.matcher(rest).matches()) return null;
            return new Goal(null, null, Collections.<GoalStep>emptyList(), 0, null,
                "Não sei planejar \"" + rest.trim() + "\": meu catálogo de objetivos cobre viagem, estudo para prova, mudança, festa de aniversário e consulta médica. "
                + "Não vou inventar um plano; se quiser, peça os lembretes um a um, com o que lembrar e quando.");
        }
        String label;
        if (kind.equals("viagem")) { String d = name(DESTINATION, said); label = d == null ? "viagem" : "viagem para " + d; }
        else if (kind.equals("estudo")) { String y = find(SUBJECT, said); label = y == null ? "prova" : "prova de " + y; }
        else if (kind.equals("mudanca")) label = "mudança";
        else if (kind.equals("festa")) { String w = find(WHOSE, said); if (w != null) w = w.replaceFirst("(?i)^(d[aeo]s?)\\s+(.*)$", "$1 ") + capitalize(w.replaceFirst("(?i)^d[aeo]s?\\s+", "")); label = "festa de aniversário" + (w == null ? "" : " " + w); }
        else label = rest.matches(".*\\bmedic[oa]\\b.*") ? "consulta médica" : "consulta";
        LocalDate today = now.toLocalDate();
        LocalDate date = dateIn(norm, today);
        if (date == null) return Goal.asking(label, "Para quando é a " + label + "? Diga o dia (por exemplo \"dia 30\" ou \"na sexta\") e eu monto o plano.");
        if (date.isBefore(today)) return Goal.asking(label, "Essa data (" + tech.elonext.ai.reasoning.DateReasoner.longDate(date) + ") já passou. Para quando é a " + label + "?");
        LocalTime at = norm.matches(".*\\bas \\d.*") ? Entities.clock(norm.substring(norm.indexOf("as "))) : null;
        List<GoalStep> steps = new ArrayList<>();
        List<Object[]> dated = new ArrayList<>();   // {days before, hour, title}; at most Team.Dispatch.PER_ROLE (4) per goal
        String cap = Character.toUpperCase(label.charAt(0)) + label.substring(1);
        switch (kind) {
            case "viagem":
                steps.add(new GoalStep(GoalStep.Kind.CHECKLIST, "Checklist da " + label + ": documentos, passagens e reservas, carregador, remédios e roupas", null, null));
                dated.add(new Object[]{7, 9, "Confirmar passagens e hospedagem da " + label});
                dated.add(new Object[]{3, 9, "Separar documentos para a " + label});
                dated.add(new Object[]{1, 19, "Arrumar a mala para a " + label});
                dated.add(new Object[]{0, 7, cap + " hoje: conferir documentos e sair com antecedência"});
                break;
            case "estudo":
                String subject = label.startsWith("prova de ") ? label.substring(9) : null;
                if (subject != null) steps.add(new GoalStep(GoalStep.Kind.SEARCH, subject, null, null));
                String of = subject == null ? "da matéria da prova" : "de " + subject;
                dated.add(new Object[]{3, 19, "Fazer um resumo " + of});
                dated.add(new Object[]{2, 19, "Resolver exercícios " + of});
                dated.add(new Object[]{1, 19, "Revisar o resumo " + of + " e dormir cedo"});
                dated.add(new Object[]{0, 7, cap + " hoje: levar caneta, lápis e documento"});
                break;
            case "mudanca":
                steps.add(new GoalStep(GoalStep.Kind.CHECKLIST, "Checklist da mudança: caixas e fita, o que doar, transferir luz, água e internet, atualizar o endereço", null, null));
                dated.add(new Object[]{14, 9, "Comprar caixas e separar o que vai doar"});
                dated.add(new Object[]{7, 9, "Pedir a transferência de luz, água e internet para o novo endereço e embalar o que não usa no dia a dia"});
                dated.add(new Object[]{1, 19, "Separar uma mala com o essencial e confirmar o transporte da mudança"});
                dated.add(new Object[]{0, 7, "Dia da mudança: conferir a casa antiga antes de entregar as chaves"});
                break;
            case "festa":
                steps.add(new GoalStep(GoalStep.Kind.CHECKLIST, "Checklist da " + label + ": convidados, local, bolo e salgados, bebidas e decoração", null, null));
                String whatsapp = null;
                for (String a : apps) if (a.equalsIgnoreCase("whatsapp")) whatsapp = a;
                if (whatsapp != null) steps.add(new GoalStep(GoalStep.Kind.OPEN_APP, whatsapp, null, "para combinar os convites"));
                dated.add(new Object[]{14, 9, "Fazer a lista de convidados e enviar os convites da " + label});
                dated.add(new Object[]{7, 9, "Encomendar bolo e salgados para a " + label});
                dated.add(new Object[]{2, 9, "Comprar bebidas e decoração e confirmar a presença dos convidados"});
                dated.add(new Object[]{0, 9, cap + " hoje: retirar as encomendas e arrumar o local"});
                break;
            default:
                steps.add(new GoalStep(GoalStep.Kind.CHECKLIST, "Checklist da " + label + ": documento, carteirinha do plano, exames anteriores, lista de remédios e perguntas para o médico", null, null));
                dated.add(new Object[]{2, 19, "Separar exames anteriores e a lista de remédios para a " + label});
                dated.add(new Object[]{1, 19, "Anotar sintomas e perguntas para a " + label});
                dated.add(new Object[]{0, at != null && at.getHour() >= 8 ? at.getHour() - 2 : 7, cap + " hoje: levar documento, carteirinha e exames"});
        }
        int dropped = 0;
        for (Object[] d : dated) {
            ZonedDateTime due = ZonedDateTime.of(date.minusDays((Integer) d[0]), LocalTime.of((Integer) d[1], 0), now.getZone());
            if (!due.isAfter(now)) { dropped++; continue; }
            steps.add(new GoalStep(GoalStep.Kind.REMINDER, (String) d[2], due.toInstant().toEpochMilli(), null));
        }
        return new Goal(label, date, steps, dropped, null, null);
    }

    /** The goal's date: what {@link Entities#date} reads, or "dia 30" alone (the next day 30 from today). */
    public static LocalDate dateIn(String norm, LocalDate today) {
        LocalDate d = Entities.date(norm, today);
        if (d != null) return d;
        Matcher m = DAY_ONLY.matcher(norm);
        if (!m.find()) return null;
        int day = Integer.parseInt(m.group(1));
        for (int k = 0; k < 13; k++) {
            LocalDate month = today.withDayOfMonth(1).plusMonths(k);
            if (day >= 1 && day <= month.lengthOfMonth() && !month.withDayOfMonth(day).isBefore(today)) return month.withDayOfMonth(day);
        }
        return null;
    }

    private static String find(Pattern p, String said) { Matcher m = p.matcher(said); return m.find() ? m.group(1).trim() : null; }

    private static String name(Pattern p, String said) { String s = find(p, said); return s == null ? null : capitalize(s); }

    /** "sao paulo" → "Sao Paulo"; words already capitalized and "de", "da", "do", "e" stay as they are. */
    private static String capitalize(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split(" ")) {
            if (b.length() > 0) b.append(' ');
            b.append(w.isEmpty() || w.matches("d[aeo]s?|e") ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return b.toString();
    }
}
