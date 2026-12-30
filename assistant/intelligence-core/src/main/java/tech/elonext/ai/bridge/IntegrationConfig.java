package tech.elonext.ai.bridge;

import tech.elonext.ai.core.Request;
import tech.elonext.ai.diagnostics.InstallReport;
import tech.elonext.ai.util.Json;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Public configuration of the Neural Bridge for an integrating app such as the JARVIS (T57): who ELONEXT is (package,
 * action, signing certificate), how a client authenticates (the Android Binder identity plus the owner's approval; no
 * API key or token exists), what each capability opens and which of the owner's resources the bridge really covers.
 * Everything here is public: no private key, password or personal data. {@code integration/elonext-bridge.json} is
 * this output, and a test keeps the file equal to the code.
 */
public final class IntegrationConfig {
    public static final String ELONEXT_PACKAGE = "tech.elonext.ai";
    public static final String ACTION = "tech.elonext.ai.action.NEURAL_BRIDGE";
    public static final String SERVICE = "tech.elonext.ai.app.BridgeService";
    /** The JARVIS (app IT) application id. */
    public static final String JARVIS_PACKAGE = "tech.elonext.chaves";
    /**
     * SHA-256 of the JARVIS public certificate, alias "jarvis", created by the owner on 2026-12-21 (T59). It replaced
     * ae934569…a94e, whose key was not found. An app with the JARVIS package and any other signer is refused
     * ({@link ClientRegistry#recognized}); what the caller really has is still read by Android at every call.
     */
    public static final String JARVIS_CERT = "68cfe2041b0851bb2973f5028bda00c6dd8af5744683af1e170a340bc49ca29d";

    private IntegrationConfig() {}

    public static String json(String versionName, int versionCode) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("format", "elonext-bridge-config");
        m.put("formatVersion", 1);
        m.put("note", "Arquivo público: sem chave privada, senha, token ou dado pessoal.");

        Map<String, Object> e = new LinkedHashMap<>();
        e.put("package", ELONEXT_PACKAGE);
        e.put("service", SERVICE);
        e.put("action", ACTION);
        e.put("versionName", versionName);
        e.put("versionCode", versionCode);
        e.put("certSha256", InstallReport.OFFICIAL_CERT);
        e.put("certSha256Colons", colons(InstallReport.OFFICIAL_CERT));
        m.put("elonext", e);

        Map<String, Object> a = new LinkedHashMap<>();
        a.put("method", "identidade do Android (Binder.getCallingUid → pacote + SHA-256 do certificado de assinatura) e aprovação do proprietário");
        a.put("apiKey", false);
        a.put("token", false);
        a.put("clientChecksService", "o cliente só se liga se o tech.elonext.ai instalado tiver o certificado acima (ElonextClient.verifyService)");
        a.put("serviceChecksClient", "o ELONEXT lê pacote e certificado do chamador pelo Android; app com vários signatários ou uid compartilhado é recusado");
        a.put("pairing", Arrays.<Object>asList(
            "o app chama hello() com as capacidades que pede e fica PENDING, sem nenhuma",
            "o proprietário aprova em ELONEXT › Ajustes › Privacidade e permissões › Aplicativos conectados, conferindo pacote e certificado, e marca capacidade por capacidade",
            "a aprovação vale para o par pacote + certificado; outro certificado com o mesmo pacote começa de novo como PENDING, e o pacote do JARVIS só é aceito com o certificado oficial dele",
            "negar ou revogar tira todas as capacidades na hora; o próximo pedido recebe not_approved"));
        a.put("withoutApproval", "contract(), status() e health() respondem só dados não pessoais; ask(), askImage(), vocabulary(), suggestVocabulary() e currentSubject() são recusados");
        m.put("authentication", a);

        Map<String, Object> j = new LinkedHashMap<>();
        j.put("package", JARVIS_PACKAGE);
        j.put("certSha256", JARVIS_CERT);
        j.put("certSha256Colons", colons(JARVIS_CERT));
        j.put("certNote", "o ELONEXT lê o certificado do chamador pelo Android a cada chamada; o pacote do JARVIS com outro certificado é negado e não pode ser aprovado, nem com aprovação anterior");
        j.put("integrationEnabledByDefault", false);
        j.put("recommended", Arrays.<Object>asList(Request.CHAT, Request.KNOWLEDGE_READ, Request.VOCABULARY_READ));
        j.put("optional", Arrays.<Object>asList(Request.MEMORY_READ, Request.DOCUMENTS_READ, Request.REMINDERS, Request.VISION, Request.LEARNING, Request.DEVICE, Request.MEMORY_WRITE, Request.CONTEXT_READ));
        j.put("declareRevision", "rev:" + BridgeContract.REVISION);
        m.put("jarvis", j);

        Map<String, Object> caps = new LinkedHashMap<>();
        caps.put(Request.CHAT, "usar as ferramentas exatas do ELONEXT; a conversa livre, pela NEXUS, é só do proprietário");
        caps.put(Request.MEMORY_READ, "perguntar sobre as memórias do proprietário (\"qual é meu nome?\")");
        caps.put(Request.MEMORY_WRITE, "pedir que o ELONEXT guarde ou apague memórias; um app nunca substitui uma memória do proprietário que contradiz");
        caps.put(Request.KNOWLEDGE_READ, "consultar o conhecimento essencial e o adquirido com fonte");
        caps.put(Request.DOCUMENTS_READ, "consultar a Biblioteca de documentos do proprietário (junto com knowledge.read)");
        caps.put(Request.REMINDERS, "criar, listar e cancelar lembretes do ELONEXT");
        caps.put(Request.LEARNING, "ensinar significados (\"quando eu disser X, quero dizer Y\") e sugerir vocabulário, que espera a confirmação do proprietário");
        caps.put(Request.DEVICE, "receber o pedido de ação no aparelho entendido pelo ELONEXT (rota DELEGATE) para o próprio app executar");
        caps.put(Request.VISION, "enviar uma imagem para descrição ou pergunta (askImage); nada é guardado");
        caps.put(Request.VOCABULARY_READ, "ler o vocabulário ativo do proprietário (gírias, abreviações, significados) e as preferências de nome que ele configurou (nome do assistente, como quer ser tratado) por vocabulary()");
        caps.put(Request.CONTEXT_READ, "receber o assunto atual que o proprietário compartilhou com o ELONEXT (texto redigido, vence em 10 minutos ou na troca de assunto) por currentSubject(); só com permissão explícita para este app");
        m.put("capabilities", caps);

        List<Object> res = new ArrayList<>();
        res.add(resource("conversa", "disponível", "ask", Request.CHAT, "ferramentas, comandos e conhecimento do aparelho; conversa livre, reescrita e texto criativo passam pela NEXUS e são só do proprietário, no próprio ELONEXT"));
        res.add(resource("memória persistente", "disponível", "ask", Request.MEMORY_READ + ", " + Request.MEMORY_WRITE, "em linguagem natural (\"lembre que…\", \"qual é meu…\"); não há listagem estruturada de memórias"));
        res.add(resource("contexto", "disponível", "ask com sessionId, currentSubject", "aprovação; " + Request.CONTEXT_READ + " para o assunto", "24 turnos por app e sessão, em memória, separados da conversa do proprietário; somem quando o processo do ELONEXT encerra. currentSubject() entrega o assunto que o proprietário compartilhou com o ELONEXT (Compartilhar ou Perguntar ao ELONEXT), redigido e com prazo, nunca de qual app veio"));
        res.add(resource("Wikipédia", "indisponível no aparelho desde a 0.21.0", "ask", Request.KNOWLEDGE_READ, "sem enciclopédia no aparelho; a central NEXUS e a pesquisa online são só do proprietário"));
        res.add(resource("Biblioteca de documentos", "disponível", "ask", Request.KNOWLEDGE_READ + " + " + Request.DOCUMENTS_READ, "consulta com citação; importar documento pela ponte não existe"));
        res.add(resource("aprendizado contínuo", "parcial", "ask, suggestVocabulary", Request.LEARNING, "o app ensina significados e sugere vocabulário; o aprendizado pelo estilo, pela avaliação e pelos hábitos é só do proprietário"));
        res.add(resource("gírias e abreviações", "disponível", "ask, vocabulary", "aprovação; " + Request.VOCABULARY_READ + " para exportar", "o vocabulário do proprietário expande o texto de todo pedido de app aprovado"));
        res.add(resource("vocabulário compartilhado", "disponível", "vocabulary, suggestVocabulary", Request.VOCABULARY_READ + ", " + Request.LEARNING, "JSON versionado com as preferências de nome; vale para qualquer app aprovado, não só o JARVIS; o que o app sugere espera a confirmação do proprietário"));
        res.add(resource("perfil e preferências", "parcial", "ask", Request.MEMORY_READ, "fatos do proprietário por pergunta; o estilo de resposta e os ajustes não saem pela ponte"));
        res.add(resource("raciocínio", "disponível", "ask", "aprovação; " + Request.CHAT + " para o modelo", "cálculos, datas e conversões, sem modelo"));
        res.add(resource("planejamento", "parcial", "ask", "a de cada passo", "pedidos compostos (\"X e depois Y\") passo a passo; planos com confirmação, procedimentos, rotinas e automações são só do proprietário"));
        res.add(resource("tradução", "indisponível para outros aplicativos desde a 0.21.0", "ask", Request.CHAT, "feita pela NEXUS, só para o proprietário no próprio ELONEXT, com a conta dele"));
        res.add(resource("visão computacional", "indisponível para outros aplicativos desde a 0.21.0: askImage responde unavailable", "askImage", Request.VISION, "PNG, JPEG ou WebP até 16 MB, por descritor de arquivo; a descrição pela NEXUS é só do proprietário, no próprio ELONEXT, com autorização dele"));
        res.add(resource("modelos locais", "indisponível desde a 0.21.0", "ask, health, status", "nenhuma para health e status", "não há modelo de conversa no aparelho; a NEXUS responde só ao proprietário; health e status continuam respondendo"));
        res.add(resource("lembretes", "disponível", "ask", Request.REMINDERS, "o ELONEXT agenda e notifica"));
        res.add(resource("comandos Android", "por delegação", "ask", Request.DEVICE, "o ELONEXT entende e devolve route DELEGATE com action; o próprio app executa com a confirmação dele; os comandos que o ELONEXT executa sozinho são só do proprietário"));
        m.put("resources", res);

        m.put("contract", Json.object(BridgeContract.json(false)));
        return pretty(m, "") + "\n";
    }

    private static Map<String, Object> resource(String name, String state, String via, String capability, String note) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("name", name); r.put("state", state); r.put("via", via); r.put("capability", capability); r.put("note", note);
        return r;
    }

    static String colons(String hex) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < hex.length(); i += 2) { if (i > 0) b.append(':'); b.append(hex, i, i + 2); }
        return b.toString().toUpperCase(Locale.ROOT);
    }

    /** Two-space indentation; lists of plain values stay on one line. */
    @SuppressWarnings("unchecked")
    static String pretty(Object v, String indent) {
        if (v instanceof Map) {
            Map<String, Object> m = (Map<String, Object>) v;
            if (m.isEmpty()) return "{}";
            StringBuilder b = new StringBuilder("{\n");
            int i = 0;
            for (Map.Entry<String, Object> x : m.entrySet()) {
                b.append(indent).append("  ").append(Json.quote(x.getKey())).append(": ").append(pretty(x.getValue(), indent + "  "));
                b.append(++i < m.size() ? ",\n" : "\n");
            }
            return b.append(indent).append('}').toString();
        }
        if (v instanceof List) {
            List<Object> l = (List<Object>) v;
            boolean flat = true;
            for (Object o : l) if (o instanceof Map || o instanceof List) flat = false;
            if (flat) {
                StringBuilder b = new StringBuilder("[");
                for (int i = 0; i < l.size(); i++) b.append(i > 0 ? ", " : "").append(Json.write(l.get(i)));
                return b.append(']').toString();
            }
            StringBuilder b = new StringBuilder("[\n");
            for (int i = 0; i < l.size(); i++) b.append(indent).append("  ").append(pretty(l.get(i), indent + "  ")).append(i + 1 < l.size() ? ",\n" : "\n");
            return b.append(indent).append(']').toString();
        }
        return Json.write(v);
    }
}
