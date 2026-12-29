package tech.elonext.ai.design;

/**
 * What the GHOST ONE capsule says. Each state is a fact measured elsewhere ({@link RobotDirector}, the sound preference,
 * the game detector, the network); there is none for show and none with a number that nobody measured.
 */
public enum GhostState {
    IDLE("IT", "Disponível"), LISTENING("Ouvindo…", "Microfone aberto, captando agora"), THINKING("Pensando…", "Entendendo o pedido"),
    EXECUTING("Executando…", "Ação em andamento"), RESPONDING("Respondendo…", "Apresentando a resposta"),
    CONFIRM("Confirmar", "Nada é feito antes do seu sim"), DONE("Concluído", "A ação foi confirmada"),
    ERROR("Tente novamente", "Não foi possível concluir"), OFFLINE("Sem conexão", "O que funciona no aparelho continua"),
    SILENT("Silencioso", "Respostas só em texto"), GAME("Modo jogo", "Recolhido para não atrapalhar");

    public final String label, detail;
    GhostState(String label, String detail) { this.label = label; this.detail = detail; }

    /** Work and its outcome always win over a condition of the phone: a game or a lost network never hides the microphone. */
    public static GhostState of(RobotState shown, boolean muted, boolean game, boolean online) {
        switch (shown == null ? RobotState.IDLE : shown) {
            case LISTENING: return LISTENING;
            case THINKING: return THINKING;
            case EXECUTING: return EXECUTING;
            case RESPONDING: return RESPONDING;
            case ATTENTION: return CONFIRM;
            case SUCCESS: return DONE;
            case ERROR: return ERROR;
            default: return game ? GAME : !online ? OFFLINE : muted || shown == RobotState.SILENT ? SILENT : IDLE;
        }
    }

    /** Something is happening or just ended: the capsule opens for it and closes by itself afterwards. */
    public boolean open() { return this != IDLE && this != SILENT && this != OFFLINE && this != GAME; }

    /** The face that goes with it. */
    public RobotState face() {
        switch (this) {
            case LISTENING: return RobotState.LISTENING;
            case THINKING: return RobotState.THINKING;
            case EXECUTING: return RobotState.EXECUTING;
            case RESPONDING: return RobotState.RESPONDING;
            case CONFIRM: return RobotState.ATTENTION;
            case DONE: return RobotState.SUCCESS;
            case ERROR: return RobotState.ERROR;
            case IDLE: return RobotState.IDLE;
            default: return RobotState.SILENT;
        }
    }
}
