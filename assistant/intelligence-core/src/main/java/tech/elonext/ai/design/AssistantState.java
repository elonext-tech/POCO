package tech.elonext.ai.design;

import java.util.Locale;

/**
 * What the assistant is really doing, in the owner's words, and what the single button of the home does about it.
 * Built only from facts of the engine (voice state, stage, session, camera); there is no state for show.
 */
public enum AssistantState {
    DESATIVADO("Assistente desligado", PlanetMotion.State.REPOUSO, Action.ACTIVATE),
    INICIALIZANDO("Preparando a voz", PlanetMotion.State.PROCESSANDO, Action.PAUSE),
    AGUARDANDO("Pronto. É só chamar", PlanetMotion.State.REPOUSO, Action.PAUSE),
    ESCUTANDO("Escutando", PlanetMotion.State.OUVINDO, Action.END_SESSION),
    INTERPRETANDO("Entendendo", PlanetMotion.State.INTERPRETANDO, Action.INTERRUPT),
    PESQUISANDO("Pesquisando", PlanetMotion.State.PESQUISANDO, Action.INTERRUPT),
    RACIOCINANDO("Pensando", PlanetMotion.State.PROCESSANDO, Action.INTERRUPT),
    PLANEJANDO("Planejando", PlanetMotion.State.PROCESSANDO, Action.INTERRUPT),
    EXECUTANDO("Executando", PlanetMotion.State.EXECUTANDO_TAREFA, Action.INTERRUPT),
    RESPONDENDO("Respondendo", PlanetMotion.State.FALANDO, Action.INTERRUPT),
    CONFIRMANDO("Esperando você confirmar", PlanetMotion.State.AGUARDANDO_CONFIRMACAO, Action.END_SESSION),
    RECUPERANDO("Voltando a ouvir", PlanetMotion.State.PROCESSANDO, Action.PAUSE),
    PAUSADO("Em pausa", PlanetMotion.State.REPOUSO, Action.ACTIVATE),
    VISAO("Olhando com você", PlanetMotion.State.OUVINDO, Action.END_SESSION),
    ERRO("Não consegui ouvir", PlanetMotion.State.ERRO, Action.ACTIVATE);

    public enum Action {
        ACTIVATE("Ativar assistente"), PAUSE("Pausar assistente"), INTERRUPT("Interromper resposta"), END_SESSION("Encerrar sessão");
        public final String label;
        Action(String label) { this.label = label; }
    }

    public final String text; public final PlanetMotion.State planet; public final Action action;
    AssistantState(String text, PlanetMotion.State planet, Action action) { this.text = text; this.planet = planet; this.action = action; }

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
        return online ? m : m.isEmpty() ? "Offline" : m + " · Offline";
    }
}
