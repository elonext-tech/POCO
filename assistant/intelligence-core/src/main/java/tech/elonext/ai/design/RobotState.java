package tech.elonext.ai.design;

import java.util.Locale;
import tech.elonext.ai.core.Response;

/**
 * The nine states of the ELONEXT character (Motion System V4). A state is only ever chosen from a fact of the
 * assistant (AssistantState) or from the outcome of a request (Response); there is none for show.
 */
public enum RobotState {
    IDLE("Repouso", "Disponível"), LISTENING("Escutando", "Microfone ativo"), THINKING("Pensando", "Processando a solicitação"),
    RESPONDING("Respondendo", "Apresentando a resposta"), EXECUTING("Executando", "Ação em andamento"), SUCCESS("Concluído", "Ação confirmada"),
    ATTENTION("Atenção", "Confirmação necessária"), ERROR("Erro", "Não foi possível concluir"), SILENT("Silencioso", "Respostas apenas em texto");

    public final String label, detail;
    RobotState(String label, String detail) { this.label = label; this.detail = detail; }

    /** Name of the clip in the official 3D model (contract of ELONEXT_ROBO_3D_V1). Clips are played by name, never by index. */
    public String clip() { return this == RESPONDING ? "SPEAKING" : this == ATTENTION ? "WARNING" : name(); }

    /**
     * What the body does once the clip of an outcome ends: success and error go back to the state in force; attention
     * stays, because the question it stands for is still waiting for the owner.
     */
    public RobotState after(boolean muted) { return this == SUCCESS || this == ERROR ? muted ? SILENT : IDLE : this; }

    /** Success, attention and error play once and then keep their still icon. */
    public boolean oneShot() { return this == SUCCESS || this == ATTENTION || this == ERROR; }

    /** Only these two may show a wave, and only with a measured level. */
    public boolean audible() { return this == LISTENING || this == RESPONDING; }

    /** What an answer means for the character; IDLE when it was just an answer, with nothing done, asked or failed. */
    public static RobotState outcome(Response r) {
        if (r == null) return IDLE;
        switch (r.route) {
            case ERROR: return ERROR;
            case CLARIFY: return ATTENTION;
            case REFUSE: return ERROR;
            case DELEGATE: return IDLE;   // handed over; nobody confirmed it yet
            case TOOL: case PLAN: return r.tools.isEmpty() ? IDLE : failed(r.text) ? ERROR : SUCCESS;
            default: return IDLE;
        }
    }

    /** A tool answers in words: these openings are the ones the device layer uses when it could not do it. */
    static boolean failed(String text) {
        String t = tech.elonext.ai.util.Text.fold(text == null ? "" : text).toLowerCase(Locale.ROOT).trim();
        return t.matches("(?s)^(?:nao (?:consegui|achei|encontrei|deu|foi possivel|ha |posso|tenho|pude)|este celular nao|o android nao|a permissao|sem (?:essa |a )?permissao|falhou|nenhum aplicativo|(?:o |a )?[\\w ]{1,40} nao (?:esta|foi|respondeu|abriu)).*");
    }
}
