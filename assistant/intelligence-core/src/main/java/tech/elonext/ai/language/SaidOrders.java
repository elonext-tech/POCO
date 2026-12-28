package tech.elonext.ai.language;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/**
 * Short everyday orders said in many ways, each with the wording the rest of the assistant already understands
 * ("pula essa" → "próxima música"). Only whole sentences count, so the same words inside a longer sentence are left alone.
 * {@link tech.elonext.ai.voice.HeardRepair} uses the same list to recognize one of them badly written by the recognizer.
 */
public final class SaidOrders {
    private SaidOrders() {}

    private static final Map<String, String> BY_FORM = new LinkedHashMap<>();
    private static void add(String order, String... forms) {
        BY_FORM.put(Text.fold(order), order);
        for (String f : forms) BY_FORM.put(f, order);
    }
    static {
        add("próxima música", "proxima", "a proxima", "pula", "pula essa", "pula essa musica", "pula essa ai", "pula ai", "pular", "pular musica", "passa essa", "passa essa ai", "troca essa musica");
        add("música anterior", "volta a musica", "volta essa musica", "volta uma musica", "volta para a musica anterior", "a anterior");
        add("para a música", "parar a musica", "pausa", "pausar", "pausa a musica", "pausa ai");
        add("toca a música", "continua a musica", "continuar a musica", "volta a tocar", "volta a tocar a musica", "solta o som");
        add("cancela", "para com isso", "para isso", "para ai", "cala a boca", "cala boca", "cale a boca", "fica quieto", "fica quieta", "fica calado", "fica calada", "pode parar", "cancelar", "cancela isso", "para tudo");
        add("não precisa", "nao precisa mais", "nao quero mais");
        add("aumenta o volume", "aumentar volume", "sobe o som", "ta muito baixo", "esta muito baixo", "o som ta baixo", "ta baixo demais", "aumenta o som", "aumenta ai", "aumenta isso", "aumenta esse som");
        add("abaixa o volume", "abaixar volume", "diminui o som", "ta muito alto", "esta muito alto", "o som ta alto", "ta alto demais", "abaixa o som", "abaixa ai", "abaixa isso", "baixa isso", "abaixa esse som", "abaixa esse trem", "baixa esse trem");
        add("silencia", "silencioso", "modo silencioso", "ativar modo silencioso", "ativa o modo silencioso", "ativa modo silencioso", "coloca no silencioso", "bota no silencioso", "fica mudo", "tira o som");
        add("abre as configurações", "ajustes", "configuracoes", "abre os ajustes", "abrir ajustes", "abrir configuracoes");
        add("tela inicial", "fecha tudo", "feche tudo", "fechar tudo", "vai para a tela inicial", "volta para o inicio");
        add("abre a play store", "va para a play store", "vai para a play store", "vai na play store", "entra na play store");
        add("que horas são", "que hora e", "que horas sao agora", "me fala as horas", "me diz as horas", "ve as horas");
        add("que dia é hoje", "que dia e", "que dia hoje", "qual e o dia de hoje", "hoje e que dia");
        add("liga a lanterna", "ligar a lanterna", "acende a lanterna", "lanterna");
        add("desliga a lanterna", "desligar a lanterna", "apaga a lanterna");
        add("abre a câmera", "abrir a camera", "abre a camera ai");
        add("quanto de bateria", "como ta a bateria", "quanto tem de bateria", "quanto de bateria eu tenho", "quantos por cento ta a bateria", "quantos por cento de bateria", "quantos por cento tem de bateria",
            "ta com quanto de bateria", "ta quanto de bateria", "ta quantos de bateria", "ta quanto a bateria", "a bateria ta quanto", "a bateria ta em quanto");
        add("quanto de ram", "quanto tem de ram", "quanta ram tem", "quanto tem de memoria ram", "como ta a ram");
        add("abre o uber", "chama um uber", "chama o uber", "pede um uber", "pedir um uber");
        add("o que eu tenho na agenda hoje", "qual a minha agenda de hoje", "quais os meus compromissos de hoje");
        // Only the name of the app, said as an order; the owner's own nicknames stay with DeviceCommands.
        add("abre o whatsapp", "whatsapp", "zap", "zapzap", "o zap");
        add("abre o free fire", "free fire", "ff", "efe efe");
        add("abre o youtube", "youtube");
        add("abre o instagram", "instagram", "insta");
        add("continua");
        add("volta");
    }

    private static final Pattern ZAP = Pattern.compile("^(?:me )?(mand[ae]|envi[ae]|mandar|enviar|escrev[ae]) (?:um|uma) (zap|zapzap|whatsapp|wpp|telegram) (?:pro|pra|para|para o|para a|pra o) (.+?)((?: dizendo| falando| perguntando) .+)?$");

    /** The sentence in the wording the assistant knows; the same text when it is not one of these orders. */
    public static String canonical(String said) {
        if (said == null || said.length() > 200) return said;
        String t = said.trim().replaceAll("[.!\\s]+$", "");
        String order = BY_FORM.get(key(t));
        if (order != null && key(order).equals(key(t))) return said;
        if (order != null && (!t.endsWith("?") || order.startsWith("que ") || order.startsWith("quanto") || order.startsWith("o que"))) return order;
        Matcher m = ZAP.matcher(Text.foldSameLength(t));
        if (m.matches())   // name and text keep the case and accents of what was said
            return "manda mensagem para " + t.substring(m.start(3), m.end(3)) + " no " + (m.group(2).startsWith("tele") ? "telegram" : "zap") + (m.group(4) == null ? "" : t.substring(m.start(4), m.end(4)));
        return said;
    }

    /** "pula" alone also answers a task left halfway ("pula essa etapa"): there it keeps that meaning. */
    public static boolean skips(String said) { return key(said).matches("pula|pular|pula ai|pula essa|pula essa ai"); }

    /** The order for a sentence heard, whatever punctuation the recognizer guessed ("Pula essa?"), or null. */
    public static String heard(String said) { return BY_FORM.get(key(said)); }

    /** Folded, without punctuation. */
    public static String key(String s) { return String.join(" ", Text.words(s)); }

    /** Every form and the order it stands for. */
    public static Map<String, String> forms() { return Collections.unmodifiableMap(BY_FORM); }
}
