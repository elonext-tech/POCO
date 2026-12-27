package tech.elonext.ai.design;

/**
 * What the neural planet shows, driven only by the real engine (no timers that pretend to work). Fifteen states
 * (0.6.0), each set by a real event of the pipeline, the voice stack, a download or the indexer:
 * <ul>
 *   <li>{@link State#REPOUSO}: slow rotation;</li>
 *   <li>{@link State#OUVINDO}: ring waves follow the measured microphone level, and fade out when levels stop arriving;</li>
 *   <li>{@link State#INTERPRETANDO}, {@link State#RECUPERANDO_MEMORIAS}, {@link State#PESQUISANDO},
 *       {@link State#PROCESSANDO}, {@link State#GERANDO}: the pipeline stages; each real event (stage or token) adds a
 *       small kick that decays when events stop, and an indeterminate sweep runs on the ring (no percentage);</li>
 *   <li>{@link State#FALANDO}: the core pulses with the level of the audio actually being played (own voice);
 *       with the system voice there is no level, so the core glows steadily instead of pulsing on a guess;</li>
 *   <li>{@link State#EXECUTANDO_FERRAMENTA}, {@link State#EXECUTANDO_TAREFA}, {@link State#BAIXANDO_MODELO},
 *       {@link State#INDEXANDO}: real progress fills the ring; unknown progress draws the sweep and no percentage;</li>
 *   <li>{@link State#AGUARDANDO_CONFIRMACAO}: almost still, a slow breathing glow until the owner answers;</li>
 *   <li>{@link State#CONCLUIDO}: one short pulse, then back to rest;</li>
 *   <li>{@link State#ERRO}: discreet amber until the next state; the explanation is text, shown by the screen.</li>
 * </ul>
 * Pure Java and deterministic for a given sequence of timestamps, so the host tests check every state.
 */
public final class PlanetMotion {
    public enum State {
        REPOUSO, OUVINDO, INTERPRETANDO, RECUPERANDO_MEMORIAS, PESQUISANDO, PROCESSANDO, GERANDO, FALANDO,
        EXECUTANDO_FERRAMENTA, EXECUTANDO_TAREFA, AGUARDANDO_CONFIRMACAO, BAIXANDO_MODELO, INDEXANDO, CONCLUIDO, ERRO;

        /** Pipeline stages: real events kick the rotation, and there is no measurable progress. */
        public boolean working() {
            return this == INTERPRETANDO || this == RECUPERANDO_MEMORIAS || this == PESQUISANDO || this == PROCESSANDO || this == GERANDO || this == EXECUTANDO_FERRAMENTA;
        }

        /** States that may report real progress (0..1). */
        public boolean measurable() { return this == EXECUTANDO_FERRAMENTA || this == EXECUTANDO_TAREFA || this == BAIXANDO_MODELO || this == INDEXANDO; }

        /**
         * The state for a stage name reported by the pipeline ({@code Intelligence.Sink.stage}) or the voice stack.
         * Unknown names give {@code null}: the caller keeps the current state instead of inventing one.
         */
        public static State ofStage(String stage) {
            if (stage == null) return null;
            String s = stage.trim().toLowerCase(java.util.Locale.ROOT);
            if (s.startsWith("entend") || s.startsWith("interpret") || s.startsWith("reconhec")) return INTERPRETANDO;
            if (s.startsWith("lembr") || s.startsWith("recuper")) return RECUPERANDO_MEMORIAS;
            if (s.startsWith("pesquis") || s.startsWith("busc")) return PESQUISANDO;
            if (s.startsWith("pens") || s.startsWith("raciocin") || s.startsWith("process")) return PROCESSANDO;
            if (s.startsWith("ger") || s.startsWith("escrev")) return GERANDO;
            if (s.startsWith("fal")) return FALANDO;
            if (s.startsWith("ouv") || s.startsWith("escut") || s.startsWith("conversa aberta")) return OUVINDO;
            if (s.startsWith("execut")) return EXECUTANDO_TAREFA;
            if (s.startsWith("ferrament")) return EXECUTANDO_FERRAMENTA;
            if (s.startsWith("aguard") || s.startsWith("confirm")) return AGUARDANDO_CONFIRMACAO;
            if (s.startsWith("baix")) return BAIXANDO_MODELO;
            if (s.startsWith("index")) return INDEXANDO;
            return null;
        }
    }

    /** Everything a renderer needs for one frame. */
    public static final class Frame {
        public State state;
        public float rotationDeg;    // accumulated planet rotation
        public float spinDegPerSec;  // current speed (eased between states)
        public float wave;           // 0..1 microphone amplitude (OUVINDO)
        public float pulse;          // 0..1 audio level while answering, or the done pulse
        public float energy;         // 0..1 emerald emission
        public float amber;          // 0..1 error tint
        public float progress = -1;  // 0..1 real progress, -1 = unknown (draw no percentage)
        public float sweep = -1;     // 0..1 head of the indeterminate arc, -1 = none (progress known, or not a busy state)
        public float blend;          // 0..1 progress of the current state transition
        public String label;         // accessible text of the state
    }

    //                              REP  OUV  INT  MEM  PES  PRO  GER  FAL  FER  TAR  AGU  BAI  IDX  CON  ERR
    static final float[] SPIN =   {6f,  8f,  24f, 30f, 30f, 42f, 36f, 10f, 18f, 18f, 4f,  12f, 12f, 9f,  0f};   // deg/s
    static final float[] ENERGY = {.25f,.55f,.6f, .65f,.65f,.75f,.8f, .65f,.6f, .6f, .45f,.5f, .5f, 1f,  .15f};
    static final long SWEEP_MS = 1400;                               // one lap of the indeterminate arc
    static final long LEVEL_STALE_MS = 300;                          // no level for this long = silence

    private State state = State.REPOUSO, previous = State.REPOUSO;
    private long changedAt, lastFrame = -1, levelAt = Long.MIN_VALUE / 2, ttsAt = Long.MIN_VALUE / 2, kickAt = Long.MIN_VALUE / 2;
    private float rotation, spinFrom = SPIN[0], energyFrom = ENERGY[0], amberFrom;
    private float mic, tts, progress = -1;
    private float motionScale = 1f;
    private boolean ttsMeasured;

    /** Android animator scale; 0 = reduce motion: no rotation, instant transitions, levels shown as brightness only. */
    public void motionScale(float s) { motionScale = s > 0 ? s : 0; }

    public State state() { return state; }

    public void set(State s, long now) {
        if (s == null || s == state) return;
        Frame f = frame(now);                 // freeze the current values as the start of the blend
        spinFrom = f.spinDegPerSec; energyFrom = f.energy; amberFrom = f.amber;
        previous = state; state = s; changedAt = now;
        if (s != State.OUVINDO) mic = 0;
        if (s != State.FALANDO) { tts = 0; ttsMeasured = false; }
        if (!s.measurable()) progress = -1;
    }

    /** Measured microphone level in dBFS, only used while listening. */
    public void micLevel(double dbfs, boolean speech, long now) {
        if (state != State.OUVINDO) return;
        float v = (float) Math.max(0, Math.min(1, (dbfs + 70) / 60));
        if (speech) v = Math.min(1f, v * 1.15f);
        mic = v > mic ? v : mic * 0.6f + v * 0.4f;   // fast attack, slower release
        levelAt = now;
    }

    /** RMS (0..1) of the audio block being played right now, only while answering. */
    public void speechLevel(float rms, long now) {
        if (state != State.FALANDO) return;
        float v = Math.max(0f, Math.min(1f, rms * 3f));
        tts = v > tts ? v : tts * 0.5f + v * 0.5f;
        ttsAt = now; ttsMeasured = true;
    }

    /** Real progress 0..1 of the running task; a negative value means unknown. */
    public void progress(float p) { if (state.measurable()) progress = p < 0 ? -1 : Math.min(1f, p); }

    /** One real pipeline event (stage change or generated token) while processing. */
    public void event(long now) { if (state.working()) kickAt = now; }

    private int transitionMs() { return Motion.scaled(Motion.PLANET_STATE, motionScale); }

    /** True while frames would differ from the last one (the view stops its loop otherwise). */
    public boolean animating(long now) {
        if (motionScale == 0) return now - changedAt < 50 || now - levelAt < LEVEL_STALE_MS || now - ttsAt < LEVEL_STALE_MS;
        if (state == State.ERRO) return now - changedAt < transitionMs();
        return true;   // the planet rotates in every other state
    }

    public Frame frame(long now) { return frame(now, new Frame()); }

    public Frame frame(long now, Frame f) {
        if (state == State.CONCLUIDO && now - changedAt >= Motion.PLANET_DONE_PULSE) {
            Frame done = frameAt(changedAt + Motion.PLANET_DONE_PULSE, f);
            spinFrom = done.spinDegPerSec; energyFrom = done.energy; amberFrom = done.amber;
            previous = State.CONCLUIDO; state = State.REPOUSO; changedAt += Motion.PLANET_DONE_PULSE;
        }
        return frameAt(now, f);
    }

    private Frame frameAt(long now, Frame f) {
        int t = transitionMs();
        float b = t == 0 ? 1f : Motion.easeInOut((now - changedAt) / (float) t);
        int i = state.ordinal();
        float spin = motionScale == 0 ? 0f : lerp(spinFrom, SPIN[i], b);
        if (state.working() && motionScale > 0) {
            float k = 1f - Math.min(1f, (now - kickAt) / 400f);    // decays when events stop: no fake work
            spin += 25f * k;
        }
        if (lastFrame >= 0 && now > lastFrame) rotation = (rotation + spin * (now - lastFrame) / 1000f) % 360f;
        lastFrame = Math.max(lastFrame, now);
        f.state = state;
        f.rotationDeg = rotation;
        f.spinDegPerSec = spin;
        f.wave = now - levelAt < LEVEL_STALE_MS ? mic : 0f;
        float speaking = now - ttsAt < LEVEL_STALE_MS ? tts : 0f;
        if (state == State.CONCLUIDO) {
            float p = Math.min(1f, (now - changedAt) / (float) Motion.PLANET_DONE_PULSE);
            f.pulse = (float) Math.sin(Math.PI * p);
        } else if (state == State.AGUARDANDO_CONFIRMACAO && motionScale > 0) {
            f.pulse = 0.25f * (0.5f - 0.5f * (float) Math.cos(2 * Math.PI * ((now - changedAt) % 3000) / 3000.0));   // waiting, not working
        } else f.pulse = speaking;
        float target = ENERGY[i];
        if (state == State.FALANDO && !ttsMeasured) target = 0.7f;   // system voice: steady glow, no guessed pulse
        f.energy = lerp(energyFrom, target, b) + 0.25f * f.wave + 0.2f * f.pulse;
        f.energy = Math.min(1f, f.energy);
        f.amber = lerp(amberFrom, state == State.ERRO ? 1f : 0f, b);
        f.progress = state.measurable() ? progress : -1;
        boolean unknown = state.working() && !(state.measurable() && progress >= 0) || state.measurable() && progress < 0;
        f.sweep = unknown && motionScale > 0 ? ((now - changedAt) % SWEEP_MS) / (float) SWEEP_MS : -1;
        f.blend = b;
        f.label = label(state, f.progress);
        return f;
    }

    public static String label(State s, float progress) {
        String pct = progress >= 0 ? ", " + Math.round(progress * 100) + " %" : "";
        switch (s) {
            case OUVINDO: return "Planeta: ouvindo";
            case INTERPRETANDO: return "Planeta: interpretando";
            case RECUPERANDO_MEMORIAS: return "Planeta: recuperando memórias";
            case PESQUISANDO: return "Planeta: pesquisando conhecimento";
            case PROCESSANDO: return "Planeta: processando";
            case GERANDO: return "Planeta: gerando resposta";
            case FALANDO: return "Planeta: falando";
            case EXECUTANDO_FERRAMENTA: return "Planeta: executando ferramenta" + pct;
            case EXECUTANDO_TAREFA: return "Planeta: executando tarefa" + pct;
            case AGUARDANDO_CONFIRMACAO: return "Planeta: aguardando confirmação";
            case BAIXANDO_MODELO: return "Planeta: baixando modelo" + pct;
            case INDEXANDO: return "Planeta: indexando documentos" + pct;
            case CONCLUIDO: return "Planeta: concluído";
            case ERRO: return "Planeta: erro";
            default: return "Planeta: em repouso";
        }
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
