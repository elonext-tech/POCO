package tech.elonext.ai.nexus;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import tech.elonext.ai.knowledge.CentralSource;
import tech.elonext.ai.knowledge.OnlineSource;
import tech.elonext.nexus.NexusAnswer;
import tech.elonext.nexus.NexusClient;
import tech.elonext.nexus.NexusException;
import tech.elonext.nexus.NexusQuestion;

/** A central ELONEXT NEXUS vista pela inteligência do aplicativo. Texto sem fonte entra marcado, para o aplicativo avisar; comandos vindos da rede são ignorados. */
public final class NexusCentral implements CentralSource {
    private final NexusClient client;
    private final BooleanSupplier allowed;
    private final Consumer<IOException> refused;
    /** Uma tradução longa ou uma imagem passa do tempo de uma consulta. */
    static final int WRITING_MS = 28_000;
    private volatile boolean suspended;
    /** O pedido da conversa em curso, para "cancela" encerrar também o trabalho na central. */
    private volatile NexusQuestion current;

    /** @param allowed a pessoa ligou a central nas configurações */
    public NexusCentral(NexusClient client, BooleanSupplier allowed) { this(client, allowed, e -> { }); }
    /** @param refused recebe a recusa da própria central (conta suspensa, credencial retirada), para a tela dizer o estado verdadeiro */
    public NexusCentral(NexusClient client, BooleanSupplier allowed, Consumer<IOException> refused) { this.client = client; this.allowed = allowed; this.refused = refused; }

    /** A conta existe e a senha está certa, mas a central suspendeu o acesso. Outras recusas 403 não são isso. */
    public static boolean suspended(IOException e) { return e instanceof NexusException && ((NexusException) e).status == 403 && String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT).contains("suspens"); }

    @Override public boolean ready() { return allowed.getAsBoolean() && client.ready(); }

    @Override public Reach reach() { return ready() ? suspended ? Reach.SUSPENDED : Reach.READY : allowed.getAsBoolean() && client.registered() ? Reach.UNREACHABLE : Reach.OFF; }

    @Override public Answer ask(String question, Consumer<String> piece) throws IOException {
        // As partes não são repassadas aqui: a central pode trocar o texto depois da conferência. Quem sabe desfazer o que mostrou usa o rascunho.
        return read(send(new NexusQuestion(question).language("pt"), null));
    }

    @Override public Answer talk(String request, List<String[]> before, String language) throws IOException { return talk(request, before, language, null); }

    @Override public Answer talk(String request, List<String[]> before, String language, Consumer<String> draft) throws IOException {
        NexusQuestion q = new NexusQuestion(request).language(language).patience(WRITING_MS);
        for (String[] t : before) q.after(t[0], t[1]);
        return read(send(q, draft));
    }

    @Override public Answer ask(String question, List<String[]> before, String language, Consumer<String> draft) throws IOException {
        return before.isEmpty() ? read(send(new NexusQuestion(question).language("pt"), draft)) : talk(question, before, language, draft);
    }

    @Override public void stop() { NexusQuestion q = current; if (q != null) q.cancel(); }

    /** Uma imagem que a pessoa mandou olhar e autorizou enviar. {@code jpeg} em base64, já reduzida. */
    public Answer look(String question, String jpeg) throws IOException { return read(send(new NexusQuestion(question).language("pt").image(jpeg).patience(WRITING_MS), null)); }

    /** Junta as partes e entrega sempre o texto inteiro; o que a central retirou some. */
    private static NexusClient.Listener onto(Consumer<String> draft) {
        StringBuilder all = new StringBuilder();
        return new NexusClient.Listener() {
            @Override public void piece(String s) { all.append(s); draft.accept(all.toString()); }
            @Override public void replace(String s) { all.setLength(0); all.append(s); draft.accept(s); }
        };
    }

    private NexusAnswer send(NexusQuestion q, Consumer<String> draft) throws IOException {
        current = q;
        try { NexusAnswer a = client.ask(q, draft == null ? null : onto(draft)); suspended = false; return a; }
        catch (NexusException e) { suspended = suspended(e); if (suspended || e.status == 401) refused.accept(e); throw e; }
        finally { if (current == q) current = null; }
    }

    private static Answer read(NexusAnswer a) {
        List<OnlineSource.Page> pages = new ArrayList<>();
        if (a.answered()) for (NexusAnswer.Citation c : a.citations) pages.add(new OnlineSource.Page(c.title, c.excerpt, c.url, c.date, c.license));
        // POCO: a dúvida e o nome da resposta seguem junto, para avisar a pessoa e poder contestar (INTEGRATION_POCO.md, passo 6).
        if (a.answered() && ("clarify".equals(a.notice) || "ambiguous".equals(a.notice))) return new Answer(a.text, false, pages, "", "ask");
        // Sem fonte nenhuma: uma afirmação vai marcada; conversa, tradução e texto criativo não afirmam nada. "Não sei" (confiança zero) não é resposta.
        if (a.answered() && pages.isEmpty() && a.confidence > 0 && ("model".equals(a.route) || "local".equals(a.route)) && (a.notice.isEmpty() || "unsourced".equals(a.notice)))
            return new Answer(a.text, false, pages, a.id, a.notice.isEmpty() ? "free" : "unsourced");
        String doubt = "stale".equals(a.notice) || "under_review".equals(a.notice) ? a.notice : a.verified ? "" : "unverified";
        return new Answer(a.verified && !pages.isEmpty() ? a.text : "", a.direct, pages, a.id, doubt);
    }
}
