package tech.elonext.ai.code;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Explains an error report (Java, Android and Kotlin stack traces, Python tracebacks, JavaScript errors, compiler and
 * native crash lines) in Portuguese: the root cause at the bottom of the chain, the first line of the owner's own code
 * and what usually causes that error. Read from the text only; an error it does not know is said to be unknown.
 */
public final class ErrorReader {
    private ErrorReader() {}

    private static final Pattern FRAME = Pattern.compile("^\\s*at ([\\w.$<>/]+?)\\.([\\w$<>]+)\\(([^)]*)\\)"), JS_FRAME = Pattern.compile("^\\s*at (?:(.+?) \\()?((?:[\\w@./:\\\\-]+)):(\\d+):(\\d+)\\)?\\s*$"),
        PY_FRAME = Pattern.compile("^\\s*File \"([^\"]+)\", line (\\d+)(?:, in (.+))?\\s*$"),
        THROWN = Pattern.compile("^\\s*(?:Exception in thread \"[^\"]*\" |Caused by: |Uncaught |FATAL EXCEPTION: .*?\\s)?((?:[a-z][\\w]*\\.)+[A-Z][\\w$.]*|[A-Z]\\w*(?:Error|Exception|Interrupt|Exit|Warning))(?:: (.*))?$"),
        LOGCAT = Pattern.compile("^(?:\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+\\s+)?(?:\\d+[ -]+\\d+\\s+)?(?:[VDIWEF]\\s*/?\\s*)?(?:[\\w.]+\\s*(?:\\(\\s*\\d+\\))?:\\s)(?=\\s*(?:at |Caused by|[a-z]\\w*\\.|FATAL|Process|java|kotlin|android))");

    /** The text carries a stack trace, a traceback or a crash report, whatever the owner wrote around it. */
    public static boolean looksLike(String text) {
        if (text.contains("Traceback (most recent call last)") || text.contains("FATAL EXCEPTION") || text.contains("Fatal signal ")) return true;
        boolean thrown = false, frame = false;
        for (String l : lines(text)) {
            thrown |= THROWN.matcher(l).find();
            frame |= FRAME.matcher(l).find() || JS_FRAME.matcher(l).find();
        }
        return thrown && frame;
    }

    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        for (String l : text.replace("\r\n", "\n").split("\n")) out.add(LOGCAT.matcher(l).replaceFirst(""));
        return out;
    }

    /** What each error usually is and where to look; matched on the simple name. */
    private static final Map<String, String[]> KNOWN = new LinkedHashMap<>();
    private static void know(String names, String what, String look) { for (String n : names.split(" ")) KNOWN.put(n, new String[] {what, look}); }
    static {
        know("NullPointerException", "o código usou um objeto que ainda era nulo", "Veja nessa linha qual variável pode não ter recebido valor (busca que não achou nada, campo não inicializado, tela já fechada) e trate o nulo antes de usar.");
        know("IndexOutOfBoundsException ArrayIndexOutOfBoundsException StringIndexOutOfBoundsException IndexError RangeError", "o código pediu uma posição que não existe na lista ou no texto", "Confira o limite do laço (de 0 até tamanho menos 1) e o caso da lista vazia.");
        know("ClassCastException", "um objeto foi tratado como se fosse de outro tipo", "Confira o tipo que chega nessa linha antes de converter.");
        know("NumberFormatException", "um texto que não é número foi convertido em número", "Limpe espaços e vírgulas e trate o texto vazio antes de converter.");
        know("ArithmeticException ZeroDivisionError", "houve uma conta inválida, quase sempre divisão por zero", "Teste o divisor antes da conta.");
        know("ConcurrentModificationException", "a lista foi mudada enquanto era percorrida", "Remova pelo iterador ou percorra uma cópia; se há mais de uma thread, proteja o acesso.");
        know("StackOverflowError RecursionError", "uma função chamou a si mesma sem parar", "Confira a condição de parada da recursão: a mesma linha se repete na pilha.");
        know("OutOfMemoryError MemoryError", "faltou memória", "Procure imagens grandes sem reduzir, listas que só crescem ou arquivos lidos inteiros de uma vez.");
        know("ClassNotFoundException NoClassDefFoundError", "uma classe não foi encontrada na hora de rodar", "Confira se a biblioteca entrou no pacote e se o encolhimento de código (R8/ProGuard) não removeu a classe.");
        know("NoSuchMethodError NoSuchFieldError NoSuchMethodException AbstractMethodError", "o método ou campo não existe na versão que está rodando", "Costuma ser biblioteca em versão diferente da usada na compilação, ou recurso de um Android mais novo que o aparelho.");
        know("IllegalStateException", "algo foi chamado num momento em que não podia", "Leia a mensagem: ela diz o estado. Confira a ordem das chamadas e se a tela ainda existe.");
        know("IllegalArgumentException ValueError", "um valor inválido foi passado para a função", "Veja a mensagem e o valor passado nessa linha.");
        know("SecurityException PermissionError", "faltou permissão", "Confira se a permissão está declarada e se foi concedida antes de usar o recurso.");
        know("NetworkOnMainThreadException", "a internet foi acessada na thread da tela", "Passe essa chamada para uma thread de fundo.");
        know("CalledFromWrongThreadException", "a tela foi alterada fora da thread principal", "Envolva a mudança em runOnUiThread ou num Handler da thread principal.");
        know("BadTokenException WindowLeaked", "uma janela ou aviso foi mostrado numa tela que já fechou", "Confira se a Activity ainda está aberta antes de mostrar o diálogo.");
        know("ActivityNotFoundException", "nenhum aplicativo atende ao pedido (intent)", "Teste com resolveActivity e avise a pessoa quando não houver aplicativo.");
        know("Resources$NotFoundException NotFoundException", "um recurso (texto, imagem, layout) não foi encontrado", "Um caso comum é setText(numero), que o Android entende como id de recurso: use String.valueOf.");
        know("InflateException", "um layout não pôde ser montado", "A causa real vem abaixo dela: veja a linha do XML citada.");
        know("ForegroundServiceStartNotAllowedException ForegroundServiceDidNotStartInTimeException MissingForegroundServiceTypeException", "o serviço em primeiro plano foi iniciado fora das regras do Android", "Confira o tipo do serviço no manifesto, a permissão e se o início acontece com o app visível.");
        know("TransactionTooLargeException", "dados demais foram passados entre telas ou processos", "Passe só um identificador e guarde o conteúdo em arquivo ou banco.");
        know("SQLiteException SQLiteConstraintException OperationalError IntegrityError", "o banco de dados recusou a operação", "Leia a mensagem: tabela ou coluna que não existe, valor repetido ou banco travado.");
        know("FileNotFoundException NoSuchFileException FileNotFoundError", "o arquivo não foi encontrado", "Confira o caminho, a pasta atual e a permissão de leitura.");
        know("UnknownHostException", "o endereço da internet não foi encontrado", "Confira a conexão e o endereço.");
        know("SocketTimeoutException TimeoutException TimeoutError", "a resposta demorou mais que o limite", "Confira a conexão, aumente o prazo se fizer sentido e trate a falha.");
        know("ConnectException ConnectionRefusedError ConnectionError", "a conexão foi recusada", "Confira se o servidor está no ar, a porta e o endereço.");
        know("SSLHandshakeException SSLException SSLError", "a conexão segura não foi aceita", "Confira a data do aparelho e o certificado do servidor; não desligue a verificação.");
        know("EOFException JSONException JsonSyntaxException JSONDecodeError", "os dados chegaram incompletos ou fora do formato esperado", "Mostre o texto recebido antes de interpretar; muitas vezes veio vazio ou uma página de erro.");
        know("InterruptedException CancellationException KeyboardInterrupt", "a tarefa foi interrompida", "Costuma ser cancelamento normal; só é problema se ninguém pediu para parar.");
        know("UnsatisfiedLinkError", "a biblioteca nativa (.so) não foi carregada", "Confira se ela existe para a arquitetura do aparelho e se o nome está certo.");
        know("NameError", "um nome foi usado sem existir", "Confira a grafia e se a variável foi criada antes dessa linha.");
        know("TypeError", "uma operação foi feita com o tipo errado", "Em JavaScript quase sempre é usar algo undefined ou null; em Python, misturar texto e número ou passar argumentos a mais ou a menos.");
        know("ReferenceError", "um nome foi usado sem existir", "Confira a grafia, o import e se a variável foi declarada antes.");
        know("KeyError NoSuchElementException", "foi pedido um item que não existe", "Teste se a chave ou o item existe antes de pegar.");
        know("AttributeError", "o objeto não tem esse atributo ou método", "Muitas vezes o objeto é None: veja de onde ele veio.");
        know("ImportError ModuleNotFoundError", "o módulo não foi encontrado", "Confira se está instalado no mesmo Python que roda o programa e se o arquivo não tem o mesmo nome do módulo.");
        know("SyntaxError IndentationError TabError", "o código tem erro de escrita e nem chegou a rodar", "Olhe a linha indicada e a de cima: parêntese, aspas, dois-pontos ou recuo.");
        know("UnicodeDecodeError UnicodeEncodeError", "o texto não está na codificação esperada", "Abra o arquivo informando encoding=\"utf-8\" (ou latin-1, se for antigo).");
        know("AssertionError AssertionFailedError", "um teste ou verificação não deu o valor esperado", "Compare o esperado com o obtido na mensagem.");
        know("UninitializedPropertyAccessException", "uma propriedade lateinit foi usada antes de receber valor", "Inicialize antes ou teste com ::propriedade.isInitialized.");
        know("DeadObjectException RemoteException", "o outro processo morreu no meio da conversa", "Trate a queda e conecte de novo.");
    }

    private static final Pattern SYSTEM = Pattern.compile("^(?:java|javax|jdk|sun|kotlin|kotlinx|android|androidx|dalvik|libcore|com\\.android|com\\.google\\.android|org\\.junit|okhttp3|retrofit2|com\\.squareup)\\.|^node:|node_modules|internal/|site-packages|/usr/lib/python|<frozen");

    /** The explanation, or null when the text has no error this class can read. */
    public static String explain(String text) {
        List<String> ls = lines(text);
        Matcher nat = Pattern.compile("Fatal signal (\\d+) \\((\\w+)\\)").matcher(text);
        if (nat.find()) return signal(nat.group(2), text);
        String type = null, message = null, outer = null;
        int at = -1;
        for (int i = 0; i < ls.size(); i++) {
            Matcher m = THROWN.matcher(ls.get(i));
            if (!m.find()) continue;
            boolean cause = ls.get(i).trim().startsWith("Caused by: ");
            boolean python = text.contains("Traceback (most recent call last)");
            if (type != null && !cause && !python) continue;   // in Java the deepest "Caused by", in Python the last line
            if (outer == null) outer = simple(m.group(1));
            type = m.group(1); message = m.group(2); at = i;
        }
        if (type == null) return null;
        String name = simple(type);
        String own = null;
        boolean python = false;
        for (int i = 0; i < ls.size(); i++) python |= PY_FRAME.matcher(ls.get(i)).find();
        if (python) {   // the last frame of the owner's file is the closest to the error
            for (String l : ls) { Matcher f = PY_FRAME.matcher(l); if (f.find() && !SYSTEM.matcher(f.group(1)).find()) own = "na linha " + f.group(2) + " de " + base(f.group(1)) + (f.group(3) == null || f.group(3).startsWith("<") ? "" : ", na função " + f.group(3)); }
        } else {
            own = frame(ls, at + 1, true);
            if (own == null) own = frame(ls, 0, true);
        }
        String[] k = KNOWN.get(name);
        if (k == null && name.contains("$")) k = KNOWN.get(name.substring(name.lastIndexOf('$') + 1));
        StringBuilder b = new StringBuilder("Erro: ").append(name).append(k == null ? "." : ", isto é, " + k[0] + ".");
        if (message != null && !message.trim().isEmpty()) b.append("\nMensagem: ").append(tech.elonext.ai.util.Text.clip(message.trim(), 200));
        if (outer != null && !outer.equals(name)) b.append("\nEle provocou o ").append(outer).append(" que aparece primeiro; a causa é este de baixo.");
        String known = detail(name, message);
        if (known != null) b.append("\nPista: ").append(known);
        b.append("\nOnde: ").append(own != null ? own + "." : "nenhuma linha do seu código aparece nesse trecho; mande o erro inteiro se puder.");
        b.append("\nCausa provável: ").append(k == null ? "não conheço esse erro de cor. Comece pela mensagem e pela linha indicada." : k[1]);
        return b.toString();
    }

    private static String frame(List<String> ls, int from, boolean owner) {
        for (int i = Math.max(0, from); i < ls.size(); i++) {
            Matcher f = FRAME.matcher(ls.get(i));
            if (f.find() && f.group(3).matches(".*\\.(?:java|kt|kts|scala|groovy):\\d+|Native Method|Unknown Source.*|SourceFile:\\d+")) {
                if (owner && SYSTEM.matcher(f.group(1) + ".").find()) continue;
                String[] p = f.group(3).split(":");
                return p.length == 2 ? "na linha " + p[1] + " de " + p[0] + ", em " + simple(f.group(1)) + "." + f.group(2) : "em " + simple(f.group(1)) + "." + f.group(2);
            }
            Matcher j = JS_FRAME.matcher(ls.get(i));
            if (j.find() && !SYSTEM.matcher(j.group(2)).find()) return "na linha " + j.group(3) + ", coluna " + j.group(4) + ", de " + base(j.group(2)) + (j.group(1) == null ? "" : ", em " + j.group(1));
        }
        return null;
    }

    /** What the message itself reveals. */
    private static String detail(String name, String msg) {
        if (msg == null) return null;
        Matcher m;
        if ((m = Pattern.compile("invoke (?:virtual|interface) method '.*?([\\w$]+)\\(.*?\\)' on a null object").matcher(msg)).find()) return "chamou " + m.group(1) + "() em algo que era nulo.";
        if ((m = Pattern.compile("because \"(.+?)\" is null").matcher(msg)).find()) return m.group(1) + " era nulo.";
        if ((m = Pattern.compile("Index:? (-?\\d+),? (?:Size:? |out of bounds for length )(\\d+)").matcher(msg)).find()) return "pediu a posição " + m.group(1) + " numa lista de " + m.group(2) + (m.group(2).equals("1") ? " item" : " itens") + (m.group(2).equals("0") ? ", que estava vazia." : ".");
        if ((m = Pattern.compile("For input string: \"(.*?)\"").matcher(msg)).find()) return m.group(1).isEmpty() ? "o texto estava vazio." : "o texto era \"" + m.group(1) + "\".";
        if ((m = Pattern.compile("Cannot read propert(?:y|ies) (?:of (undefined|null) \\(reading '(.+?)'\\)|'(.+?)' of (undefined|null))").matcher(msg)).find())
            return "tentou ler \"" + (m.group(2) != null ? m.group(2) : m.group(3)) + "\" de algo que era " + (m.group(1) != null ? m.group(1) : m.group(4)) + ".";
        if ((m = Pattern.compile("(\\w+) is not (defined|a function)").matcher(msg)).find()) return m.group(1) + (m.group(2).equals("defined") ? " não foi declarado." : " não é uma função aqui.");
        if ((m = Pattern.compile("name '(\\w+)' is not defined").matcher(msg)).find()) return m.group(1) + " não foi criado antes dessa linha.";
        if ((m = Pattern.compile("'NoneType' object has no attribute '(\\w+)'").matcher(msg)).find()) return "chamou ." + m.group(1) + " em algo que era None.";
        if ((m = Pattern.compile("No module named '?([\\w.]+)'?").matcher(msg)).find()) return "falta o módulo " + m.group(1) + ".";
        if ((m = Pattern.compile("no such (table|column): ([\\w.]+)").matcher(msg)).find()) return (m.group(1).equals("table") ? "a tabela " : "a coluna ") + m.group(2) + " não existe no banco; talvez falte uma migração.";
        if (msg.contains("UNIQUE constraint failed")) return "já existe um registro com esse valor, que não pode repetir.";
        if (msg.contains("database is locked")) return "duas conexões tentaram gravar ao mesmo tempo.";
        return null;
    }

    private static String signal(String sig, String text) {
        String what = "SIGSEGV".equals(sig) ? "o código nativo acessou uma memória que não era dele (ponteiro nulo, objeto já liberado ou fora do limite)"
            : "SIGABRT".equals(sig) ? "o próprio código nativo desistiu, por uma verificação que falhou" : "SIGBUS".equals(sig) ? "o código nativo leu um endereço inválido ou um arquivo mapeado que mudou de tamanho"
            : "SIGILL".equals(sig) ? "o processador não conhece uma instrução usada na biblioteca; pode ter sido compilada para outro modelo" : "o código nativo caiu";
        Matcher f = Pattern.compile("#0\\d\\s+pc\\s+\\w+\\s+(\\S+)(?:\\s+\\((.+?)[+)])?").matcher(text);
        String where = null;
        while (f.find() && where == null) if (!f.group(1).matches(".*/(?:libc|libart|linker64|libutils)\\.so.*")) where = base(f.group(1)) + (f.group(2) == null ? "" : ", em " + f.group(2));
        Matcher a = Pattern.compile("Abort message: '(.+?)'").matcher(text);
        return "Queda nativa (" + sig + "): " + what + "." + (a.find() ? "\nMensagem: " + a.group(1) : "") + "\nOnde: " + (where == null ? "o trecho não mostra a biblioteca; mande as linhas que começam com #00." : where + ".")
            + "\nCausa provável: comece pela biblioteca citada e pelo que foi chamado logo antes da queda.";
    }

    private static String simple(String type) { return type.replaceAll("^(?:[a-z_][\\w]*\\.)+", ""); }
    private static String base(String path) { return path.replaceAll("^.*[/\\\\]", ""); }
}
