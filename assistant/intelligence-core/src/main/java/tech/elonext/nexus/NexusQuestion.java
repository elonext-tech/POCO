package tech.elonext.nexus;

import java.net.HttpURLConnection;
import java.util.*;

/** Uma pergunta e o que ela permite. Pode ser cancelada de outra linha de execução. */
public final class NexusQuestion {
    final String text;
    boolean storedOnly, share;
    int waitMs;
    private String jpeg;
    String language;
    final List<Map<String, Object>> history = new ArrayList<>();
    private volatile boolean cancelled;
    private volatile HttpURLConnection connection;

    /** O texto já deve vir sem senhas, documentos e outros dados privados. A central confere de novo. */
    public NexusQuestion(String text) { this.text = text; }
    /** Só conhecimento já guardado: rápido, sem pesquisa externa nem modelo. */
    public NexusQuestion storedOnly() { storedOnly = true; return this; }
    /** A pessoa autorizou reaproveitar esta pergunta, sem dado pessoal, no conhecimento coletivo. */
    public NexusQuestion share() { share = true; return this; }
    public NexusQuestion language(String l) { language = l; return this; }
    public NexusQuestion after(String role, String said) { Map<String, Object> m = new LinkedHashMap<>(); m.put("role", role); m.put("text", said); history.add(m); return this; }

    /** Uma imagem JPEG em base64, sem quebras de linha. Só com a autorização da pessoa; a central não a guarda. */
    public NexusQuestion image(String base64) { jpeg = base64; return this; }
    /** Texto longo ou imagem demora mais que uma consulta: o maior silêncio aceito só nesta pergunta. */
    public NexusQuestion patience(int ms) { waitMs = ms; return this; }

    public void cancel() { cancelled = true; HttpURLConnection c = connection; if (c != null) c.disconnect(); }
    public boolean cancelled() { return cancelled; }
    void using(HttpURLConnection c) { connection = c; if (cancelled && c != null) c.disconnect(); }

    /** A pergunta sozinha diz tudo: só assim a resposta serve para quem repetir as mesmas palavras. */
    boolean plain() { return history.isEmpty() && jpeg == null; }

    Map<String, Object> body() {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("question", text);
        if (language != null) m.put("language", language);
        if (!history.isEmpty()) m.put("history", history.size() > 12 ? history.subList(history.size() - 12, history.size()) : history);
        if (jpeg != null) { Map<String, Object> a = new LinkedHashMap<>(); a.put("type", "image"); a.put("mime", "image/jpeg"); a.put("data", jpeg); m.put("attachments", Collections.singletonList(a)); }
        if (storedOnly) m.put("mode", "stored_only");
        if (share) m.put("share", true);
        return m;
    }
}
