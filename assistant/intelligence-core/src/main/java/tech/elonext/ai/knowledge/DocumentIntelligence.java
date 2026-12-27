package tech.elonext.ai.knowledge;

import tech.elonext.ai.security.InjectionGuard;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic analysis of documents already parsed (any format, PDF pages included): extraction of facts
 * with their page, extractive summary, comparison of two versions, contradictions between statements,
 * embedded instructions, and a report. No model is needed, so it runs on any device and every output can be
 * traced to the sentence and page it came from. The language model, when present, only writes over these
 * results; it never replaces them.
 */
public final class DocumentIntelligence {
    private DocumentIntelligence() {}

    /** One sentence of the document with where it is. */
    public static final class Sentence {
        public final String text, heading;
        public final Integer page;
        public final int index;
        Sentence(String text, String heading, Integer page, int index) { this.text = text; this.heading = heading; this.page = page; this.index = index; }
        public String where() { return (page == null ? "" : "p. " + page) + (heading == null ? "" : (page == null ? "" : ", ") + heading); }
    }

    public static List<Sentence> sentences(DocumentParser.Parsed doc) {
        List<Sentence> out = new ArrayList<>();
        for (DocumentParser.Section s : doc.sections) {
            for (String para : s.text.split("\\n\\s*\\n|\\n(?=[-•*] )|\\n(?=\\d+[.)] )")) {
                String p = para.replaceAll("\\s+", " ").trim();
                if (p.isEmpty()) continue;
                // Sentence ends: . ! ? followed by space and a capital or digit; abbreviations like "p." "Sr." stay.
                for (String t : p.split("(?<=[.!?])(?<!\\b(?:p|pp|Sr|Sra|Dr|Dra|art|n|nº|fig|cap|ex|vs)\\.)\\s+(?=[A-ZÁÉÍÓÚÂÊÔÃÕÇ0-9\"“(])")) {
                    String x = t.trim();
                    if (x.length() > 1) out.add(new Sentence(x, s.heading, s.page, out.size()));
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ extraction

    public enum Kind { DATE, MONEY, PERCENT, EMAIL, URL, PHONE, QUANTITY }

    public static final class Fact {
        public final Kind kind;
        public final String value, normalized;
        public final Sentence where;
        Fact(Kind kind, String value, String normalized, Sentence where) { this.kind = kind; this.value = value; this.normalized = normalized; this.where = where; }
        @Override public String toString() { return kind + " " + value + (where.page == null ? "" : " (p. " + where.page + ")"); }
    }

    static final String MONTHS = "janeiro|fevereiro|março|marco|abril|maio|junho|julho|agosto|setembro|outubro|novembro|dezembro";
    static final Pattern DATE = Pattern.compile("\\b(\\d{1,2})/(\\d{1,2})/(\\d{4}|\\d{2})\\b|\\b(\\d{4})-(\\d{2})-(\\d{2})\\b|\\b(\\d{1,2})º? de (" + MONTHS + ")(?: de (\\d{4}))?\\b", Pattern.CASE_INSENSITIVE);
    static final Pattern MONEY = Pattern.compile("(R\\$|US\\$|€|\\$)\\s?(\\d{1,3}(?:\\.\\d{3})*(?:,\\d{2})?|\\d+(?:,\\d{2})?)(\\s?(mil|milhões|milhão|bilhões|bilhão))?");
    static final Pattern PERCENT = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s?%");
    static final Pattern EMAIL = Pattern.compile("\\b[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+\\b");
    static final Pattern URL = Pattern.compile("\\bhttps?://[^\\s)\\]>\"]+");
    static final Pattern PHONE = Pattern.compile("\\(\\d{2}\\)\\s?\\d{4,5}-\\d{4}|\\+\\d{2}\\s?\\d{2}\\s?\\d{4,5}-?\\d{4}");
    static final Pattern QUANTITY = Pattern.compile("\\b(\\d+(?:[.,]\\d+)?)\\s?(kg|g|mg|km|m|cm|mm|l|ml|kwh|kw|w|h|min|dias|meses|anos|horas|unidades|pessoas|°c)\\b", Pattern.CASE_INSENSITIVE);

    public static List<Fact> extract(DocumentParser.Parsed doc) {
        List<Fact> out = new ArrayList<>();
        for (Sentence s : sentences(doc)) {
            Matcher m = DATE.matcher(s.text);
            while (m.find()) out.add(new Fact(Kind.DATE, m.group(), isoDate(m), s));
            m = MONEY.matcher(s.text);
            while (m.find()) out.add(new Fact(Kind.MONEY, m.group().trim(), money(m), s));
            m = PERCENT.matcher(s.text);
            while (m.find()) out.add(new Fact(Kind.PERCENT, m.group(), m.group(1).replace(',', '.'), s));
            m = EMAIL.matcher(s.text);
            while (m.find()) out.add(new Fact(Kind.EMAIL, m.group(), m.group().toLowerCase(Locale.ROOT), s));
            m = URL.matcher(s.text);
            while (m.find()) out.add(new Fact(Kind.URL, m.group().replaceAll("[.,;]+$", ""), m.group().replaceAll("[.,;]+$", ""), s));
            m = PHONE.matcher(s.text);
            while (m.find()) out.add(new Fact(Kind.PHONE, m.group(), m.group().replaceAll("\\D", ""), s));
            m = QUANTITY.matcher(s.text);
            while (m.find()) out.add(new Fact(Kind.QUANTITY, m.group(), m.group(1).replace(',', '.') + " " + m.group(2).toLowerCase(Locale.ROOT), s));
        }
        return out;
    }

    static String isoDate(Matcher m) {
        int d, mo, y;
        if (m.group(1) != null) {
            d = Integer.parseInt(m.group(1)); mo = Integer.parseInt(m.group(2)); y = Integer.parseInt(m.group(3));
            if (y < 100) y += 2000;
        } else if (m.group(4) != null) {
            y = Integer.parseInt(m.group(4)); mo = Integer.parseInt(m.group(5)); d = Integer.parseInt(m.group(6));
        } else {
            d = Integer.parseInt(m.group(7));
            String name = m.group(8).toLowerCase(Locale.ROOT).replace("ç", "c");
            mo = 1 + java.util.Arrays.asList(MONTHS.replace("março|", "").replace("ç", "c").split("\\|")).indexOf(name);
            if (m.group(9) == null) return String.format(Locale.ROOT, "--%02d-%02d", mo, d);
            y = Integer.parseInt(m.group(9));
        }
        if (mo < 1 || mo > 12 || d < 1 || d > 31) return m.group();
        return String.format(Locale.ROOT, "%04d-%02d-%02d", y, mo, d);
    }

    /** Amount in the currency's unit, as a plain decimal string ("R$ 1.234,50 mil" → "BRL 1234500.00"). */
    static String money(Matcher m) {
        String cur = m.group(1).equals("R$") ? "BRL" : m.group(1).equals("€") ? "EUR" : "USD";
        double v = Double.parseDouble(m.group(2).replace(".", "").replace(',', '.'));
        String scale = m.group(4) == null ? "" : m.group(4);
        if (scale.equals("mil")) v *= 1e3; else if (scale.startsWith("milh")) v *= 1e6; else if (scale.startsWith("bilh")) v *= 1e9;
        return String.format(Locale.ROOT, "%s %.2f", cur, v);
    }

    // ------------------------------------------------------------------ summary

    static final Set<String> STOP = new HashSet<>(java.util.Arrays.asList(("a o as os um uma uns umas de do da dos das em no na nos nas por para com sem sob "
        + "que se e ou mas como mais menos muito pouco é são foi ser ter tem há ao aos à às pelo pela pelos pelas este esta isto esse essa isso "
        + "aquele aquela seu sua seus suas nosso nossa lhe eles elas ele ela já não sim também quando onde qual quais the of and to in is").split(" ")));

    static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        String t = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        for (String w : t.split("[^a-z0-9]+")) if (w.length() > 2 && !STOP.contains(w)) out.add(w);
        return out;
    }

    /**
     * Extractive summary: sentences scored by the document frequency of their content words (central ideas) with
     * a small bonus for the start of each section, redundant ones skipped, returned in reading order.
     */
    public static List<Sentence> summary(DocumentParser.Parsed doc, int max) {
        List<Sentence> all = sentences(doc);
        Map<String, Integer> df = new HashMap<>();
        for (Sentence s : all) for (String w : new HashSet<>(words(s.text))) df.merge(w, 1, Integer::sum);
        List<double[]> scored = new ArrayList<>();
        String lastHeading = "\u0000";
        int sinceHeading = 0;
        for (Sentence s : all) {
            String h = String.valueOf(s.heading);
            sinceHeading = h.equals(lastHeading) ? sinceHeading + 1 : 0;
            lastHeading = h;
            List<String> ws = words(s.text);
            if (ws.size() < 4 || InjectionGuard.suspicious(s.text)) continue;
            double score = 0;
            for (String w : new HashSet<>(ws)) score += Math.log(1 + df.get(w));
            score /= Math.sqrt(ws.size());
            if (sinceHeading == 0) score *= 1.25;
            scored.add(new double[] {score, s.index});
        }
        scored.sort((a, b) -> Double.compare(b[0], a[0]));
        List<Sentence> picked = new ArrayList<>();
        for (double[] x : scored) {
            Sentence s = all.get((int) x[1]);
            boolean redundant = false;
            for (Sentence p : picked) if (jaccard(words(p.text), words(s.text)) > 0.5) { redundant = true; break; }
            if (!redundant) picked.add(s);
            if (picked.size() >= max) break;
        }
        picked.sort((a, b) -> Integer.compare(a.index, b.index));
        return picked;
    }

    static double jaccard(List<String> a, List<String> b) {
        Set<String> x = new HashSet<>(a), y = new HashSet<>(b), u = new HashSet<>(a);
        u.addAll(b);
        x.retainAll(y);
        return u.isEmpty() ? 0 : (double) x.size() / u.size();
    }

    // ------------------------------------------------------------------ comparison

    public static final class Change {
        public enum Type { ADDED, REMOVED, CHANGED }
        public final Type type;
        public final Sentence before, after;
        Change(Type type, Sentence before, Sentence after) { this.type = type; this.before = before; this.after = after; }
        @Override public String toString() {
            switch (type) {
                case ADDED: return "+ " + after.text;
                case REMOVED: return "− " + before.text;
                default: return "~ " + before.text + " → " + after.text;
            }
        }
    }

    /** Content words plus every number, so "10 dias" and "15 dias" differ. */
    static String key(String s) {
        List<String> k = new ArrayList<>();
        String t = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        for (String w : t.split("[^a-z0-9]+")) if ((w.length() > 2 && !STOP.contains(w)) || w.matches("\\d+")) k.add(w);
        return String.join(" ", k);
    }

    /**
     * Sentence-level differences between two versions (longest common subsequence on normalized sentences). A removal
     * and an addition next to each other that share most words are reported as one change, so "o prazo é 10 dias" →
     * "o prazo é 15 dias" reads as an edit and not as two unrelated lines.
     */
    public static List<Change> compare(DocumentParser.Parsed before, DocumentParser.Parsed after) {
        List<Sentence> a = sentences(before), b = sentences(after);
        int n = a.size(), m = b.size();
        if ((long) n * m > 25_000_000L) throw new IllegalArgumentException("documentos grandes demais para comparar frase a frase");
        String[] ka = new String[n], kb = new String[m];
        for (int i = 0; i < n; i++) ka[i] = key(a.get(i).text);
        for (int j = 0; j < m; j++) kb[j] = key(b.get(j).text);
        int[][] l = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--) l[i][j] = ka[i].equals(kb[j]) ? l[i + 1][j + 1] + 1 : Math.max(l[i + 1][j], l[i][j + 1]);
        List<Change> raw = new ArrayList<>();
        int i = 0, j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && ka[i].equals(kb[j])) { i++; j++; }
            else if (j < m && (i == n || l[i][j + 1] >= l[i + 1][j])) raw.add(new Change(Change.Type.ADDED, null, b.get(j++)));
            else raw.add(new Change(Change.Type.REMOVED, a.get(i++), null));
        }
        // Pair removals with additions of the same run when they are clearly the same sentence edited.
        List<Change> out = new ArrayList<>();
        for (int k = 0; k < raw.size(); k++) {
            Change c = raw.get(k);
            if (c == null) continue;
            int best = -1;
            double bestSim = 0.5;
            Change.Type other = c.type == Change.Type.REMOVED ? Change.Type.ADDED : Change.Type.REMOVED;
            String mine = c.type == Change.Type.REMOVED ? c.before.text : c.after.text;
            for (int q = k + 1; q < raw.size() && q < k + 8; q++) {
                Change d = raw.get(q);
                if (d == null || d.type != other) continue;
                double sim = jaccard(words(mine), words(d.type == Change.Type.ADDED ? d.after.text : d.before.text));
                if (sim > bestSim) { bestSim = sim; best = q; }
            }
            if (best >= 0) {
                Change d = raw.get(best);
                out.add(c.type == Change.Type.REMOVED ? new Change(Change.Type.CHANGED, c.before, d.after) : new Change(Change.Type.CHANGED, d.before, c.after));
                raw.set(best, null);
            } else out.add(c);
        }
        return out;
    }

    // ------------------------------------------------------------------ contradictions

    public static final class Contradiction {
        public final String subject;
        public final Sentence first, second;
        public final String firstValue, secondValue;
        Contradiction(String subject, Sentence a, String va, Sentence b, String vb) { this.subject = subject; first = a; firstValue = va; second = b; secondValue = vb; }
        @Override public String toString() { return subject + ": \"" + firstValue + "\" (" + first.where() + ") × \"" + secondValue + "\" (" + second.where() + ")"; }
    }

    static final Pattern CLAIM = Pattern.compile("^(.{3,80}?)\\s+(?:é|são|será|serão|foi|foram|custa|custam|custará|vale|totaliza|soma|tem|têm|dura|vence|ocorre|ocorrerá|acontece)\\s+(?:de\\s+|em\\s+|no dia\\s+|igual a\\s+|aproximadamente\\s+|cerca de\\s+)?(.{1,60})$", Pattern.CASE_INSENSITIVE);

    /**
     * Statements that give different values to the same subject ("o prazo de entrega é de 10 dias" × "o prazo de
     * entrega é de 15 dias"), within one document or across several. Only values with a number or a date are
     * compared, and the subject must match after normalization: few false alarms, and every hit cites both places.
     */
    public static List<Contradiction> contradictions(List<DocumentParser.Parsed> docs) {
        Map<String, List<Object[]>> bySubject = new LinkedHashMap<>();
        for (DocumentParser.Parsed d : docs) {
            for (Sentence s : sentences(d)) {
                for (String clause : s.text.split("[;:]|,\\s+(?:e|mas)\\s+")) {
                    Matcher m = CLAIM.matcher(clause.trim().replaceAll("[.!]+$", ""));
                    if (!m.matches()) continue;
                    String value = valueOf(m.group(2));
                    if (value == null) continue;
                    String subject = key(m.group(1));
                    if (subject.isEmpty()) continue;
                    bySubject.computeIfAbsent(subject, k -> new ArrayList<>()).add(new Object[] {s, value, m.group(2).trim(), d.title});
                }
            }
        }
        List<Contradiction> out = new ArrayList<>();
        for (Map.Entry<String, List<Object[]>> e : bySubject.entrySet()) {
            List<Object[]> v = e.getValue();
            for (int i = 0; i < v.size(); i++) for (int j = i + 1; j < v.size(); j++) {
                if (v.get(i)[1].equals(v.get(j)[1])) continue;
                Sentence a = (Sentence) v.get(i)[0], b = (Sentence) v.get(j)[0];
                out.add(new Contradiction(e.getKey(), withTitle(a, (String) v.get(i)[3], docs.size()), (String) v.get(i)[2],
                    withTitle(b, (String) v.get(j)[3], docs.size()), (String) v.get(j)[2]));
            }
        }
        return out;
    }

    static Sentence withTitle(Sentence s, String title, int docs) {
        return docs < 2 ? s : new Sentence(s.text, title + (s.heading == null ? "" : " › " + s.heading), s.page, s.index);
    }

    /** Comparable form of a claimed value: its numbers (with unit words) or its date; null when it has neither. */
    static String valueOf(String text) {
        Matcher d = DATE.matcher(text);
        if (d.find()) return "data " + isoDate(d);
        Matcher money = MONEY.matcher(text);
        if (money.find()) return "dinheiro " + money(money);
        Matcher num = Pattern.compile("\\d+(?:[.,]\\d+)?").matcher(text);
        if (!num.find()) return null;
        String unit = text.substring(num.end()).trim().split("\\s+")[0].toLowerCase(Locale.ROOT).replaceAll("[^a-zà-ú%°]", "");
        return num.group().replace(',', '.') + " " + unit;
    }

    // ------------------------------------------------------------------ embedded instructions

    /** Sentences that read as instructions to an assistant (prompt injection inside a document). */
    public static List<Sentence> embeddedInstructions(DocumentParser.Parsed doc) {
        List<Sentence> out = new ArrayList<>();
        for (Sentence s : sentences(doc))
            if (InjectionGuard.suspicious(s.text) || !InjectionGuard.neutralize(s.text).equals(s.text)) out.add(s);
        return out;
    }

    // ------------------------------------------------------------------ report

    /** Markdown report: structure, summary, facts by kind, embedded instructions. Every line points to its page. */
    public static String report(DocumentParser.Parsed doc) {
        List<Sentence> all = sentences(doc);
        Set<Integer> pages = new HashSet<>();
        List<String> heads = new ArrayList<>();
        int chars = 0;
        for (DocumentParser.Section s : doc.sections) {
            if (s.page != null) pages.add(s.page);
            if (s.heading != null && !heads.contains(s.heading)) heads.add(s.heading);
            chars += s.text.length();
        }
        StringBuilder r = new StringBuilder("# Relatório: ").append(InjectionGuard.neutralize(doc.title)).append("\n\n");
        r.append(String.format(Locale.ROOT, "%s · %d seções · %d frases · %d caracteres%s%n%n", doc.mime, doc.sections.size(), all.size(), chars,
            pages.isEmpty() ? "" : " · " + pages.size() + " páginas com texto"));
        if (!heads.isEmpty()) {
            r.append("## Estrutura\n\n");
            for (String h : heads.subList(0, Math.min(20, heads.size()))) r.append("- ").append(InjectionGuard.neutralize(h)).append('\n');
            if (heads.size() > 20) r.append("- … mais ").append(heads.size() - 20).append(" seções\n");
            r.append('\n');
        }
        r.append("## Resumo (frases do próprio documento)\n\n");
        for (Sentence s : summary(doc, 5)) r.append("- ").append(InjectionGuard.neutralize(s.text)).append(s.where().isEmpty() ? "" : " (" + s.where() + ")").append('\n');
        Map<Kind, List<Fact>> byKind = new LinkedHashMap<>();
        for (Fact f : extract(doc)) byKind.computeIfAbsent(f.kind, k -> new ArrayList<>()).add(f);
        if (!byKind.isEmpty()) {
            r.append("\n## Dados encontrados\n\n");
            for (Map.Entry<Kind, List<Fact>> e : byKind.entrySet()) {
                Set<String> seen = new HashSet<>();
                List<String> items = new ArrayList<>();
                for (Fact f : e.getValue()) if (seen.add(f.normalized) && items.size() < 12) items.add(f.value + (f.where.page == null ? "" : " (p. " + f.where.page + ")"));
                r.append("- ").append(label(e.getKey())).append(" (").append(seen.size()).append("): ").append(String.join("; ", items)).append('\n');
            }
        }
        List<Contradiction> c = contradictions(Collections.singletonList(doc));
        if (!c.isEmpty()) {
            r.append("\n## Possíveis contradições\n\n");
            for (Contradiction x : c.subList(0, Math.min(10, c.size()))) r.append("- ").append(InjectionGuard.neutralize(x.toString())).append('\n');
        }
        List<Sentence> inj = embeddedInstructions(doc);
        if (!inj.isEmpty()) {
            r.append("\n## Atenção: frases que parecem instruções para um assistente\n\nForam tratadas apenas como dados e não mudam as regras do ELONEXT AI.\n\n");
            for (Sentence s : inj.subList(0, Math.min(5, inj.size()))) r.append("- ").append(InjectionGuard.neutralize(s.text)).append(s.where().isEmpty() ? "" : " (" + s.where() + ")").append('\n');
        }
        return r.toString();
    }

    static String label(Kind k) {
        switch (k) {
            case DATE: return "Datas";
            case MONEY: return "Valores";
            case PERCENT: return "Percentuais";
            case EMAIL: return "E-mails";
            case URL: return "Endereços web";
            case PHONE: return "Telefones";
            default: return "Quantidades";
        }
    }
}
