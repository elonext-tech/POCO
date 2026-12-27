package tech.elonext.ai.knowledge;

import tech.elonext.ai.knowledge.DocumentWriter.Doc;
import tech.elonext.ai.knowledge.DocumentWriter.Format;
import tech.elonext.ai.util.Text;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Files asked in Portuguese: "faz uma planilha com arroz 10, feijão 8", "cria um cronograma de estudos de 4 semanas
 * com matemática e português", "transforma isso em PDF". The content is what the owner said, what the ELONEXT had just
 * answered, or a calendar worked out here; a report about a subject gets its text from the caller. Nothing is filled
 * with invented data: what the owner did not say stays blank and the answer says so.
 */
public final class DocumentMaker {
    private DocumentMaker() {}

    public static final int MAX_WEEKS = 52, MAX_ROWS = 2000;

    public enum Kind { TABLE, LIST, SCHEDULE, TEXT, REPORT, CONVERT }

    /** A request understood. {@code doc} is null when the content comes from the last answer or from {@code about}. */
    public static final class Ask {
        public final Kind kind; public final Format format; public final Doc doc;
        /** REPORT: the subject. */
        public final String about;
        /** What the owner should know or complete ("deixei a coluna … em branco"). */
        public final String note;
        /** A question instead of a file, when something is missing. */
        public final String question;
        Ask(Kind kind, Format format, Doc doc, String about, String note, String question) {
            this.kind = kind; this.format = format; this.doc = doc; this.about = about; this.note = note; this.question = question;
        }
    }

    /** A file written, opened again and checked. */
    public static final class Made {
        public final String name, mime; public final byte[] bytes; public final Doc doc; public final Format format; public final DocumentCheck.Report check;
        Made(String name, Format format, byte[] bytes, Doc doc, DocumentCheck.Report check) {
            this.name = name; this.format = format; this.mime = DocumentWriter.mime(format); this.bytes = bytes; this.doc = doc; this.check = check;
        }
    }

    private static final String FMT = "(pdf|word|docx?|excel|xlsx?|planilha|csv|markdown|md|texto|txt)";
    private static final Pattern CONVERT = Pattern.compile("^(?:por favor,? )?(?:me )?(?:transforma|transforme|transformar|converte|converta|converter|passa|passe|exporta|exporte|exportar|salva|salve|salvar|gera|gere|coloca|coloque|bota|faz|faca|poe) "
        + "(?:tudo )?(isso(?: ai| tudo)?|isto|(?:essa|esta|a|sua|a sua|a ultima|sua ultima|essa ultima) (?:resposta|tabela|lista|planilha|explicacao)|(?:esse|este|o) (?:texto|cronograma|documento|relatorio|resumo|plano)|o que voce (?:disse|escreveu|respondeu|falou)) "
        + "(?:em|para|pra|num|numa|como|no|a)(?: um| uma| o)?(?: formato| arquivo| documento)?(?: em| de| do| no formato)? ?" + FMT + "[.!]?$");
    private static final Pattern CREATE = Pattern.compile("^(?:por favor,? )?(?:(?:voce )?(?:pode|consegue) )?(?:me )?(?:faz|faca|fazer|cria|crie|criar|gera|gere|gerar|monta|monte|montar|prepara|prepare|preparar|escreve|escreva)(?: (?:pra|para) mim)?"
        + " (?:uma|um|a|o) (planilha|tabela|lista|cronograma|plano de estudos?|documento|relatorio|arquivo|grafico(?: (?:de|em) (?:barras?|colunas?|linhas?|pizza|setores))?)\\b(.*)$", Pattern.DOTALL);
    private static final Pattern IN_FORMAT = Pattern.compile("[ ,]+(?:em|no formato|em formato|num arquivo|em arquivo|como|de)(?: um| uma)?(?: arquivo| formato)?(?: em| de)? " + FMT + "(?=$|[ .,:;])");
    private static final Pattern IN_FILE = Pattern.compile("[ ,]+(?:em|num|em um|no) (?:arquivo|documento)\\b");

    static Format format(String word) {
        switch (word) {
            case "pdf": return Format.PDF;
            case "word": case "doc": case "docx": return Format.DOCX;
            case "excel": case "xls": case "xlsx": case "planilha": return Format.XLSX;
            case "csv": return Format.CSV;
            case "texto": case "txt": return Format.TEXT;
            default: return Format.MARKDOWN;
        }
    }

    /** The request in these words, or null when it does not ask for a file. */
    public static Ask parse(String raw, LocalDate today) {
        if (raw == null || raw.length() > 16_000) return null;
        String text = raw.trim(), low = Text.foldSameLength(text);
        Matcher m = CONVERT.matcher(low);
        if (m.matches()) return new Ask(Kind.CONVERT, format(m.group(2)), null, null, null, null);
        m = CREATE.matcher(low);
        if (!m.matches()) return null;
        String what = m.group(1);
        String rest = text.substring(m.start(2)), restLow = low.substring(m.start(2));
        // The format can be anywhere before the data: "uma tabela em pdf com …", "… 4 semanas em pdf".
        Format asked = null;
        int data = dataStart(restLow);
        Matcher f = IN_FORMAT.matcher(restLow);
        while (f.find()) {
            if (data >= 0 && f.start() > data && f.end() < restLow.replaceAll("[ .!]+$", "").length()) continue;   // inside the data
            asked = format(f.group(1));
            rest = rest.substring(0, f.start()) + rest.substring(f.end());
            restLow = restLow.substring(0, f.start()) + restLow.substring(f.end());
            break;
        }
        Matcher file = IN_FILE.matcher(restLow);
        boolean toFile = asked != null || what.equals("arquivo");
        if (asked == null && file.find()) { toFile = true; rest = rest.substring(0, file.start()) + rest.substring(file.end()); restLow = Text.foldSameLength(rest); }
        rest = rest.replaceAll("^[\\s,.]+|[\\s,.!]+$", "");
        if (what.startsWith("grafico")) {
            Ask a = table(rest, Format.XLSX, Kind.TABLE);
            if (a.doc != null && a.doc.title.equals("Tabela")) { Doc g = new Doc("Gráfico"); g.table = a.doc.table; a = new Ask(a.kind, a.format, g, a.about, a.note, a.question); }
            if (a.doc != null) a.doc.chart = what.contains("linha") ? "line" : what.contains("pizza") || what.contains("setor") ? "pie" : "bar";
            return a;
        }
        switch (what) {
            case "cronograma": case "plano de estudo": case "plano de estudos":
                return schedule(what.startsWith("plano") ? "de estudos " + rest : rest, asked == null ? Format.PDF : asked, today);
            case "planilha": return table(rest, asked == null ? Format.XLSX : asked, Kind.TABLE);
            case "tabela": return table(rest, asked == null ? Format.XLSX : asked, Kind.TABLE);
            // A list without a file in the request belongs to the conversation, not here.
            case "lista": return toFile ? table(rest, asked == null ? Format.PDF : asked, Kind.LIST) : null;
            default: return text(what, rest, asked == null ? Format.PDF : asked);
        }
    }

    // ---- tables and lists ----

    private static final Pattern DATA = Pattern.compile("(?:^|\\s)(?:com|contendo)(?: (?:os |as )?(?:itens|dados|colunas|valores|seguintes itens|seguintes dados))?\\s|:\\s*");
    private static int dataStart(String low) { Matcher m = DATA.matcher(low); return m.find() ? m.start() : -1; }

    private static Ask table(String rest, Format format, Kind kind) {
        String low = Text.foldSameLength(rest);
        Matcher m = DATA.matcher(low);
        String title, data;
        boolean columns = false;
        if (m.find()) {
            title = rest.substring(0, m.start()).trim();
            data = rest.substring(m.end()).trim();
            columns = m.group().contains("coluna");
        } else { title = rest; data = ""; }
        title = title.replaceFirst("(?i)^(?:de|do|da|dos|das|sobre|para|pra|chamad[ao]) ", "");
        String noun = kind == Kind.LIST ? "Lista" : "Tabela";
        String name = title.isEmpty() ? noun : kind == Kind.LIST ? "Lista de " + title : upper(title);
        if (data.isEmpty())
            return new Ask(kind, format, null, null, null, "O que vai " + (kind == Kind.LIST ? "na lista" : "na tabela") + "? Diga, por exemplo: \"faz uma planilha de gastos com mercado 350, luz 120 e internet 99,90\", ou "
                + "\"faz uma tabela com nome, idade e cidade: Ana, 20, Salvador; Bia, 30, Recife\".");
        Doc d = new Doc(name);
        String note = null;
        List<List<String>> rows = new ArrayList<>();
        int colon = data.indexOf(':');
        boolean records = data.indexOf(';') >= 0 || data.indexOf('\n') >= 0;
        if (colon > 0 && !data.substring(0, colon).matches("(?s).*[;\\n].*") && !data.substring(colon + 1).trim().isEmpty() && split(data.substring(0, colon)).size() > 1) {
            rows.add(literal(heads(split(data.substring(0, colon)))));
            for (String rec : data.substring(colon + 1).split("[;\\n]")) if (!rec.trim().isEmpty()) rows.add(literal(fields(rec)));
        } else if (columns && !records) {
            rows.add(literal(heads(split(data.replaceAll(":\\s*$", "")))));
            note = "Só com o título das colunas: você não me disse as linhas.";
        } else if (records) {
            List<List<String>> all = new ArrayList<>();
            for (String rec : data.split("[;\\n]")) if (!rec.trim().isEmpty()) all.add(fields(rec));
            boolean head = all.size() > 1 && all.get(0).size() > 1 && !anyNumber(all.get(0)) && anyNumber(all.get(1));
            int cols = 0;
            for (List<String> r : all) cols = Math.max(cols, r.size());
            if (cols == 1) return items(d, flat(all), format, kind, title);
            if (!head) { List<String> h = new ArrayList<>(); for (int c = 1; c <= cols; c++) h.add("Coluna " + c); rows.add(h); note = "Você não disse o nome das colunas, então numerei."; }
            for (int i = 0; i < all.size(); i++) rows.add(literal(i == 0 && head ? heads(all.get(i)) : all.get(i)));
        } else return items(d, split(data), format, kind, title);
        if (rows.size() > MAX_ROWS) return tooBig(kind, format);
        int cols = rows.get(0).size(), odd = 0;
        for (int i = 1; i < rows.size(); i++) if (rows.get(i).size() != cols) odd++;
        if (odd > 0) note = (note == null ? "" : note + " ") + (odd == 1 ? "Uma linha tem" : odd + " linhas têm") + " mais ou menos campos que as colunas; confira.";
        return new Ask(kind, format, d.table(rows), null, note, null);
    }

    private static Ask tooBig(Kind k, Format f) { return new Ask(k, f, null, null, null, "É muita coisa para uma tabela só: o limite é de " + MAX_ROWS + " linhas. Divida em partes."); }

    private static List<String> flat(List<List<String>> all) { List<String> out = new ArrayList<>(); for (List<String> r : all) out.addAll(r); return out; }

    private static final Pattern PRICED = Pattern.compile("^(.*?\\S)(?:\\s*[:=]|\\s+(?:-|por|custa|de|a))?\\s+(?:R\\$\\s*)?(-?\\d+(?:[.,]\\d+)*)\\s*(reais|real|%|kg|g|l|ml|un|unidades?|minutos?|horas?|h)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern COUNTED = Pattern.compile("^(\\d+(?:[.,]\\d+)?)\\s*(kg|g|l|ml|quilos?|litros?|caixas?|pacotes?|latas?|duzias?|dúzias?|un|unidades?)?\\s+(?:de\\s+)?(\\D.*)$", Pattern.CASE_INSENSITIVE);

    /** "mercado 350, luz 120" → item and value with the sum; "2 kg de arroz, 3 leites" → item and quantity; else a numbered list. */
    private static Ask items(Doc d, List<String> items, Format format, Kind kind, String title) {
        if (items.size() > MAX_ROWS) return tooBig(kind, format);
        List<List<String>> priced = new ArrayList<>(), counted = new ArrayList<>(), rows = new ArrayList<>();
        Set<String> units = new LinkedHashSet<>();
        for (String it : items) {
            Matcher p = PRICED.matcher(it), c = COUNTED.matcher(it);
            if (p.matches()) { priced.add(Arrays.asList(DocumentWriter.literal(upper(p.group(1))), p.group(2))); units.add(p.group(3) == null ? "" : p.group(3).toLowerCase(Locale.ROOT)); }
            if (c.matches()) counted.add(Arrays.asList(DocumentWriter.literal(upper(c.group(3))), c.group(1) + (c.group(2) == null ? "" : " " + c.group(2)), ""));
        }
        if (priced.size() == items.size()) {
            String unit = units.size() == 1 ? units.iterator().next() : "";
            boolean money = unit.startsWith("rea") || String.join(" ", items).contains("R$") || Text.fold(title).matches(".*\\b(?:gastos?|despesas?|precos?|compras|custos?|orcamento|contas?|vendas?)\\b.*");
            rows.add(Arrays.asList("Item", money ? "Valor (R$)" : unit.isEmpty() ? "Valor" : "Valor (" + unit + ")"));
            rows.addAll(priced);
            if (units.size() == 1 && priced.size() > 1 && !unit.equals("%")) rows.add(Arrays.asList("Total", "=SOMA(B2:B" + rows.size() + ")"));
            return new Ask(kind, format, d.table(rows), null, null, null);
        }
        if (counted.size() == items.size()) {
            rows.add(Arrays.asList("Item", "Quantidade", "Feito"));
            rows.addAll(counted);
            return new Ask(kind, format, d.table(rows), null, null, null);
        }
        rows.add(Arrays.asList("Nº", "Item", "Feito"));
        for (int i = 0; i < items.size(); i++) rows.add(Arrays.asList(String.valueOf(i + 1), DocumentWriter.literal(upper(items.get(i))), ""));
        return new Ask(kind, format, d.table(rows), null, null, null);
    }

    /** Items said in a row: commas and the last "e"; a comma between digits is a decimal. */
    static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        String[] parts = s.trim().split("\\s*(?:,(?!\\d)|,(?<!\\d,)|\\n|;)\\s*");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.isEmpty()) continue;
            if (i == parts.length - 1) {
                Matcher e = Pattern.compile("^(.+?)\\s+e\\s+(.+)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(p);
                if (p.toLowerCase(Locale.ROOT).startsWith("e ")) p = p.substring(2).trim();
                else if (e.matches()) { out.add(e.group(1).trim()); p = e.group(2).trim(); }
            }
            out.add(p);
        }
        return out;
    }

    /** Fields of one record, separated by "|", tab or comma (", " when the commas between digits are decimals). */
    private static List<String> fields(String rec) {
        List<String> out = new ArrayList<>();
        String sep = rec.indexOf('|') >= 0 ? "\\|" : rec.indexOf('\t') >= 0 ? "\t" : rec.contains(", ") ? ",\\s+" : ",";
        for (String p : rec.trim().split(sep, -1)) out.add(p.trim());
        return out;
    }

    private static boolean anyNumber(List<String> r) { for (String c : r) if (c.matches("(?:R\\$ ?)?-?\\d.*")) return true; return false; }
    private static List<String> heads(List<String> r) { List<String> out = new ArrayList<>(); for (String c : r) out.add(upper(c)); return out; }
    private static List<String> literal(List<String> r) { List<String> out = new ArrayList<>(); for (String c : r) out.add(DocumentWriter.literal(c)); return out; }
    private static String upper(String s) { String t = s.trim(); return t.isEmpty() ? t : Character.toUpperCase(t.charAt(0)) + t.substring(1); }

    // ---- schedules ----

    private static final Pattern WEEKS = Pattern.compile("(?:^|\\s)(?:de |em |por |para |durante )?(\\d{1,3}|uma|duas|tres|quatro|cinco|seis|sete|oito|um|dois) (semanas?|dias?|mes|meses)\\b");
    private static final Pattern HOURS = Pattern.compile("(?:^|[\\s,])(?:e )?(?:com |de |por )?(\\d{1,2}(?:[.,]\\d)?|uma|duas|tres|quatro) ?(h|horas?|min|minutos?)(?: e meia)? (?:por|ao|a cada) dia\\b");
    private static final Pattern START = Pattern.compile("(?:^|[\\s,])(?:a partir de|comecando|comecar|iniciando)(?: em| n[ao])? (hoje|amanha|segunda(?:[- ]feira)?|terca(?:[- ]feira)?|quarta(?:[- ]feira)?|quinta(?:[- ]feira)?|sexta(?:[- ]feira)?|sabado|domingo)\\b");
    private static final Pattern DAYS = Pattern.compile("(?:^|[\\s,])(de segunda a sexta|de segunda a sabado|todos os dias|todo dia|(?:no|nos) (?:fim|fins) de semana)\\b");
    private static final String[] DAY = {"segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo"};

    private static int number(String w) {
        switch (w) {
            case "um": case "uma": return 1; case "dois": case "duas": return 2; case "tres": return 3; case "quatro": return 4;
            case "cinco": return 5; case "seis": return 6; case "sete": return 7; case "oito": return 8;
            default: return Integer.parseInt(w.replaceAll("[.,]\\d$", ""));
        }
    }

    private static Ask schedule(String rest, Format format, LocalDate today) {
        StringBuilder text = new StringBuilder(rest);
        int days = 28;
        String span = "4 semanas", time = null;
        boolean spanSaid = false;
        // Hours first: "2 horas por dia" must not be read as a span of days.
        Matcher h = HOURS.matcher(Text.foldSameLength(text.toString()));
        if (h.find()) { time = text.substring(h.start(), h.end()).replaceFirst("(?i)^[\\s,]*(?:e )?(?:com |de |por )?", "").replaceFirst("(?i) (?:por|ao|a cada) dia$", ""); text.delete(h.start(), h.end()); }
        Matcher w = WEEKS.matcher(Text.foldSameLength(text.toString()));
        if (w.find()) {
            int n = number(w.group(1));
            String u = w.group(2);
            days = u.startsWith("semana") ? n * 7 : u.startsWith("dia") ? n : n * 28;
            span = n + " " + (u.startsWith("mes") ? n == 1 ? "mês" : "meses" : n == 1 ? u.replaceAll("s$", "") : u);
            spanSaid = true;
            text.delete(w.start(), w.end());
        }
        if (days < 1 || days > MAX_WEEKS * 7) return new Ask(Kind.SCHEDULE, format, null, null, null, "Faço cronogramas de 1 dia até um ano. De quantas semanas você quer?");
        boolean[] on = {true, true, true, true, true, false, false};
        Matcher dm = DAYS.matcher(Text.foldSameLength(text.toString()));
        if (dm.find()) {
            String g = dm.group(1);
            if (g.startsWith("tod")) Arrays.fill(on, true);
            else if (g.endsWith("sabado")) on[5] = true;
            else if (g.startsWith("no")) on = new boolean[] {false, false, false, false, false, true, true};
            text.delete(dm.start(), dm.end());
        } else if (days < 7) Arrays.fill(on, true);
        LocalDate start = today.getDayOfWeek() == DayOfWeek.MONDAY || days < 7 ? today : today.with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY));
        Matcher sm = START.matcher(Text.foldSameLength(text.toString()));
        if (sm.find()) {
            String g = sm.group(1);
            if (g.equals("hoje")) start = today;
            else if (g.equals("amanha")) start = today.plusDays(1);
            else for (int i = 0; i < 7; i++) if (Text.fold(DAY[i]).equals(g.split("[- ]")[0])) start = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(DayOfWeek.of(i + 1)));
            text.delete(sm.start(), sm.end());
        }
        // What is left: "de estudos para matemática, português e história".
        String left = text.toString().replaceAll("\\s+", " ").replaceAll("^[\\s,]+|[\\s,]+$", "");
        Matcher t = Pattern.compile("(?i)^(?:de |do |da |para |pra )?(.*?)(?:(?:^|\\s+|:\\s*)(?:com as mat[ée]rias|das mat[ée]rias|com|para|pra|sobre|de|das|dos|:)\\s*:?\\s*(.+))?$").matcher(left);
        String theme = "", list = "";
        if (t.matches()) { theme = t.group(1).trim(); list = t.group(2) == null ? "" : t.group(2).trim(); }
        boolean study = Text.fold(theme + " ").matches(".*\\b(?:estudos?|estudar|provas?|enem|concurso|vestibular)\\b.*");
        if (study && list.isEmpty() && theme.contains(",")) { list = theme; theme = "estudos"; }
        List<String> subjects = list.isEmpty() ? new ArrayList<>() : split(list);
        Doc d = new Doc("Cronograma" + (theme.isEmpty() ? "" : " de " + theme) + " (" + span + ")");
        List<List<String>> rows = new ArrayList<>();
        List<String> head = new ArrayList<>(Arrays.asList("Semana", "Data", "Dia", study ? "Matéria" : "Atividade"));
        if (study) head.add("O que fazer");
        if (time != null) head.add("Tempo");
        head.add("Feito");
        rows.add(head);
        List<LocalDate> dates = new ArrayList<>();
        for (int i = 0; i < days; i++) { LocalDate x = start.plusDays(i); if (on[x.getDayOfWeek().getValue() - 1]) dates.add(x); }
        int turn = 0;
        for (int i = 0; i < dates.size(); i++) {
            LocalDate x = dates.get(i);
            int week = (int) (java.time.temporal.ChronoUnit.DAYS.between(start, x) / 7) + 1;
            boolean last = i == dates.size() - 1, endOfWeek = last || (java.time.temporal.ChronoUnit.DAYS.between(start, dates.get(i + 1)) / 7) + 1 != week;
            boolean review = study && endOfWeek && dates.size() > 3;
            String what = subjects.isEmpty() ? "" : review ? String.join(", ", subjects) : subjects.get(turn % subjects.size());
            // Each subject alternates new content and exercises; the week ends in review, the schedule in a mock test.
            int round = subjects.isEmpty() ? turn : turn / subjects.size();
            String task = review ? last ? "Revisão geral e simulado" : "Revisão da semana" : round % 2 == 0 ? "Conteúdo novo e anotações" : "Exercícios";
            List<String> r = new ArrayList<>(Arrays.asList(String.valueOf(week), String.format(Locale.ROOT, "%02d/%02d/%04d", x.getDayOfMonth(), x.getMonthValue(), x.getYear()),
                DAY[x.getDayOfWeek().getValue() - 1], DocumentWriter.literal(upper(what))));
            if (study) r.add(task);
            if (time != null) r.add(time);
            r.add("");
            rows.add(r);
            if (!review) turn++;
        }
        String note = subjects.isEmpty() ? "Deixei a coluna " + (study ? "Matéria" : "Atividade") + " em branco; me diga " + (study ? "as matérias" : "as atividades") + " que eu distribuo pelos dias." : null;
        if (!spanSaid) note = (note == null ? "" : note + " ") + "Como você não disse a duração, fiz de 4 semanas.";
        return new Ask(Kind.SCHEDULE, format, d.table(rows), null, note, null);
    }

    // ---- free text and reports ----

    private static Ask text(String what, String rest, Format format) {
        if (format == Format.XLSX || format == Format.CSV) return table(rest, format, Kind.TABLE);
        Matcher m = Pattern.compile("(?is)^(?:(?:chamad[ao]|com o t[ií]tulo|de t[ií]tulo) (.{1,80}?))?[\\s,]*(?:com o texto|com o conte[uú]do|dizendo|com o seguinte texto|escrito)?\\s*:\\s*(.+)$").matcher(rest);
        if (m.matches()) {
            Doc d = fromText(m.group(2), m.group(1) == null ? null : upper(m.group(1)));
            return new Ask(Kind.TEXT, format, d, null, null, null);
        }
        m = Pattern.compile("(?is)^(?:completo |curto |simples )?(?:sobre|a respeito de|falando (?:de|sobre)|explicando|de|do|da) (.{2,120})$").matcher(rest);
        if (m.matches()) return new Ask(Kind.REPORT, format, null, m.group(1).trim(), null, null);
        return new Ask(Kind.TEXT, format, null, null, null, "O que escrevo no " + (what.equals("relatorio") ? "relatório" : what) + "? Diga \"cria um documento: \" e o texto, ou \"faz um relatório sobre \" e o assunto.");
    }

    private static final Pattern ROW = Pattern.compile("^\\s*\\|(.+)\\|\\s*$"), BULLET = Pattern.compile("^\\s*(?:[•*\\-–]|\\d{1,3}[.)])\\s+(.+)$");

    /** A text already written (an answer, or words given by the owner) as a document: headings, paragraphs and its table. */
    public static Doc fromText(String text, String title) {
        List<List<String>> rows = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        String first = null, heading = "";
        List<String[]> sections = new ArrayList<>();
        for (String line : text.replace("\r\n", "\n").split("\n")) {
            Matcher r = ROW.matcher(line), h = Pattern.compile("^#{1,6}\\s+(.+)$").matcher(line.trim());
            if (r.matches()) {
                if (line.matches("[\\s|:\\-]+")) continue;
                List<String> cells = new ArrayList<>();
                for (String c : r.group(1).split("(?<!\\\\)\\|", -1)) cells.add(DocumentWriter.literal(marks(c.replace("\\|", "|"))));
                rows.add(cells);
            } else if (h.matches()) {
                if (first == null && body.toString().trim().isEmpty()) { first = marks(h.group(1)); continue; }
                sections.add(new String[] {heading, body.toString().trim()});
                heading = marks(h.group(1));
                body.setLength(0);
            } else body.append(marks(line)).append('\n');
        }
        sections.add(new String[] {heading, body.toString().trim()});
        if (title == null) title = first;
        if (title == null) {   // the first line, short, names the document
            String t = marks(text.trim().split("\n")[0]).replaceAll("[:.]+$", "");
            title = t.length() <= 60 ? t : t.substring(0, Math.max(20, t.lastIndexOf(' ', 60))) + "…";
        }
        Doc d = new Doc(title);
        for (String[] s : sections) if (!s[0].isEmpty() || !s[1].isEmpty()) d.section(s[0], s[1]);
        if (!rows.isEmpty()) d.table(rows);
        return d;
    }

    private static String marks(String s) { return s.replaceAll("\\*\\*(.+?)\\*\\*", "$1").replaceAll("`([^`]+)`", "$1").replaceAll("\\s+$", ""); }

    /** The document fit for a table format: its own table, or its list items as rows; null when it has neither. */
    public static Doc tabular(Doc d) {
        if (d.table != null && !d.table.isEmpty()) return d;
        List<List<String>> rows = new ArrayList<>();
        for (String[] s : d.sections) for (String l : s[1].split("\n")) {
            Matcher b = BULLET.matcher(l);
            if (!b.matches()) continue;
            String[] kv = b.group(1).split(":\\s+", 2);
            rows.add(kv.length == 2 ? Arrays.asList(DocumentWriter.literal(kv[0]), DocumentWriter.literal(kv[1])) : Arrays.asList(DocumentWriter.literal(kv[0]), ""));
        }
        if (rows.size() < 2) return null;
        rows.add(0, Arrays.asList("Item", "Detalhe"));
        return new Doc(d.title).table(rows);
    }

    /** Writes the file and opens it again; throws when what came back is not what was written. */
    public static Made make(Doc d, Format f) throws IOException {
        byte[] b = DocumentWriter.write(d, f);
        return new Made(name(d.title) + "." + DocumentWriter.extension(f), f, b, d, DocumentCheck.verify(d, f, b));
    }

    static String name(String title) {
        String n = Text.fold(title).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (n.length() > 60) n = n.substring(0, 60).replaceAll("-[^-]*$", "");
        return n.isEmpty() ? "documento" : n;
    }

    /** "um PDF de 2 páginas", "uma planilha com 5 linhas" — from what was read back, not from what was meant. */
    public static String describe(Made m) {
        String rows = m.check.rows + (m.check.rows == 1 ? " linha" : " linhas");
        switch (m.format) {
            case PDF: return "um PDF de " + m.check.pages + (m.check.pages == 1 ? " página" : " páginas") + (m.check.rows > 0 ? " e uma tabela de " + rows : "");
            case DOCX: return "um documento do Word" + (m.check.rows > 0 ? " com uma tabela de " + rows : "");
            case XLSX: return "uma planilha com " + rows + (m.doc.chart == null ? "" : m.check.chart ? " e o gráfico ao lado" : ", sem gráfico porque faltam os números");
            case CSV: return "um CSV com " + rows;
            case TEXT: return "um arquivo de texto";
            default: return "um arquivo Markdown";
        }
    }
}
