package tech.elonext.ai.app;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** A line of the activity record in the owner's words; null for what only matters to who maintains the app. The record itself never changes. */
final class ActivityText {
    private ActivityText() {}

    private static final List<String> INTERNAL = Arrays.asList("governor", "guardian", "index", "voice", "models", "central", "answer", "bridge.migrate");

    static String say(String kind, String detail) {
        if (INTERNAL.contains(kind)) return null;
        String d = detail == null ? "" : detail.trim();
        if (kind.startsWith("bridge")) return bridge(kind, d);
        d = d.replaceAll(" ?#\\d+", "")
            .replaceAll(" (?:pela interface|a pedido do dono|pelo dono|do dono|a pedido)\\b", "")
            .replaceAll(" \\((?:SHA-256[^)]*|\\d+ bytes|versão \\d+)\\)", "")
            .replace("AES-256-GCM com senha", "com senha")
            .replaceAll(": \\d+ vetores.*$", "")
            .replace("(COMPLETED)", "(concluído)").replaceAll("\\((?:FAILED|TIMED_OUT|REJECTED|CANCELLED|DENIED|PARTIAL)\\)", "(não concluído)")
            .replace("aceito pelo sistema", "pedido entregue ao Android")
            .trim();
        return d.isEmpty() ? null : d.substring(0, 1).toUpperCase(Locale.ROOT) + d.substring(1);
    }

    /** What other apps did here matters to the owner; the codes of each permission do not. */
    private static String bridge(String kind, String detail) {
        switch (kind) {
            case "bridge": return "Aplicativo conectado: " + detail;
            case "bridge.register": return "Um aplicativo pediu para se conectar";
            case "bridge.approve": return "Aplicativo autorizado";
            case "bridge.remove": return "Aplicativo removido da lista";
            case "bridge.image": return "Imagem recebida de um aplicativo conectado";
            case "bridge.revoked": case "bridge.denied": case "bridge.reject": return "Acesso de um aplicativo recusado";
            default: return null;
        }
    }
}
