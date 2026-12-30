package tech.elonext.ai.voice;

import java.util.Arrays;

/**
 * The own listening pipeline: frames → front end (gain, noise floor) → voice detector → endpointer →
 * recognizer, with wake word or an authorized conversation session. One instance per microphone,
 * fed from the capture thread; recognition runs on that thread (the platform keeps several seconds of
 * audio buffered meanwhile), so there is no unbounded queue and no polling.
 *
 * <p>Modes: {@link Mode#WAKE} accepts a turn only if it starts with the wake word (a turn made only of
 * the wake word opens a session); {@link Mode#SESSION} accepts every turn until {@code sessionMs} of
 * inactivity, so the owner does not repeat the name during a conversation; {@link Mode#PUSH_TO_TALK}
 * accepts one turn after an explicit tap.
 *
 * <p>Semantic turn-taking: when a turn ends on silence but its text is grammatically open ("me lembra de",
 * see {@link TurnCompleteness}), the turn is held for {@code openTurnExtraMs} more. If the owner goes on,
 * the continuation joins the same turn and the whole segment is recognized again; if not, the text already
 * recognized is delivered. A complete-looking turn costs nothing extra; a held one costs only the wait, and
 * a second recognition only when the owner really continued.
 *
 * <p>Incremental partials (T36): with partials on, the turn is cut at its internal pauses (at least
 * {@link #COMMIT_PAUSE_MS} of no speech, after {@link #COMMIT_MIN_MS} of audio). The audio before the cut is recognized
 * once and frozen; each partial then recognizes only the audio since the last cut, so its cost follows the current
 * phrase and not the whole turn. Words that agree in two consecutive hypotheses of the tail are shown as stable. The
 * final text of the turn is still recognized from the whole segment, so the measured accuracy does not change. The
 * recognizer is offline (Parakeet): this is incremental re-recognition, not a streaming model.
 */
public final class Listener {
    public enum Mode { WAKE, SESSION, PUSH_TO_TALK, PAUSED }

    public interface Sink {
        /** Level after gain and detector state, for the visual core (called per frame, keep it cheap). */
        default void onLevel(double levelDb, boolean speech) {}
        default void onSpeechStart() {}
        /** The owner started speaking while the assistant was talking: stop the answer. */
        default void onBargeIn() {}
        default void onPartial(String text) {}
        /**
         * Partial result split in two (T36): {@code stable} no longer changes in this turn (committed at an internal
         * pause, or the same in the last two hypotheses), {@code tentative} may still change. By default it calls
         * {@link #onPartial(String)} with both joined, so older sinks keep working.
         */
        default void onPartial(String stable, String tentative) { onPartial((stable + " " + tentative).trim()); }
        default void onWake() {}
        /** Only the name was said, no order with it: the moment to say "fala, senhor" and go on listening. */
        default void onCalled() {}
        /** A turn for the assistant (wake word already removed). */
        void onTurn(String text, VoiceDiagnostics.Turn diagnostics);
        default void onIgnored(VoiceDiagnostics.Turn diagnostics) {}
        default void onModeChanged(Mode mode) {}
        /** The owner stopped talking and what was said is being written down. */
        default void onRecognizing() {}
        /** The owner's profile took one more confident sample (etapa 51): persist it. */
        default void onSpeakerAdapted(SpeakerGate gate) {}
    }

    public interface Clock { long now(); }

    private final SpeechEngines.Vad vad;
    private final SpeechEngines.Recognizer asr;
    private final FrontEnd frontEnd;
    private final Endpointer endpointer;
    private volatile WakeWord wake;
    private final Sink sink;
    private final VoiceDiagnostics diagnostics;
    private final Clock clock;
    private final int frame;
    private final float[] pending;
    private int pendingLen;
    private final PcmRing ring;
    private float[] segment = new float[16000 * 4];
    private int segmentLen;
    private double segmentLevelSum; private int segmentLevelFrames;
    /** Frames the detector called speech inside the segment: the voice actually available to the speaker check. */
    private int segmentVoicedMs;
    private Boolean lastSpeech;
    /** Of the raw sound of the turn: samples at full scale, and all of them. */
    private long rawClipped, rawSamples, openedFrames, lostSamples;
    private boolean cutStart, tooLong;
    private volatile String capture = "";
    private volatile boolean muted;

    /** Which microphone is open and what the phone does to it; called when it opens and when the route changes. */
    public void setCapture(String description) { capture = description == null ? "" : description; }
    /** Android is delivering silence (another app records, or the access is off): "nothing heard" gets its real reason. */
    public void setMuted(boolean on) { muted = on; }

    /** Sound that never got here because it waited too long ({@link AudioPipe}); said in the turn it belongs to. Feeding thread. */
    public void dropped(int samples) { lostSamples += samples; }

    private VoiceDiagnostics.Turn captured(VoiceDiagnostics.Turn d) {
        d.capture = capture; d.muted = muted; d.cutStart = cutStart;
        d.lostMs = (int) (lostSamples * 1000 / SpeechEngines.SAMPLE_RATE); lostSamples = 0;
        d.clipped = (int) Math.min(Integer.MAX_VALUE, rawClipped);
        d.clippedShare = rawSamples == 0 ? 0 : rawClipped / (double) rawSamples;
        return d;
    }
    private volatile Mode mode = Mode.WAKE, idleMode = Mode.WAKE;
    private volatile long lastActivity;
    /** Asked by another thread and done by the feeding one, which alone touches the audio of the turn. */
    private volatile boolean discard, endNow, closed;
    private long sessionMs = 25000;
    private int partialEveryMs = 0;
    private int sinceSpeechStartMs, lastPartialAtMs;
    public static final int COMMIT_PAUSE_MS = 240, COMMIT_MIN_MS = 1200;
    /** Incremental partials: samples before {@code commitAt} are recognized once into {@code committed}. */
    private int commitAt, pauseRunMs, pauseCut = -1;
    private final StringBuilder committed = new StringBuilder();
    private String lastTail;
    /** Stable text already shown in this turn (T64): never retracted, even when a later hypothesis disagrees. */
    private String shownStable = "";
    private long partialDecodedSamples; private int maxPartialSamples;
    private int loudRunMs; private double loudLevelDb;
    private final int preRollSamples, startFrames;
    private final int holdMs;
    /** A turn ended on silence with open text: waiting {@link #holdMs} for the rest of the sentence. */
    private String heldText;
    private VoiceDiagnostics.Turn heldTurn;
    private int heldForMs, heldTotalMs, holds;
    static final int MAX_HOLDS = 2;

    /**
     * Recognition ahead of the end of the turn (T67). The closing silence is time in which nothing happens, so the turn is
     * recognized once inside it ({@link #AHEAD_MS} after the last word); if the person says nothing more, the text is ready
     * when the silence completes, and the answer starts a whole recognition earlier. If they go on, that text is dropped
     * and the turn is recognized again at its real end, exactly as before. The capture keeps buffering meanwhile, so words
     * spoken during the recognition are seen right after it and undo the early end.
     */
    static final int AHEAD_MS = 256, AHEAD_MAX = 3, AHEAD_MAX_SAMPLES = SpeechEngines.SAMPLE_RATE * 12;
    private boolean aheadOn = true;
    private volatile java.util.function.Predicate<String> wholeOrder = t -> false;
    /** Text already good enough to act on; anything else that is short is recognized once more ({@link #hear}). */
    private volatile java.util.function.Predicate<String> settled;
    private String aheadText;
    private long aheadMs;
    /** Voice print taken with the recognition ahead (same audio), so the end of the turn does not compute it again. */
    private float[] aheadVoice;
    private int aheadTries;
    private boolean aheadDone;

    public void setAhead(boolean on) { aheadOn = on; }
    /** Tells whether a text already is a whole order that runs without the model: its turn ends sooner. Must be fast. */
    public void setWholeOrder(java.util.function.Predicate<String> p) { wholeOrder = p == null ? t -> false : p; }

    /** Turns on the second look at short sentences nobody would understand; null (default) keeps one recognition per turn. */
    public void setSettled(java.util.function.Predicate<String> p) { settled = p; }

    private volatile java.util.function.Supplier<String> names = () -> "";
    /** Names of apps and people ({@link SpokenNames}) for the second look; asked for only when one happens. */
    public void setNames(java.util.function.Supplier<String> s) { names = s == null ? () -> "" : s; }

    /** Least closeness between the two readings: an order that does not sound like what was heard first is ambiguous. */
    static final double SAME_SOUND = 0.5;

    /** Longest turn heard twice: an everyday order is short, and a long one is not worth a second wait. */
    static final int SECOND_LOOK_MAX_SAMPLES = SpeechEngines.SAMPLE_RATE * 3;
    static final int ROOM_SAMPLES = SpeechEngines.SAMPLE_RATE;
    private int secondLooks;
    public int secondLooks() { return secondLooks; }

    /**
     * Recognizes a turn. The recognizer is multilingual and picks the language from very little audio, so "que dia é?" may
     * come out as Italian; given the same words at an even level with a second of near silence on each side it often does
     * not. The second text is taken only when it is something the assistant knows and the first was not.
     */
    private String hear(float[] pcm) {
        String text = asr.transcribe(withTail(pcm), SpeechEngines.SAMPLE_RATE).trim();
        java.util.function.Predicate<String> ok = settled;
        boolean waiting = mode == Mode.WAKE && named < 0;
        if (asr.trouble() != null) return text;
        if (ok == null || pcm.length > SECOND_LOOK_MAX_SAMPLES || segmentVoicedMs < 200) return text;
        WakeWord.Match m = called(text);
        if (waiting && !m.found && !wake.maybe(text)) return text;
        if (waiting && !m.found) return !asr.cheap() ? text : withNames(pcm, text, ok);
        String order = m.found ? m.command : text;
        if (m.found && order.isEmpty() || order.split("\\s+").length > 9 || ok.test(order)) return text;
        if (!asr.cheap()) return waiting || text.isEmpty() ? text : withNames(pcm, text, ok);     // one more reading at most, and only for who already called
        // The third look only for a couple of words, where the language is hardest to tell.
        for (int room : pcm.length <= SpeechEngines.SAMPLE_RATE * 2 ? new int[] {ROOM_SAMPLES, ROOM_SAMPLES / 3} : new int[] {ROOM_SAMPLES}) {
            secondLooks++;
            String again = asr.transcribe(withRoom(pcm, room), SpeechEngines.SAMPLE_RATE).trim();
            WakeWord.Match n = called(again);
            if (!again.isEmpty() && (!waiting || n.found) && ok.test(n.found ? n.command : again)) return again;
        }
        return withNames(pcm, text, ok);
    }

    /**
     * The same audio once more, now telling the engine which names may be in it ("abre o FS" → "abre o FF"). Always told, it
     * writes names nobody said ("que dia é?" → "Pedro"), so this comes last and counts only as a known order that sounds
     * like the first reading; otherwise the first one stays and the assistant asks, as before.
     */
    private String withNames(float[] pcm, String text, java.util.function.Predicate<String> ok) {
        String said = asr.usesNames() ? names.get() : "";
        if (said.isEmpty()) return text;
        secondLooks++;
        String again = asr.transcribe(withTail(pcm), SpeechEngines.SAMPLE_RATE, said).trim();
        WakeWord.Match n = called(again);
        if (again.isEmpty() || mode == Mode.WAKE && named < 0 && !n.found || !ok.test(n.found ? n.command : again)) return text;
        return HeardRepair.closeness(text, again) >= SAME_SOUND ? again : text;
    }

    /** A little quiet after the last word: without it the recognizer may leave the word unfinished ("trinta por c"). */
    static final int TAIL_SAMPLES = SpeechEngines.SAMPLE_RATE * 2 / 5;
    static float[] withTail(float[] pcm) { return Arrays.copyOf(pcm, pcm.length + TAIL_SAMPLES); }

    /** The voice brought to a usual level, with quiet room on both sides. */
    static float[] withRoom(float[] pcm, int room) {
        double top = 0;
        int f = SpeechEngines.SAMPLE_RATE / 50;
        for (int i = 0; i + f <= pcm.length; i += f) { double e = 0; for (int k = i; k < i + f; k++) e += pcm[k] * pcm[k]; top = Math.max(top, e / f); }
        double g = top <= 0 ? 1 : Math.max(0.2, Math.min(30, 0.2 / Math.sqrt(top)));
        float[] y = new float[pcm.length + 2 * room];
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < y.length; i++) y[i] = (float) (r.nextGaussian() * 0.0005);
        for (int i = 0; i < pcm.length; i++) y[room + i] = (float) Math.max(-1, Math.min(1, pcm[i] * g));
        return y;
    }

    /**
     * Waiting for the name costs little even with a television on: the name comes at the start, so only the first seconds of
     * a turn are recognized, and when it is not there the rest is not stored nor recognized.
     */
    static final int HEAD_SAMPLES = SpeechEngines.SAMPLE_RATE * 3;
    /** The owner changed the names while this was listening: they count from the next words on. */
    public void setWake(WakeWord w) { wake = w; }
    private volatile boolean light;
    /** With a game in front: nothing is recognized before the sentence ends or its head is complete. */
    public void setLight(boolean on) { light = on; }
    private boolean headChecked, notForUs;
    private long skippedSamples;
    /** Audio of other people's talk that was never sent to the recognizer, since this listener started. */
    public long skippedSamples() { return skippedSamples; }

    private void checkHead() {
        headChecked = true;
        SpeechEngines.SpeakerEmbedder e = speakerEmbedder;
        SpeakerGate g = speakerGate;
        float[] head = Arrays.copyOf(segment, HEAD_SAMPLES);
        if (e != null && g != null && g.enrolled()) return;      // the owner's voice is checked first, on the whole turn
        notForUs = !wake.maybe(asr.transcribe(head, SpeechEngines.SAMPLE_RATE));
        if (notForUs) { segmentLen = 0; forgetAhead(); }
    }

    public Listener(SpeechEngines.Vad vad, SpeechEngines.Recognizer asr, FrontEnd frontEnd, Endpointer endpointer,
                    WakeWord wake, VoiceDiagnostics diagnostics, Sink sink, Clock clock, Endpointer.Config cfg) {
        this.vad = vad; this.asr = asr; this.frontEnd = frontEnd; this.endpointer = endpointer; this.wake = wake;
        this.diagnostics = diagnostics; this.sink = sink; this.clock = clock;
        frame = vad.frameSize();
        pending = new float[frame];
        ring = new PcmRing(SpeechEngines.SAMPLE_RATE * 2);
        preRollSamples = cfg.preRollMs * SpeechEngines.SAMPLE_RATE / 1000 + cfg.startFrames * frame;
        holdMs = cfg.openTurnExtraMs;
        startFrames = cfg.startFrames;
    }

    /** Less voice than this after the name is its own echo, not a request. */
    static final int AFTER_NAME_MS = 160;
    private volatile WakeSpotter spotter;
    private volatile boolean spotterKnowsAll;
    /** Where the name ended inside the turn being heard, by the light detector; -1 when it did not hear one. */
    private volatile int named = -1;
    private int voicedAfterName;

    /**
     * The light detector of names, or null. With every name of the owner in it, speech without a name is dropped without
     * being recognized; a name it does not know is still looked for in the recognized text. It is not closed here.
     */
    public void setWakeSpotter(WakeSpotter s, java.util.List<String> wanted) {
        java.util.Set<String> known = new java.util.HashSet<>();
        if (s != null) for (String n : s.names()) known.add(WakeWord.key(n));
        boolean all = s != null;
        for (String n : wanted) all &= known.contains(WakeWord.key(n));
        spotterKnowsAll = all; spotter = s;
    }

    private void spot(float[] pcm, int n) {
        WakeSpotter s = spotter;
        if (s == null || named >= 0 || mode != Mode.WAKE) return;
        WakeSpotter.Hit h = s.feed(pcm, n);
        if (h == null) return;
        named = (int) Math.max(0, Math.min(segmentLen, h.endSample));
        namedScore = h.score;
        voicedAfterName = (segmentLen - named) * 1000 / SpeechEngines.SAMPLE_RATE;   // a detector that answers late does not swallow a short order
        headChecked = true; forgetAhead();
        sink.onWake();
    }
    private double namedScore;

    private volatile SpeechEngines.SpeakerEmbedder speakerEmbedder;
    private volatile SpeakerGate speakerGate;
    private int speakerMinMs = 1000;

    /**
     * Optional: in hands-free listening (wake word and open session) a turn whose voice is not the
     * enrolled owner's is dropped before it is transcribed. Push-to-talk is never filtered (the owner
     * pressed the button) and turns shorter than {@code minMs} are not judged (too little voice for a
     * reliable score). This filters background voices; it is never authentication: sensitive actions
     * still ask for confirmation on the screen. Pass nulls to turn it off.
     */
    public void setSpeakerCheck(SpeechEngines.SpeakerEmbedder embedder, SpeakerGate gate, int minMs) {
        speakerEmbedder = embedder; speakerGate = gate; speakerMinMs = minMs;
    }

    /** 0 disables partial results (default); otherwise the growing turn is re-recognized at this period. */
    public void setPartialEveryMs(int ms) { partialEveryMs = Math.max(0, ms); }
    public void setSessionMs(long ms) { sessionMs = ms; }
    public Mode mode() { return mode; }
    /** Whether who speaks now is talking to the assistant. Waiting for the name, a voice in the room is not a reason to say "listening". */
    public boolean addressed() { return mode == Mode.SESSION || mode == Mode.PUSH_TO_TALK || mode == Mode.WAKE && named >= 0; }
    /** Push-to-talk gives up after this long without speech; the microphone does not stay open waiting. */
    static final long PUSH_TO_TALK_MS = 12_000;

    /** Mode to return to when a session expires (WAKE for hands-free, PAUSED when only push-to-talk is allowed). */
    public void setIdleMode(Mode m) { idleMode = m; if (mode != Mode.SESSION && mode != Mode.PUSH_TO_TALK) setMode(m); }

    private volatile boolean speaking;

    /** The assistant's voice is playing: turns need stronger evidence and a new turn is a barge-in. */
    public void setSpeaking(boolean on) { speaking = on; endpointer.setStrict(on); }

    /** By a tap: what the room said before it was not said to the assistant. The mark comes before the mode, so nothing heard until then is ever taken as addressed. */
    private void fromTheTap() { if (mode == Mode.WAKE) discard = true; }
    /** The sound being recognized right now was said to the assistant; false for what was already being heard when the owner tapped. */
    public boolean forUs() { return !discard && addressed(); }

    public void startSession() { fromTheTap(); lastActivity = clock.now(); setMode(Mode.SESSION); }
    private volatile boolean adaptOwner;
    /** When on, a push-to-talk turn that clearly matches the owner improves the profile (never other voices). */
    public void setAdaptOwner(boolean on) { adaptOwner = on; }

    /** The owner says the turn is over ("terminei"): what was said so far is recognized now. */
    public void endTurn() { endNow = true; }

    /** Stops for good: nothing more is heard, and a turn still being recognized is dropped. */
    public void close() { closed = true; }

    public void pushToTalk() { fromTheTap(); lastActivity = clock.now(); setMode(Mode.PUSH_TO_TALK); }
    public void endSession() { setMode(idleMode); }

    private void setMode(Mode m) {
        if (m == mode) return;
        mode = m;
        if (m == Mode.PAUSED) discard = true;
        sink.onModeChanged(m);
    }

    public void feed(float[] samples, int off, int len) {
        for (int k = 0; k < len && !closed; ) {
            if (discard) { startOver(); if (k > 0) return; }     // the rest of this block is as old as its beginning
            int take = Math.min(frame - pendingLen, len - k);
            System.arraycopy(samples, off + k, pending, pendingLen, take);
            pendingLen += take; k += take;
            if (pendingLen == frame) { onFrame(pending.clone()); pendingLen = 0; }
        }
    }

    private void startOver() {
        discard = false; endNow = false; vad.reset(); endpointer.reset(); lastSpeech = null; dropHold();
        pendingLen = 0; ring.clear(); named = -1; notForUs = false; forgetAhead();
    }

    private void onFrame(float[] f) {
        if (mode == Mode.PAUSED) return;
        if (mode == Mode.PUSH_TO_TALK && !endpointer.inSpeech() && heldText == null && clock.now() - lastActivity > PUSH_TO_TALK_MS) { nothingHeard(); return; }
        if (mode == Mode.SESSION && !speaking && clock.now() - lastActivity > sessionMs && !endpointer.inSpeech() && heldText == null) setMode(idleMode);
        int hot = Levels.clipped(f);    // before our gain, whose limiter also reaches full scale
        openedFrames++;
        double rawDb = frontEnd.process(f, lastSpeech);
        ring.write(f, 0, f.length);
        float p = vad.speechProbability(f);
        lastSpeech = p >= 0.5f;
        sink.onLevel(Levels.rmsDb(f), lastSpeech);
        boolean was = endpointer.inSpeech();
        Endpointer.Event ev = endpointer.onFrame(p);
        int ms = endpointer.frameMs();
        trackDetectorMiss(rawDb, was || endpointer.inSpeech(), ms);
        if (ev == Endpointer.Event.START && heldText != null) {
            // The owner went on after an open pause: same turn. The pause and the first frames of the
            // continuation are already in the segment (appended while holding).
            heldTotalMs += heldForMs;
            heldText = null; heldTurn = null; heldForMs = 0;
            sink.onSpeechStart();
        } else if (ev == Endpointer.Event.START) {
            float[] pre = ring.last(preRollSamples);
            segmentLen = 0; segmentLevelSum = 0; segmentLevelFrames = 0; segmentVoicedMs = 0;
            rawClipped = 0; rawSamples = 0;
            cutStart = openedFrames <= startFrames + 4;    // already talking when the microphone opened (the detector takes about 100 ms more)
            append(pre, pre.length);
            sinceSpeechStartMs = 0; lastPartialAtMs = 0;
            commitAt = 0; pauseRunMs = 0; pauseCut = -1; committed.setLength(0); lastTail = null; shownStable = "";
            holds = 0; heldTotalMs = 0; aheadTries = 0; forgetAhead(); headChecked = notForUs = false; named = -1;
            if (spotter != null && mode == Mode.WAKE) { spotter.reset(); spot(pre, pre.length); }
            if (speaking) { setSpeaking(false); lastActivity = clock.now(); if (mode == Mode.WAKE) setMode(Mode.SESSION); sink.onBargeIn(); }
            sink.onSpeechStart();
        } else if (notForUs && (was || endpointer.inSpeech())) {
            skippedSamples += f.length;
        } else if (endpointer.inSpeech()) {
            append(f, f.length);
            spot(f, f.length);
            if (mode == Mode.WAKE && !headChecked && !(spotter != null && spotterKnowsAll) && segmentLen >= HEAD_SAMPLES && asr.ready()) checkHead();
        } else if (was) {
            append(f, f.length);
        } else if (heldText != null) {
            append(f, f.length);
            heldForMs += ms;
            if (heldForMs >= holdMs) { heldTotalMs += heldForMs; String t = heldText; VoiceDiagnostics.Turn d = heldTurn; dropHold(); deliver(t, d); }
        }
        if (endpointer.inSpeech() || ev == Endpointer.Event.START) {
            if (hot > 0 || lastSpeech) { rawClipped += hot; rawSamples += f.length; }    // the voice only: the closing silence would hide it
            if (rawDb > frontEnd.noiseDb() + 6) { segmentLevelSum += Levels.dbToGain(rawDb) * Levels.dbToGain(rawDb); segmentLevelFrames++; }
            sinceSpeechStartMs += ms;
            if (lastSpeech) { segmentVoicedMs += ms; voicedAfterName += ms; pauseRunMs = 0; }
            else if ((pauseRunMs += ms) >= COMMIT_PAUSE_MS && pauseCut < 0)
                pauseCut = Math.max(0, segmentLen - (pauseRunMs / 2) * SpeechEngines.SAMPLE_RATE / 1000);   // middle of the pause
            if (partialEveryMs > 0 && !light && !notForUs && asr.cheap() && sinceSpeechStartMs - lastPartialAtMs >= partialEveryMs) {
                lastPartialAtMs = sinceSpeechStartMs;
                partial();
            }
        }
        if (endpointer.inSpeech()) {
            if (endpointer.silenceMs() == 0) forgetAhead();
            else if (aheadOn && !light && !notForUs && partialEveryMs == 0 && !aheadDone && endpointer.silenceMs() >= AHEAD_MS && aheadTries < AHEAD_MAX && segmentLen <= AHEAD_MAX_SAMPLES
                && segmentVoicedMs >= 200 && !unnamed() && !onlyName() && asr.ready() && asr.cheap()) recognizeAhead();
        }
        if (endNow) {
            endNow = false;
            if (endpointer.inSpeech()) { endpointer.reset(); if (notForUs) { notForUs = false; notCalled(); } else finishTurn(false); return; }
            if (heldText != null) { String t = heldText; VoiceDiagnostics.Turn d = heldTurn; dropHold(); deliver(t, d); return; }
            if (mode == Mode.PUSH_TO_TALK) { nothingHeard(); return; }
        }
        if (notForUs && ev != Endpointer.Event.NONE && ev != Endpointer.Event.START) { notForUs = false; notCalled(); return; }
        if (ev == Endpointer.Event.END || ev == Endpointer.Event.TOO_LONG) { tooLong = ev == Endpointer.Event.TOO_LONG; finishTurn(!tooLong); tooLong = false; }
    }

    /** The light detector knows every name and did not hear one. */
    private boolean unnamed() { return mode == Mode.WAKE && named < 0 && spotter != null && spotterKnowsAll; }

    private boolean onlyName() { return named >= 0 && voicedAfterName < AFTER_NAME_MS; }

    private void notCalled() {
        VoiceDiagnostics.Turn d = new VoiceDiagnostics.Turn();
        d.at = clock.now(); d.recognizer = asr.id(); d.noiseDb = frontEnd.noiseDb(); d.gainDb = frontEnd.gainDb(); d.speechMs = sinceSpeechStartMs;
        d.failedAt = VoiceDiagnostics.Stage.WAKE; d.reason = "sem palavra de ativação";
        ignore(d);
    }

    private void nothingHeard() {
        setMode(idleMode);
        VoiceDiagnostics.Turn d = new VoiceDiagnostics.Turn();
        d.addressed = true;   // who tapped to talk waits for something
        d.at = clock.now(); d.recognizer = asr.id();
        d.capture = capture; d.muted = muted;
        d.noiseDb = frontEnd.noiseDb(); d.gainDb = frontEnd.gainDb();
        d.failedAt = muted ? VoiceDiagnostics.Stage.CAPTURE : VoiceDiagnostics.Stage.DETECTION;
        d.reason = muted ? CaptureQuality.MUTED.label : "não ouvi nada";
        ignore(d);
    }

    /** One incremental partial: commit at the last internal pause, recognize only the tail, split stable from tentative. */
    private void partial() {
        int minSamples = COMMIT_MIN_MS * SpeechEngines.SAMPLE_RATE / 1000;
        if (pauseCut >= 0 && pauseCut - commitAt >= minSamples) {
            String piece = decode(commitAt, pauseCut);
            if (!piece.isEmpty()) committed.append(committed.length() == 0 ? "" : " ").append(piece);
            commitAt = pauseCut;
            lastTail = null;
        }
        pauseCut = -1;
        String tail = segmentLen > commitAt ? decode(commitAt, segmentLen) : "";
        String agreed = agreedPrefix(lastTail, tail);
        lastTail = tail;
        String stable = (committed + " " + agreed).trim();
        String tentative = tail.substring(Math.min(tail.length(), agreed.length())).trim();
        String full = (stable + " " + tentative).trim();
        if (!extendsWords(shownStable, stable)) {
            // A later hypothesis (or the re-recognized committed piece) disagrees with words already shown as
            // stable (measured with Parakeet in T64): keep them, the newer words beyond them stay tentative.
            String[] f = full.isEmpty() ? new String[0] : full.split("\\s+");
            int k = shownStable.split("\\s+").length;
            stable = shownStable;
            tentative = f.length > k ? String.join(" ", Arrays.copyOfRange(f, k, f.length)) : "";
        }
        shownStable = stable;
        endpointer.setOpenTurn(TurnCompleteness.isOpen(full));
        sink.onPartial(stable, tentative);
    }

    private String decode(int from, int to) {
        int n = to - from;
        partialDecodedSamples += n;
        maxPartialSamples = Math.max(maxPartialSamples, n);
        return asr.transcribe(Arrays.copyOfRange(segment, from, to), SpeechEngines.SAMPLE_RATE).trim();
    }

    /** True when {@code newer} starts with all words of {@code older} (accents and case ignored). */
    static boolean extendsWords(String older, String newer) {
        if (older == null || older.isEmpty()) return true;
        String[] a = older.trim().split("\\s+"), b = newer.trim().split("\\s+");
        if (b.length < a.length) return false;
        for (int i = 0; i < a.length; i++) if (!tech.elonext.ai.util.Text.fold(a[i]).equals(tech.elonext.ai.util.Text.fold(b[i]))) return false;
        return true;
    }

    /** Words two consecutive hypotheses share from the start (LocalAgreement-2), as written in the newer one. */
    static String agreedPrefix(String older, String newer) {
        if (older == null || newer == null || older.isEmpty() || newer.isEmpty()) return "";
        String[] a = older.trim().split("\\s+"), b = newer.trim().split("\\s+");
        int n = 0;
        while (n < a.length && n < b.length && tech.elonext.ai.util.Text.fold(a[n]).equals(tech.elonext.ai.util.Text.fold(b[n]))) n++;
        // The last shared word may still grow (the tail was cut mid-word): keep it tentative unless more follows.
        if (n == b.length) n--;
        return n <= 0 ? "" : String.join(" ", Arrays.copyOf(b, n));
    }

    /** Audio samples recognized for partials since this listener started, and the longest single piece (T36). */
    public long partialDecodedSamples() { return partialDecodedSamples; }
    public int maxPartialSamples() { return maxPartialSamples; }

    private void trackDetectorMiss(double rawDb, boolean detectorOpen, int ms) {
        if (!detectorOpen && rawDb > frontEnd.noiseDb() + 12) { loudRunMs += ms; loudLevelDb = Math.max(loudLevelDb, rawDb); }
        else {
            if (loudRunMs >= 600 && !detectorOpen) diagnostics.detectorMiss(clock.now(), loudLevelDb, frontEnd.noiseDb(), loudRunMs);
            loudRunMs = 0; loudLevelDb = Levels.FLOOR_DB;
        }
    }

    private void append(float[] x, int n) {
        if (segmentLen + n > segment.length) segment = Arrays.copyOf(segment, Math.max(segment.length * 2, segmentLen + n));
        System.arraycopy(x, 0, segment, segmentLen, n);
        segmentLen += n;
    }

    private void forgetAhead() { aheadText = null; aheadDone = false; aheadVoice = null; }

    private void recognizeAhead() {
        aheadDone = true;
        aheadTries++;
        SpeechEngines.SpeakerEmbedder e = speakerEmbedder;
        SpeakerGate g = speakerGate;
        if (e != null && g != null && g.enrolled() && mode != Mode.PUSH_TO_TALK) {
            // Another person's voice is never transcribed, not even ahead; too short to judge waits for the end of the turn.
            if (segmentVoicedMs < speakerMinMs) return;
            aheadVoice = e.embed(named < 0 ? turnAudio() : Arrays.copyOf(segment, segmentLen), SpeechEngines.SAMPLE_RATE);
            if (aheadVoice.length == 0 || g.score(aheadVoice) < g.threshold()) return;
        }
        long t0 = System.nanoTime();
        String text = hear(turnAudio());
        aheadMs = (System.nanoTime() - t0) / 1_000_000;
        if (asr.trouble() != null) return;     // nobody listened: the whole turn is tried again at its end
        aheadText = text;
        if (text.isEmpty()) return;
        WakeWord.Match m = called(text);
        if (mode == Mode.WAKE && named < 0 && !m.found) {
            // The name is looked for in the first words only: with that many said, the rest of the turn cannot bring it.
            if (!headChecked && tech.elonext.ai.util.Text.words(text).size() >= wake.lookedAt() && !wake.maybe(text)) { headChecked = notForUs = true; segmentLen = 0; forgetAhead(); }
            return;
        }
        headChecked = true;
        if (TurnCompleteness.isOpen(text)) return;
        endpointer.setQuick(wholeOrder.test(m.found && (mode == Mode.WAKE || m.score >= 0.85) ? m.command : text));
    }

    /** The turn as it is recognized: 200 ms of the trailing silence stay, the recognizer needs a little room after the last word. */
    private float[] turnAudio() {
        int drop = Math.max(0, endpointer.trailingSilenceFrames() * frame - SpeechEngines.SAMPLE_RATE / 5);
        int from = Math.max(0, named), to = Math.max(from, segmentLen - drop);
        return Arrays.copyOfRange(segment, from, to);
    }

    private void finishTurn(boolean mayHold) {
        float[] pcm = turnAudio();
        int len = pcm.length;
        String ahead = aheadText;
        float[] aheadVoice = this.aheadVoice;
        forgetAhead();
        sink.onRecognizing();
        VoiceDiagnostics.Turn d = new VoiceDiagnostics.Turn();
        d.at = clock.now();
        d.noiseDb = frontEnd.noiseDb(); d.gainDb = frontEnd.gainDb();
        d.speechDb = segmentLevelFrames == 0 ? Levels.FLOOR_DB : 10 * Math.log10(segmentLevelSum / segmentLevelFrames);
        captured(d).cutEnd = tooLong;
        d.speechMs = len * 1000 / SpeechEngines.SAMPLE_RATE; d.voicedMs = segmentVoicedMs;
        d.endSilenceMs = endpointer.lastEndSilenceMs();
        d.recognizer = asr.id();
        SpeechEngines.SpeakerEmbedder speakerEmbedder = this.speakerEmbedder;   // another thread may turn the check off meanwhile
        SpeakerGate speakerGate = this.speakerGate;
        if (speakerEmbedder != null && speakerGate != null && speakerGate.enrolled() && segmentVoicedMs >= speakerMinMs) {
            float[] emb = aheadVoice != null ? aheadVoice : speakerEmbedder.embed(named < 0 ? pcm : Arrays.copyOf(segment, segmentLen), SpeechEngines.SAMPLE_RATE);
            if (emb.length == 0) {   // the model was closed, or failed: said, unless the voice is being switched off
                dropHold();
                if (closed) return;
                d.addressed = addressed();
                d.failedAt = VoiceDiagnostics.Stage.SPEAKER; d.reason = "não consegui conferir a voz";
                ignore(d);
                return;
            }
            d.speakerScore = speakerGate.score(emb);
            d.ownerChecked = d.speakerScore >= speakerGate.threshold();
            // Only speech the owner started (button) and that already clearly matches can improve the profile.
            if (mode == Mode.PUSH_TO_TALK && adaptOwner && speakerGate.adapt(emb)) sink.onSpeakerAdapted(speakerGate);
            if (mode != Mode.PUSH_TO_TALK && d.speakerScore < speakerGate.threshold()) {
                segmentLen = 0; heldText = null; heldTurn = null; heldForMs = 0; heldTotalMs = 0; holds = 0; named = -1;
                d.failedAt = VoiceDiagnostics.Stage.SPEAKER;
                d.reason = String.format(java.util.Locale.ROOT, "outra voz (escore %.2f < %.2f)", d.speakerScore, speakerGate.threshold());
                ignore(d);
                return;
            }
        }
        if (unnamed()) { segmentLen = 0; dropHold(); notCalled(); return; }
        long t0 = System.nanoTime();
        boolean onlyName = onlyName();
        String text = onlyName ? "" : ahead != null ? ahead : hear(pcm);
        if (discard) { dropHold(); return; }     // closed, or the owner tapped meanwhile: this was from before
        String trouble = onlyName || ahead != null || !text.isEmpty() ? null : asr.trouble();
        d.trouble = trouble == null ? "" : trouble;
        d.recognizer = asr.id();
        d.ahead = ahead != null;
        d.recognizeMs = ahead != null ? aheadMs : (System.nanoTime() - t0) / 1_000_000;
        d.text = text;
        if (mayHold && partialEveryMs == 0 && holdMs > 0 && holds < MAX_HOLDS && TurnCompleteness.isOpen(text)
                && (mode != Mode.WAKE || named >= 0 || called(text).found)) {
            // Keep the whole segment (trailing pause included): a continuation is recognized with it.
            holds++;
            headChecked = true;   // already known to be for us
            heldText = text; heldTurn = d; heldForMs = 0;
            return;
        }
        segmentLen = 0;
        deliver(text, d);
    }

    /** The name at the start and what was asked after it. */
    private WakeWord.Match called(String text) { return wake.find(text, wholeOrder); }

    private void dropHold() { heldText = null; heldTurn = null; heldForMs = 0; segmentLen = 0; }

    private void deliver(String text, VoiceDiagnostics.Turn d) {
        d.heldMs = heldTotalMs;
        d.addressed = addressed();
        heldTotalMs = 0; holds = 0;
        int name = named;
        named = -1;
        if (closed || mode == Mode.PAUSED) return;   // switched off or paused while this was being recognized
        if (name >= 0 && mode == Mode.WAKE) {      // called by the light detector: the conversation opens whatever comes of the request
            d.wakeScore = namedScore;
            lastActivity = clock.now();
            setMode(Mode.SESSION);
            if (text.isEmpty() && d.trouble.isEmpty() && voicedAfterName < AFTER_NAME_MS) { d.reason = "palavra de ativação: sessão aberta"; diagnostics.add(d); sink.onCalled(); return; }
        }
        if (text.isEmpty() && mode == Mode.PUSH_TO_TALK) setMode(idleMode);
        if (text.isEmpty() && !d.trouble.isEmpty()) { d.failedAt = VoiceDiagnostics.Stage.RECOGNITION; d.reason = "sem reconhecimento: " + d.trouble; ignore(d); return; }
        if (text.isEmpty()) { CaptureQuality q = CaptureQuality.of(d); d.failedAt = q == CaptureQuality.GOOD ? VoiceDiagnostics.Stage.RECOGNITION : VoiceDiagnostics.Stage.CAPTURE; d.reason = q == CaptureQuality.GOOD ? "reconhecimento vazio" : q.label; ignore(d); return; }
        if (mode == Mode.SESSION && HeardRepair.noise(text)) { d.failedAt = VoiceDiagnostics.Stage.RECOGNITION; d.reason = "só ruído"; ignore(d); return; }
        if (mode == Mode.WAKE) {
            WakeWord.Match m = called(text);
            d.wakeScore = m.score;
            if (!m.found) { d.failedAt = VoiceDiagnostics.Stage.WAKE; d.reason = "sem palavra de ativação"; ignore(d); return; }
            lastActivity = clock.now();
            setMode(Mode.SESSION);
            sink.onWake();
            if (m.command.isEmpty() && greets(text)) { diagnostics.add(d); sink.onTurn(greeting(text), d); return; }
            if (m.command.isEmpty()) { d.reason = "palavra de ativação: sessão aberta"; diagnostics.add(d); sink.onCalled(); return; }
            text = m.command;
        } else if (mode == Mode.PUSH_TO_TALK) {
            setMode(idleMode);
        } else {
            // In a session the owner may still say the name; drop it so it does not reach the intent.
            WakeWord.Match m = called(text);
            if (m.found && m.score >= 0.85) {
                if (m.command.isEmpty() && !greets(text)) { lastActivity = clock.now(); d.reason = "só o nome"; diagnostics.add(d); sink.onCalled(); return; }
                text = m.command.isEmpty() ? greeting(text) : m.command;
            }
            lastActivity = clock.now();
        }
        diagnostics.add(d);
        sink.onTurn(text, d);
    }

    private void ignore(VoiceDiagnostics.Turn d) { diagnostics.add(d); sink.onIgnored(d); }

    /** Called when the assistant finishes answering: the session timer restarts from the end of speech. */
    public void touch() { lastActivity = clock.now(); }

    public FrontEnd frontEnd() { return frontEnd; }
    public Endpointer endpointer() { return endpointer; }

    private static final java.util.regex.Pattern GREETS = java.util.regex.Pattern.compile("^\\W*(bom dia|boa tarde|boa noite)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
    /** "Bom dia, IT": the name comes after what is said, which is a request of its own. */
    private static boolean greets(String text) { return GREETS.matcher(text).find(); }
    private static String greeting(String text) { java.util.regex.Matcher m = GREETS.matcher(text); return m.find() ? m.group(1) : text; }
}
