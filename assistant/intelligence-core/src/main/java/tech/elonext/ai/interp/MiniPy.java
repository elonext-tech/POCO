package tech.elonext.ai.interp;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;

/**
 * Capability 111: a small Python-like language, interpreted here, isolated by construction.
 *
 * <p>It is not Python and runs nothing from outside: no ScriptEngine, compiler, class loader, reflection or process.
 * The language itself has no import, files, network, clock, randomness or access to Java objects; its values are
 * numbers (arbitrary-size integers and floats), text, booleans, None, lists, tuples, dictionaries, ranges and the
 * functions the code defines. Natives are pure: len, range, sum, min, max, abs, round, sorted, str, int, float, bool,
 * list, enumerate, zip, reversed and print (to a bounded buffer). Hard limits stop it with a clear error and nothing
 * else happens: steps, call depth, list and text sizes, total allocation, integer size, output and wall time (the
 * program runs in its own thread and checks the deadline as it steps).
 */
public final class MiniPy {

    /** The hard limits of one run. */
    public static final class Limits {
        public final long maxSteps, wallMs;
        public final int maxDepth, maxItems, maxText;

        public Limits(long maxSteps, int maxDepth, int maxItems, int maxText, long wallMs) {
            this.maxSteps = maxSteps; this.maxDepth = maxDepth; this.maxItems = maxItems; this.maxText = maxText; this.wallMs = wallMs;
        }

        public static final Limits DEFAULT = new Limits(200_000, 100, 100_000, 100_000, 2_000);
    }

    /** What a run printed, the value of a final expression (repr, or null) and the error with its line, if any. */
    public static final class Result {
        public final String output, value, error;
        public final int line;
        public final long steps;

        Result(String output, String value, String error, int line, long steps) {
            this.output = output; this.value = value; this.error = error; this.line = line; this.steps = steps;
        }

        public boolean ok() { return error == null; }
    }

    public static final int MAX_OUTPUT = 64_000, MAX_INT_BITS = 10_000, MAX_NESTING = 100;

    public static Result run(String code) { return run(code, Limits.DEFAULT); }

    /** Runs the code in its own thread under the limits; never throws. */
    public static Result run(final String code, final Limits limits) {
        final MiniPy m = new MiniPy(limits);
        final Result[] out = new Result[1];
        Thread t = new Thread(null, () -> out[0] = m.execute(code == null ? "" : code), "elonext-minipy", 16L << 20);
        t.setDaemon(true);
        t.start();
        try {
            t.join(limits.wallMs + 500);
        } catch (InterruptedException e) {
            m.cancelled = true;
            t.interrupt();
            Thread.currentThread().interrupt();
            return new Result(m.out.toString(), null, "Execução cancelada.", m.curLine, m.steps);
        }
        if (t.isAlive() || out[0] == null) {
            m.cancelled = true;
            t.interrupt();
            return new Result("", null, "Limite de tempo (" + limits.wallMs + " ms) atingido: o código foi parado, sem efeito no sistema.", m.curLine, m.steps);
        }
        return out[0];
    }

    /** The identifiers the code uses (strings and comments excluded); empty when it does not even tokenize. */
    public static Set<String> identifiers(String code) {
        Set<String> names = new LinkedHashSet<>();
        try {
            for (Tok t : lex(code == null ? "" : code)) if (t.type == NAME) names.add(t.text);
        } catch (PyError e) {
            return names;
        }
        return names;
    }

    // ---------------------------------------------------------------- run state

    private final Limits lim;
    private final StringBuilder out = new StringBuilder();
    private final Map<String, Object> globals = new HashMap<>();
    private volatile boolean cancelled;
    private long steps, deadline, cells, chars;
    private int depth, curLine = 1;

    private MiniPy(Limits lim) { this.lim = lim; }

    private Result execute(String code) {
        deadline = System.nanoTime() + lim.wallMs * 1_000_000L;
        Object last = null;
        try {
            Node[] program = new Parser(lex(code)).program();
            Env env = new Env(globals, null);
            for (Node s : program) {
                if (s.kind == S_EXPR) {
                    step(s.line);
                    last = eval(s.a, env);
                } else {
                    exec(s, env);
                    last = null;
                }
            }
            String value = last == null || last == NONE ? null : repr(last);
            return new Result(out.toString(), value, null, curLine, steps);
        } catch (PyError e) {
            String msg = e.syntax ? "Erro de sintaxe na linha " + e.line + ": " + e.getMessage()
                : e.limit ? e.getMessage() + " (linha " + (e.line > 0 ? e.line : curLine) + "): o código foi parado, sem efeito no sistema."
                : "Erro na linha " + (e.line > 0 ? e.line : curLine) + ": " + e.getMessage();
            return new Result(out.toString(), null, msg, e.line > 0 ? e.line : curLine, steps);
        } catch (StackOverflowError e) {
            return new Result(out.toString(), null, "Limite de profundidade atingido (linha " + curLine + "): o código foi parado, sem efeito no sistema.", curLine, steps);
        } catch (OutOfMemoryError e) {
            return new Result("", null, "Limite de memória atingido (linha " + curLine + "): o código foi parado, sem efeito no sistema.", curLine, steps);
        }
    }

    private void step(int line) {
        curLine = line;
        if (++steps > lim.maxSteps) throw limit("Limite de passos (" + lim.maxSteps + ") atingido");
        if ((steps & 1023) == 0 && (System.nanoTime() > deadline || cancelled || Thread.currentThread().isInterrupted()))
            throw limit("Limite de tempo (" + lim.wallMs + " ms) atingido");
    }

    private PyError limit(String msg) { return new PyError(curLine, msg, false, true); }

    private PyError err(String msg) { return new PyError(curLine, msg, false, false); }

    private void alloc(long n) {
        if (n > lim.maxItems) throw limit("Limite de tamanho de lista (" + lim.maxItems + " itens) atingido");
        cells += n;
        if (cells > 20L * lim.maxItems) throw limit("Limite de memória (lista) atingido");
    }

    private String text(String s) {
        if (s.length() > lim.maxText) throw limit("Limite de tamanho de texto (" + lim.maxText + " caracteres) atingido");
        chars += s.length();
        if (chars > 50L * lim.maxText) throw limit("Limite de memória (texto) atingido");
        return s;
    }

    private void checkTextSize(long n) {
        if (n > lim.maxText) throw limit("Limite de tamanho de texto (" + lim.maxText + " caracteres) atingido");
    }

    // ---------------------------------------------------------------- values

    static final class NoneType { @Override public String toString() { return "None"; } }

    static final Object NONE = new NoneType();

    static final class PyList {
        final ArrayList<Object> items;
        PyList(ArrayList<Object> items) { this.items = items; }
    }

    static final class PyTuple {
        final List<Object> items;
        PyTuple(List<Object> items) { this.items = items; }
        @Override public boolean equals(Object o) { return o instanceof PyTuple && items.equals(((PyTuple) o).items); }
        @Override public int hashCode() { return items.hashCode(); }
    }

    static final class PyDict {
        final LinkedHashMap<Object, Object> map = new LinkedHashMap<>();
    }

    static final class Range {
        final long start, stop, step;
        Range(long start, long stop, long step) { this.start = start; this.stop = stop; this.step = step; }
        long size() {
            if (step > 0) return start >= stop ? 0 : (stop - start + step - 1) / step;
            return start <= stop ? 0 : (start - stop - step - 1) / -step;
        }
        long at(long i) { return start + i * step; }
    }

    static final class Func {
        final String name;
        final String[] params;
        final Object[] defaults;
        final Node[] body;
        Func(String name, String[] params, Object[] defaults, Node[] body) { this.name = name; this.params = params; this.defaults = defaults; this.body = body; }
    }

    static final class Builtin {
        final String name;
        Builtin(String name) { this.name = name; }
    }

    static final class Method {
        final Object self;
        final String name;
        Method(Object self, String name) { this.self = self; this.name = name; }
    }

    private static final Set<String> BUILTINS = new HashSet<>(Arrays.asList(
        "print", "len", "range", "sum", "min", "max", "abs", "round", "sorted", "str", "int", "float", "bool", "list",
        "enumerate", "zip", "reversed", "dict"));
    private static final Set<String> LIST_METHODS = new HashSet<>(Arrays.asList("append", "pop", "insert", "remove", "index", "count", "reverse", "sort", "extend"));
    private static final Set<String> DICT_METHODS = new HashSet<>(Arrays.asList("keys", "values", "items", "get", "pop"));
    private static final Set<String> STR_METHODS = new HashSet<>(Arrays.asList(
        "upper", "lower", "strip", "lstrip", "rstrip", "split", "join", "replace", "startswith", "endswith", "find", "count", "isdigit", "title"));

    private static final class Env {
        final Map<String, Object> vars;
        final Map<String, Object> globals;
        Env(Map<String, Object> vars, Map<String, Object> globals) { this.vars = vars; this.globals = globals; }
    }

    private static final class PyError extends RuntimeException {
        final int line;
        final boolean syntax, limit;
        PyError(int line, String msg, boolean syntax, boolean limit) { super(msg, null, false, false); this.line = line; this.syntax = syntax; this.limit = limit; }
    }

    private static final class Signal extends RuntimeException {
        Signal() { super(null, null, false, false); }
    }

    private static final Signal BREAK = new Signal(), CONTINUE = new Signal();

    private static final class Return extends RuntimeException {
        final Object value;
        Return(Object value) { super(null, null, false, false); this.value = value; }
    }

    // ---------------------------------------------------------------- lexer

    static final int NAME = 0, NUM = 1, STR = 2, OP = 3, NL = 4, INDENT = 5, DEDENT = 6, EOF = 7;

    static final class Tok {
        final int type, line;
        final String text;
        final Object value;
        Tok(int type, String text, Object value, int line) { this.type = type; this.text = text; this.value = value; this.line = line; }
        @Override public String toString() { return type == NL ? "fim de linha" : type == EOF ? "fim do código" : type == INDENT ? "indentação" : type == DEDENT ? "fim de bloco" : "'" + text + "'"; }
    }

    private static final String[] OPS3 = {"**=", "//="};
    private static final String[] OPS2 = {"**", "//", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%="};
    private static final String OPS1 = "+-*/%<>=()[]{},:.";

    static List<Tok> lex(String src) {
        List<Tok> out = new ArrayList<>();
        Deque<Integer> indents = new ArrayDeque<>();
        indents.push(0);
        int i = 0, n = src.length(), line = 1, depth = 0;
        boolean lineStart = true;
        while (i < n) {
            if (lineStart && depth == 0) {
                int col = 0, j = i;
                while (j < n && (src.charAt(j) == ' ' || src.charAt(j) == '\t')) { col += src.charAt(j) == '\t' ? 4 : 1; j++; }
                if (j >= n) { i = j; break; }
                char c = src.charAt(j);
                if (c == '\n' || c == '\r' || c == '#') {
                    while (j < n && src.charAt(j) != '\n') j++;
                    if (j < n) { j++; line++; }
                    i = j;
                    continue;
                }
                i = j;
                lineStart = false;
                if (col > indents.peek()) {
                    if (indents.size() > MAX_NESTING) throw new PyError(line, "blocos aninhados demais", true, false);
                    indents.push(col);
                    out.add(new Tok(INDENT, "", null, line));
                } else {
                    while (col < indents.peek()) { indents.pop(); out.add(new Tok(DEDENT, "", null, line)); }
                    if (col != indents.peek()) throw new PyError(line, "indentação inconsistente", true, false);
                }
                continue;
            }
            char c = src.charAt(i);
            if (c == '\n') {
                if (depth == 0) { out.add(new Tok(NL, "", null, line)); lineStart = true; }
                line++;
                i++;
                continue;
            }
            if (c == ' ' || c == '\t' || c == '\r') { i++; continue; }
            if (c == '#') { while (i < n && src.charAt(i) != '\n') i++; continue; }
            if (c == '\\' && i + 1 < n && src.charAt(i + 1) == '\n') { i += 2; line++; continue; }
            if (Character.isLetter(c) || c == '_') {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(src.charAt(j)) || src.charAt(j) == '_')) j++;
                out.add(new Tok(NAME, src.substring(i, j), null, line));
                i = j;
                continue;
            }
            if (Character.isDigit(c) || c == '.' && i + 1 < n && Character.isDigit(src.charAt(i + 1))) {
                int j = i;
                boolean real = false;
                while (j < n && (Character.isDigit(src.charAt(j)) || src.charAt(j) == '_')) j++;
                if (j < n && src.charAt(j) == '.') { real = true; j++; while (j < n && Character.isDigit(src.charAt(j))) j++; }
                if (j < n && (src.charAt(j) == 'e' || src.charAt(j) == 'E')) {
                    int k = j + 1;
                    if (k < n && (src.charAt(k) == '+' || src.charAt(k) == '-')) k++;
                    if (k < n && Character.isDigit(src.charAt(k))) { real = true; j = k; while (j < n && Character.isDigit(src.charAt(j))) j++; }
                }
                String lit = src.substring(i, j).replace("_", "");
                if (j < n && (Character.isLetter(src.charAt(j)) || src.charAt(j) == '_')) throw new PyError(line, "número mal escrito", true, false);
                Object v;
                if (real) {
                    v = Double.parseDouble(lit);
                } else {
                    if (lit.length() > 3100) throw new PyError(line, "número grande demais", true, false);
                    v = new BigInteger(lit);
                }
                out.add(new Tok(NUM, lit, v, line));
                i = j;
                continue;
            }
            if (c == '\'' || c == '"') {
                boolean triple = i + 2 < n && src.charAt(i + 1) == c && src.charAt(i + 2) == c;
                int j = i + (triple ? 3 : 1), start = line;
                StringBuilder sb = new StringBuilder();
                while (true) {
                    if (j >= n) throw new PyError(start, "texto sem fechar", true, false);
                    char d = src.charAt(j);
                    if (triple ? d == c && j + 2 < n && src.charAt(j + 1) == c && src.charAt(j + 2) == c : d == c) { j += triple ? 3 : 1; break; }
                    if (d == '\n') {
                        if (!triple) throw new PyError(line, "texto sem fechar", true, false);
                        line++;
                    }
                    if (d == '\\' && j + 1 < n) {
                        char e = src.charAt(j + 1);
                        j += 2;
                        switch (e) {
                            case 'n': sb.append('\n'); break;
                            case 't': sb.append('\t'); break;
                            case 'r': sb.append('\r'); break;
                            case '0': sb.append('\0'); break;
                            case '\\': sb.append('\\'); break;
                            case '\'': sb.append('\''); break;
                            case '"': sb.append('"'); break;
                            case '\n': line++; break;
                            default: sb.append('\\').append(e); break;
                        }
                        continue;
                    }
                    sb.append(d);
                    j++;
                }
                out.add(new Tok(STR, src.substring(i, j), sb.toString(), start));
                i = j;
                continue;
            }
            String op = null;
            for (String o : OPS3) if (src.startsWith(o, i)) { op = o; break; }
            if (op == null) for (String o : OPS2) if (src.startsWith(o, i)) { op = o; break; }
            if (op == null && OPS1.indexOf(c) >= 0) op = String.valueOf(c);
            if (op == null) throw new PyError(line, "caractere inesperado '" + c + "'", true, false);
            if ("([{".contains(op)) {
                if (++depth > MAX_NESTING) throw new PyError(line, "parênteses aninhados demais", true, false);
            } else if (")]}".contains(op)) {
                if (--depth < 0) throw new PyError(line, "'" + op + "' sem abrir", true, false);
            }
            out.add(new Tok(OP, op, null, line));
            i += op.length();
        }
        if (depth > 0) throw new PyError(line, "parêntese, colchete ou chave sem fechar", true, false);
        if (!out.isEmpty() && out.get(out.size() - 1).type != NL) out.add(new Tok(NL, "", null, line));
        while (indents.size() > 1) { indents.pop(); out.add(new Tok(DEDENT, "", null, line)); }
        out.add(new Tok(EOF, "", null, line));
        return out;
    }

    // ---------------------------------------------------------------- syntax tree

    static final int E_CONST = 0, E_NAME = 1, E_BIN = 2, E_NEG = 3, E_POS = 4, E_NOT = 5, E_AND = 6, E_OR = 7, E_CMP = 8,
        E_IF = 9, E_CALL = 10, E_INDEX = 11, E_SLICE = 12, E_ATTR = 13, E_LIST = 14, E_TUPLE = 15, E_DICT = 16, E_COMP = 17,
        S_EXPR = 20, S_ASSIGN = 21, S_AUG = 22, S_IF = 23, S_WHILE = 24, S_FOR = 25, S_DEF = 26, S_RETURN = 27,
        S_PASS = 28, S_BREAK = 29, S_CONTINUE = 30;

    static final class Node {
        final int kind, line;
        String s;
        Object v;
        Node a, b, c;
        Node[] list, list2;
        Node[][] blocks;
        String[] names;
        Node(int kind, int line) { this.kind = kind; this.line = line; }
    }

    private static final Set<String> MISSING = new HashSet<>(Arrays.asList(
        "import", "from", "class", "lambda", "try", "except", "finally", "with", "global", "nonlocal", "yield", "del",
        "assert", "raise", "async", "await", "as"));
    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
        "if", "elif", "else", "while", "for", "in", "def", "return", "and", "or", "not", "is", "pass", "break", "continue",
        "True", "False", "None"));

    private static final class Parser {
        private final List<Tok> t;
        private int p, nest, loops, funcs;

        Parser(List<Tok> t) { this.t = t; }

        private Tok peek() { return t.get(p); }
        private Tok next() { return t.get(p++); }
        private boolean op(String s) { Tok k = peek(); return k.type == OP && k.text.equals(s); }
        private boolean kw(String s) { Tok k = peek(); return k.type == NAME && k.text.equals(s); }
        private PyError syntax(String msg) { return new PyError(peek().line, msg, true, false); }

        private void expectOp(String s) {
            if (!op(s)) throw syntax("esperava '" + s + "' e encontrei " + peek());
            p++;
        }

        private void expectKw(String s) {
            if (!kw(s)) throw syntax("esperava '" + s + "' e encontrei " + peek());
            p++;
        }

        private void endOfLine() {
            if (peek().type == NL) { p++; return; }
            if (peek().type == EOF) return;
            throw syntax("esperava o fim da linha e encontrei " + peek());
        }

        private void deeper() { if (++nest > MAX_NESTING) throw syntax("expressão aninhada demais"); }

        Node[] program() {
            List<Node> body = new ArrayList<>();
            while (peek().type != EOF) {
                if (peek().type == NL) { p++; continue; }
                if (peek().type == INDENT) throw syntax("indentação inesperada");
                body.add(statement());
            }
            return body.toArray(new Node[0]);
        }

        private Node statement() {
            Tok k = peek();
            if (k.type == NAME) {
                if (MISSING.contains(k.text)) throw syntax("'" + k.text + "' não existe neste interpretador isolado");
                switch (k.text) {
                    case "if": return ifStatement();
                    case "while": {
                        p++;
                        Node w = new Node(S_WHILE, k.line);
                        w.a = expr();
                        loops++;
                        w.list = block();
                        loops--;
                        return w;
                    }
                    case "for": {
                        p++;
                        Node f = new Node(S_FOR, k.line);
                        f.a = targets();
                        expectKw("in");
                        f.b = exprList();
                        loops++;
                        f.list = block();
                        loops--;
                        return f;
                    }
                    case "def": return def();
                    default: break;
                }
            }
            Node s = simple();
            endOfLine();
            return s;
        }

        private Node ifStatement() {
            Node n = new Node(S_IF, peek().line);
            List<Node> conds = new ArrayList<>();
            List<Node[]> bodies = new ArrayList<>();
            p++;
            conds.add(expr());
            bodies.add(block());
            while (kw("elif")) {
                p++;
                conds.add(expr());
                bodies.add(block());
            }
            if (kw("else")) {
                p++;
                n.list2 = block();
            }
            n.list = conds.toArray(new Node[0]);
            n.blocks = bodies.toArray(new Node[0][]);
            return n;
        }

        private Node def() {
            Node d = new Node(S_DEF, next().line);
            Tok name = next();
            if (name.type != NAME || RESERVED.contains(name.text) || MISSING.contains(name.text)) throw new PyError(name.line, "nome de função inválido", true, false);
            d.s = name.text;
            expectOp("(");
            List<String> params = new ArrayList<>();
            List<Node> defaults = new ArrayList<>();
            while (!op(")")) {
                Tok param = next();
                if (param.type != NAME || RESERVED.contains(param.text) || MISSING.contains(param.text)) throw new PyError(param.line, "parâmetro inválido", true, false);
                if (params.contains(param.text)) throw new PyError(param.line, "parâmetro repetido '" + param.text + "'", true, false);
                params.add(param.text);
                if (op("=")) { p++; defaults.add(expr()); }
                else if (!defaults.isEmpty()) throw syntax("parâmetro sem valor padrão depois de um com valor padrão");
                if (!op(")")) expectOp(",");
            }
            p++;
            d.names = params.toArray(new String[0]);
            d.list2 = defaults.toArray(new Node[0]);
            int outerLoops = loops;
            loops = 0;
            funcs++;
            d.list = block();
            funcs--;
            loops = outerLoops;
            return d;
        }

        private Node[] block() {
            expectOp(":");
            if (peek().type != NL) {
                Node s = simple();
                endOfLine();
                return new Node[] {s};
            }
            p++;
            while (peek().type == NL) p++;
            if (peek().type != INDENT) throw syntax("esperava um bloco indentado");
            p++;
            List<Node> body = new ArrayList<>();
            while (peek().type != DEDENT && peek().type != EOF) {
                if (peek().type == NL) { p++; continue; }
                body.add(statement());
            }
            if (peek().type == DEDENT) p++;
            return body.toArray(new Node[0]);
        }

        private Node simple() {
            Tok k = peek();
            if (k.type == NAME) {
                if (MISSING.contains(k.text)) throw syntax("'" + k.text + "' não existe neste interpretador isolado");
                switch (k.text) {
                    case "pass": p++; return new Node(S_PASS, k.line);
                    case "break":
                        if (loops == 0) throw syntax("'break' fora de um laço");
                        p++;
                        return new Node(S_BREAK, k.line);
                    case "continue":
                        if (loops == 0) throw syntax("'continue' fora de um laço");
                        p++;
                        return new Node(S_CONTINUE, k.line);
                    case "return": {
                        if (funcs == 0) throw syntax("'return' fora de uma função");
                        p++;
                        Node r = new Node(S_RETURN, k.line);
                        if (peek().type != NL && peek().type != EOF) r.a = exprList();
                        return r;
                    }
                    default: break;
                }
            }
            Node first = exprList();
            if (op("=")) {
                List<Node> chain = new ArrayList<>();
                chain.add(first);
                while (op("=")) { p++; chain.add(exprList()); }
                Node as = new Node(S_ASSIGN, k.line);
                as.a = chain.remove(chain.size() - 1);
                for (Node target : chain) assignable(target);
                as.list = chain.toArray(new Node[0]);
                return as;
            }
            Tok o = peek();
            if (o.type == OP && o.text.length() >= 2 && o.text.endsWith("=") && !o.text.equals("==") && !o.text.equals("!=")
                    && !o.text.equals("<=") && !o.text.equals(">=")) {
                p++;
                if (first.kind != E_NAME && first.kind != E_INDEX) throw new PyError(o.line, "não é possível atribuir a isso", true, false);
                assignable(first);
                Node aug = new Node(S_AUG, k.line);
                aug.s = o.text.substring(0, o.text.length() - 1);
                aug.a = first;
                aug.b = expr();
                return aug;
            }
            Node e = new Node(S_EXPR, k.line);
            e.a = first;
            return e;
        }

        private void assignable(Node target) {
            switch (target.kind) {
                case E_NAME: return;
                case E_INDEX:
                    if (target.b.kind == E_SLICE) throw new PyError(target.line, "atribuição a fatias não é suportada", true, false);
                    return;
                case E_TUPLE:
                case E_LIST:
                    for (Node x : target.list) assignable(x);
                    return;
                default: throw new PyError(target.line, "não é possível atribuir a isso", true, false);
            }
        }

        /** for-loop and comprehension targets: names, subscripts or a comma list of them, stopping before "in". */
        private Node targets() {
            int line = peek().line;
            Node first = postfix();
            if (!op(",")) { assignable(first); return first; }
            List<Node> items = new ArrayList<>();
            items.add(first);
            while (op(",")) { p++; if (kw("in")) break; items.add(postfix()); }
            Node tuple = new Node(E_TUPLE, line);
            tuple.list = items.toArray(new Node[0]);
            assignable(tuple);
            return tuple;
        }

        private boolean endsList() {
            Tok k = peek();
            return k.type == NL || k.type == EOF || k.type == OP && ("=)]}:".contains(k.text) && k.text.length() == 1 || k.text.endsWith("=") && k.text.length() > 1 && !"==".equals(k.text) && !"!=".equals(k.text) && !"<=".equals(k.text) && !">=".equals(k.text));
        }

        private Node exprList() {
            int line = peek().line;
            Node e = expr();
            if (!op(",")) return e;
            List<Node> items = new ArrayList<>();
            items.add(e);
            while (op(",")) { p++; if (endsList()) break; items.add(expr()); }
            Node tuple = new Node(E_TUPLE, line);
            tuple.list = items.toArray(new Node[0]);
            return tuple;
        }

        private Node expr() {
            Node e = orExpr();
            if (kw("if")) {
                Node n = new Node(E_IF, next().line);
                n.b = e;
                n.a = orExpr();
                expectKw("else");
                n.c = expr();
                return n;
            }
            return e;
        }

        private Node orExpr() {
            Node e = andExpr();
            while (kw("or")) { Node n = new Node(E_OR, next().line); n.a = e; n.b = andExpr(); e = n; }
            return e;
        }

        private Node andExpr() {
            Node e = notExpr();
            while (kw("and")) { Node n = new Node(E_AND, next().line); n.a = e; n.b = notExpr(); e = n; }
            return e;
        }

        private Node notExpr() {
            if (kw("not")) {
                deeper();
                Node n = new Node(E_NOT, next().line);
                n.a = notExpr();
                nest--;
                return n;
            }
            return comparison();
        }

        private String cmpOp() {
            Tok k = peek();
            if (k.type == OP && ("<".equals(k.text) || ">".equals(k.text) || "==".equals(k.text) || "!=".equals(k.text) || "<=".equals(k.text) || ">=".equals(k.text))) { p++; return k.text; }
            if (kw("in")) { p++; return "in"; }
            if (kw("not") && t.get(p + 1).type == NAME && "in".equals(t.get(p + 1).text)) { p += 2; return "not in"; }
            if (kw("is")) {
                p++;
                if (kw("not")) { p++; return "is not"; }
                return "is";
            }
            return null;
        }

        private Node comparison() {
            int line = peek().line;
            Node first = arith();
            String o = cmpOp();
            if (o == null) return first;
            List<Node> operands = new ArrayList<>();
            List<String> ops = new ArrayList<>();
            operands.add(first);
            while (o != null) { ops.add(o); operands.add(arith()); o = cmpOp(); }
            Node n = new Node(E_CMP, line);
            n.list = operands.toArray(new Node[0]);
            n.names = ops.toArray(new String[0]);
            return n;
        }

        private Node arith() {
            Node e = term();
            while (op("+") || op("-")) { Tok o = next(); Node n = new Node(E_BIN, o.line); n.s = o.text; n.a = e; n.b = term(); e = n; }
            return e;
        }

        private Node term() {
            Node e = factor();
            while (op("*") || op("/") || op("//") || op("%")) { Tok o = next(); Node n = new Node(E_BIN, o.line); n.s = o.text; n.a = e; n.b = factor(); e = n; }
            return e;
        }

        private Node factor() {
            if (op("-") || op("+")) {
                deeper();
                Tok o = next();
                Node n = new Node("-".equals(o.text) ? E_NEG : E_POS, o.line);
                n.a = factor();
                nest--;
                return n;
            }
            return power();
        }

        private Node power() {
            Node base = postfix();
            if (op("**")) {
                deeper();
                Tok o = next();
                Node n = new Node(E_BIN, o.line);
                n.s = "**";
                n.a = base;
                n.b = factor();
                nest--;
                return n;
            }
            return base;
        }

        private Node postfix() {
            Node e = atom();
            while (true) {
                if (op("(")) {
                    Tok o = next();
                    Node call = new Node(E_CALL, o.line);
                    call.a = e;
                    List<Node> args = new ArrayList<>();
                    List<String> names = new ArrayList<>();
                    while (!op(")")) {
                        if (peek().type == NAME && t.get(p + 1).type == OP && "=".equals(t.get(p + 1).text)) {
                            names.add(next().text);
                            p++;
                        } else {
                            if (!names.isEmpty() && names.get(names.size() - 1) != null) throw syntax("argumento posicional depois de um nomeado");
                            names.add(null);
                        }
                        args.add(expr());
                        if (!op(")")) expectOp(",");
                    }
                    p++;
                    call.list = args.toArray(new Node[0]);
                    call.names = names.toArray(new String[0]);
                    e = call;
                } else if (op("[")) {
                    Tok o = next();
                    Node idx = new Node(E_INDEX, o.line);
                    idx.a = e;
                    idx.b = subscript(o.line);
                    expectOp("]");
                    e = idx;
                } else if (op(".")) {
                    Tok o = next();
                    Tok name = next();
                    if (name.type != NAME) throw new PyError(name.line, "esperava um nome depois de '.'", true, false);
                    Node at = new Node(E_ATTR, o.line);
                    at.a = e;
                    at.s = name.text;
                    e = at;
                } else {
                    return e;
                }
            }
        }

        private Node subscript(int line) {
            Node lo = op(":") ? null : expr();
            if (!op(":")) {
                if (lo == null) throw syntax("índice vazio");
                return lo;
            }
            p++;
            Node slice = new Node(E_SLICE, line);
            slice.a = lo;
            slice.b = op("]") || op(":") ? null : expr();
            if (op(":")) { p++; slice.c = op("]") ? null : expr(); }
            return slice;
        }

        private Node atom() {
            Tok k = next();
            switch (k.type) {
                case NUM: { Node n = new Node(E_CONST, k.line); n.v = k.value; return n; }
                case STR: {
                    StringBuilder sb = new StringBuilder(String.valueOf(k.value));
                    while (peek().type == STR) sb.append(String.valueOf(next().value));
                    Node n = new Node(E_CONST, k.line);
                    n.v = sb.toString();
                    return n;
                }
                case NAME: {
                    if ("True".equals(k.text) || "False".equals(k.text) || "None".equals(k.text)) {
                        Node n = new Node(E_CONST, k.line);
                        n.v = "None".equals(k.text) ? NONE : Boolean.valueOf("True".equals(k.text));
                        return n;
                    }
                    if (MISSING.contains(k.text)) throw new PyError(k.line, "'" + k.text + "' não existe neste interpretador isolado", true, false);
                    if (RESERVED.contains(k.text)) throw new PyError(k.line, "'" + k.text + "' fora do lugar", true, false);
                    Node n = new Node(E_NAME, k.line);
                    n.s = k.text;
                    return n;
                }
                case OP: {
                    if ("(".equals(k.text)) {
                        deeper();
                        Node n;
                        if (op(")")) { n = new Node(E_TUPLE, k.line); n.list = new Node[0]; }
                        else {
                            n = expr();
                            if (op(",")) {
                                List<Node> items = new ArrayList<>();
                                items.add(n);
                                while (op(",")) { p++; if (op(")")) break; items.add(expr()); }
                                n = new Node(E_TUPLE, k.line);
                                n.list = items.toArray(new Node[0]);
                            }
                        }
                        expectOp(")");
                        nest--;
                        return n;
                    }
                    if ("[".equals(k.text)) {
                        deeper();
                        List<Node> items = new ArrayList<>();
                        Node n;
                        if (!op("]")) {
                            Node first = expr();
                            if (kw("for")) {
                                n = new Node(E_COMP, k.line);
                                p++;
                                n.a = first;
                                n.b = targets();
                                expectKw("in");
                                n.c = orExpr();
                                if (kw("if")) { p++; n.list = new Node[] {orExpr()}; }
                                expectOp("]");
                                nest--;
                                return n;
                            }
                            items.add(first);
                            while (op(",")) { p++; if (op("]")) break; items.add(expr()); }
                        }
                        expectOp("]");
                        n = new Node(E_LIST, k.line);
                        n.list = items.toArray(new Node[0]);
                        nest--;
                        return n;
                    }
                    if ("{".equals(k.text)) {
                        deeper();
                        List<Node> keys = new ArrayList<>(), values = new ArrayList<>();
                        while (!op("}")) {
                            keys.add(expr());
                            if (!op(":")) throw syntax("conjuntos (set) não são suportados; use uma lista ou um dicionário");
                            p++;
                            values.add(expr());
                            if (!op("}")) expectOp(",");
                        }
                        p++;
                        Node n = new Node(E_DICT, k.line);
                        n.list = keys.toArray(new Node[0]);
                        n.list2 = values.toArray(new Node[0]);
                        nest--;
                        return n;
                    }
                    break;
                }
                default: break;
            }
            throw new PyError(k.line, "não esperava " + k, true, false);
        }
    }

    // ---------------------------------------------------------------- statements

    private void execBlock(Node[] body, Env env) {
        for (Node s : body) exec(s, env);
    }

    private void exec(Node s, Env env) {
        step(s.line);
        switch (s.kind) {
            case S_EXPR: eval(s.a, env); return;
            case S_ASSIGN: {
                Object v = eval(s.a, env);
                for (Node target : s.list) assign(target, v, env);
                return;
            }
            case S_AUG: {
                if (s.a.kind == E_NAME) {
                    Object v = binop(s.s, lookup(s.a, env), eval(s.b, env));
                    env.vars.put(s.a.s, v);
                } else {
                    Object container = eval(s.a.a, env);
                    Object key = eval(s.a.b, env);
                    Object v = binop(s.s, index(container, key), eval(s.b, env));
                    curLine = s.line;
                    setItem(container, key, v);
                }
                return;
            }
            case S_IF: {
                for (int i = 0; i < s.list.length; i++) {
                    if (truthy(eval(s.list[i], env))) { execBlock(s.blocks[i], env); return; }
                }
                if (s.list2 != null) execBlock(s.list2, env);
                return;
            }
            case S_WHILE: {
                while (truthy(eval(s.a, env))) {
                    try {
                        execBlock(s.list, env);
                    } catch (Signal sig) {
                        if (sig == BREAK) break;
                    }
                    step(s.line);
                }
                return;
            }
            case S_FOR: {
                Iterator<Object> it = iterate(eval(s.b, env));
                while (it.hasNext()) {
                    step(s.line);
                    assign(s.a, it.next(), env);
                    try {
                        execBlock(s.list, env);
                    } catch (Signal sig) {
                        if (sig == BREAK) break;
                    }
                }
                return;
            }
            case S_DEF: {
                Object[] defaults = new Object[s.list2.length];
                for (int i = 0; i < defaults.length; i++) defaults[i] = eval(s.list2[i], env);
                env.vars.put(s.s, new Func(s.s, s.names, defaults, s.list));
                return;
            }
            case S_RETURN: throw new Return(s.a == null ? NONE : eval(s.a, env));
            case S_PASS: return;
            case S_BREAK: throw BREAK;
            case S_CONTINUE: throw CONTINUE;
            default: throw err("instrução desconhecida");
        }
    }

    private void assign(Node target, Object v, Env env) {
        switch (target.kind) {
            case E_NAME: env.vars.put(target.s, v); return;
            case E_INDEX: {
                Object container = eval(target.a, env);
                Object key = eval(target.b, env);
                curLine = target.line;
                setItem(container, key, v);
                return;
            }
            case E_TUPLE:
            case E_LIST: {
                List<Object> values = materialize(v);
                if (values.size() != target.list.length)
                    throw err("esperava " + target.list.length + " valores para desempacotar e recebi " + values.size());
                for (int i = 0; i < values.size(); i++) assign(target.list[i], values.get(i), env);
                return;
            }
            default: throw err("não é possível atribuir a isso");
        }
    }

    // ---------------------------------------------------------------- expressions

    private Object lookup(Node n, Env env) {
        Object v = env.vars.get(n.s);
        if (v != null) return v;
        if (env.globals != null && (v = env.globals.get(n.s)) != null) return v;
        if (BUILTINS.contains(n.s)) return new Builtin(n.s);
        curLine = n.line;
        throw err("o nome '" + n.s + "' não está definido");
    }

    private Object eval(Node n, Env env) {
        switch (n.kind) {
            case E_CONST: return n.v;
            case E_NAME: return lookup(n, env);
            case E_BIN: {
                Object a = eval(n.a, env), b = eval(n.b, env);
                curLine = n.line;
                return binop(n.s, a, b);
            }
            case E_NEG: {
                Object a = eval(n.a, env);
                curLine = n.line;
                if (isInt(a)) return big(a).negate();
                if (a instanceof Double) return -((Double) a);
                throw err("não dá para negar " + typeName(a));
            }
            case E_POS: {
                Object a = eval(n.a, env);
                if (isInt(a)) return big(a);
                if (a instanceof Double) return a;
                curLine = n.line;
                throw err("'+' não se aplica a " + typeName(a));
            }
            case E_NOT: return !truthy(eval(n.a, env));
            case E_AND: { Object a = eval(n.a, env); return truthy(a) ? eval(n.b, env) : a; }
            case E_OR: { Object a = eval(n.a, env); return truthy(a) ? a : eval(n.b, env); }
            case E_CMP: {
                Object left = eval(n.list[0], env);
                for (int i = 0; i < n.names.length; i++) {
                    Object right = eval(n.list[i + 1], env);
                    curLine = n.line;
                    if (!compare(n.names[i], left, right)) return Boolean.FALSE;
                    left = right;
                }
                return Boolean.TRUE;
            }
            case E_IF: return truthy(eval(n.a, env)) ? eval(n.b, env) : eval(n.c, env);
            case E_CALL: {
                Object f = eval(n.a, env);
                List<Object> args = new ArrayList<>(n.list.length);
                Map<String, Object> kw = null;
                for (int i = 0; i < n.list.length; i++) {
                    Object v = eval(n.list[i], env);
                    if (n.names[i] == null) args.add(v);
                    else {
                        if (kw == null) kw = new HashMap<>();
                        kw.put(n.names[i], v);
                    }
                }
                curLine = n.line;
                step(n.line);
                return call(f, args, kw == null ? Collections.<String, Object>emptyMap() : kw);
            }
            case E_INDEX: {
                Object container = eval(n.a, env);
                if (n.b.kind == E_SLICE) {
                    Object lo = n.b.a == null ? NONE : eval(n.b.a, env);
                    Object hi = n.b.b == null ? NONE : eval(n.b.b, env);
                    Object st = n.b.c == null ? NONE : eval(n.b.c, env);
                    curLine = n.line;
                    return slice(container, lo, hi, st);
                }
                Object key = eval(n.b, env);
                curLine = n.line;
                return index(container, key);
            }
            case E_ATTR: {
                Object obj = eval(n.a, env);
                curLine = n.line;
                Set<String> allowed = obj instanceof PyList ? LIST_METHODS : obj instanceof PyDict ? DICT_METHODS : obj instanceof String ? STR_METHODS : Collections.<String>emptySet();
                if (!allowed.contains(n.s))
                    throw err("'" + typeName(obj) + "' não tem o atributo '" + n.s + "'" + (n.s.startsWith("_") ? " (este interpretador não tem reflexão nem acesso a objetos internos)" : ""));
                return new Method(obj, n.s);
            }
            case E_LIST: {
                alloc(n.list.length);
                ArrayList<Object> items = new ArrayList<>(n.list.length);
                for (Node x : n.list) items.add(eval(x, env));
                return new PyList(items);
            }
            case E_TUPLE: {
                List<Object> items = new ArrayList<>(n.list.length);
                for (Node x : n.list) items.add(eval(x, env));
                return new PyTuple(Collections.unmodifiableList(items));
            }
            case E_DICT: {
                PyDict d = new PyDict();
                for (int i = 0; i < n.list.length; i++) {
                    Object k = eval(n.list[i], env);
                    Object v = eval(n.list2[i], env);
                    curLine = n.line;
                    setItem(d, k, v);
                }
                return d;
            }
            case E_COMP: {
                ArrayList<Object> items = new ArrayList<>();
                Iterator<Object> it = iterate(eval(n.c, env));
                while (it.hasNext()) {
                    step(n.line);
                    assign(n.b, it.next(), env);
                    if (n.list != null && !truthy(eval(n.list[0], env))) continue;
                    alloc(1);
                    if (items.size() >= lim.maxItems) throw limit("Limite de tamanho de lista (" + lim.maxItems + " itens) atingido");
                    items.add(eval(n.a, env));
                }
                return new PyList(items);
            }
            default: throw err("expressão desconhecida");
        }
    }

    // ---------------------------------------------------------------- calls

    private Object call(Object f, List<Object> args, Map<String, Object> kw) {
        if (f instanceof Func) {
            Func fn = (Func) f;
            if (!kw.isEmpty()) throw err("argumentos nomeados não são suportados em funções definidas no código");
            int required = fn.params.length - fn.defaults.length;
            if (args.size() > fn.params.length || args.size() < required)
                throw err(fn.name + "() recebe " + (required == fn.params.length ? "" + required : required + " a " + fn.params.length) + " argumento(s) e recebeu " + args.size());
            if (depth >= lim.maxDepth) throw limit("Limite de profundidade (" + lim.maxDepth + " chamadas) atingido");
            Map<String, Object> locals = new HashMap<>();
            for (int i = 0; i < fn.params.length; i++)
                locals.put(fn.params[i], i < args.size() ? args.get(i) : fn.defaults[i - required]);
            int line = curLine;
            depth++;
            try {
                execBlock(fn.body, new Env(locals, globals));
                return NONE;
            } catch (Return r) {
                return r.value;
            } finally {
                depth--;
                curLine = line;
            }
        }
        if (f instanceof Builtin) return builtin(((Builtin) f).name, args, kw);
        if (f instanceof Method) return method((Method) f, args, kw);
        throw err("'" + typeName(f) + "' não pode ser chamado como função");
    }

    private void arity(String name, List<Object> args, int min, int max) {
        if (args.size() < min || args.size() > max)
            throw err(name + "() recebe " + (min == max ? "" + min : min + " a " + max) + " argumento(s) e recebeu " + args.size());
    }

    private void onlyKeywords(String name, Map<String, Object> kw, String... allowed) {
        for (String k : kw.keySet()) if (!Arrays.asList(allowed).contains(k)) throw err(name + "() não aceita o argumento '" + k + "'");
    }

    private Object builtin(String name, List<Object> args, Map<String, Object> kw) {
        onlyKeywords(name, kw, "print".equals(name) ? new String[] {"sep", "end"} : "sorted".equals(name) ? new String[] {"reverse"} : new String[0]);
        switch (name) {
            case "print": {
                String sep = kw.containsKey("sep") ? str(kw.get("sep")) : " ", end = kw.containsKey("end") ? str(kw.get("end")) : "\n";
                StringBuilder line = new StringBuilder();
                for (int i = 0; i < args.size(); i++) {
                    if (i > 0) line.append(sep);
                    line.append(str(args.get(i)));
                    checkTextSize(line.length());
                }
                line.append(end);
                int room = MAX_OUTPUT - out.length();
                if (line.length() > room) {
                    out.append(line, 0, Math.max(0, room));
                    throw limit("Limite de saída (" + MAX_OUTPUT + " caracteres) atingido");
                }
                out.append(line);
                return NONE;
            }
            case "len": {
                arity(name, args, 1, 1);
                Object o = args.get(0);
                if (o instanceof String) return BigInteger.valueOf(((String) o).length());
                if (o instanceof PyList) return BigInteger.valueOf(((PyList) o).items.size());
                if (o instanceof PyTuple) return BigInteger.valueOf(((PyTuple) o).items.size());
                if (o instanceof PyDict) return BigInteger.valueOf(((PyDict) o).map.size());
                if (o instanceof Range) return BigInteger.valueOf(((Range) o).size());
                throw err("len() não se aplica a " + typeName(o));
            }
            case "range": {
                arity(name, args, 1, 3);
                long a = args.size() == 1 ? 0 : asLong(args.get(0)), b = asLong(args.get(args.size() == 1 ? 0 : 1)), s = args.size() == 3 ? asLong(args.get(2)) : 1;
                if (s == 0) throw err("o passo de range() não pode ser zero");
                return new Range(a, b, s);
            }
            case "sum": {
                arity(name, args, 1, 2);
                Object total = args.size() == 2 ? args.get(1) : BigInteger.ZERO;
                if (total instanceof String) throw err("sum() não soma textos; use ''.join(lista)");
                Iterator<Object> it = iterate(args.get(0));
                while (it.hasNext()) { step(curLine); total = binop("+", total, it.next()); }
                return total;
            }
            case "min":
            case "max": {
                if (args.isEmpty()) throw err(name + "() precisa de pelo menos um argumento");
                List<Object> items = args.size() == 1 ? materialize(args.get(0)) : args;
                if (items.isEmpty()) throw err(name + "() de uma sequência vazia");
                Object best = items.get(0);
                for (Object x : items) if ("min".equals(name) ? order(x, best) < 0 : order(x, best) > 0) best = x;
                return best;
            }
            case "abs": {
                arity(name, args, 1, 1);
                Object o = args.get(0);
                if (isInt(o)) return big(o).abs();
                if (o instanceof Double) return Math.abs((Double) o);
                throw err("abs() não se aplica a " + typeName(o));
            }
            case "round": {
                arity(name, args, 1, 2);
                Object o = args.get(0);
                if (!isNum(o)) throw err("round() precisa de um número");
                if (args.size() == 1) {
                    if (isInt(o)) return big(o);
                    return finite(new BigDecimal((Double) o).setScale(0, RoundingMode.HALF_EVEN)).toBigInteger();
                }
                long digits = asLong(args.get(1));
                if (isInt(o)) return big(o);
                if (Math.abs(digits) > 300) throw err("número de casas fora do limite");
                return new BigDecimal((Double) o).setScale((int) digits, RoundingMode.HALF_EVEN).doubleValue();
            }
            case "sorted": {
                arity(name, args, 1, 1);
                List<Object> items = materialize(args.get(0));
                alloc(items.size());
                ArrayList<Object> copy = new ArrayList<>(items);
                sort(copy, kw.containsKey("reverse") && truthy(kw.get("reverse")));
                return new PyList(copy);
            }
            case "str": arity(name, args, 0, 1); return args.isEmpty() ? "" : text(str(args.get(0)));
            case "int": {
                arity(name, args, 0, 1);
                if (args.isEmpty()) return BigInteger.ZERO;
                Object o = args.get(0);
                if (isInt(o)) return big(o);
                if (o instanceof Double) return finite(new BigDecimal((Double) o)).toBigInteger();
                if (o instanceof String) {
                    String s = ((String) o).trim().replace("_", "");
                    if (s.length() > 3100) throw limit("Limite de número grande demais");
                    if (!s.matches("[+-]?\\d+")) throw err("não é um número inteiro: " + repr(o));
                    return checkInt(new BigInteger(s.startsWith("+") ? s.substring(1) : s));
                }
                throw err("int() não se aplica a " + typeName(o));
            }
            case "float": {
                arity(name, args, 0, 1);
                if (args.isEmpty()) return 0.0;
                Object o = args.get(0);
                if (isNum(o)) return toDouble(o);
                if (o instanceof String) {
                    String s = ((String) o).trim();
                    if (!s.matches("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")) throw err("não é um número: " + repr(o));
                    return checkFloat(Double.parseDouble(s));
                }
                throw err("float() não se aplica a " + typeName(o));
            }
            case "bool": arity(name, args, 0, 1); return !args.isEmpty() && truthy(args.get(0));
            case "list": {
                arity(name, args, 0, 1);
                if (args.isEmpty()) return new PyList(new ArrayList<>());
                List<Object> items = materialize(args.get(0));
                alloc(items.size());
                return new PyList(new ArrayList<>(items));
            }
            case "dict": arity(name, args, 0, 0); return new PyDict();
            case "enumerate": {
                arity(name, args, 1, 2);
                List<Object> items = materialize(args.get(0));
                BigInteger start = args.size() == 2 ? big(intArg(args.get(1))) : BigInteger.ZERO;
                alloc(items.size());
                ArrayList<Object> pairs = new ArrayList<>(items.size());
                for (int i = 0; i < items.size(); i++) pairs.add(new PyTuple(Arrays.asList(start.add(BigInteger.valueOf(i)), items.get(i))));
                return new PyList(pairs);
            }
            case "zip": {
                List<List<Object>> lists = new ArrayList<>();
                int size = Integer.MAX_VALUE;
                for (Object a : args) { List<Object> l = materialize(a); lists.add(l); size = Math.min(size, l.size()); }
                if (lists.isEmpty()) size = 0;
                alloc(size);
                ArrayList<Object> rows = new ArrayList<>(size);
                for (int i = 0; i < size; i++) {
                    List<Object> row = new ArrayList<>(lists.size());
                    for (List<Object> l : lists) row.add(l.get(i));
                    rows.add(new PyTuple(Collections.unmodifiableList(row)));
                }
                return new PyList(rows);
            }
            case "reversed": {
                arity(name, args, 1, 1);
                List<Object> items = materialize(args.get(0));
                alloc(items.size());
                ArrayList<Object> copy = new ArrayList<>(items);
                Collections.reverse(copy);
                return new PyList(copy);
            }
            default: throw err("função desconhecida " + name);
        }
    }

    private Object method(Method m, List<Object> args, Map<String, Object> kw) {
        onlyKeywords(m.name, kw, m.self instanceof PyList && "sort".equals(m.name) ? new String[] {"reverse"} : new String[0]);
        if (m.self instanceof PyList) {
            ArrayList<Object> items = ((PyList) m.self).items;
            switch (m.name) {
                case "append": arity("append", args, 1, 1); grow(items, 1); items.add(args.get(0)); return NONE;
                case "extend": {
                    arity("extend", args, 1, 1);
                    List<Object> more = materialize(args.get(0));
                    grow(items, more.size());
                    items.addAll(new ArrayList<>(more));
                    return NONE;
                }
                case "insert": {
                    arity("insert", args, 2, 2);
                    long i = asLong(args.get(0));
                    int size = items.size();
                    if (i < 0) i = Math.max(0, i + size);
                    grow(items, 1);
                    items.add((int) Math.min(i, size), args.get(1));
                    return NONE;
                }
                case "pop": {
                    arity("pop", args, 0, 1);
                    if (items.isEmpty()) throw err("pop() de uma lista vazia");
                    int i = args.isEmpty() ? items.size() - 1 : position(asLong(args.get(0)), items.size());
                    return items.remove(i);
                }
                case "remove": {
                    arity("remove", args, 1, 1);
                    for (int i = 0; i < items.size(); i++) if (eq(items.get(i), args.get(0))) { items.remove(i); return NONE; }
                    throw err("remove(): o valor não está na lista");
                }
                case "index": {
                    arity("index", args, 1, 1);
                    for (int i = 0; i < items.size(); i++) if (eq(items.get(i), args.get(0))) return BigInteger.valueOf(i);
                    throw err("index(): o valor não está na lista");
                }
                case "count": {
                    arity("count", args, 1, 1);
                    long c = 0;
                    for (Object x : items) if (eq(x, args.get(0))) c++;
                    return BigInteger.valueOf(c);
                }
                case "reverse": arity("reverse", args, 0, 0); Collections.reverse(items); return NONE;
                case "sort": arity("sort", args, 0, 0); sort(items, kw.containsKey("reverse") && truthy(kw.get("reverse"))); return NONE;
                default: break;
            }
        } else if (m.self instanceof PyDict) {
            LinkedHashMap<Object, Object> map = ((PyDict) m.self).map;
            switch (m.name) {
                case "keys": arity("keys", args, 0, 0); alloc(map.size()); return new PyList(new ArrayList<>(map.keySet()));
                case "values": arity("values", args, 0, 0); alloc(map.size()); return new PyList(new ArrayList<>(map.values()));
                case "items": {
                    arity("items", args, 0, 0);
                    alloc(map.size());
                    ArrayList<Object> pairs = new ArrayList<>(map.size());
                    for (Map.Entry<Object, Object> e : map.entrySet()) pairs.add(new PyTuple(Arrays.asList(e.getKey(), e.getValue())));
                    return new PyList(pairs);
                }
                case "get": {
                    arity("get", args, 1, 2);
                    Object v = map.get(key(args.get(0)));
                    return v != null ? v : args.size() == 2 ? args.get(1) : NONE;
                }
                case "pop": {
                    arity("pop", args, 1, 2);
                    Object k = key(args.get(0));
                    if (map.containsKey(k)) return map.remove(k);
                    if (args.size() == 2) return args.get(1);
                    throw err("a chave " + repr(args.get(0)) + " não existe");
                }
                default: break;
            }
        } else if (m.self instanceof String) {
            String s = (String) m.self;
            switch (m.name) {
                case "upper": arity("upper", args, 0, 0); return s.toUpperCase(Locale.ROOT);
                case "lower": arity("lower", args, 0, 0); return s.toLowerCase(Locale.ROOT);
                case "strip": arity("strip", args, 0, 0); return s.trim();
                case "lstrip": arity("lstrip", args, 0, 0); return s.replaceAll("^\\s+", "");
                case "rstrip": arity("rstrip", args, 0, 0); return s.replaceAll("\\s+$", "");
                case "title": {
                    arity("title", args, 0, 0);
                    StringBuilder sb = new StringBuilder(s.length());
                    boolean up = true;
                    for (char c : s.toCharArray()) { sb.append(up ? Character.toUpperCase(c) : Character.toLowerCase(c)); up = !Character.isLetter(c); }
                    return sb.toString();
                }
                case "isdigit": arity("isdigit", args, 0, 0); return !s.isEmpty() && s.chars().allMatch(Character::isDigit);
                case "split": {
                    arity("split", args, 0, 1);
                    String[] parts;
                    if (args.isEmpty()) parts = s.trim().isEmpty() ? new String[0] : s.trim().split("\\s+");
                    else {
                        String sep = strArg(args.get(0));
                        if (sep.isEmpty()) throw err("separador vazio");
                        parts = s.split(java.util.regex.Pattern.quote(sep), -1);
                    }
                    alloc(parts.length);
                    return new PyList(new ArrayList<Object>(Arrays.asList(parts)));
                }
                case "join": {
                    arity("join", args, 1, 1);
                    StringBuilder sb = new StringBuilder();
                    List<Object> items = materialize(args.get(0));
                    for (int i = 0; i < items.size(); i++) {
                        if (!(items.get(i) instanceof String)) throw err("join() só junta textos e encontrou " + typeName(items.get(i)));
                        if (i > 0) sb.append(s);
                        sb.append((String) items.get(i));
                        checkTextSize(sb.length());
                    }
                    return text(sb.toString());
                }
                case "replace": {
                    arity("replace", args, 2, 2);
                    String a = strArg(args.get(0)), b = strArg(args.get(1));
                    if (a.isEmpty()) throw err("replace() com texto vazio não é suportado");
                    long count = (s.length() - s.replace(a, "").length()) / a.length();
                    checkTextSize(s.length() + count * (b.length() - a.length()));
                    return text(s.replace(a, b));
                }
                case "startswith": arity("startswith", args, 1, 1); return s.startsWith(strArg(args.get(0)));
                case "endswith": arity("endswith", args, 1, 1); return s.endsWith(strArg(args.get(0)));
                case "find": arity("find", args, 1, 1); return BigInteger.valueOf(s.indexOf(strArg(args.get(0))));
                case "count": {
                    arity("count", args, 1, 1);
                    String a = strArg(args.get(0));
                    if (a.isEmpty()) return BigInteger.valueOf(s.length() + 1L);
                    return BigInteger.valueOf((s.length() - s.replace(a, "").length()) / a.length());
                }
                default: break;
            }
        }
        throw err("'" + typeName(m.self) + "' não tem o método '" + m.name + "'");
    }

    private void grow(List<Object> items, int more) {
        if ((long) items.size() + more > lim.maxItems) throw limit("Limite de tamanho de lista (" + lim.maxItems + " itens) atingido");
        alloc(more);
    }

    private void sort(List<Object> items, boolean reverse) {
        try {
            Collections.sort(items, (x, y) -> reverse ? order(y, x) : order(x, y));
        } catch (IllegalArgumentException e) {
            throw err("não dá para ordenar esses valores");
        }
    }

    // ---------------------------------------------------------------- operators

    private static boolean isInt(Object o) { return o instanceof BigInteger || o instanceof Boolean; }

    private static boolean isNum(Object o) { return isInt(o) || o instanceof Double; }

    private static BigInteger big(Object o) {
        if (o instanceof Boolean) return (Boolean) o ? BigInteger.ONE : BigInteger.ZERO;
        return (BigInteger) o;
    }

    private static double toDouble(Object o) { return o instanceof Double ? (Double) o : big(o).doubleValue(); }

    private Object intArg(Object o) {
        if (!isInt(o)) throw err("esperava um número inteiro e recebi " + typeName(o));
        return o;
    }

    private long asLong(Object o) {
        BigInteger b = big(intArg(o));
        if (b.bitLength() > 62) throw limit("Limite de número grande demais");
        return b.longValue();
    }

    private String strArg(Object o) {
        if (!(o instanceof String)) throw err("esperava um texto e recebi " + typeName(o));
        return (String) o;
    }

    private BigInteger checkInt(BigInteger r) {
        if (r.bitLength() > MAX_INT_BITS) throw limit("Limite de número grande demais (" + MAX_INT_BITS + " bits)");
        return r;
    }

    private Double checkFloat(double r) {
        if (Double.isNaN(r)) throw err("o resultado não é um número real");
        if (Double.isInfinite(r)) throw limit("Limite de número grande demais (estouro do ponto flutuante)");
        return r;
    }

    private BigDecimal finite(BigDecimal d) { return d; }

    private Object binop(String op, Object a, Object b) {
        if (isNum(a) && isNum(b)) return arith(op, a, b);
        switch (op) {
            case "+":
                if (a instanceof String && b instanceof String) {
                    checkTextSize((long) ((String) a).length() + ((String) b).length());
                    return text((String) a + b);
                }
                if (a instanceof PyList && b instanceof PyList) {
                    ArrayList<Object> x = ((PyList) a).items, y = ((PyList) b).items;
                    alloc((long) x.size() + y.size());
                    ArrayList<Object> r = new ArrayList<>(x);
                    r.addAll(y);
                    return new PyList(r);
                }
                if (a instanceof PyTuple && b instanceof PyTuple) {
                    List<Object> x = ((PyTuple) a).items, y = ((PyTuple) b).items;
                    alloc((long) x.size() + y.size());
                    List<Object> r = new ArrayList<>(x);
                    r.addAll(y);
                    return new PyTuple(Collections.unmodifiableList(r));
                }
                break;
            case "*": {
                Object seq = isInt(a) ? b : a, times = isInt(a) ? a : b;
                if (isInt(times) && (seq instanceof String || seq instanceof PyList || seq instanceof PyTuple)) {
                    BigInteger nb = big(times);
                    long n = nb.signum() <= 0 ? 0 : nb.bitLength() > 40 ? Long.MAX_VALUE / 4 : nb.longValue();
                    if (seq instanceof String) {
                        String s = (String) seq;
                        if (s.isEmpty() || n == 0) return "";
                        checkTextSize(s.length() * n);
                        StringBuilder sb = new StringBuilder();
                        for (long i = 0; i < n; i++) sb.append(s);
                        return text(sb.toString());
                    }
                    List<Object> items = seq instanceof PyList ? ((PyList) seq).items : ((PyTuple) seq).items;
                    if (items.isEmpty() || n == 0) return seq instanceof PyList ? new PyList(new ArrayList<>()) : new PyTuple(Collections.emptyList());
                    if (items.size() * n > lim.maxItems) throw limit("Limite de tamanho de lista (" + lim.maxItems + " itens) atingido");
                    alloc(items.size() * n);
                    ArrayList<Object> r = new ArrayList<>((int) (items.size() * n));
                    for (long i = 0; i < n; i++) r.addAll(items);
                    return seq instanceof PyList ? new PyList(r) : new PyTuple(Collections.unmodifiableList(r));
                }
                break;
            }
            case "%":
                if (a instanceof String) throw err("formatação com % não é suportada; use + e str()");
                break;
            default: break;
        }
        throw err("a operação '" + op + "' não se aplica a " + typeName(a) + " e " + typeName(b));
    }

    private Object arith(String op, Object a, Object b) {
        boolean ints = isInt(a) && isInt(b);
        if (ints) {
            BigInteger x = big(a), y = big(b);
            switch (op) {
                case "+": return checkInt(x.add(y));
                case "-": return checkInt(x.subtract(y));
                case "*": return checkInt(x.multiply(y));
                case "/":
                    if (y.signum() == 0) throw err("divisão por zero");
                    return checkFloat(new BigDecimal(x).divide(new BigDecimal(y), MathContext.DECIMAL64).doubleValue());
                case "//": {
                    if (y.signum() == 0) throw err("divisão por zero");
                    BigInteger[] qr = x.divideAndRemainder(y);
                    return qr[1].signum() != 0 && qr[1].signum() != y.signum() ? qr[0].subtract(BigInteger.ONE) : qr[0];
                }
                case "%": {
                    if (y.signum() == 0) throw err("divisão por zero");
                    BigInteger r = x.remainder(y);
                    return r.signum() != 0 && r.signum() != y.signum() ? r.add(y) : r;
                }
                case "**": {
                    if (y.signum() < 0) {
                        if (x.signum() == 0) throw err("divisão por zero");
                        return checkFloat(Math.pow(x.doubleValue(), y.doubleValue()));
                    }
                    if (x.abs().compareTo(BigInteger.ONE) <= 0) return y.testBit(0) || x.signum() >= 0 ? (y.signum() == 0 ? BigInteger.ONE : x) : x.negate();
                    if (y.bitLength() > 31 || (long) x.bitLength() * y.longValue() > MAX_INT_BITS + 64L)
                        throw limit("Limite de número grande demais (" + MAX_INT_BITS + " bits)");
                    return checkInt(x.pow(y.intValue()));
                }
                default: break;
            }
        } else {
            double x = toDouble(a), y = toDouble(b);
            switch (op) {
                case "+": return checkFloat(x + y);
                case "-": return checkFloat(x - y);
                case "*": return checkFloat(x * y);
                case "/":
                    if (y == 0) throw err("divisão por zero");
                    return checkFloat(x / y);
                case "//":
                    if (y == 0) throw err("divisão por zero");
                    return checkFloat(Math.floor(x / y));
                case "%": {
                    if (y == 0) throw err("divisão por zero");
                    double r = x % y;
                    return checkFloat(r != 0 && (r < 0) != (y < 0) ? r + y : r);
                }
                case "**":
                    if (x == 0 && y < 0) throw err("divisão por zero");
                    return checkFloat(Math.pow(x, y));
                default: break;
            }
        }
        throw err("operação desconhecida '" + op + "'");
    }

    private boolean compare(String op, Object a, Object b) {
        switch (op) {
            case "==": return eq(a, b);
            case "!=": return !eq(a, b);
            case "<": return order(a, b) < 0;
            case ">": return order(a, b) > 0;
            case "<=": return order(a, b) <= 0;
            case ">=": return order(a, b) >= 0;
            case "in": return contains(b, a);
            case "not in": return !contains(b, a);
            case "is": return a == b || a == NONE && b == NONE || a instanceof Boolean && a.equals(b);
            case "is not": return !(a == b || a instanceof Boolean && a.equals(b));
            default: throw err("comparação desconhecida '" + op + "'");
        }
    }

    private boolean eq(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            if (isInt(a) && isInt(b)) return big(a).equals(big(b));
            return toDouble(a) == toDouble(b);
        }
        if (a instanceof String) return a.equals(b);
        if (a instanceof PyList && b instanceof PyList) return eqList(((PyList) a).items, ((PyList) b).items);
        if (a instanceof PyTuple && b instanceof PyTuple) return eqList(((PyTuple) a).items, ((PyTuple) b).items);
        if (a instanceof PyDict && b instanceof PyDict) {
            Map<Object, Object> x = ((PyDict) a).map, y = ((PyDict) b).map;
            if (x.size() != y.size()) return false;
            for (Map.Entry<Object, Object> e : x.entrySet()) {
                if (!y.containsKey(e.getKey()) || !eq(e.getValue(), y.get(e.getKey()))) return false;
            }
            return true;
        }
        return a == b;
    }

    private boolean eqList(List<Object> x, List<Object> y) {
        if (x.size() != y.size()) return false;
        for (int i = 0; i < x.size(); i++) if (!eq(x.get(i), y.get(i))) return false;
        return true;
    }

    private int order(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            if (isInt(a) && isInt(b)) return big(a).compareTo(big(b));
            return Double.compare(toDouble(a), toDouble(b));
        }
        if (a instanceof String && b instanceof String) return ((String) a).compareTo((String) b);
        List<Object> x = a instanceof PyList ? ((PyList) a).items : a instanceof PyTuple ? ((PyTuple) a).items : null;
        List<Object> y = b instanceof PyList ? ((PyList) b).items : b instanceof PyTuple ? ((PyTuple) b).items : null;
        if (x != null && y != null && a.getClass() == b.getClass()) {
            for (int i = 0; i < Math.min(x.size(), y.size()); i++) {
                int c = order(x.get(i), y.get(i));
                if (c != 0) return c;
            }
            return Integer.compare(x.size(), y.size());
        }
        throw err("não dá para comparar " + typeName(a) + " com " + typeName(b));
    }

    private boolean contains(Object container, Object x) {
        if (container instanceof String) return ((String) container).contains(strArg(x));
        if (container instanceof PyDict) return ((PyDict) container).map.containsKey(key(x));
        if (container instanceof Range) {
            if (!isInt(x)) return false;
            Range r = (Range) container;
            BigInteger v = big(x), off = v.subtract(BigInteger.valueOf(r.start));
            BigInteger st = BigInteger.valueOf(r.step);
            if (off.mod(st.abs()).signum() != 0) return false;
            BigInteger i = off.divide(st);
            return i.signum() >= 0 && i.compareTo(BigInteger.valueOf(r.size())) < 0;
        }
        if (container instanceof PyList || container instanceof PyTuple) {
            for (Object y : container instanceof PyList ? ((PyList) container).items : ((PyTuple) container).items) if (eq(y, x)) return true;
            return false;
        }
        throw err("'in' não se aplica a " + typeName(container));
    }

    private static boolean truthy(Object o) {
        if (o == NONE) return false;
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof BigInteger) return ((BigInteger) o).signum() != 0;
        if (o instanceof Double) return (Double) o != 0;
        if (o instanceof String) return !((String) o).isEmpty();
        if (o instanceof PyList) return !((PyList) o).items.isEmpty();
        if (o instanceof PyTuple) return !((PyTuple) o).items.isEmpty();
        if (o instanceof PyDict) return !((PyDict) o).map.isEmpty();
        if (o instanceof Range) return ((Range) o).size() > 0;
        return true;
    }

    // ---------------------------------------------------------------- containers

    private Object key(Object k) {
        if (k instanceof PyList || k instanceof PyDict) throw err(typeName(k) + " não pode ser chave de dicionário");
        if (k instanceof PyTuple) for (Object x : ((PyTuple) k).items) key(x);
        if (k instanceof Double && (Double) k == Math.rint((Double) k) && !Double.isInfinite((Double) k)) return new BigDecimal((Double) k).toBigInteger();
        if (k instanceof Boolean) return big(k);
        return k;
    }

    private int position(long i, int size) {
        long j = i < 0 ? i + size : i;
        if (j < 0 || j >= size) throw err("índice " + i + " fora do limite (tamanho " + size + ")");
        return (int) j;
    }

    private Object index(Object c, Object k) {
        if (c instanceof PyDict) {
            Object v = ((PyDict) c).map.get(key(k));
            if (v == null) throw err("a chave " + repr(k) + " não existe no dicionário");
            return v;
        }
        if (c instanceof PyList) { List<Object> l = ((PyList) c).items; return l.get(position(asLong(k), l.size())); }
        if (c instanceof PyTuple) { List<Object> l = ((PyTuple) c).items; return l.get(position(asLong(k), l.size())); }
        if (c instanceof String) { String s = (String) c; return String.valueOf(s.charAt(position(asLong(k), s.length()))); }
        if (c instanceof Range) { Range r = (Range) c; return BigInteger.valueOf(r.at(position(asLong(k), (int) Math.min(Integer.MAX_VALUE, r.size())))); }
        throw err("'" + typeName(c) + "' não aceita índice");
    }

    private void setItem(Object c, Object k, Object v) {
        if (c instanceof PyDict) {
            Map<Object, Object> map = ((PyDict) c).map;
            Object kk = key(k);
            if (!map.containsKey(kk)) {
                if (map.size() >= lim.maxItems) throw limit("Limite de tamanho de dicionário (" + lim.maxItems + " itens) atingido");
                alloc(1);
            }
            map.put(kk, v);
            return;
        }
        if (c instanceof PyList) {
            List<Object> l = ((PyList) c).items;
            l.set(position(asLong(k), l.size()), v);
            return;
        }
        throw err("'" + typeName(c) + "' não aceita atribuição por índice");
    }

    private Object slice(Object c, Object lo, Object hi, Object st) {
        int size;
        if (c instanceof String) size = ((String) c).length();
        else if (c instanceof PyList) size = ((PyList) c).items.size();
        else if (c instanceof PyTuple) size = ((PyTuple) c).items.size();
        else throw err("'" + typeName(c) + "' não aceita fatias");
        long step = st == NONE ? 1 : asLong(st);
        if (step == 0) throw err("o passo da fatia não pode ser zero");
        long start, stop;
        if (step > 0) {
            start = lo == NONE ? 0 : clamp(asLong(lo), size, 0, size);
            stop = hi == NONE ? size : clamp(asLong(hi), size, 0, size);
        } else {
            start = lo == NONE ? size - 1 : clamp(asLong(lo), size, -1, size - 1);
            stop = hi == NONE ? -1 : clamp(asLong(hi), size, -1, size - 1);
        }
        List<Integer> idx = new ArrayList<>();
        for (long i = start; step > 0 ? i < stop : i > stop; i += step) idx.add((int) i);
        if (c instanceof String) {
            StringBuilder sb = new StringBuilder(idx.size());
            for (int i : idx) sb.append(((String) c).charAt(i));
            return text(sb.toString());
        }
        List<Object> src = c instanceof PyList ? ((PyList) c).items : ((PyTuple) c).items;
        alloc(idx.size());
        ArrayList<Object> r = new ArrayList<>(idx.size());
        for (int i : idx) r.add(src.get(i));
        return c instanceof PyList ? new PyList(r) : new PyTuple(Collections.unmodifiableList(r));
    }

    private static long clamp(long i, int size, long min, long max) {
        long j = i < 0 ? i + size : i;
        return Math.max(min, Math.min(max, j));
    }

    /** A live iterator: a list that grows while it is walked keeps going, as in Python, until a limit stops it. */
    private Iterator<Object> iterate(Object o) {
        if (o instanceof PyList) {
            final List<Object> l = ((PyList) o).items;
            return new Iterator<Object>() {
                int i;
                @Override public boolean hasNext() { return i < l.size(); }
                @Override public Object next() { return l.get(i++); }
            };
        }
        if (o instanceof Range) {
            final Range r = (Range) o;
            final long size = r.size();
            return new Iterator<Object>() {
                long i;
                @Override public boolean hasNext() { return i < size; }
                @Override public Object next() { return BigInteger.valueOf(r.at(i++)); }
            };
        }
        if (o instanceof PyTuple) return new ArrayList<>(((PyTuple) o).items).iterator();
        if (o instanceof PyDict) { alloc(((PyDict) o).map.size()); return new ArrayList<>(((PyDict) o).map.keySet()).iterator(); }
        if (o instanceof String) {
            final String s = (String) o;
            return new Iterator<Object>() {
                int i;
                @Override public boolean hasNext() { return i < s.length(); }
                @Override public Object next() { return String.valueOf(s.charAt(i++)); }
            };
        }
        throw err("'" + typeName(o) + "' não é percorrível");
    }

    private List<Object> materialize(Object o) {
        if (o instanceof PyList) return ((PyList) o).items;
        if (o instanceof PyTuple) return ((PyTuple) o).items;
        if (o instanceof Range && ((Range) o).size() > lim.maxItems) throw limit("Limite de tamanho de lista (" + lim.maxItems + " itens) atingido");
        List<Object> out = new ArrayList<>();
        Iterator<Object> it = iterate(o);
        while (it.hasNext()) {
            step(curLine);
            if (out.size() >= lim.maxItems) throw limit("Limite de tamanho de lista (" + lim.maxItems + " itens) atingido");
            out.add(it.next());
        }
        return out;
    }

    // ---------------------------------------------------------------- text

    static String typeName(Object o) {
        if (o == NONE) return "NoneType";
        if (o instanceof Boolean) return "bool";
        if (o instanceof BigInteger) return "int";
        if (o instanceof Double) return "float";
        if (o instanceof String) return "str";
        if (o instanceof PyList) return "list";
        if (o instanceof PyTuple) return "tuple";
        if (o instanceof PyDict) return "dict";
        if (o instanceof Range) return "range";
        if (o instanceof Func || o instanceof Builtin) return "function";
        if (o instanceof Method) return "method";
        return "valor";
    }

    private String str(Object o) { return o instanceof String ? (String) o : repr(o); }

    private String repr(Object o) {
        StringBuilder sb = new StringBuilder();
        repr(o, sb, Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>()));
        return text(sb.toString());
    }

    private void repr(Object o, StringBuilder sb, Set<Object> seen) {
        checkTextSize(sb.length());
        if (o == NONE) sb.append("None");
        else if (o instanceof Boolean) sb.append((Boolean) o ? "True" : "False");
        else if (o instanceof BigInteger) sb.append(o);
        else if (o instanceof Double) sb.append(formatFloat((Double) o));
        else if (o instanceof String) quote((String) o, sb);
        else if (o instanceof PyList || o instanceof PyTuple || o instanceof PyDict) {
            if (!seen.add(o)) { sb.append(o instanceof PyDict ? "{...}" : o instanceof PyList ? "[...]" : "(...)"); return; }
            if (o instanceof PyDict) {
                sb.append('{');
                boolean first = true;
                for (Map.Entry<Object, Object> e : ((PyDict) o).map.entrySet()) {
                    if (!first) sb.append(", ");
                    first = false;
                    repr(e.getKey(), sb, seen);
                    sb.append(": ");
                    repr(e.getValue(), sb, seen);
                }
                sb.append('}');
            } else {
                List<Object> items = o instanceof PyList ? ((PyList) o).items : ((PyTuple) o).items;
                sb.append(o instanceof PyList ? '[' : '(');
                for (int i = 0; i < items.size(); i++) {
                    if (i > 0) sb.append(", ");
                    repr(items.get(i), sb, seen);
                }
                if (o instanceof PyTuple && items.size() == 1) sb.append(',');
                sb.append(o instanceof PyList ? ']' : ')');
            }
            seen.remove(o);
        } else if (o instanceof Range) {
            Range r = (Range) o;
            sb.append("range(").append(r.start).append(", ").append(r.stop).append(r.step != 1 ? ", " + r.step : "").append(')');
        } else if (o instanceof Func) sb.append("<função ").append(((Func) o).name).append('>');
        else if (o instanceof Builtin) sb.append("<função nativa ").append(((Builtin) o).name).append('>');
        else if (o instanceof Method) sb.append("<método ").append(((Method) o).name).append('>');
        else sb.append("<valor>");
    }

    private static void quote(String s, StringBuilder sb) {
        char q = s.indexOf('\'') >= 0 && s.indexOf('"') < 0 ? '"' : '\'';
        sb.append(q);
        for (char c : s.toCharArray()) {
            if (c == q || c == '\\') sb.append('\\').append(c);
            else if (c == '\n') sb.append("\\n");
            else if (c == '\t') sb.append("\\t");
            else if (c == '\r') sb.append("\\r");
            else sb.append(c);
        }
        sb.append(q);
    }

    static String formatFloat(double d) {
        if (Double.isNaN(d)) return "nan";
        if (Double.isInfinite(d)) return d > 0 ? "inf" : "-inf";
        double a = Math.abs(d);
        if (d == Math.rint(d) && a < 1e16) return (d < 0 || 1 / d < 0 ? "-" : "") + new BigDecimal(a).setScale(1, RoundingMode.UNNECESSARY).toPlainString();
        String s = Double.toString(d);
        if (a >= 1e-4 && a < 1e16) return s.contains("E") ? new BigDecimal(s).toPlainString() : s;
        int e = s.indexOf('E');
        if (e < 0) return s;
        String mant = s.substring(0, e);
        if (mant.endsWith(".0")) mant = mant.substring(0, mant.length() - 2);
        int exp = Integer.parseInt(s.substring(e + 1));
        return mant + "e" + (exp < 0 ? "-" : "+") + (Math.abs(exp) < 10 ? "0" : "") + Math.abs(exp);
    }
}
