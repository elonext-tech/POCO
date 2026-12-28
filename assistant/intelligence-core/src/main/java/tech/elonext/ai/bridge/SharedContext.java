package tech.elonext.ai.bridge;

import tech.elonext.ai.context.Personality;
import tech.elonext.ai.context.SharedSubject;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.util.Json;
import java.util.*;

/**
 * Objetivo 73 (compartilhamento de vocabulário e contexto) na arquitetura do próprio ELONEXT: o que a Neural Bridge
 * entrega a QUALQUER cliente aprovado pelo proprietário, não só ao JARVIS. A identidade continua sendo o par pacote +
 * certificado lido do uid do Binder ({@link ClientRegistry}); nada aqui afrouxa isso: um cliente pendente, negado,
 * revogado, com outro certificado ou com o pacote do JARVIS assinado por outra chave recebe "not_granted".
 * <ul>
 *   <li>{@code vocabulary()} ("vocabulary.read"): o vocabulário ativo ensinado e as preferências de nome que o
 *   proprietário configurou (nome do assistente e como quer ser tratado). Candidatos e contagens não saem.</li>
 *   <li>{@code currentSubject()} ("context.read", só com permissão explícita por cliente): o assunto que o proprietário
 *   compartilhou com o ELONEXT, redigido e com prazo; nunca de qual app veio.</li>
 * </ul>
 * Cada leitura fica no registro de auditoria.
 */
public final class SharedContext {
    private SharedContext() {}

    static final String NOT_GRANTED = "{\"ok\":false,\"reason\":\"not_granted\"}";

    /** The owner's vocabulary and authorized name preferences, or {@code not_granted}. */
    public static String vocabulary(ClientRegistry clients, String pkg, String cert, Intelligence ai) {
        if (!clients.grants(pkg, cert).contains(Request.VOCABULARY_READ)) return NOT_GRANTED;
        Map<String, Object> m = new LinkedHashMap<>(Json.object(ai.lexicon.export()));
        Personality p = ai.personality();
        Map<String, Object> names = new LinkedHashMap<>();
        names.put("assistant", p.assistantName);
        if (!p.ownerTreatment.isEmpty()) names.put("owner", p.ownerTreatment);
        m.put("names", names);
        ai.audit.record("bridge", pkg, "vocabulário lido");
        return Json.write(m);
    }

    /** The current shared subject ({"ok":true,"subject":{...}|null}), or {@code not_granted} without "context.read". */
    public static String subject(ClientRegistry clients, String pkg, String cert, Intelligence ai) {
        if (!clients.grants(pkg, cert).contains(Request.CONTEXT_READ)) return NOT_GRANTED;
        SharedSubject s = ai.sharedSubject();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("subject", s == null ? null : s.toMap());
        ai.audit.record("bridge", pkg, s == null ? "assunto pedido (nenhum ativo)" : "assunto atual lido");
        return Json.write(m);
    }
}
