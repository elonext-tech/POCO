package tech.elonext.ai.design;

import java.util.Locale;

/**
 * What the assistant is really doing, in the owner's words, and what the single button of the home does about it.
 * Built only from facts of the engine (voice state, stage, session, camera); there is no state for show.
 */
public enum AssistantState {
    DESATIVADO("Assistente desligado", RobotState.IDLE, Action.ACTIVATE),
    INICIALIZANDO("Preparando a voz", RobotState.THINKING, Action.PAUSE),
    AGUARDANDO("Pronto. É só chamar", RobotState.IDLE, Action.PAUSE),
    ESCUTANDO("Escutando", RobotState.LISTENING, Action.END_SESSION),
    INTERPRETANDO("Entendendo", RobotState.THINKING, Action.INTERRUPT),
    PESQUISANDO("Pesquisando", RobotState.THINKING, Action.INTERRUPT),
    RACIOCINANDO("Pensando", RobotState.THINKING, Action.INTERRUPT),
    PLANEJANDO("Planejando", RobotState.THINKING, Action.INTERRUPT),
    EXECUTANDO("Executando", RobotState.EXECUTING, Action.INTERRUPT),
    RESPONDENDO("Respondendo", RobotState.RESPONDING, Action.INTERRUPT),
    CONFIRMANDO("Esperando você confirmar", RobotState.ATTENTION, Action.END_SESSION),
    RECUPERANDO("Voltando a ouvir", RobotState.THINKING, Action.PAUSE),
    PAUSADO("Em pausa", RobotState.IDLE, Action.ACTIVATE),
    VISAO("Olhando com você", RobotState.EXECUTING, Action.END_SESSION),
    ERRO("Não consegui ouvir", RobotState.ERROR, Action.ACTIVATE);

    public enum Action {
        ACTIVATE("Ativar assistente"), PAUSE("Pausar assistente"), INTERRUPT("Interromper resposta"), END_SESSION("Encerrar sessão");
        public final String label;
        Action(String label) { this.label = label; }
    }

    public final String text; public final RobotState robot; public final Action action;
    AssistantState(String text, RobotState robot, Action action) { this.text = text; this.robot = robot; this.action = action; }

    /**
     * @param voice name of the voice state machine's state (voice.VoiceState.State)
     * @param session a conversation is open: the owner can go on without the wake word
     * @param stage last stage reported by the pipeline, or null
     */
    public static AssistantState of(String voice, boolean session, String stage) {
        switch (voice == null ? "STOPPED" : voice) {
            case "STARTING": return INICIALIZANDO;
            case "IDLE": return session ? ESCUTANDO : AGUARDANDO;
            case "LISTENING": return ESCUTANDO;
            case "RECOGNIZING": return INTERPRETANDO;
            case "THINKING": return ofStage(stage);
            case "EXECUTING": return EXECUTANDO;
            case "SPEAKING": return RESPONDENDO;
            case "PAUSED": return PAUSADO;
            case "RECOVERING": return RECUPERANDO;
            default: return DESATIVADO;
        }
    }

    /** The stage names of Intelligence.Sink; an unknown one is plain thinking. */
    public static AssistantState ofStage(String stage) {
        String s = stage == null ? "" : stage.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("entend") || s.startsWith("interpret") || s.startsWith("reconhec")) return INTERPRETANDO;
        if (s.startsWith("pesquis") || s.startsWith("busc") || s.startsWith("lembr") || s.startsWith("recuper")) return PESQUISANDO;
        if (s.startsWith("planej")) return PLANEJANDO;
        if (s.startsWith("execut") || s.startsWith("ferrament")) return EXECUTANDO;
        if (s.startsWith("ger") || s.startsWith("escrev") || s.startsWith("fal")) return RESPONDENDO;
        return RACIOCINANDO;
    }

    /** What is holding the assistant back right now, for the line under the state; empty when nothing is. */
    public static String mode(tech.elonext.ai.governor.ResourceGovernor.Profile working, boolean online) {
        String m;
        switch (working) {
            case ECONOMIC: m = "Modo econômico"; break;
            case GAMER: m = "Modo jogo"; break;
            case THERMAL: m = "Aparelho quente: respostas mais leves"; break;
            default: m = "";
        }
        return online ? m : m.isEmpty() ? "Modo local" : m + " · Modo local";
    }
}
