package tech.elonext.ai.diagnostics;

import java.util.*;

/**
 * "Por que você não está me ouvindo?" (module 78). The app measures ({@link Probes}); this class judges, so the
 * judgement is tested without a phone. A fact that could not be read stays null and is reported as not checked, never
 * as fine. The owner hears the most important problem and what to do; the technical detail stays in {@link Item#technical}
 * for the Central.
 */
public final class SelfDiagnosis {
    private SelfDiagnosis() {}

    /** What was measured. Null means "could not be checked". */
    public static final class Facts {
        public Boolean microphoneAllowed, microphoneBusy, microphoneMuted;
        public Boolean recognitionInstalled, recognitionPaused;
        /** The listening service: running at all, and the reason it is paused, in the owner's words ("uma ligação"). */
        public Boolean serviceRunning, serviceWanted; public String servicePausedBy;
        /** Code of ApplicationExitInfo for the last time the app ended; null when Android does not tell. */
        public Integer lastEnd;
        /** Installed models that are damaged, by the name the owner sees; empty when all were checked and are fine. */
        public List<String> damagedModels; public Integer installedModels;
        public Boolean engineWorks; public String engineDetail;
        /** The database check's own answer: "ok" or the problems. */
        public String database; public Boolean databaseRecovered;
        public Long freeBytes;
        public Boolean notificationsAllowed, backgroundRestricted, batteryOptimized, powerSaving, charging;
        public Integer batteryPercent, thermalStatus;
        public Integer recentCrashes; public Boolean safeMode;
        /** Parts stopped after repeated failures, as the Guardian reports them. */
        public List<String> stoppedParts;
    }

    /** Implemented by the app: reads the phone; changes nothing and records nothing. */
    public interface Probes { Facts measure(); }

    public enum Level { PROBLEM, WARNING, OK, UNKNOWN }

    public static final class Item {
        /** Short stable name of the part ("microfone"), for the screen and tests. */
        public final String part;
        public final Level level;
        /** What is wrong and what to do, in the owner's words; empty when there is nothing to say. */
        public final String problem, solution;
        public final String technical;
        final boolean hearing; final int order;
        Item(String part, Level level, String problem, String solution, String technical, boolean hearing, int order) {
            this.part = part; this.level = level; this.problem = problem; this.solution = solution; this.technical = technical; this.hearing = hearing; this.order = order;
        }
        @Override public String toString() { return level + " " + part + ": " + technical; }
    }

    public static final class Report {
        /** Problems first, the ones that stop everything before the smaller ones. */
        public final List<Item> items; public final String text;
        Report(List<Item> items, String text) { this.items = Collections.unmodifiableList(items); this.text = text; }
        public int count(Level l) { int n = 0; for (Item i : items) if (i.level == l) n++; return n; }
    }

    private static final class Judge {
        final List<Item> out = new ArrayList<>();
        void add(boolean hearing, String part, Boolean bad, Level level, String problem, String solution, String technical) {
            out.add(new Item(part, bad == null ? Level.UNKNOWN : bad ? level : Level.OK, Boolean.TRUE.equals(bad) ? problem : "", Boolean.TRUE.equals(bad) ? solution : "", bad == null ? "não foi possível verificar" : technical, hearing, out.size()));
        }
    }

    private static Boolean not(Boolean b) { return b == null ? null : !b; }

    /** @param hearing the owner asked about not being heard: what affects listening comes first */
    public static Report judge(Facts f, boolean hearing) {
        Judge j = new Judge();
        j.add(true, "microfone", not(f.microphoneAllowed), Level.PROBLEM, "estou sem permissão para usar o microfone",
            "Abra as configurações do Android, entre em Aplicativos, ELONEXT, Permissões, e permita o microfone.", "RECORD_AUDIO " + (Boolean.TRUE.equals(f.microphoneAllowed) ? "concedida" : "negada"));
        j.add(true, "microfone do aparelho", f.microphoneMuted, Level.PROBLEM, "o microfone do celular está desligado para todos os aplicativos",
            "Ligue o acesso ao microfone nos ajustes rápidos do Android.", "microfone " + (Boolean.TRUE.equals(f.microphoneMuted) ? "mudo no sistema" : "aberto no sistema"));
        j.add(false, "banco de dados", f.database == null ? null : !"ok".equals(f.database), Level.PROBLEM, "parte do que guardo está danificada",
            "Nada foi apagado. Diga \"restaura minhas memórias\" para eu separar o arquivo danificado e voltar à última cópia boa.", "quick_check: " + f.database);
        j.add(false, "modo seguro", f.safeMode, Level.PROBLEM, "fechei sozinho várias vezes seguidas e estou em modo seguro, com menos coisas ligadas",
            "Diga \"sai do modo seguro\" quando quiser que eu volte ao normal.", "quedas recentes: " + f.recentCrashes);
        j.add(true, "reconhecimento de voz", not(f.recognitionInstalled), Level.PROBLEM, "falta o reconhecimento de voz", "Instale o pacote Voz sem internet em Ajustes › Dispositivos e atualizações › Armazenamento.", "detector e reconhecedor " + (Boolean.TRUE.equals(f.recognitionInstalled) ? "instalados" : "ausentes"));
        j.add(true, "reconhecimento parado", f.recognitionPaused, Level.PROBLEM, "o reconhecimento de voz falhou várias vezes e eu o deixei parado", "Diga \"tenta de novo\" ou reinicie o ELONEXT.", "guardião: asr " + (Boolean.TRUE.equals(f.recognitionPaused) ? "parado" : "liberado"));
        j.add(true, "escuta", f.serviceWanted == null || f.serviceRunning == null ? null : f.serviceWanted && !f.serviceRunning, Level.PROBLEM, "a escuta está desligada, embora devesse estar ligada" + (f.lastEnd == null || ProcessEnd.words(f.lastEnd) == null ? "" : ": " + ProcessEnd.words(f.lastEnd)),
            ("Abra o ELONEXT e ligue a escuta de novo. " + (f.lastEnd == null ? "" : ProcessEnd.advice(f.lastEnd))).trim(), "serviço " + (Boolean.TRUE.equals(f.serviceRunning) ? "em execução" : "parado") + ", desejado: " + f.serviceWanted);
        j.add(true, "escuta ligada", f.serviceWanted == null || f.serviceRunning == null ? null : !f.serviceWanted && !f.serviceRunning, Level.WARNING, "a escuta está desligada",
            "Ligue a escuta no ELONEXT ou toque no botão do microfone para falar.", "escuta contínua " + (Boolean.TRUE.equals(f.serviceWanted) ? "ligada" : "desligada") + " pelo dono");
        j.add(true, "escuta em pausa", f.serviceRunning == null ? null : f.servicePausedBy != null, Level.PROBLEM, "a escuta está em pausa por causa de " + f.servicePausedBy, "Ela volta quando isso acabar, ou toque em Continuar na notificação.", "pausa: " + f.servicePausedBy);
        j.add(true, "microfone em uso", f.microphoneBusy, Level.WARNING, "outro aplicativo está usando o microfone", "Feche o aplicativo que está gravando ou em ligação.", "gravação de outro aplicativo: " + f.microphoneBusy);
        j.add(false, "modelos", f.damagedModels == null ? null : !f.damagedModels.isEmpty(), Level.PROBLEM, f.damagedModels == null || f.damagedModels.isEmpty() ? "" : "está danificado: " + String.join(", ", f.damagedModels),
            "Abra Ajustes › Dispositivos e atualizações › Armazenamento, remova e baixe de novo.", (f.damagedModels == null ? "?" : f.damagedModels.size()) + " de " + f.installedModels + " com tamanho diferente do esperado");
        j.add(false, "motor de conversa", not(f.engineWorks), Level.PROBLEM, "a parte que conversa livremente parou de responder", "Diga \"tenta de novo\". Comandos, contas e lembretes continuam funcionando.", f.engineDetail == null ? "" : f.engineDetail);
        j.add(false, "partes paradas", f.stoppedParts == null ? null : !f.stoppedParts.isEmpty(), Level.WARNING, "parei algumas partes depois de falhas repetidas", "Diga \"tenta de novo\" para eu ligá-las.", f.stoppedParts == null ? "" : String.join("; ", f.stoppedParts));
        j.add(false, "espaço", f.freeBytes == null ? null : f.freeBytes < 500L << 20, f.freeBytes != null && f.freeBytes < 100L << 20 ? Level.PROBLEM : Level.WARNING, "o celular está quase sem espaço",
            "Apague fotos, vídeos ou aplicativos que você não usa.", f.freeBytes == null ? "" : (f.freeBytes >> 20) + " MB livres");
        j.add(true, "temperatura", f.thermalStatus == null ? null : f.thermalStatus >= 3, Level.WARNING, "o celular está muito quente e eu reduzo o que faço", "Deixe o celular descansar um pouco, longe do sol e do carregador.", "estado térmico " + f.thermalStatus);
        j.add(true, "segundo plano", f.backgroundRestricted, Level.WARNING, "o Android está me impedindo de funcionar com a tela fechada", "Em Aplicativos, ELONEXT, Bateria, escolha Sem restrições.", "uso em segundo plano " + (Boolean.TRUE.equals(f.backgroundRestricted) ? "restrito" : "permitido"));
        j.add(false, "notificações", not(f.notificationsAllowed), Level.WARNING, "não posso mostrar notificações, então lembretes e avisos não aparecem", "Permita as notificações do ELONEXT nas configurações do Android.", "POST_NOTIFICATIONS " + (Boolean.TRUE.equals(f.notificationsAllowed) ? "concedida" : "negada"));
        j.add(false, "bateria", f.batteryPercent == null || f.charging == null ? null : f.batteryPercent <= 15 && !f.charging || Boolean.TRUE.equals(f.powerSaving), Level.WARNING,
            Boolean.TRUE.equals(f.powerSaving) ? "a economia de bateria está ligada e me deixa mais lento" : "a bateria está no fim e eu reduzo o que faço", Boolean.TRUE.equals(f.powerSaving) ? "Desligue a economia de bateria se quiser respostas mais rápidas." : "Coloque o celular para carregar.",
            f.batteryPercent + "%, economia " + f.powerSaving + ", otimização de bateria " + f.batteryOptimized);
        j.add(false, "quedas", f.recentCrashes == null ? null : f.recentCrashes > 0 && !Boolean.TRUE.equals(f.safeMode), Level.WARNING, "fechei sozinho há pouco", "Se acontecer de novo, envie o diagnóstico em Ajustes › Ajuda › Diagnóstico.", "quedas nos últimos minutos: " + f.recentCrashes);
        j.add(false, "recuperação", f.databaseRecovered, Level.WARNING, "o que eu guardava foi recuperado de uma cópia, então o mais recente pode faltar", "Confira suas memórias; o arquivo antigo foi guardado, não apagado.", "banco anterior preservado");
        // "Escuta desligada" is the owner's choice: only an answer to "why don't you hear me", not a problem of a general check.
        List<Item> items = new ArrayList<>();
        for (Item i : j.out) items.add(!hearing && i.part.equals("escuta ligada") && i.level == Level.WARNING ? new Item(i.part, Level.OK, "", "", i.technical, true, i.order) : i);
        items.sort(Comparator.<Item>comparingInt(i -> i.level.ordinal()).thenComparingInt(i -> hearing && !i.hearing ? 1 : 0).thenComparingInt(i -> i.order));
        return new Report(items, text(items, hearing));
    }

    private static String text(List<Item> items, boolean hearing) {
        List<Item> bad = new ArrayList<>();
        int unknown = 0, checked = 0;
        for (Item i : items) {
            if (i.level == Level.UNKNOWN) { if (!hearing || i.hearing) unknown++; continue; }
            checked++;
            if (i.level == Level.PROBLEM || i.level == Level.WARNING) bad.add(i);
        }
        if (hearing) {   // something that does not touch listening is not the reason; it is only mentioned
            List<Item> why = new ArrayList<>();
            for (Item i : bad) if (i.hearing) why.add(i);
            if (why.isEmpty()) return "Conferi o que dá para conferir e não achei nada que me impeça de ouvir: tente falar mais perto e sem barulho em volta." + unknown(unknown) + (bad.isEmpty() ? "" : " Fora isso, " + bad.get(0).problem + ". " + bad.get(0).solution);
            bad.removeAll(why); why.addAll(bad); bad = why;
        }
        if (checked == 0) return "Não consegui verificar nada agora. Abra o ELONEXT e me peça de novo.";
        if (bad.isEmpty()) return "Conferi tudo e não achei problema." + unknown(unknown);
        Item first = bad.get(0);
        int more = bad.size() - 1;
        return (hearing ? "Achei o motivo: " : "Achei um problema: ") + first.problem + ". " + first.solution
            + (more == 0 ? "" : more == 1 ? " Há mais um ponto em Diagnóstico." : " Há mais " + more + " pontos em Diagnóstico.");
    }

    private static String unknown(int n) { return n == 0 ? "" : n == 1 ? " Um item não pôde ser verificado." : " " + n + " itens não puderam ser verificados."; }
}
